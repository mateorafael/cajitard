package com.listo.pos

import com.listo.pos.ecf.RsaXmlDsigSigner
import com.listo.pos.relay.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate

object Certs {
    /** Extra throwaway self-signed key (the "supplier"), separate from TestCert (the tablet). */
    fun make(cn: String): Pair<PrivateKey, X509Certificate> {
        val f = File.createTempFile("listo-$cn", ".p12").apply { delete(); deleteOnExit() }
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "t", "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA", "-dname", "CN=$cn",
            "-validity", "2", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", "testpass", "-keypass", "testpass").redirectErrorStream(true).start()
        check(p.waitFor() == 0)
        val ks = KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, "testpass".toCharArray()) } }
        return ks.getKey("t", "testpass".toCharArray()) as PrivateKey to ks.getCertificate("t") as X509Certificate
    }
    val supplier by lazy { make("Proveedor Prueba") }
}

class RelayTest {
    private val myRnc = "131234567"
    private fun ecf(encf: String = "E310000000001", comprador: String = myRnc, extra: String = "") =
        "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>$encf</eNCF></IdDoc><Emisor><RNCEmisor>101000001</RNCEmisor>" +
        "<RazonSocialEmisor>Proveedor SRL</RazonSocialEmisor><FechaEmision>01-10-2026</FechaEmision></Emisor><Comprador><RNCComprador>$comprador</RNCComprador></Comprador>" +
        "<Totales><MontoTotal>118.00</MontoTotal><TotalITBIS>18.00</TotalITBIS></Totales>$extra</Encabezado></ECF>"
    private fun signed(xml: String, root: String = "ECF") = RsaXmlDsigSigner({ Certs.supplier.first }, { Certs.supplier.second }).sign(xml, root).xml
    private val tablet = RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second })
    private fun docs(db: JdbcDb = JdbcDb.migrated()) = db to IncomingDocs(db, ReceivedRepo(db), { myRnc }, { tablet })

    @Test fun miniJson_roundTrip() {
        val s = MiniJson.obj("a" to "x\"y\n", "n" to 5, "l" to listOf("p", "q"), "m" to mapOf("k" to null), "b" to true)
        @Suppress("UNCHECKED_CAST") val m = MiniJson.parse(s) as Map<String, Any?>
        assertEquals("x\"y\n", m["a"]); assertEquals(5, (m["n"] as Number).toInt()); assertEquals(listOf("p", "q"), m["l"]); assertEquals(true, m["b"])
        assertTrue(runCatching { MiniJson.parse("{\"a\":1} x") }.isFailure)
    }

    @Test fun verifier_acceptsGood_rejectsTampered_andUnsigned() {
        val good = signed(ecf())
        assertTrue(XmlSigVerifier.verify(good).ok)
        assertTrue(XmlSigVerifier.verify("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n$good").ok)
        assertEquals("digest", XmlSigVerifier.verify(good.replace("118.00", "1.00")).reason)
        assertEquals("sin_firma", XmlSigVerifier.verify(ecf()).reason)
        assertEquals("firma", XmlSigVerifier.verify(good.replace(Regex("<SignatureValue>.{8}"), "<SignatureValue>AAAAAAAA")).reason)
    }

    @Test fun incoming_accepts_andSignsArecfWithTabletCert() {
        val (db, d) = docs()
        val ack = d.onEcf("testecf", signed(ecf()))
        assertEquals(0, ack.estado); assertNull(ack.motivo)
        val v = XmlSigVerifier.verify(ack.arecf); assertTrue(v.ok); assertEquals(TestCert.pair.second, v.cert)
        assertTrue(ack.arecf.contains("<eNCF>E310000000001</eNCF>"))
        val r = ReceivedRepo(db).list().single(); assertEquals(11800L, r.montoTotalMinor); assertEquals("Proveedor SRL", r.razonSocialEmisor)
    }

    @Test fun incoming_motivos_1to4() {
        val (_, d) = docs()
        assertEquals(1, d.onEcf("testecf", signed("<ECF><Encabezado><Version>1.0</Version></Encabezado></ECF>")).motivo)
        assertEquals(1, d.onEcf("testecf", "not xml").motivo)
        assertEquals(2, d.onEcf("testecf", signed(ecf("E310000000002")).replace("118.00", "1.00")).motivo)
        assertEquals(4, d.onEcf("testecf", signed(ecf("E310000000003", comprador = "40212345678"))).motivo)
        assertEquals(0, d.onEcf("testecf", signed(ecf("E310000000004"))).estado)
        // same e-NCF, different content -> duplicate
        assertEquals(3, d.onEcf("testecf", signed(ecf("E310000000004", extra = "<X/>"))).motivo)
    }

    @Test fun incoming_isIdempotent_forTheSameDocument() {
        val (db, d) = docs(); val x = signed(ecf())
        val a = d.onEcf("testecf", x); val b = d.onEcf("testecf", x)
        assertEquals(a.arecf, b.arecf); assertEquals(1, ReceivedRepo(db).list().size)
    }

    @Test fun received_isAppendOnly_andKeptTenYears() {
        val (db, d) = docs(); d.onEcf("testecf", signed(ecf())); d.onAcecf("testecf", "<ACECF><RNCComprador>1</RNCComprador><eNCF>E1</eNCF><Estado>1</Estado></ACECF>")
        for (sql in listOf("UPDATE received_ecf SET encf='x'", "DELETE FROM received_ecf", "UPDATE received_acecf SET estado='x'", "DELETE FROM received_acecf"))
            assertTrue(sql, runCatching { db.exec(sql) }.isFailure)
        val row = db.query("SELECT received_at, keep_until FROM received_ecf").single()
        val rec = java.time.Instant.parse(row["received_at"] as String); val keep = java.time.Instant.parse(row["keep_until"] as String)
        assertTrue(java.time.Duration.between(rec, keep).toDays() >= 3652)
    }

    @Test fun client_handle_repliesToEcf_andAcksAcecf() {
        val (db, d) = docs(); val c = RelayClient("http://127.0.0.1:1", "t", d)
        val msg = MiniJson.obj("type" to "jobs", "jobs" to listOf(
            mapOf("id" to "j1", "env" to "testecf", "kind" to "ecf", "xml" to signed(ecf()), "late" to 0),
            mapOf("id" to "j2", "env" to "testecf", "kind" to "acecf", "xml" to "<ACECF><eNCF>E1</eNCF><Estado>1</Estado></ACECF>")))
        val out = c.handle(msg).map { @Suppress("UNCHECKED_CAST") (MiniJson.parse(it) as Map<String, Any?>) }
        assertEquals("reply", out[0]["type"]); assertEquals("j1", out[0]["id"]); assertTrue(XmlSigVerifier.verify(out[0]["arecf"] as String).ok)
        assertEquals("ack", out[1]["type"]); assertEquals(listOf("j2"), out[1]["ids"])
        assertEquals(1L, ReceivedRepo(db).countAcecf())
        assertTrue(c.handle("garbage").isEmpty())
    }

    @Test fun urls_onlyHttpsOrLocal() {
        assertTrue(RelayClient.allowedUrl("https://relay.example.com")); assertTrue(RelayClient.allowedUrl("http://10.0.2.2:8787"))
        assertFalse(RelayClient.allowedUrl("http://relay.example.com")); assertEquals("wss://a.b", RelayClient.wsUrl("https://a.b"))
    }

    /** Full stack: real Workers runtime (wrangler dev --local) + real RelayClient over WebSocket + fake supplier over HTTP. Skipped if the worker isn't installed. */
    private fun pid(p: Process): Long = p.javaClass.getDeclaredField("pid").apply { isAccessible = true }.getInt(p).toLong()

    @Test(timeout = 120_000) fun e2e_supplier_relay_tablet() = runBlocking {
        val dir = listOf("/workspace/cajitard-relay/worker").map(::File).firstOrNull { File(it, "node_modules/.bin/wrangler").exists() }
        assumeTrue("cajitard-relay worker not installed", dir != null)
        val port = ServerSocket(0).use { it.localPort }; val base = "http://127.0.0.1:$port"
        val state = kotlin.io.path.createTempDirectory("wr").toFile()
        val proc = ProcessBuilder("setsid", File(dir, "node_modules/.bin/wrangler").path, "dev", "--local", "--ip", "127.0.0.1", "--port", "$port", "--persist-to", state.path,
            "--var", "ARECF_TIMEOUT_MS:5000", "--show-interactive-dev-session=false").directory(dir).redirectErrorStream(true)
            .redirectOutput(File(state, "log.txt")).start()
        fun req(method: String, path: String, body: String?, h: Map<String, String> = emptyMap()): Pair<Int, String> {
            val c = URL(base + path).openConnection() as HttpURLConnection; c.requestMethod = method; c.connectTimeout = 2000; c.readTimeout = 20000
            h.forEach(c::setRequestProperty); if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode; return code to ((if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText() ?: "")
        }
        try {
            var up = false; repeat(120) { if (!up) { up = runCatching { req("GET", "/healthz", null).first == 200 }.getOrDefault(false); if (!up) delay(500) } }
            assertTrue("wrangler dev did not start", up)
            val adm = mapOf("x-admin-secret" to "local-dev-only-secret", "content-type" to "application/json")
            assertEquals(200, req("POST", "/admin/tenant", MiniJson.obj("rnc" to myRnc, "name" to "Colmado"), adm).first)
            @Suppress("UNCHECKED_CAST") val code = (MiniJson.parse(req("POST", "/admin/pair-code", MiniJson.obj("rnc" to myRnc), adm).second) as Map<String, Any?>)["code"] as String
            val p = RelayClient.pair(base, code, "Tableta prueba")
            assertEquals("$base/t/$myRnc/testecf/fe/recepcion/api/ecf", p.urls["testecf"]!!.recepcion)

            val (db, d) = docs(); val states = java.util.concurrent.CopyOnWriteArrayList<RelayClient.State>()
            val job = launch(Dispatchers.IO) { RelayClient(base, p.token, d) { states += it }.loop() }
            repeat(50) { if (RelayClient.State.ONLINE !in states) delay(100) }
            assertTrue(states.toString(), RelayClient.State.ONLINE in states); delay(300)

            val (st, arecf) = withContext(Dispatchers.IO) { req("POST", "/t/$myRnc/testecf/fe/recepcion/api/ecf", signed(ecf()), mapOf("content-type" to "application/xml")) }
            assertEquals(arecf, 200, st)
            val v = XmlSigVerifier.verify(arecf); assertTrue(v.reason, v.ok); assertEquals(TestCert.pair.second, v.cert)
            assertEquals(1, ReceivedRepo(db).list().size)
            job.cancelAndJoin()
        } finally {
            runCatching { ProcessBuilder("kill", "-TERM", "--", "-${pid(proc)}").start().waitFor() }; proc.destroy(); proc.waitFor(); state.deleteRecursively()
        }
    }
}
