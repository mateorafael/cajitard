package com.listo.pos

import com.listo.pos.cf.CfNode
import com.listo.pos.cf.DefaultHttp
import com.listo.pos.data.SettingsRepo
import com.listo.pos.ecf.RsaXmlDsigSigner
import com.listo.pos.ecf.Http
import com.listo.pos.relay.ReceivedRepo
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory

/**
 * Live end-to-end against a TEST copy of the Worker (never a real business). Skipped unless CF_E2E_URL and CF_E2E_DIR are set.
 * CF_E2E_DIR holds the throwaway certificate (c.b64) and the pull secret (pull.txt); nothing secret is printed.
 */
class CfE2ETest {
    private val base = System.getenv("CF_E2E_URL"); private val dir = System.getenv("CF_E2E_DIR")
    private val rnc = "131000002"

    @Test fun live_worker_receives_signs_arecf_and_is_pulled_then_deleted() {
        assumeTrue(base != null && dir != null)
        val certB64 = File(dir, "c.b64").readText().trim()
        val myCert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(Base64.getDecoder().decode(certB64))) as X509Certificate
        val db = JdbcDb.migrated(); val settings = SettingsRepo(db); val received = ReceivedRepo(db)
        val node = CfNode(db, settings, received, { it }, { it }, { "" }, DefaultHttp)
        settings.set("cf.token", "-"); settings.set("cf.url", base); settings.set("cf.installed_v", CfNode.TEMPLATE_VERSION)
        settings.set("cf.pull", File(dir, "pull.txt").readText().trim()); settings.set("cf.cert_sha", CfNode.sha(certB64))

        run { val d = JdbcDb.migrated(); val st = SettingsRepo(d); listOf("cf.token", "cf.url", "cf.pull").forEach { st.set(it, settings.get(it)) }
            CfNode(d, st, ReceivedRepo(d), { it }, { it }, { "" }, DefaultHttp).pullInbox() }   // leftovers from an earlier interrupted run
        // 1. the in-app outside self-test, against the real public URL
        val checks = node.selfTest(rnc); println("selftest: " + checks.joinToString { "${it.key}=${it.ok}" })
        assertTrue(checks.toString(), checks.all { it.ok }); assertEquals("1", settings.get("cf.tested"))
        assertEquals("self-test leaves nothing in the inbox", 0, node.pullInbox())

        // 2. a supplier sends a signed e-CF, like the DGII flow would
        val encf = "E31" + (System.currentTimeMillis() % 10_000_000_000L).toString().padStart(10, '0')
        val ecf = RsaXmlDsigSigner({ Certs.supplier.first }, { Certs.supplier.second }).sign(
            "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>$encf</eNCF></IdDoc><Emisor><RNCEmisor>101000009</RNCEmisor>" +
            "<RazonSocialEmisor>Proveedor Prueba SRL</RazonSocialEmisor><FechaEmision>27-11-2026</FechaEmision></Emisor><Comprador><RNCComprador>$rnc</RNCComprador></Comprador>" +
            "<Totales><MontoTotal>1180.00</MontoTotal><TotalITBIS>180.00</TotalITBIS></Totales></Encabezado></ECF>", "ECF").xml
        val arecf = post("recepcion", "101000009$encf.xml", ecf)
        println("ARECF: " + arecf.replace(Regex("<Signature.*</Signature>", RegexOption.DOT_MATCHES_ALL), "<Signature…/>"))
        assertEquals("0", tag(arecf, "Estado")); assertEquals(encf, tag(arecf, "eNCF")); assertEquals(rnc, tag(arecf, "RNCComprador"))
        assertTrue(Regex("\\d{2}-\\d{2}-\\d{4} \\d{2}:\\d{2}:\\d{2}").matches(tag(arecf, "FechaHoraAcuseRecibo")!!))
        xsd("arecf.xsd", arecf)
        assertTrue("ARECF signature valid (JDK XMLDSig)", dsig(arecf, myCert))
        assertEquals("KeyInfo carries the business certificate", certB64, tag(arecf, "X509Certificate")!!.replace(Regex("\\s"), ""))

        // 3. same e-CF again -> duplicate (motivo 3); wrong buyer -> motivo 4; tampered -> motivo 2
        assertEquals("same document again -> same answer (idempotent)", arecf, post("recepcion", "again.xml", ecf))
        val other = RsaXmlDsigSigner({ Certs.supplier.first }, { Certs.supplier.second }).sign(Regex("<Signature.*</Signature>", RegexOption.DOT_MATCHES_ALL).replace(ecf, "")
            .removePrefix("<?xml version=\"1.0\" encoding=\"utf-8\"?>").replace("1180.00", "2360.00"), "ECF").xml
        post("recepcion", "dup.xml", other).let { assertEquals("1", tag(it, "Estado")); assertEquals("3", tag(it, "CodigoMotivoNoRecibido")); xsd("arecf.xsd", it); assertTrue(dsig(it, myCert)) }
        post("recepcion", "x.xml", ecf.replace("<RNCComprador>$rnc", "<RNCComprador>101000001").replace(encf, encf.dropLast(1) + "9")).let { assertEquals("1", tag(it, "Estado")) }
        post("recepcion", "t.xml", ecf.replace("1180.00", "11800.00").replace(encf, encf.dropLast(1) + "8")).let { assertEquals("2", tag(it, "CodigoMotivoNoRecibido")) }

