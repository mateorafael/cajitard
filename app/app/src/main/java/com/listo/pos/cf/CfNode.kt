package com.listo.pos.cf

import com.listo.pos.core.Clock
import com.listo.pos.core.Money
import com.listo.pos.core.UuidV7
import com.listo.pos.data.Db
import com.listo.pos.data.one
import com.listo.pos.data.SettingsRepo
import com.listo.pos.ecf.Http
import com.listo.pos.relay.IncomingDocs
import com.listo.pos.relay.MiniJson
import com.listo.pos.relay.ReceivedRepo
import com.listo.pos.relay.XmlSigVerifier
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.Base64

/** Key material taken from the owner's .p12 only to install it as encrypted Worker secrets in THEIR Cloudflare account. */
object P12Keys {
    data class Material(val pkcs8B64: String, val certB64: String, val notAfter: java.util.Date)
    sealed interface R { data class Ok(val m: Material) : R; data class Error(val key: String) : R }
    fun extract(p12: ByteArray, password: CharArray): R = try {
        val ks = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(p12), password) }
        val alias = ks.aliases().toList().firstOrNull { ks.isKeyEntry(it) } ?: return R.Error("cert_err_nokey")
        val key = ks.getKey(alias, password) as PrivateKey
        val cert = ks.getCertificate(alias) as X509Certificate
        cert.checkValidity()
        if (key.algorithm != "RSA" || key.format != "PKCS#8") R.Error("cf_err_key_type")
        else R.Ok(Material(Base64.getEncoder().encodeToString(key.encoded), Base64.getEncoder().encodeToString(cert.encoded), cert.notAfter))
    } catch (e: java.security.cert.CertificateExpiredException) { R.Error("cert_err_expired")
    } catch (e: java.io.IOException) { R.Error("cert_err_password")
    } catch (e: Exception) { R.Error("cert_err_generic") } finally { password.fill('\u0000') }
}

/**
 * The business's own e-CF inbox on Cloudflare (Workers free plan + KV): install, outside self-test, health, pull + delete.
 * Settings "cf.*". The API token and the pull secret are stored encrypted ([enc]/[dec] = Android Keystore AES on device).
 */
