package com.listo.pos.ecf

import java.net.HttpURLConnection
import java.net.URL

/** Result of sending one document. */
sealed interface SubmitResult {
    data class Received(val trackId: String, val providerSecurityCode: String? = null, val providerQr: String? = null) : SubmitResult
    data class Rejected(val message: String) : SubmitResult
    data class Retryable(val message: String) : SubmitResult
    data class NotConfigured(val message: String) : SubmitResult
}
sealed interface StatusResult {
    object Accepted : StatusResult; object AcceptedConditional : StatusResult
    data class Rejected(val message: String) : StatusResult; object Pending : StatusResult; data class Error(val message: String) : StatusResult
}
data class TestResult(val ok: Boolean, val steps: List<Pair<String, Boolean>>, val detail: String)

/**
 * Pluggable channel to the tax authority (direct) or to a certified provider.
 * Every implementation here is UNVERIFIED against the real DGII/provider contracts.
 */
interface FiscalTransport {
    val label: String
    fun submit(kind: String, fileName: String, xml: String): SubmitResult
    fun status(trackId: String): StatusResult
    fun testConnection(): TestResult
}

/**
 * DGII endpoints. Defaults VERIFIED against "Descripción Técnica Servicios DGII" (dgii.gov.do): host + {testecf|certecf|ecf} + resource.
 * The owner can still override each one (advanced editor).
 */
data class DgiiEndpoints(
    val recepcion: String, val recepcionFc: String, val seed: String, val validateSeed: String, val trackStatus: String,
) {
    companion object {
        fun envPath(env: String) = when (env) { "TESTECF" -> "testecf"; "CERTECF" -> "certecf"; else -> "ecf" }
        fun defaults(env: String): DgiiEndpoints {
            val e = envPath(env)
            return DgiiEndpoints(
                recepcion = "https://ecf.dgii.gov.do/$e/recepcion/api/facturaselectronicas",
                recepcionFc = "https://fc.dgii.gov.do/$e/recepcionfc/api/recepcion/ecf",
                seed = "https://ecf.dgii.gov.do/$e/autenticacion/api/autenticacion/semilla",
                validateSeed = "https://ecf.dgii.gov.do/$e/autenticacion/api/autenticacion/validarsemilla",
                trackStatus = "https://ecf.dgii.gov.do/$e/consultaresultado/api/consultas/estado")
        }
        /** Fills blanks (older installs saved empty URLs) with the official defaults. */
        fun withDefaults(ep: DgiiEndpoints, env: String): DgiiEndpoints { val d = defaults(env)
            fun f(v: String, dv: String) = v.ifBlank { dv }
            return DgiiEndpoints(f(ep.recepcion, d.recepcion).let { if (it.trimEnd('/').endsWith("/recepcion")) d.recepcion else it },
                f(ep.recepcionFc, d.recepcionFc), f(ep.seed, d.seed), f(ep.validateSeed, d.validateSeed), f(ep.trackStatus, d.trackStatus)) }
    }
}

/** DGII validation states — VERIFIED (Descripción Técnica, Consulta Resultado): 0 no encontrado, 1 aceptado, 2 rechazado, 3 en proceso, 4 aceptado condicional. */
object DgiiStatus {
    fun of(body: String): StatusResult {
        val code = Regex("\"codigo\"\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("<codigo>\\s*(\\d+)\\s*</codigo>").find(body)?.groupValues?.get(1)?.toIntOrNull()
        val estado = Http.jsonField(body, "estado")?.lowercase().orEmpty()
        return when {
            code == 4 || "condicional" in estado -> StatusResult.AcceptedConditional
            code == 1 || estado == "aceptado" -> StatusResult.Accepted
            code == 2 || "rechazado" in estado -> StatusResult.Rejected(body.take(300))
            else -> StatusResult.Pending   // 0 no encontrado / 3 en proceso → poll again later
        }
    }
}

object Http {
    data class Resp(val code: Int, val body: String)
    fun call(method: String, url: String, body: ByteArray? = null, headers: Map<String, String> = emptyMap(), timeoutMs: Int = 20_000): Resp {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body) } }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        c.disconnect(); return Resp(code, text)
    }
    fun multipartXml(fileName: String, xml: String): Pair<String, ByteArray> {
        val b = "----listo" + System.nanoTime()
        val body = "--$b\r\nContent-Disposition: form-data; name=\"xml\"; filename=\"$fileName\"\r\nContent-Type: text/xml\r\n\r\n$xml\r\n--$b--\r\n"
        return "multipart/form-data; boundary=$b" to body.toByteArray(Charsets.UTF_8)
    }
    fun jsonField(body: String, vararg names: String): String? = names.firstNotNullOfOrNull { n ->
        Regex("\"$n\"\\s*:\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(body)?.groupValues?.get(1)
    }
}

