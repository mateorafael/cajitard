package com.listo.pos.cf

import com.listo.pos.ecf.Http
import com.listo.pos.relay.MiniJson

/** One HTTP call (swappable in tests). */
fun interface CfHttp { fun call(method: String, url: String, body: ByteArray?, headers: Map<String, String>): Http.Resp }
val DefaultHttp = CfHttp { m, u, b, h -> Http.call(m, u, b, h, 30_000) }

class CfError(val code: Int?, val http: Int, message: String) : Exception(message)

/**
 * Cloudflare REST API v4 with the BUSINESS's own scoped API token (Workers Scripts edit, Workers KV edit, Account Settings read).
 * Only the calls CajitaRD needs to install its e-CF inbox on the business's free account. Never asks for, or sees, a password.
 */
class CfApi(private val token: String, private val http: CfHttp = DefaultHttp, private val base: String = "https://api.cloudflare.com/client/v4") {
    data class Account(val id: String, val name: String)

    @Suppress("UNCHECKED_CAST")
    private fun call(method: String, path: String, body: ByteArray? = null, contentType: String? = "application/json"): Any? {
        val h = linkedMapOf("Authorization" to "Bearer $token", "Accept" to "application/json")
        if (body != null && contentType != null) h["Content-Type"] = contentType
        val r = http.call(method, base + path, body, h)
        val j = runCatching { MiniJson.parse(r.body) as? Map<String, Any?> }.getOrNull()
            ?: throw CfError(null, r.code, "HTTP ${r.code}")
        if (j["success"] != true) {
            val e = (j["errors"] as? List<Map<String, Any?>>)?.firstOrNull()
            throw CfError((e?.get("code") as? Number)?.toInt(), r.code, e?.get("message")?.toString() ?: "HTTP ${r.code}")
        }
        return j["result"]
    }
    private fun jsonBody(vararg kv: Pair<String, Any?>) = MiniJson.obj(*kv).toByteArray(Charsets.UTF_8)

    /** "active" for a valid user API token. */
    @Suppress("UNCHECKED_CAST")
    fun verify(): Boolean = (call("GET", "/user/tokens/verify") as? Map<String, Any?>)?.get("status") == "active"

    @Suppress("UNCHECKED_CAST")
    fun accounts(): List<Account> = (call("GET", "/accounts?per_page=50") as? List<Map<String, Any?>>).orEmpty()
        .mapNotNull { a -> (a["id"] as? String)?.let { Account(it, a["name"]?.toString() ?: "") } }

    /** The account's workers.dev subdomain, or null if it was never picked. */
    @Suppress("UNCHECKED_CAST")
    fun subdomain(account: String): String? = try {
        (call("GET", "/accounts/$account/workers/subdomain") as? Map<String, Any?>)?.get("subdomain")?.toString()?.ifBlank { null }
    } catch (e: CfError) { if (e.http == 404 || e.code == 10007) null else throw e }

    @Suppress("UNCHECKED_CAST")
    fun createSubdomain(account: String, name: String): String =
        (call("PUT", "/accounts/$account/workers/subdomain", jsonBody("subdomain" to name)) as? Map<String, Any?>)?.get("subdomain")?.toString() ?: name

    /** Finds the KV namespace by title or creates it (free plan: 1 GB, 100k reads / 1k writes a day). */
    @Suppress("UNCHECKED_CAST")
    fun ensureKv(account: String, title: String): String {
        (call("GET", "/accounts/$account/storage/kv/namespaces?per_page=100") as? List<Map<String, Any?>>).orEmpty()
            .firstOrNull { it["title"] == title }?.get("id")?.toString()?.let { return it }
        return (call("POST", "/accounts/$account/storage/kv/namespaces", jsonBody("title" to title)) as Map<String, Any?>)["id"].toString()
    }

    /** Uploads the ES-module Worker with its bindings. [keepSecrets] keeps existing secret_text bindings (template update without the key). */
    fun putScript(account: String, name: String, moduleName: String, js: String, bindings: List<Map<String, Any?>>, keepSecrets: Boolean = false) {
        val meta = MiniJson.obj("main_module" to moduleName, "compatibility_date" to COMPAT_DATE, "bindings" to bindings,
            "keep_bindings" to if (keepSecrets) listOf("secret_text") else emptyList<String>())
        val (ct, body) = multipart(listOf(
            Part("metadata", null, "application/json", meta.toByteArray(Charsets.UTF_8)),
            Part(moduleName, moduleName, "application/javascript+module", js.toByteArray(Charsets.UTF_8))))
        call("PUT", "/accounts/$account/workers/scripts/$name", body, ct)
    }

    /** Turns on https://<name>.<subdomain>.workers.dev for the script (no preview URLs). */
    fun enableWorkersDev(account: String, name: String) {
        call("POST", "/accounts/$account/workers/scripts/$name/subdomain", jsonBody("enabled" to true, "previews_enabled" to false))
    }

    data class Part(val name: String, val fileName: String?, val type: String, val bytes: ByteArray)
    companion object {
        const val COMPAT_DATE = "2026-10-01"
        fun multipart(parts: List<Part>): Pair<String, ByteArray> {
            val b = "----cajitard" + System.nanoTime()
            val out = java.io.ByteArrayOutputStream()
            for (p in parts) {
                out.write(("--$b\r\nContent-Disposition: form-data; name=\"${p.name}\"" + (p.fileName?.let { "; filename=\"$it\"" } ?: "") +
                    "\r\nContent-Type: ${p.type}\r\n\r\n").toByteArray(Charsets.UTF_8))
                out.write(p.bytes); out.write("\r\n".toByteArray())
            }
            out.write("--$b--\r\n".toByteArray())
            return "multipart/form-data; boundary=$b" to out.toByteArray()
        }
        /** workers.dev subdomain rules: 1–63 of a-z, 0-9, '-', not starting/ending with '-'. */
        fun cleanSubdomain(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "").replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trim('-')
    }
}