class CfNode(private val db: Db, private val settings: SettingsRepo, private val received: ReceivedRepo,
             private val enc: (String) -> String, private val dec: (String) -> String,
             private val js: () -> String, private val http: CfHttp = DefaultHttp,
             private val api: (String) -> CfApi = { CfApi(it, http) },
             private val now: () -> Long = { Clock.nowMs() }) {

    data class Urls(val recepcion: String, val aprobacion: String, val autenticacion: String)
    data class View(val connected: Boolean, val accountName: String?, val subdomain: String?, val url: String?, val installed: Boolean,
                    val tested: Boolean, val healthOkMs: Long?, val failCount: Int, val customUrl: String?, val step: Int, val directoryConfirmed: Boolean) {
        val green get() = installed && tested && url != null
        val down get() = green && failCount >= 2
        val base get() = customUrl ?: url
    }

    fun view(): View = View(settings.get("cf.token") != null, settings.get("cf.account_name"), settings.get("cf.subdomain"), settings.get("cf.url"),
        settings.get("cf.installed_v") != null, settings.get("cf.tested") == "1", settings.get("cf.health_ok")?.toLongOrNull(),
        settings.get("cf.health_fail")?.toIntOrNull() ?: 0, settings.get("cf.custom_url"), settings.get("cf.step")?.toIntOrNull() ?: 0,
        settings.get("dgii.dir.confirmed") == "1")

    fun saveStep(i: Int) = settings.set("cf.step", i.toString())
    private fun token(): String = settings.get("cf.token")?.let(dec) ?: throw CfError(null, 0, "sin_token")
    private fun pull(): String = settings.get("cf.pull")?.let(dec) ?: throw CfError(null, 0, "sin_secreto")

    // ---------- 1. connect with the scoped API token ----------
    data class Connected(val accountName: String, val subdomain: String?)
    fun connect(rawToken: String): Connected {
        val t = rawToken.trim().removePrefix("Bearer ").trim()
        val a = api(t)
        if (!a.verify()) throw CfError(null, 401, "token_inactivo")
        val acc = a.accounts().firstOrNull() ?: throw CfError(null, 403, "sin_cuenta")
        val sub = a.subdomain(acc.id)
        settings.set("cf.token", enc(t)); settings.set("cf.account", acc.id); settings.set("cf.account_name", acc.name); settings.set("cf.subdomain", sub)
        return Connected(acc.name, sub)
    }
    /** Creates the workers.dev subdomain when the account has none yet. */
    fun chooseSubdomain(name: String): String {
        val acc = settings.get("cf.account") ?: throw CfError(null, 0, "sin_cuenta")
        val s = api(token()).createSubdomain(acc, CfApi.cleanSubdomain(name))
        settings.set("cf.subdomain", s); return s
    }

    // ---------- 2. install (KV + Worker + secrets + workers.dev) ----------
    enum class Stage { STORAGE, WORKER, ADDRESS }
    fun install(m: P12Keys.Material, rnc: String, name: String, progress: (Stage) -> Unit = {}): String {
        val acc = settings.get("cf.account") ?: throw CfError(null, 0, "sin_cuenta")
        val sub = settings.get("cf.subdomain") ?: throw CfError(null, 0, "sin_subdominio")
        val a = api(token())
        progress(Stage.STORAGE)
        val kv = a.ensureKv(acc, KV_TITLE)
        val pullSecret = settings.get("cf.pull")?.let(dec) ?: randomSecret().also { settings.set("cf.pull", enc(it)) }
        progress(Stage.WORKER)
        a.putScript(acc, SCRIPT, MODULE, js(), listOf(
            mapOf("type" to "kv_namespace", "name" to "INBOX", "namespace_id" to kv),
            mapOf("type" to "plain_text", "name" to "RNC", "text" to rnc),
            mapOf("type" to "plain_text", "name" to "NAME", "text" to name),
            mapOf("type" to "plain_text", "name" to "AUTH_REQUIRED", "text" to "0"),
            mapOf("type" to "secret_text", "name" to "ECF_KEY", "text" to m.pkcs8B64),
            mapOf("type" to "secret_text", "name" to "ECF_CERT", "text" to m.certB64),
            mapOf("type" to "secret_text", "name" to "PULL_SECRET", "text" to pullSecret)))
        progress(Stage.ADDRESS)
        a.enableWorkersDev(acc, SCRIPT)
        val url = "https://$SCRIPT.$sub.workers.dev"
        settings.set("cf.url", url); settings.set("cf.installed_v", TEMPLATE_VERSION); settings.set("cf.kv", kv)
        settings.set("cf.cert_sha", sha(m.certB64)); settings.set("cf.tested", "0")
        return url
    }

    // ---------- 3. outside self-test ----------
    data class Check(val key: String, val ok: Boolean)
    /** Calls the public URL exactly like the DGII would. [myCertB64] = the certificate the ARECF must be signed with. */
    fun selfTest(rnc: String, base: String? = view().base): List<Check> {
        val b = base?.trimEnd('/') ?: return listOf(Check("cf_t_url", false))
        val out = mutableListOf<Check>()
        val h = runCatching { http.call("GET", "$b/healthz", null, emptyMap()) }.getOrNull()
        out += Check("cf_t_online", h?.code == 200 && h.body.contains("cajitard-ecf") && h.body.contains(rnc))
        if (!out.last().ok) return out.also { settings.set("cf.tested", "0") }
        val s = runCatching { http.call("GET", "$b/certecf/fe/autenticacion/api/semilla", null, emptyMap()) }.getOrNull()
        out += Check("cf_t_auth", s?.code == 200 && s.body.contains("<valor>"))
        // e-CF de prueba sin firma: el buzón debe contestar un ARECF firmado con TU certificado (Estado 1, motivo 2) y no guardarlo
        val probe = "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>E310000000000</eNCF></IdDoc><Emisor><RNCEmisor>$rnc</RNCEmisor>" +
            "<RazonSocialEmisor>Prueba CajitaRD</RazonSocialEmisor><FechaEmision>01-01-2026</FechaEmision></Emisor><Comprador><RNCComprador>$rnc</RNCComprador></Comprador>" +
            "<Totales><MontoTotal>0.00</MontoTotal></Totales></Encabezado></ECF>"
        val (ct, body) = Http.multipartXml("${rnc}E310000000000.xml", probe)
        val r = runCatching { http.call("POST", "$b/certecf/fe/recepcion/api/ecf", body, mapOf("Content-Type" to ct)) }.getOrNull()
        val v = r?.takeIf { it.code == 200 }?.let { XmlSigVerifier.verify(it.body, now()) }
        val signedByMe = v?.ok == true && v.cert != null && sha(Base64.getEncoder().encodeToString(v.cert.encoded)) == settings.get("cf.cert_sha")
        out += Check("cf_t_recepcion", signedByMe && XmlSigVerifier.tag(r!!.body, "Estado") == "1" && XmlSigVerifier.tag(r.body, "eNCF") == "E310000000000")
        val bad = "<ACECF><DetalleAprobacionComercial><Version>1.0</Version><RNCEmisor>000000000</RNCEmisor><eNCF>E310000000000</eNCF><FechaEmision>01-01-2026</FechaEmision>" +
            "<MontoTotal>0.00</MontoTotal><RNCComprador>$rnc</RNCComprador><Estado>1</Estado><FechaHoraAprobacionComercial>01-01-2026 00:00:00</FechaHoraAprobacionComercial></DetalleAprobacionComercial></ACECF>"
        val (ct2, b2) = Http.multipartXml("acecf.xml", bad)
        val good = bad.replace("<RNCEmisor>000000000</RNCEmisor>", "<RNCEmisor>$rnc</RNCEmisor>")
        val (ct3, b3) = Http.multipartXml("acecf.xml", good)
        val a400 = runCatching { http.call("POST", "$b/certecf/fe/aprobacioncomercial/api/ecf", b2, mapOf("Content-Type" to ct2)).code }.getOrNull()
        val a200 = runCatching { http.call("POST", "$b/certecf/fe/aprobacioncomercial/api/ecf", b3,
            mapOf("Content-Type" to ct3, "Authorization" to "Bearer ${pull()}", "x-cajitard-selftest" to "1")).code }.getOrNull()
        out += Check("cf_t_aprobacion", a400 == 400 && a200 == 200)
        val st = runCatching { http.call("GET", "$b/cajitard/v1/status", null, mapOf("Authorization" to "Bearer ${pull()}")) }.getOrNull()
        out += Check("cf_t_private", st?.code == 200 && st.body.contains("\"hasKey\":true"))
        val ok = out.all { it.ok }
        settings.set("cf.tested", if (ok) "1" else "0")
        if (ok) { settings.set("cf.health_ok", now().toString()); settings.set("cf.health_fail", "0") }
        return out
    }

    // ---------- 4. health ----------
    fun health(): Boolean {
        val b = view().base ?: return false
        val ok = runCatching { http.call("GET", "${b.trimEnd('/')}/healthz", null, emptyMap()).let { it.code == 200 && it.body.contains("cajitard-ecf") } }.getOrDefault(false)
        if (ok) { settings.set("cf.health_ok", now().toString()); settings.set("cf.health_fail", "0") }
        else settings.set("cf.health_fail", ((settings.get("cf.health_fail")?.toIntOrNull() ?: 0) + 1).toString())
        return ok
    }

    // ---------- 5. pull received documents, keep them here 10 years, delete them from Cloudflare ----------
    @Suppress("UNCHECKED_CAST")
    fun pullInbox(maxPages: Int = 5): Int {
        val b = view().base?.trimEnd('/') ?: return 0
        val auth = mapOf("Authorization" to "Bearer ${pull()}")
        var added = 0
        repeat(maxPages) {
            val r = http.call("GET", "$b/cajitard/v1/inbox", null, auth)
            if (r.code != 200) throw CfError(null, r.code, "inbox")
            val j = MiniJson.parse(r.body) as Map<String, Any?>
            val items = (j["items"] as? List<Map<String, Any?>>).orEmpty()
            if (items.isEmpty()) return added
            val ids = mutableListOf<String>()
            for (it in items) { if (store(it)) added++; it["id"]?.toString()?.let(ids::add) }
            val ack = http.call("POST", "$b/cajitard/v1/ack", MiniJson.obj("ids" to ids).toByteArray(), auth + ("Content-Type" to "application/json"))
            if (ack.code != 200) throw CfError(null, ack.code, "ack")
            if (j["more"] != true) return added
        }
        return added
    }

    /** Saves one pulled item (idempotent by sha256). Returns true when it is new. */
    fun store(it: Map<String, Any?>): Boolean = db.tx {
        val xml = it["xml"]?.toString() ?: return@tx false
        val sha = IncomingDocs.sha256(xml); val env = it["env"]?.toString() ?: "ecf"
        val at = it["receivedAt"]?.toString()?.let { s -> runCatching { Instant.parse(s) }.getOrNull() } ?: Instant.ofEpochMilli(now())
        when (it["kind"]) {
            "ecf" -> {
                if (db.one("SELECT id FROM received_ecf WHERE sha256=?", sha) != null) return@tx false
                val f = IncomingDocs.fields(xml)
                received.insert(linkedMapOf("id" to UuidV7.new(), "env" to env, "rnc_emisor" to f["RNCEmisor"], "razon_social_emisor" to f["RazonSocialEmisor"],
                    "rnc_comprador" to f["RNCComprador"], "encf" to f["eNCF"], "tipo" to f["TipoeCF"]?.toIntOrNull(), "fecha_emision" to f["FechaEmision"],
                    "monto_total_minor" to f["MontoTotal"]?.let { v -> runCatching { Money.parseMinor(v) }.getOrNull() },
                    "itbis_minor" to f["TotalITBIS"]?.let { v -> runCatching { Money.parseMinor(v) }.getOrNull() },
                    "xml" to xml, "sha256" to sha, "estado" to ((it["estado"] as? Number)?.toInt() ?: 0), "motivo" to (it["motivo"] as? Number)?.toInt(),
                    "arecf_xml" to it["arecf"]?.toString(), "late" to 0, "received_at" to at.toString(), "keep_until" to ReceivedRepo.keepUntil(at)))
                true
            }
            "acecf" -> {
                if (db.one("SELECT id FROM received_acecf WHERE sha256=?", sha) != null) return@tx false
                val f = IncomingDocs.fields(xml)
                received.insertAcecf(env, f["RNCComprador"], f["eNCF"], f["Estado"], xml, sha, at); true
            }
            else -> false
        }
    }

    fun urls(base: String? = view().base, env: String = "ecf"): Urls? = base?.trimEnd('/')?.let { b ->
        val p = "$b/${env.lowercase()}"
        Urls("$p/fe/recepcion/api/ecf", "$p/fe/aprobacioncomercial/api/ecf", "$p/fe/autenticacion/api/semilla")
    }

    /** Fallback: the business attached its own domain to the same Worker in Cloudflare. Accepted only if it answers as this inbox. */
    fun useCustomDomain(raw: String, rnc: String): Boolean {
        val d = raw.trim().removePrefix("https://").removePrefix("http://").trimEnd('/').lowercase()
        if (!Regex("^[a-z0-9.-]+\\.[a-z]{2,}$").matches(d)) return false
        val u = "https://$d"
        val ok = runCatching { http.call("GET", "$u/healthz", null, emptyMap()).let { it.code == 200 && it.body.contains("cajitard-ecf") && it.body.contains(rnc) } }.getOrDefault(false)
        if (ok) { settings.set("cf.custom_url", u); settings.set("dgii.dir.confirmed", null) }
        return ok
    }
    fun clearCustomDomain() { settings.set("cf.custom_url", null); settings.set("dgii.dir.confirmed", null) }

    companion object {
        const val SCRIPT = "cajitard-ecf"
        const val MODULE = "cajitard-ecf.js"
        const val KV_TITLE = "cajitard-ecf-inbox"
        const val TEMPLATE_VERSION = "1.0.0"
        fun randomSecret(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
        fun sha(s: String) = IncomingDocs.sha256(s)
    }
}
