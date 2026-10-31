package com.listo.pos.relay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * Outbound connection to CajitaRD Relay: one WebSocket (wss://) while the app is open; the relay pushes documents.
 * Server side uses Cloudflare Durable Objects WebSocket Hibernation, so an idle connection costs nothing on the free plan.
 * The .p12 certificate never leaves the device: only the signed ARECF goes back.
 */
class RelayClient(baseUrl: String, private val token: String, private val docs: IncomingDocs, private val onState: (State) -> Unit = {}) {
    enum class State { CONNECTING, ONLINE, OFFLINE, UNAUTHORIZED }
    data class Urls(val recepcion: String, val aprobacionComercial: String, val autenticacion: String)
    data class Pairing(val token: String, val rnc: String, val name: String, val urls: Map<String, Urls>)
    class HttpError(val code: Int, body: String) : IOException("HTTP $code: ${body.take(200)}")

    private val base = baseUrl.trimEnd('/')

    /** Handles one server message. Returns the messages to send back (reply / ack). Pure: unit-testable without network. */
    fun handle(msg: String): List<String> {
        @Suppress("UNCHECKED_CAST") val m = runCatching { MiniJson.parse(msg) as Map<String, Any?> }.getOrNull() ?: return emptyList()
        if (m["type"] != "jobs") return emptyList()
        @Suppress("UNCHECKED_CAST") val jobs = m["jobs"] as? List<Map<String, Any?>> ?: return emptyList()
        val outMsgs = mutableListOf<String>(); val acks = mutableListOf<String>()
        for (j in jobs) {
            val id = j["id"] as? String ?: continue; val env = j["env"] as? String ?: "testecf"; val xml = j["xml"] as? String ?: continue
            val late = (j["late"] as? Number)?.toInt() == 1
            when (j["kind"]) {
                "ecf" -> { val ack = docs.onEcf(env, xml, late); outMsgs += MiniJson.obj("type" to "reply", "id" to id, "arecf" to ack.arecf) }   // stored before answering
                "acecf" -> { docs.onAcecf(env, xml); acks += id }
            }
        }
        if (acks.isNotEmpty()) outMsgs += MiniJson.obj("type" to "ack", "ids" to acks)
        return outMsgs
    }

    /** One WebSocket session: connect, hello, handle pushes until the socket drops. "ping" every 30 s is auto-answered by the relay (free). */
    suspend fun session() = withContext(Dispatchers.IO) {
        val ws = try { MiniWebSocket.connect(wsUrl(base) + "/relay/v1/ws", mapOf("Authorization" to "Bearer $token")) }
                 catch (e: MiniWebSocket.HandshakeError) { throw HttpError(e.status, "") }
        val pinger = launch { while (isActive) { delay(30_000); runCatching { ws.sendText("ping") } } }
        // receive() is blocking I/O: closing the socket on cancellation is what unblocks it.
        val closer = launch { try { awaitCancellation() } finally { ws.close() } }
        try {
            ws.sendText(MiniJson.obj("type" to "hello")); onState(State.ONLINE)
            while (isActive) { val msg = ws.receive() ?: break; if (msg == "pong") continue; handle(msg).forEach(ws::sendText) }
        } finally { pinger.cancel(); closer.cancel(); ws.close() }
    }

    /** Runs while the coroutine is active (the app is open). Backs off 2 s → 60 s on errors. */
    suspend fun loop() {
        var backoff = 2_000L
        onState(State.CONNECTING)
        while (coroutineContext.isActive) {
            val started = System.currentTimeMillis()
            try { session() }
            catch (e: HttpError) { if (e.code == 401) { onState(State.UNAUTHORIZED); return } }
            catch (e: IOException) { }
            if (!coroutineContext.isActive) return
            onState(State.OFFLINE)
            if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
            delay(backoff); backoff = (backoff * 2).coerceAtMost(60_000)
        }
    }

    companion object {
        suspend fun pair(baseUrl: String, code: String, deviceName: String): Pairing {
            val res = http("POST", baseUrl.trimEnd('/') + "/relay/v1/pair", MiniJson.obj("code" to code.trim(), "name" to deviceName), null)
            @Suppress("UNCHECKED_CAST") val m = MiniJson.parse(res) as Map<String, Any?>
            return Pairing(m["token"] as String, m["rnc"] as String, m["name"] as? String ?: "", parseUrls(m["urls"]))
        }
        suspend fun info(baseUrl: String, token: String): Map<String, Urls> {
            @Suppress("UNCHECKED_CAST") val m = MiniJson.parse(http("GET", baseUrl.trimEnd('/') + "/relay/v1/info", null, token)) as Map<String, Any?>
            return parseUrls(m["urls"])
        }
        @Suppress("UNCHECKED_CAST")
        fun parseUrls(v: Any?): Map<String, Urls> = (v as? Map<String, Map<String, Any?>>).orEmpty().mapValues { (_, u) ->
            Urls(u["recepcion"].toString(), u["aprobacionComercial"].toString(), u["autenticacion"].toString()) }
        fun urlsToJson(u: Map<String, Urls>) = MiniJson.obj(*u.map { (k, x) -> k to mapOf("recepcion" to x.recepcion, "aprobacionComercial" to x.aprobacionComercial, "autenticacion" to x.autenticacion) }.toTypedArray())

        /** Only https (or http to localhost/emulator for local testing). */
        fun wsUrl(httpBase: String) = httpBase.replaceFirst(Regex("^http"), "ws")
        fun allowedUrl(u: String) = u.startsWith("https://") || Regex("^http://(localhost|127\\.0\\.0\\.1|10\\.0\\.2\\.2)(:\\d+)?(/.*)?$").matches(u)

        private suspend fun http(method: String, url: String, body: String?, token: String?, readTimeoutMs: Int = 20_000): String = withContext(Dispatchers.IO) {
            require(allowedUrl(url)) { "relay URL must be https" }
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method; c.connectTimeout = 10_000; c.readTimeout = readTimeoutMs; c.useCaches = false
                c.setRequestProperty("accept", "application/json")
                token?.let { c.setRequestProperty("authorization", "Bearer $it") }
                if (body != null) { c.doOutput = true; c.setRequestProperty("content-type", "application/json; charset=utf-8")
                    c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) } }
                val code = c.responseCode
                val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                if (code >= 400) throw HttpError(code, text)
                text
            } finally { c.disconnect() }
        }
    }
}
