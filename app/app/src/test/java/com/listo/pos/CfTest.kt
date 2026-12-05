package com.listo.pos

import com.listo.pos.cf.*
import com.listo.pos.data.*
import com.listo.pos.ecf.EcfProcessor
import com.listo.pos.ecf.Http
import com.listo.pos.ecf.RsaXmlDsigSigner
import com.listo.pos.relay.MiniJson
import com.listo.pos.relay.ReceivedRepo
import com.listo.pos.ui.I18n
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

/** Stand-in for api.cloudflare.com AND the business's deployed inbox (the real Worker is tested in ecf-worker/test.mjs and live in CfE2ETest). */
class FakeCf(val rnc: String, val me: Pair<PrivateKey, X509Certificate> = TestCert.pair) : CfHttp {
    var tokenOk = true; var subdomain: String? = "colmado-ejemplo"; var online = true; var kvExists = false
    val calls = mutableListOf<Pair<String, String>>(); val bodies = mutableMapOf<String, ByteArray?>()
    val inbox = mutableListOf<Map<String, Any?>>()
    private fun ok(result: String) = Http.Resp(200, "{\"success\":true,\"errors\":[],\"result\":$result}")
    private fun fail(code: Int, http: Int, msg: String) = Http.Resp(http, "{\"success\":false,\"errors\":[{\"code\":$code,\"message\":\"$msg\"}],\"result\":null}")
    override fun call(method: String, url: String, body: ByteArray?, headers: Map<String, String>): Http.Resp {
        calls += method to url; bodies["$method $url"] = body
        if (url.startsWith("https://api.cloudflare.com/client/v4")) {
            val p = url.removePrefix("https://api.cloudflare.com/client/v4")
            if (!tokenOk) return fail(1000, 401, "Invalid API Token")
            return when {
                p == "/user/tokens/verify" -> ok("{\"id\":\"t\",\"status\":\"active\"}")
                p.startsWith("/accounts?") -> ok("[{\"id\":\"acc123\",\"name\":\"Colmado Ejemplo\"}]")
                p == "/accounts/acc123/workers/subdomain" && method == "GET" -> subdomain?.let { ok("{\"subdomain\":\"$it\"}") } ?: fail(10007, 404, "workers.api.error.subdomain_not_found")
                p == "/accounts/acc123/workers/subdomain" && method == "PUT" -> { subdomain = MiniJson.parse(String(body!!)).let { (it as Map<*, *>)["subdomain"].toString() }; ok("{\"subdomain\":\"$subdomain\"}") }
                p.startsWith("/accounts/acc123/storage/kv/namespaces") && method == "GET" -> ok(if (kvExists) "[{\"id\":\"kv1\",\"title\":\"cajitard-ecf-inbox\"}]" else "[]")
                p == "/accounts/acc123/storage/kv/namespaces" && method == "POST" -> { kvExists = true; ok("{\"id\":\"kv1\",\"title\":\"cajitard-ecf-inbox\"}") }
                p == "/accounts/acc123/workers/scripts/cajitard-ecf" && method == "PUT" -> ok("{\"id\":\"cajitard-ecf\"}")
                p == "/accounts/acc123/workers/scripts/cajitard-ecf/subdomain" && method == "POST" -> ok("{\"enabled\":true}")
                else -> fail(7003, 404, "no route $method $p")
            }
        }
        if (!online) throw java.io.IOException("offline")
        val path = url.substringAfter(".workers.dev").substringAfter("tunegocio.com")
        return when {
            path == "/healthz" -> Http.Resp(200, "{\"ok\":true,\"service\":\"cajitard-ecf\",\"v\":\"1.0.0\",\"rnc\":\"$rnc\"}")
            path.endsWith("/fe/autenticacion/api/semilla") -> Http.Resp(200, "<?xml version=\"1.0\" encoding=\"utf-8\"?><SemillaModel><valor>abc</valor><fecha>x</fecha></SemillaModel>")
            path.endsWith("/fe/recepcion/api/ecf") -> {
                val x = String(body!!); val encf = Regex("<eNCF>([^<]+)</eNCF>").find(x)!!.groupValues[1]
                val c = "<ARECF><DetalleAcusedeRecibo><Version>1.0</Version><RNCEmisor>$rnc</RNCEmisor><RNCComprador>$rnc</RNCComprador><eNCF>$encf</eNCF><Estado>1</Estado>" +
                    "<CodigoMotivoNoRecibido>2</CodigoMotivoNoRecibido><FechaHoraAcuseRecibo>01-01-2026 10:00:00</FechaHoraAcuseRecibo></DetalleAcusedeRecibo></ARECF>"
                Http.Resp(200, "<?xml version=\"1.0\" encoding=\"utf-8\"?>" + RsaXmlDsigSigner({ me.first }, { me.second }).sign(c, "ARECF").xml)
            }
            path.endsWith("/fe/aprobacioncomercial/api/ecf") -> Http.Resp(if (String(body!!).contains("<RNCEmisor>$rnc</RNCEmisor>")) 200 else 400, "")
            path == "/cajitard/v1/status" -> Http.Resp(if (headers["Authorization"] == "Bearer PULL") 200 else 401, "{\"ok\":true,\"hasKey\":true}")
            path == "/cajitard/v1/inbox" -> Http.Resp(200, MiniJson.obj("items" to inbox.toList(), "more" to false))
            path == "/cajitard/v1/ack" -> { @Suppress("UNCHECKED_CAST") val ids = ((MiniJson.parse(String(body!!)) as Map<String, Any?>)["ids"] as List<String>).toSet()
                inbox.removeAll { it["id"] in ids }; Http.Resp(200, "{\"ok\":true}") }
            else -> Http.Resp(404, "")
        }
    }
}