/** Mock: simulates acceptance locally so the whole flow can be exercised. Clearly not fiscal. */
class SimulatedTransport : FiscalTransport {
    override val label = "SIMULADO (UNVERIFIED / sin validez fiscal)"
    override fun submit(kind: String, fileName: String, xml: String) = SubmitResult.Received("SIM-" + fileName.removeSuffix(".xml"))
    override fun status(trackId: String) = StatusResult.Accepted
    override fun testConnection() = TestResult(true, listOf("simulated" to true), "Simulated transport — no data leaves the device.")
}

/**
 * Direct-to-DGII adapter. URLs, flow (GET semilla → sign whole SemillaModel → POST multipart "xml" to validarsemilla → bearer token),
 * multipart field name "xml" and response fields (token / trackId / codigo / estado) VERIFIED against "Descripción Técnica Servicios DGII".
 * Not exercised against the live DGII servers (needs a real certificate + delegation): UNVERIFIED end-to-end.
 * It refuses to run any step whose URL the owner has not filled in — nothing is invented.
 */
class DgiiDirectTransport(private val ep: DgiiEndpoints, private val signer: XmlSigner) : FiscalTransport {
    override val label = "DGII directo"
    @Volatile private var token: String? = null

    private fun auth(): String? {
        token?.let { return it }
        if (ep.seed.isBlank() || ep.validateSeed.isBlank()) return null
        val seed = Http.call("GET", ep.seed)
        if (seed.code !in 200..299) error("seed HTTP ${seed.code}")
        val xml = seed.body.substringAfter("?>").trim()
        val root = Regex("^<([A-Za-z0-9_]+)").find(xml)?.groupValues?.get(1) ?: error("seed not XML")
        val signed = signer.sign(xml, root).xml
        val (ct, body) = Http.multipartXml("semilla.xml", signed)
        val r = Http.call("POST", ep.validateSeed, body, mapOf("Content-Type" to ct))
        if (r.code !in 200..299) error("validate seed HTTP ${r.code}")
        return Http.jsonField(r.body, "token").also { token = it }
    }

    override fun submit(kind: String, fileName: String, xml: String): SubmitResult {
        val url = if (kind == "RFCE") ep.recepcionFc else ep.recepcion
        if (url.isBlank()) return SubmitResult.NotConfigured("endpoint for $kind not configured")
        val tk = try { auth() } catch (e: Exception) { return SubmitResult.Retryable("auth: ${e.message}") } ?: return SubmitResult.NotConfigured("auth endpoints not configured")
        return try {
            val (ct, body) = Http.multipartXml(fileName, xml)
            val r = Http.call("POST", url, body, mapOf("Content-Type" to ct, "Authorization" to "Bearer $tk", "Accept" to "application/json"))
            when {
                r.code == 401 || r.code == 403 -> { token = null; SubmitResult.Retryable("HTTP ${r.code}") }
                r.code in 200..299 && kind == "RFCE" -> when (val st = DgiiStatus.of(r.body)) {  // recepcionfc answers synchronously (no trackId)
                    is StatusResult.Rejected -> SubmitResult.Rejected(st.message)
                    StatusResult.Accepted, StatusResult.AcceptedConditional -> SubmitResult.Received("RFCE-" + fileName.removeSuffix(".xml"))
                    else -> SubmitResult.Retryable("RFCE estado desconocido: ${r.body.take(200)}") }
                r.code in 200..299 -> Http.jsonField(r.body, "trackId")?.let { SubmitResult.Received(it) } ?: SubmitResult.Retryable("no trackId in response")
                r.code == 429 || r.code >= 500 -> SubmitResult.Retryable("HTTP ${r.code}")
                else -> SubmitResult.Rejected("HTTP ${r.code}: ${r.body.take(300)}")
            }
        } catch (e: Exception) { SubmitResult.Retryable(e.message ?: e.javaClass.simpleName) }
    }