        // 4. aprobación comercial for one of OUR invoices -> 200; malformed -> 400
        val acecf = RsaXmlDsigSigner({ Certs.supplier.first }, { Certs.supplier.second }).sign(
            "<ACECF><DetalleAprobacionComercial><Version>1.0</Version><RNCEmisor>$rnc</RNCEmisor><eNCF>E310000000077</eNCF><FechaEmision>26-11-2026</FechaEmision>" +
            "<MontoTotal>590.00</MontoTotal><RNCComprador>101000009</RNCComprador><Estado>1</Estado><FechaHoraAprobacionComercial>27-11-2026 15:00:00</FechaHoraAprobacionComercial></DetalleAprobacionComercial></ACECF>", "ACECF").xml
        assertEquals(200, postCode("aprobacioncomercial", acecf)); assertEquals(400, postCode("aprobacioncomercial", "<nada/>"))

        // 5. the app pulls (e-CF + ACECF), stores them here, tells the Worker to delete them
        // KV listings are eventually consistent (can lag ~60 s), so the app simply pulls again later; here we poll.
        var got = 0; val t0 = System.currentTimeMillis()
        while (got < 2 && System.currentTimeMillis() - t0 < 150_000) { got += node.pullInbox(); if (got < 2) Thread.sleep(5_000) }
        println("pulled $got items after ${(System.currentTimeMillis() - t0) / 1000}s")
        assertEquals(2, got)
        val r = received.list().single(); assertEquals(encf, r.encf)
        var empty = false; val t1 = System.currentTimeMillis()
        while (!empty && System.currentTimeMillis() - t1 < 150_000) {
            val inbox = Http.call("GET", "$base/cajitard/v1/inbox", null, mapOf("Authorization" to "Bearer " + settings.get("cf.pull")), 30_000)
            empty = inbox.body.contains("\"items\":[]"); if (!empty) { assertEquals("re-delivery is harmless (idempotent)", 0, node.pullInbox()); Thread.sleep(5_000) }
        }
        println("inbox empty on Cloudflare after ${(System.currentTimeMillis() - t1) / 1000}s"); assertTrue("deleted on Cloudflare", empty)
        assertEquals("inbox is private", 401, Http.call("GET", "$base/cajitard/v1/inbox", null, emptyMap(), 30_000).code)
        println("E2E OK: $encf received, ARECF valid, pulled and deleted")
    }

    private fun post(svc: String, name: String, xml: String): String { val (ct, b) = Http.multipartXml(name, xml)
        val r = Http.call("POST", "$base/CertECF/fe/$svc/api/ecf", b, mapOf("Content-Type" to ct), 30_000); assertEquals(r.body, 200, r.code); return r.body }
    private fun postCode(svc: String, xml: String): Int { val (ct, b) = Http.multipartXml("a.xml", xml)
        return Http.call("POST", "$base/certecf/fe/$svc/api/ecf", b, mapOf("Content-Type" to ct), 30_000).code }
    private fun tag(x: String, t: String) = Regex("<$t>([^<]*)</$t>").find(x)?.groupValues?.get(1)
    private fun xsd(f: String, xml: String) = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI)
        .newSchema(StreamSource(javaClass.classLoader!!.getResourceAsStream("xsd/$f"))).newValidator().validate(StreamSource(ByteArrayInputStream(xml.toByteArray())))
    private fun dsig(xml: String, cert: X509Certificate): Boolean {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        val sig = doc.getElementsByTagNameNS("http://www.w3.org/2000/09/xmldsig#", "Signature").item(0) ?: return false
        val ctx = Class.forName("javax.xml.crypto.dsig.dom.DOMValidateContext").getConstructor(java.security.Key::class.java, org.w3c.dom.Node::class.java).newInstance(cert.publicKey, sig)
        val fac = Class.forName("javax.xml.crypto.dsig.XMLSignatureFactory").getMethod("getInstance", String::class.java).invoke(null, "DOM")
        val vc = Class.forName("javax.xml.crypto.dsig.XMLValidateContext")
        val xs = Class.forName("javax.xml.crypto.dsig.XMLSignatureFactory").getMethod("unmarshalXMLSignature", vc).invoke(fac, ctx)
        return Class.forName("javax.xml.crypto.dsig.XMLSignature").getMethod("validate", vc).invoke(xs, ctx) as Boolean
    }
}