class CfTest {
    private val rnc = "131000002"
    private val db = JdbcDb.migrated(); private val settings = SettingsRepo(db); private val received = ReceivedRepo(db)
    private val js = File(listOf("src/main/assets/cf/cajitard-ecf.js", "app/src/main/assets/cf/cajitard-ecf.js").first { File(it).isFile }).readText()
    private fun node(fake: FakeCf) = CfNode(db, settings, received, { "ENC:$it" }, { it.removePrefix("ENC:") }, { js }, fake)
    private fun material(pair: Pair<PrivateKey, X509Certificate> = TestCert.pair) =
        P12Keys.Material(Base64.getEncoder().encodeToString(pair.first.encoded), Base64.getEncoder().encodeToString(pair.second.encoded), pair.second.notAfter)
    private fun installed(fake: FakeCf = FakeCf(rnc)): Pair<FakeCf, CfNode> {
        val n = node(fake); n.connect("cf-token-0123456789-abcdefghij"); settings.set("cf.pull", "ENC:PULL"); n.install(material(), rnc, "Colmado Ejemplo"); return fake to n
    }

    @Test fun p12_extract_gives_pkcs8_key_and_cert_and_rejects_bad_password() {
        val f = File.createTempFile("cfkeys", ".p12").apply { delete(); deleteOnExit() }
        val p = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-alias", "t", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=Prueba",
            "-validity", "2", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", "clave123", "-keypass", "clave123").redirectErrorStream(true).start(); assertEquals(0, p.waitFor())
        val r = P12Keys.extract(f.readBytes(), "clave123".toCharArray()) as P12Keys.R.Ok
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(r.m.pkcs8B64)))
        assertEquals("RSA", key.algorithm); assertTrue(r.m.certB64.length > 500)
        assertEquals("cert_err_password", (P12Keys.extract(f.readBytes(), "mala".toCharArray()) as P12Keys.R.Error).key)
    }

    @Test fun connect_install_uploads_worker_with_secrets_kv_and_workers_dev() {
        val (fake, n) = installed()
        assertTrue(settings.get("cf.token")!!.startsWith("ENC:"))      // token stored encrypted, never plain
        assertEquals("https://cajitard-ecf.colmado-ejemplo.workers.dev", n.view().url)
        val put = fake.bodies["PUT https://api.cloudflare.com/client/v4/accounts/acc123/workers/scripts/cajitard-ecf"]!!.toString(Charsets.UTF_8)
        assertTrue(put.contains("\"main_module\":\"cajitard-ecf.js\"")); assertTrue(put.contains("application/javascript+module"))
        listOf("\"type\":\"kv_namespace\",\"name\":\"INBOX\",\"namespace_id\":\"kv1\"", "\"type\":\"secret_text\",\"name\":\"ECF_KEY\"", "\"type\":\"secret_text\",\"name\":\"ECF_CERT\"",
            "\"type\":\"secret_text\",\"name\":\"PULL_SECRET\",\"text\":\"PULL\"", "\"name\":\"RNC\",\"text\":\"$rnc\"").forEach { assertTrue(it, put.contains(it)) }
        assertTrue(put.contains("export const VERSION = '${CfNode.TEMPLATE_VERSION}'"))
        assertTrue(fake.calls.contains("POST" to "https://api.cloudflare.com/client/v4/accounts/acc123/storage/kv/namespaces"))
        assertTrue(fake.calls.contains("POST" to "https://api.cloudflare.com/client/v4/accounts/acc123/workers/scripts/cajitard-ecf/subdomain"))
        assertFalse("nothing goes to CajitaRD's relay", fake.calls.any { it.second.contains("cajitard-relay") })
        // installing again reuses the same KV namespace
        n.install(material(), rnc, "Colmado Ejemplo"); assertEquals(1, fake.calls.count { it.first == "POST" && it.second.endsWith("/kv/namespaces") })
    }

    @Test fun connect_without_subdomain_lets_the_owner_pick_one() {
        val fake = FakeCf(rnc).apply { subdomain = null }; val n = node(fake)
        assertNull(n.connect("cf-token-0123456789-abcdefghij").subdomain)
        assertEquals("colmado-la-esquina", n.chooseSubdomain("Colmado La Esquiña!"))
        assertEquals("colmado-la-esquina", n.view().subdomain)
    }

    @Test fun bad_token_is_rejected() {
        val n = node(FakeCf(rnc).apply { tokenOk = false })
        val e = runCatching { n.connect("bad-token-xxxxxxxxxxxxxxxx") }.exceptionOrNull() as CfError
        assertEquals(401, e.http); assertNull(settings.get("cf.token"))
    }

    @Test fun selftest_green_makes_receiving_ready_and_dgii_needs_directory_confirmation() {
        val (_, n) = installed()
        val r = n.selfTest(rnc); assertTrue(r.toString(), r.all { it.ok }); assertEquals(5, r.size)
        assertTrue(n.view().green)
        settings.saveBusiness(SettingsRepo.Business("Colmado", null, rnc, "Calle 1", null, "TESTECF"))
        val proc = EcfProcessor(db, settings, SequenceRepo(db), { true }, { RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second }) })
        assertTrue(proc.setupStatus().receiving); assertFalse(proc.setupStatus().directory)
        settings.set("dgii.dir.confirmed", "1"); assertTrue(proc.setupStatus().directory)
    }

    @Test fun selftest_fails_when_the_inbox_signs_with_another_certificate_or_is_offline() {
        val (fake, n) = installed(FakeCf(rnc, Certs.supplier))
        assertFalse(n.selfTest(rnc).first { it.key == "cf_t_recepcion" }.ok); assertFalse(n.view().green)
        fake.online = false
        assertEquals(listOf(CfNode.Check("cf_t_online", false)), n.selfTest(rnc))
    }

    @Test fun health_alerts_after_two_failures() {
        val (fake, n) = installed(); n.selfTest(rnc)
        assertTrue(n.health()); assertFalse(n.view().down)
        fake.online = false; n.health(); assertFalse(n.view().down); n.health(); assertTrue(n.view().down)
        fake.online = true; n.health(); assertFalse(n.view().down)
    }

    @Test fun pull_saves_received_ecf_and_acecf_then_deletes_them_on_cloudflare_idempotent() {
        val (fake, n) = installed(); n.selfTest(rnc)
        val ecf = "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>E310000000007</eNCF></IdDoc><Emisor><RNCEmisor>101000001</RNCEmisor>" +
            "<RazonSocialEmisor>Proveedor SRL</RazonSocialEmisor><FechaEmision>01-10-2026</FechaEmision></Emisor><Comprador><RNCComprador>$rnc</RNCComprador></Comprador>" +
            "<Totales><MontoTotal>1180.00</MontoTotal><TotalITBIS>180.00</TotalITBIS></Totales></Encabezado></ECF>"
        val signed = RsaXmlDsigSigner({ Certs.supplier.first }, { Certs.supplier.second }).sign(ecf, "ECF").xml
        val item = mapOf("id" to "a1", "kind" to "ecf", "env" to "certecf", "xml" to signed, "arecf" to "<ARECF/>", "estado" to 0, "motivo" to null, "receivedAt" to "2026-11-27T19:00:00.000Z")
        fake.inbox += item; fake.inbox += mapOf("id" to "b2", "kind" to "acecf", "env" to "certecf", "xml" to "<ACECF><RNCComprador>101000001</RNCComprador><eNCF>E320000000001</eNCF><Estado>1</Estado></ACECF>", "receivedAt" to "2026-11-27T19:01:00.000Z")
        assertEquals(2, n.pullInbox()); assertTrue(fake.inbox.isEmpty())
        val r = received.list().single()
        assertEquals("Proveedor SRL", r.razonSocialEmisor); assertEquals(118000L, r.montoTotalMinor); assertEquals("E310000000007", r.encf); assertEquals("certecf", r.env)
        assertEquals(1L, received.countAcecf())
        fake.inbox += item; assertEquals(0, n.pullInbox()); assertEquals(1, received.list().size)   // same document again: not duplicated
    }

    @Test fun urls_follow_the_dgii_standard_per_environment_and_custom_domain() {
        val (_, n) = installed()
        val u = n.urls(env = "certecf")!!
        assertEquals("https://cajitard-ecf.colmado-ejemplo.workers.dev/certecf/fe/recepcion/api/ecf", u.recepcion)
        assertEquals("https://cajitard-ecf.colmado-ejemplo.workers.dev/certecf/fe/aprobacioncomercial/api/ecf", u.aprobacion)
        assertEquals("https://cajitard-ecf.colmado-ejemplo.workers.dev/certecf/fe/autenticacion/api/semilla", u.autenticacion)
        settings.set("dgii.dir.confirmed", "1")
        assertFalse(n.useCustomDomain("no es dominio", rnc))
        assertTrue(n.useCustomDomain("https://ecf.tunegocio.com/", rnc))
        assertEquals("https://ecf.tunegocio.com/ecf/fe/recepcion/api/ecf", n.urls(env = "ecf")!!.recepcion)
        assertNull("URLs changed: the owner must enter them at the DGII again", settings.get("dgii.dir.confirmed"))
    }

    @Test fun template_asset_matches_version_and_holds_no_secrets() {
        assertTrue(js.contains("export const VERSION = '${CfNode.TEMPLATE_VERSION}'"))
        listOf("/fe/recepcion/api/ecf", "/fe/aprobacioncomercial/api/ecf", "/fe/autenticacion/api/semilla", "/fe/autenticacion/api/validacioncertificado", "RSASSA-PKCS1-v1_5").forEach { assertTrue(it, js.contains(it)) }
        assertFalse(js.contains("cajitard-relay")); assertFalse(Regex("BEGIN (RSA )?PRIVATE KEY").containsMatchIn(js))
    }

    @Test fun no_client_text_says_cajitard_does_not_receive() {
        val bad = Regex("(?i)(no recibe|ya no recibe|no los recibe|no las recibe|does not receive|doesn't receive|no longer receives)")
        val hits = (I18n.ES + I18n.EN.mapKeys { "en:" + it.key }).filter { bad.containsMatchIn(it.value) }.keys
        assertTrue(hits.toString(), hits.isEmpty())
    }
}