    override fun status(trackId: String): StatusResult {
        if (ep.trackStatus.isBlank()) return StatusResult.Pending
        return try {
            val r = Http.call("GET", ep.trackStatus + (if (ep.trackStatus.contains('?')) "&" else "?") + "trackid=" + java.net.URLEncoder.encode(trackId, "UTF-8"), headers = mapOf("Authorization" to "Bearer ${auth()}"))
            if (r.code == 401 || r.code == 403) { token = null; StatusResult.Pending } else DgiiStatus.of(r.body)
        } catch (e: Exception) { StatusResult.Error(e.message ?: "error") }
    }

    override fun testConnection(): TestResult {
        val steps = mutableListOf<Pair<String, Boolean>>()
        val reach = runCatching { Http.call("GET", ep.recepcion, timeoutMs = 10_000).code }.getOrNull()
        steps += "reach_dgii" to (reach != null)
        val authOk = if (ep.seed.isBlank() || ep.validateSeed.isBlank()) { steps += "auth_urls_missing" to false; false }
            else runCatching { auth() != null }.getOrDefault(false).also { steps += "auth" to it }
        return TestResult(reach != null && authOk, steps, "HTTP=${reach ?: "-"}")
    }
}

/** Certified-provider adapter interface implementation. Generic contract is UNVERIFIED: each provider documents its own API. */
class GenericProviderTransport(private val baseUrl: String, private val apiKey: String) : FiscalTransport {
    override val label = "Proveedor certificado (adaptador genérico, UNVERIFIED)"
    private fun h() = mapOf("Authorization" to "Bearer $apiKey", "Content-Type" to "application/xml", "Accept" to "application/json")
    override fun submit(kind: String, fileName: String, xml: String): SubmitResult = try {
        val r = Http.call("POST", baseUrl.trimEnd('/'), xml.toByteArray(Charsets.UTF_8), h() + ("X-File-Name" to fileName))
        when {
            r.code in 200..299 -> SubmitResult.Received(Http.jsonField(r.body, "trackId", "id", "encf") ?: fileName,
                Http.jsonField(r.body, "securityCode", "codigoSeguridad"), Http.jsonField(r.body, "qr", "url", "qrUrl"))
            r.code == 401 || r.code == 403 -> SubmitResult.NotConfigured("API key rejected (HTTP ${r.code})")
            r.code == 429 || r.code >= 500 -> SubmitResult.Retryable("HTTP ${r.code}")
            else -> SubmitResult.Rejected("HTTP ${r.code}: ${r.body.take(300)}")
        }
    } catch (e: Exception) { SubmitResult.Retryable(e.message ?: "network") }
    override fun status(trackId: String) = StatusResult.Accepted // provider reports synchronously in the generic contract (UNVERIFIED)
    override fun testConnection(): TestResult {
        val r = runCatching { Http.call("GET", baseUrl, headers = h(), timeoutMs = 10_000) }.getOrNull()
        val ok = r != null && r.code in 200..499 && r.code != 401 && r.code != 403
        return TestResult(ok, listOf("reach_provider" to (r != null), "api_key" to (r != null && r.code != 401 && r.code != 403)), "HTTP=${r?.code ?: "-"}")
    }
}
