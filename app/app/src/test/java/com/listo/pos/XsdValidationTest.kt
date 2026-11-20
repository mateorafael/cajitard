package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import com.listo.pos.relay.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory

/**
 * Validates SIGNED documents against the OFFICIAL DGII XSDs (copied verbatim from dgii.gov.do into src/test/resources/xsd).
 * The XSDs end every root with a mandatory xs:any (the ds:Signature), so unsigned documents are intentionally invalid.
 * Signed samples are also written to build/ecf-samples/ for external verification with xmlsec (see docs/auditoria-ecf-dgii.md).
 */
class XsdValidationTest {
    private val db = JdbcDb.migrated(); private val settings = SettingsRepo(db); private val seq = SequenceRepo(db)
    private val sales = SalesRepo(db, FiscalRepo(db), CashRepo(db), settings)
    private val signer = RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second })
    private val proc = EcfProcessor(db, settings, seq, { true }, { signer }, allowSimulated = true)
    private val out = File("build/ecf-samples").apply { mkdirs() }

    private fun errors(xsd: String, xml: String): List<String> {
        val errs = mutableListOf<String>()
        val schema = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI)
            .newSchema(StreamSource(StringReader(schemaText(xsd))))
        val v = schema.newValidator()
        v.errorHandler = object : org.xml.sax.ErrorHandler {
            override fun warning(e: org.xml.sax.SAXParseException) {}
            override fun error(e: org.xml.sax.SAXParseException) { errs += "${e.lineNumber}:${e.columnNumber} ${e.message}" }
            override fun fatalError(e: org.xml.sax.SAXParseException) { errs += "FATAL ${e.message}" }
        }
        v.validate(StreamSource(StringReader(xml)))
        return errs
    }
    /**
     * Official XSD text. ONE documented deviation: "RFCE 32 v.1.0.xsd" uses the Perl/.NET non-capturing group "(?:" in a date
     * pattern, which is not legal XML Schema regex (Xerces rejects the schema). "(?:x)" and "(x)" match exactly the same strings,
     * so we rewrite it in memory only; the file in resources stays byte-identical to dgii.gov.do.
     */
    private fun schemaText(xsd: String) = javaClass.classLoader!!.getResource("xsd/$xsd")!!.readText().removePrefix("\uFEFF").replace("(?:", "(").replace("name=\" ", "name=\"")
    private fun assertValid(xsd: String, xml: String, name: String) {
        File(out, name).writeText(xml)
        val e = errors(xsd, xml); assertTrue("$name vs $xsd:\n" + e.joinToString("\n") + "\n" + xml, e.isEmpty())
    }

    private fun setup() {
        settings.saveBusiness(SettingsRepo.Business("Colmado Prueba & Hijos SRL", "La Esquina", "101000001", "Calle Duarte #12, Los Mina, Santo Domingo Este", "8095551234", "TESTECF"))
        settings.set("dgii.mode", "DEMO")
        listOf(31, 32, 33, 34).forEach { seq.add("TESTECF", it, 1, 1000, "2099-12-31", null) }
    }
    /** Mixed cart: 18 %, 16 %, exempt, weighed (3-decimal qty), line + global discount, special chars. */
    private fun sell(key: String, rnc: String? = null, name: String? = null): String {
        val ls = listOf(
            CartLine("a", null, "Café <Santo Domingo> & pan", qtyMilli = 2000, unitPriceMinor = 7500, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800),
            CartLine("b", null, "Yogur", qtyMilli = 1000, unitPriceMinor = 6000, taxClass = TaxClass.ITBIS_REDUCED, taxBp = 1600, discount = Discount.Amount(500)),
            CartLine("c", null, "Arroz selecto de primera calidad 100% dominicano con un nombre larguísimo que pasa de ochenta letras", unit = "LB", qtyMilli = 1255, unitPriceMinor = 4500, taxClass = TaxClass.ITBIS_EXEMPT, taxBp = 0),
            CartLine("d", null, "Refresco", qtyMilli = 3000, unitPriceMinor = 5900, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, priceIncludesTax = true))
        val t = CartMath.totals(ls, Discount.Amount(333))
        return sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), rnc, name, null))
    }

    /** "16% ITBIS (canasta básica)" switch: every line at 16% (indicador 2). Both e-CF types + RFCE + nota de crédito must pass the official XSDs. */
    private fun sell16(key: String, rnc: String? = null, name: String? = null, qty: Long = 2000): String {
        val ls = CartMath.withToggles(listOf(
            CartLine("a", null, "Leche", qtyMilli = qty, unitPriceMinor = 7500, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800),
            CartLine("b", null, "Yogur", qtyMilli = 1000, unitPriceMinor = 6000, taxClass = TaxClass.ITBIS_EXEMPT, taxBp = 0, discount = Discount.Amount(500))),
            itbisOn = false, itbisBp = 1800, itbis16On = true, itbis16Bp = 1600)
        val t = CartMath.totals(ls, null, CartMath.TIP_BP)
        return sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), rnc, name, null))
    }
    private fun assert16(xml: String) {
        assertTrue(xml, xml.contains("<IndicadorFacturacion>2</IndicadorFacturacion>"))
        assertFalse(xml, xml.contains("<IndicadorFacturacion>1</IndicadorFacturacion>") || xml.contains("<IndicadorFacturacion>4</IndicadorFacturacion>"))
        assertTrue(xml, xml.contains("<MontoGravadoI2>") && xml.contains("<ITBIS2>16</ITBIS2>") && xml.contains("<TotalITBIS2>"))
        assertFalse(xml, xml.contains("<MontoGravadoI1>") || xml.contains("<TotalITBIS1>"))
    }

    @Test fun itbis16_e32_rfce_e31_e34_are_xsd_valid() {
        setup(); sell16("k16a")                                     // consumo < 250k → E32 + RFCE
        val s31 = sell16("k16b", "131000002", "ACME Dominicana SRL"); sales.refund(s31, "CASH", "devolución")
        assertEquals(3, proc.prepareAll())
        val rows = db.query("SELECT * FROM e_cf_queue ORDER BY created_at")
        rows.forEach { assertEquals(it.str("last_error"), "SIGNED", it.str("state")) }
        val byType = rows.associateBy { it.int("ecf_type") }
        assertValid("e32.xsd", byType[32]!!.str("xml_signed")!!, "E32-16.xml"); assert16(byType[32]!!.str("xml_signed")!!)
        assertValid("rfce32.xsd", byType[32]!!.str("rfce_signed")!!, "RFCE32-16.xml"); assertTrue(byType[32]!!.str("rfce_signed")!!.contains("<MontoGravadoI2>"))
        assertValid("e31.xsd", byType[31]!!.str("xml_signed")!!, "E31-16.xml"); assert16(byType[31]!!.str("xml_signed")!!)
        assertValid("e34.xsd", byType[34]!!.str("xml_signed")!!, "E34-16.xml"); assert16(byType[34]!!.str("xml_signed")!!)
        // amounts: (2×75 + 60−5) = 205.00 base, 16% = 32.80, total goods 237.80
        val x = byType[31]!!.str("xml_signed")!!
        assertTrue(x, x.contains("<MontoGravadoI2>205.00</MontoGravadoI2>") && x.contains("<TotalITBIS2>32.80</TotalITBIS2>"))
    }

    @Test fun e32_and_rfce_signed_are_xsd_valid() {
        setup(); sell("k1"); assertEquals(1, proc.prepareAll())
        val q = db.one("SELECT * FROM e_cf_queue")!!
        assertEquals("SIGNED", q.str("state"))
        assertValid("e32.xsd", q.str("xml_signed")!!, "E32.xml")
        assertValid("rfce32.xsd", q.str("rfce_signed")!!, "RFCE32.xml")
        assertEquals(6, q.str("security_code")!!.length)
    }

    @Test fun e31_and_e34_signed_are_xsd_valid() {
        setup(); val s = sell("k1", "131000002", "ACME Dominicana SRL"); sales.refund(s, "CASH", "devolución")
        assertEquals(2, proc.prepareAll())
        val rows = db.query("SELECT * FROM e_cf_queue ORDER BY created_at")
        rows.forEach { assertEquals(it.str("last_error"), "SIGNED", it.str("state")) }
        assertValid("e31.xsd", rows[0].str("xml_signed")!!, "E31.xml")
        assertValid("e34.xsd", rows[1].str("xml_signed")!!, "E34.xml")
        assertTrue(rows[1].str("xml_signed")!!.contains("<IndicadorNotaCredito>0</IndicadorNotaCredito>"))
    }

    /** Bar with propina legal 10%: items carry TipoImpuesto 001, Totales MontoImpuestoAdicional + ImpuestosAdicionales, MontoTotal includes it. */
    private fun sellBar(key: String, rnc: String? = null, name: String? = null): String {
        val ls = listOf(
            CartLine("a", null, "GP Honey", qtyMilli = 2000, unitPriceMinor = 35400, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, priceIncludesTax = true),
            CartLine("b", null, "Expreso Martini", qtyMilli = 1000, unitPriceMinor = 41300, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, priceIncludesTax = true))
        val t = CartMath.totals(ls, null, CartMath.TIP_BP)
        assertEquals(9500L, t.tipMinor); assertEquals(35400L * 2 + 41300 + 9500, t.totalMinor)
        return sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), rnc, name, null))
    }

    @Test fun propina_e32_rfce_e31_e34_are_xsd_valid() {
        setup(); sellBar("p1")
        assertEquals(1, proc.prepareAll())
        val q = db.one("SELECT * FROM e_cf_queue")!!
        assertEquals(q.str("last_error"), "SIGNED", q.str("state"))
        val x = q.str("xml_signed")!!
        assertValid("e32.xsd", x, "E32-propina.xml"); assertValid("rfce32.xsd", q.str("rfce_signed")!!, "RFCE32-propina.xml")
        assertTrue(x.contains("<MontoGravadoTotal>950.00</MontoGravadoTotal>")); assertTrue(x.contains("<TotalITBIS>171.00</TotalITBIS>"))
        assertTrue(x.contains("<MontoImpuestoAdicional>95.00</MontoImpuestoAdicional><ImpuestosAdicionales><ImpuestoAdicional><TipoImpuesto>001</TipoImpuesto><TasaImpuestoAdicional>10.00</TasaImpuestoAdicional><OtrosImpuestosAdicionales>95.00</OtrosImpuestosAdicionales></ImpuestoAdicional></ImpuestosAdicionales><MontoTotal>1216.00</MontoTotal>"))
        assertEquals(2, Regex("<TablaImpuestoAdicional><ImpuestoAdicional><TipoImpuesto>001</TipoImpuesto></ImpuestoAdicional></TablaImpuestoAdicional><MontoItem>").findAll(x).count())
        assertTrue(q.str("rfce_signed")!!.contains("<MontoImpuestoAdicional>95.00</MontoImpuestoAdicional>"))
        assertTrue(q.str("qr_url")!!.contains("montototal=1216.00"))
        // Crédito fiscal + its devolución (nota de crédito) also carry the propina
        val s = sellBar("p2", "131000002", "ACME Dominicana SRL"); sales.refund(s, "CASH", "dev-p2")
        assertEquals(2, proc.prepareAll())
        val rows = db.query("SELECT * FROM e_cf_queue ORDER BY created_at").drop(1)
        rows.forEach { assertEquals(it.str("last_error"), "SIGNED", it.str("state")) }
        assertValid("e31.xsd", rows[0].str("xml_signed")!!, "E31-propina.xml")
        assertValid("e34.xsd", rows[1].str("xml_signed")!!, "E34-propina.xml")
        assertTrue(rows[1].str("xml_signed")!!.contains("<OtrosImpuestosAdicionales>95.00</OtrosImpuestosAdicionales></ImpuestoAdicional></ImpuestosAdicionales><MontoTotal>1216.00</MontoTotal>"))
        assertTrue(rows[1].str("xml_signed")!!.contains("<CodigoModificacion>1</CodigoModificacion>"))
    }

    @Test fun no_propina_means_no_impuesto_adicional() {
        setup(); sell("k1"); proc.prepareAll()
        assertFalse(db.one("SELECT xml_signed FROM e_cf_queue")!!.str("xml_signed")!!.contains("ImpuestoAdicional"))
    }

    @Test fun e33_signed_is_xsd_valid() {
        setup(); val s = sell("k1", "131000002", "ACME Dominicana SRL")
        val sale = db.one("SELECT * FROM sales WHERE id=?", s)!!
        val doc = proc.buildDoc(sale, sales.lines(s), settings.business()!!, 33, "E330000000001", "31-12-2099", EcfRef("E310000000001", "30-10-2026", 3))
        assertValid("e33.xsd", signer.sign(EcfXmlBuilder.build(doc, "30-10-2026 10:00:00"), "ECF").xml, "E33.xml")
    }

    @Test fun unsigned_is_rejected_by_xsd_as_expected() {
        setup(); sell("k1"); proc.prepareAll()
        assertFalse(errors("e32.xsd", db.one("SELECT xml_unsigned FROM e_cf_queue")!!.str("xml_unsigned")!!).isEmpty())
    }

    @Test fun broken_documents_fail_xsd() {
        setup(); sell("k1"); proc.prepareAll()
        val x = db.one("SELECT xml_signed FROM e_cf_queue")!!.str("xml_signed")!!
        assertFalse(errors("e32.xsd", x.replace("<UnidadMedida>43</UnidadMedida>", "<UnidadMedida>UND</UnidadMedida>")).isEmpty())
        assertFalse(errors("e32.xsd", x.replace(Regex("<FechaHoraFirma>[^<]*</FechaHoraFirma>"), "")).isEmpty())
    }

    @Test fun arecf_and_semilla_signed_are_xsd_valid() {
        val inc = IncomingDocs(db, ReceivedRepo(db), { "131234567" }, { signer })
        val ecf = "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>E310000000009</eNCF></IdDoc><Emisor><RNCEmisor>101000001</RNCEmisor>" +
            "<RazonSocialEmisor>Proveedor SRL</RazonSocialEmisor><FechaEmision>01-10-2026</FechaEmision></Emisor><Comprador><RNCComprador>131234567</RNCComprador></Comprador>" +
            "<Totales><MontoTotal>118.00</MontoTotal></Totales></Encabezado></ECF>"
        val ack = inc.onEcf("testecf", RsaXmlDsigSigner({ Certs.supplier.first }, { Certs.supplier.second }).sign(ecf, "ECF").xml)
        assertValid("arecf.xsd", ack.arecf, "ARECF.xml")
        // Seed as returned by DGII (format from "Descripción Técnica Servicios DGII"), signed whole like DgiiDirectTransport does.
        val seed = "<SemillaModel><valor>abc123==</valor><fecha>2026-10-30T10:00:00.000-04:00</fecha></SemillaModel>"
        assertValid("semilla.xsd", signer.sign(seed, "SemillaModel").xml, "Semilla.xml")
    }
}
