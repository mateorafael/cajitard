package com.listo.pos.sub

import com.listo.pos.relay.MiniJson
import com.listo.pos.relay.RelayClient
import java.util.Base64

/** What the app can use to prove it owns an RNC. No login: the relay token of a paired tablet, or the business's own DGII certificate. */
interface SubProof {
    /** Relay device token, only if it belongs to [rnc]. */
    fun token(rnc: String): String?
    fun certDerB64(): String?
    /** SHA256withRSA over [msg] with the business certificate's private key (stays in Android Keystore / OS keychain). */
    fun sign(msg: ByteArray): ByteArray?
}

class SubError(val code: String, val http: Int = 0) : Exception(code)

/** Talks to the relay's sub/v1 endpoints. [http] is injectable so tests need no network. */
class SubClient(
    private val base: String, private val proof: SubProof,
    private val http: suspend (method: String, url: String, body: String?, token: String?) -> String = { m, u, b, t -> RelayClient.http(m, u, b, t) },
) {
    @Suppress("UNCHECKED_CAST")
    private suspend fun call(action: String, rnc: String, name: String?, extra: Map<String, Any?> = emptyMap()): Map<String, Any?> = parse(callText(action, rnc, name, extra))
    private suspend fun callText(action: String, rnc: String, name: String?, extra: Map<String, Any?> = emptyMap()): String {
        val url = base.trimEnd('/') + "/sub/v1/$action"
        val body = linkedMapOf<String, Any?>("rnc" to rnc, "name" to name)
        body.putAll(extra)
        val tok = proof.token(rnc)
        if (tok == null) {
            val der = proof.certDerB64() ?: throw SubError("sin_certificado")
            val ch = parse(send("POST", base.trimEnd('/') + "/sub/v1/challenge", MiniJson.obj("rnc" to rnc), null))["challenge"] as? String ?: throw SubError("reto")
            val sig = proof.sign("cajitard-sub|$ch|$action".toByteArray(Charsets.UTF_8)) ?: throw SubError("sin_certificado")
            body["challenge"] = ch; body["cert"] = der; body["sig"] = Base64.getEncoder().encodeToString(sig)
        }
        return send("POST", url, MiniJson.obj(*body.map { it.key to it.value }.toTypedArray()), tok)
    }
    private suspend fun send(m: String, url: String, body: String?, token: String?): String = try { http(m, url, body, token) } catch (e: RelayClient.HttpError) {
        throw SubError(Regex("\"error\"\\s*:\\s*\"([\\w-]+)\"").find(e.message.orEmpty())?.groupValues?.get(1) ?: "http_${e.code}", e.code)
    }
    @Suppress("UNCHECKED_CAST")
    private fun parse(s: String): Map<String, Any?> = runCatching { MiniJson.parse(s) as Map<String, Any?> }.getOrElse { throw SubError("respuesta") }

    /** Raw JSON is kept so the app can cache exactly what the relay said. */
    suspend fun statusJson(rnc: String, name: String?): String = rawCall("status", rnc, name)
    suspend fun redeemJson(rnc: String, name: String?, code: String): String = rawCall("redeem", rnc, name, mapOf("code" to code))
    suspend fun checkoutUrl(rnc: String, name: String?, annual: Boolean): String =
        call("checkout", rnc, name, mapOf("interval" to if (annual) "annual" else "monthly"))["url"] as? String ?: throw SubError("respuesta")
    /** "Mis facturas": one row per paid charge (raw JSON, parsed by [SubInvoices.parse]). */
    suspend fun invoicesJson(rnc: String, name: String?): String = rawCall("invoices", rnc, name)
    /** The PDF "Comprobante de pago" of one charge (the relay answers JSON + base64 because the HTTP layer reads text). Never returns something that is not a PDF. */
    suspend fun invoicePdf(rnc: String, name: String?, id: String): Pair<String, ByteArray> {
        val m = call("invoice-pdf", rnc, name, mapOf("id" to id, "encoding" to "base64"))
        val bytes = runCatching { Base64.getDecoder().decode(m["pdf_base64"] as String) }.getOrNull()?.takeIf { it.size > 4 && String(it, 0, 4, Charsets.ISO_8859_1) == "%PDF" } ?: throw SubError("respuesta")
        return SubInvoices.saneFilename(m["filename"] as? String) to bytes
    }
    /** Saves the "RNC para crédito fiscal" (empty clears it). Returns what the relay stored. */
    suspend fun saveBuyerRnc(rnc: String, name: String?, buyerRnc: String): String? = call("billing", rnc, name, mapOf("buyer_rnc" to buyerRnc))["buyer_rnc"] as? String
    /** The PDF of the charge's e-CF (Factura e-CF). Never returns something that is not a PDF. */
    suspend fun ecfPdf(rnc: String, name: String?, id: String): Pair<String, ByteArray> {
        val m = call("ecf-pdf", rnc, name, mapOf("id" to id))
        val bytes = runCatching { Base64.getDecoder().decode(m["pdf_base64"] as String) }.getOrNull()?.takeIf { it.size > 4 && String(it, 0, 4, Charsets.ISO_8859_1) == "%PDF" } ?: throw SubError("respuesta")
        return SubInvoices.saneFilename(m["filename"] as? String) to bytes
    }
    suspend fun portalUrl(rnc: String, name: String?): String = call("portal", rnc, name)["url"] as? String ?: throw SubError("respuesta")

    private suspend fun rawCall(action: String, rnc: String, name: String?, extra: Map<String, Any?> = emptyMap()): String = callText(action, rnc, name, extra)
}
