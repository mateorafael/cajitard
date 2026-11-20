package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import com.listo.pos.ui.I18n
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.random.Random

class EcfTest {
    val db = JdbcDb.migrated()
    val settings = SettingsRepo(db); val seq = SequenceRepo(db)
    val sales = SalesRepo(db, FiscalRepo(db), CashRepo(db), settings)
    val signer = RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second })
    val proc = EcfProcessor(db, settings, seq, { true }, { signer }, allowSimulated = true)

    private fun sell(key: String, rnc: String? = null): String {
        val t = CartMath.totals(listOf(CartLine("a", null, "Café & pan <grande>", qtyMilli = 2000, unitPriceMinor = 7500, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800)))
        return sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), rnc, rnc?.let { "ACME SRL" }, null))
    }
    private fun setupDemo() {
        settings.saveBusiness(SettingsRepo.Business("Colmado Prueba SRL", null, "101000001", "Calle 1", null, "TESTECF"))
        settings.set(SendHold.KEY, "0"); settings.set("dgii.mode", "DEMO"); seq.add("TESTECF", 32, 1, 100, null, null); seq.add("TESTECF", 31, 1, 100, "2099-12-31", null); seq.add("TESTECF", 34, 1, 100, null, null)
    }
    private fun verify(xml: String): Boolean {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        val sig = doc.getElementsByTagNameNS("http://www.w3.org/2000/09/xmldsig#", "Signature").item(0)
        // javax.xml.crypto is in the JDK but not in android.jar's compile classpath, so call it reflectively.
        val ctx = Class.forName("javax.xml.crypto.dsig.dom.DOMValidateContext").getConstructor(java.security.Key::class.java, org.w3c.dom.Node::class.java)
            .newInstance(TestCert.pair.second.publicKey, sig)
        val fac = Class.forName("javax.xml.crypto.dsig.XMLSignatureFactory").getMethod("getInstance", String::class.java).invoke(null, "DOM")
        val vc = Class.forName("javax.xml.crypto.dsig.XMLValidateContext")
        val xs = Class.forName("javax.xml.crypto.dsig.XMLSignatureFactory").getMethod("unmarshalXMLSignature", vc).invoke(fac, ctx)
        return Class.forName("javax.xml.crypto.dsig.XMLSignature").getMethod("validate", vc).invoke(xs, ctx) as Boolean
    }

    @Test fun backoff_bounded_and_growing() {
        val r = Random(1)
        for (a in 0..30) { val v = QueueEngine.backoffMs(a, r); assertTrue(v >= QueueEngine.BASE_MS / 3 && v <= QueueEngine.CAP_MS) }
        assertEquals(QueueEngine.POLL_MS.last(), QueueEngine.pollDelayMs(99))
        assertEquals(QueueEngine.State.SUBMITTED, QueueEngine.afterSubmit(SubmitResult.Received("t")).state)
        assertTrue(QueueEngine.afterSubmit(SubmitResult.Retryable("x")).retry); assertNull(QueueEngine.afterStatus(StatusResult.Pending))
    }
    @Test fun sales_wait_in_pending_setup_until_configured() {
        sell("a"); assertEquals(0, proc.prepareAll()); assertEquals(mapOf("PENDING_SETUP" to 1L), proc.counts())
        assertFalse(proc.setupStatus().complete)
        setupDemo(); assertTrue(proc.setupStatus().complete)
        assertEquals(1, proc.prepareAll()); assertEquals(mapOf("SIGNED" to 1L), proc.counts())
    }
    @Test fun signed_xml_and_rfce_verify_with_jdk_dsig() {
        setupDemo(); sell("a"); proc.prepareAll()
        val q = db.one("SELECT * FROM e_cf_queue")!!
        assertEquals("E320000000001", q.str("encf")); assertTrue(verify(q.str("xml_signed")!!)); assertTrue(verify(q.str("rfce_signed")!!))
        assertTrue(q.str("xml_signed")!!.contains("Café &amp; pan &lt;grande&gt;"))
        assertTrue(StructuralValidator.validate(q.str("xml_unsigned")!!, 32).isEmpty())
        assertTrue(q.str("qr_url")!!.contains("encf=E320000000001") && q.str("qr_url")!!.contains("montototal=177.00"))
    }
    @Test fun tampered_xml_fails_verification() {
        setupDemo(); sell("a"); proc.prepareAll()
        assertFalse(verify(db.one("SELECT xml_signed FROM e_cf_queue")!!.str("xml_signed")!!.replace("177.00", "1.00")))
    }
    @Test fun full_queue_flow_idempotent_and_refund_ordered() {
        setupDemo(); val s = sell("a", "131000002"); sales.refund(s, "CASH", "r")
        assertEquals(2, proc.prepareAll())
        val types = db.query("SELECT ecf_type, encf FROM e_cf_queue ORDER BY created_at").map { it.int("ecf_type") to it.str("encf") }
        assertEquals(listOf(31 to "E310000000001", 34 to "E340000000001"), types)
        assertTrue(db.one("SELECT xml_unsigned FROM e_cf_queue WHERE ecf_type=34")!!.str("xml_unsigned")!!.contains("E310000000001"))
        val far = System.currentTimeMillis() + 3_600_000
        assertEquals(2, proc.submitDue(SimulatedTransport(), far)); assertEquals(0, proc.submitDue(SimulatedTransport(), far))
        assertEquals(2, proc.pollStatus(SimulatedTransport(), far + 3_600_000)); assertEquals(mapOf("ACCEPTED" to 2L), proc.counts())
    }
    @Test fun retryable_failure_backs_off_and_marks_contingency() {
        setupDemo(); sell("a"); proc.prepareAll()
        val flaky = object : FiscalTransport by SimulatedTransport() { override fun submit(kind: String, fileName: String, xml: String) = SubmitResult.Retryable("offline") }
        val now = System.currentTimeMillis() + 60_000
        proc.submitDue(flaky, now)
        val q = db.one("SELECT * FROM e_cf_queue")!!
        assertEquals("FAILED_RETRYABLE", q.str("state")); assertEquals(1, q.int("is_contingency")); assertNotNull(q.str("submit_deadline_at"))
        assertEquals(0, proc.submitDue(flaky, now)) // not due yet
        assertEquals(1, proc.submitDue(SimulatedTransport(), now + QueueEngine.CAP_MS + 1))
    }
    @Test fun no_signing_without_certificate() {
        val p = EcfProcessor(db, settings, seq, { false }, { NoSigner }); setupDemo(); settings.set("dgii.mode", "DIRECT"); sell("a")
        assertEquals(0, p.prepareAll()); assertNull(db.one("SELECT encf FROM e_cf_queue")!!.str("encf"))
    }
    @Test fun direct_transport_refuses_missing_urls() {
        val r = DgiiDirectTransport(DgiiEndpoints("", "", "", "", ""), signer).submit("ECF", "x.xml", "<ECF/>")
        assertTrue(r is SubmitResult.NotConfigured)
    }
    @Test fun i18n_parity() {
        val es = I18n.ES.keys; val en = I18n.EN.keys; assertEquals(es - en, emptySet<String>()); assertEquals(en - es, emptySet<String>())
    }
    @Test fun xlsx_is_valid_zip() {
        val bytes = java.io.ByteArrayOutputStream().also { com.listo.pos.export.XlsxWriter.write(listOf(com.listo.pos.export.XlsxWriter.Sheet("A", listOf(listOf(com.listo.pos.export.XlsxWriter.Cell.S("x&y"), com.listo.pos.export.XlsxWriter.Cell.N(1.5))))), it) }.toByteArray()
        val names = ZipInputStream(ByteArrayInputStream(bytes)).let { z -> generateSequence { z.nextEntry?.name }.toList() }
        assertTrue(names.containsAll(listOf("[Content_Types].xml", "xl/workbook.xml", "xl/worksheets/sheet1.xml")))
    }
}
