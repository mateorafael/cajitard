package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import com.listo.pos.print.ReceiptData
import com.listo.pos.print.ReceiptRenderer
import org.junit.Assert.*
import org.junit.Test
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory

/** Per-line 18% / 16% / Exento: items enter unset, totals and e-CF follow the chosen rate. */
class CartLineTaxTest {
    private fun line(k: String, price: Long, tc: TaxClass? = null, qty: Long = 1000) =
        CartLine(k, null, k, qtyMilli = qty, unitPriceMinor = price, taxClass = tc,
            taxBp = when (tc) { TaxClass.ITBIS_STANDARD -> 1800; TaxClass.ITBIS_REDUCED -> 1600; else -> 0 })

    private fun mixedTotals() = CartMath.totals(listOf(
        line("Café", 5000, TaxClass.ITBIS_STANDARD),
        line("Arroz", 4500, TaxClass.ITBIS_REDUCED),
        line("Agua", 2000, TaxClass.ITBIS_EXEMPT),
    ))

    @Test fun items_enter_without_a_rate_and_charge_is_blocked() {
        val cart = listOf(line("Café", 5000), line("Pan", 4000))
        assertFalse(CartMath.allLinesHaveTax(cart))
        val t = CartMath.totals(cart)
        assertEquals(9000L, t.netBeforeItbisMinor)
        assertEquals(0L, t.itbisMinor)
        assertEquals(0L, t.exemptMinor)
        assertEquals(0L, t.taxableMinor)
        assertEquals(9000L, t.totalMinor)
    }

    @Test fun mixed_18_16_exempt_breaks_out_itbis_by_rate() {
        val t = mixedTotals()
        assertTrue(CartMath.allLinesHaveTax(t.lines.map { it.line }))
        assertEquals(5000L, t.taxableStdMinor); assertEquals(900L, t.itbisStdMinor)
        assertEquals(4500L, t.taxableRedMinor); assertEquals(720L, t.itbisRedMinor)
        assertEquals(2000L, t.exemptMinor)
        assertEquals(0L, t.itbisMinor - 900L - 720L)
        assertEquals(5000L + 4500L + 2000L + 900L + 720L, t.totalMinor)
        assertEquals(13120L, t.goodsTotalMinor)
    }

    @Test fun global_propina_sits_on_the_pre_itbis_net_of_every_line() {
        val cart = listOf(
            line("Café", 5000, TaxClass.ITBIS_STANDARD),
            line("Agua", 2000, TaxClass.ITBIS_EXEMPT),
        )
        val t = CartMath.totals(cart, tipBp = CartMath.TIP_BP)
        assertEquals(700L, t.tipMinor) // 10% of 70
        assertEquals(5000L + 900L + 2000L + 700L, t.totalMinor)
    }

    @Test fun checkout_stays_blocked_if_any_line_is_still_unset() {
        val almost = listOf(line("A", 1000, TaxClass.ITBIS_STANDARD), line("B", 1000))
        assertFalse(CartMath.allLinesHaveTax(almost))
        assertFalse(CartMath.allLinesHaveTax(emptyList()))
        assertTrue(CartMath.allLinesHaveTax(listOf(line("A", 1000, TaxClass.ITBIS_EXEMPT))))
    }

    private fun setup(db: JdbcDb, settings: SettingsRepo, seq: SequenceRepo) {
        settings.saveBusiness(SettingsRepo.Business("Bar Prueba SRL", "Bar Prueba", "101000001", "Calle Duarte #12, Santo Domingo", "8095551234", "TESTECF"))
        settings.set("dgii.mode", "DEMO")
        listOf(31, 32, 33, 34).forEach { seq.add("TESTECF", it, 1, 1000, "2099-12-31", null) }
    }
    private fun xsdErrors(xsd: String, xml: String): List<String> {
        val errs = mutableListOf<String>()
        val text = javaClass.classLoader!!.getResource("xsd/$xsd")!!.readText().removePrefix("\uFEFF").replace("(?:", "(").replace("name=\" ", "name=\"")
        val v = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema(StreamSource(StringReader(text))).newValidator()
        v.errorHandler = object : org.xml.sax.ErrorHandler {
            override fun warning(e: org.xml.sax.SAXParseException) {}
            override fun error(e: org.xml.sax.SAXParseException) { errs += "${e.lineNumber}:${e.columnNumber} ${e.message}" }
            override fun fatalError(e: org.xml.sax.SAXParseException) { errs += "FATAL ${e.message}" }
        }
        v.validate(StreamSource(StringReader(xml))); return errs
    }

    private fun assertMixedXml(x: String) {
        assertEquals(1, Regex("<IndicadorFacturacion>1</IndicadorFacturacion>").findAll(x).count())
        assertEquals(1, Regex("<IndicadorFacturacion>2</IndicadorFacturacion>").findAll(x).count())
        assertEquals(1, Regex("<IndicadorFacturacion>4</IndicadorFacturacion>").findAll(x).count())
        assertTrue(x.contains("<MontoGravadoI1>50.00</MontoGravadoI1>"))
        assertTrue(x.contains("<MontoGravadoI2>45.00</MontoGravadoI2>"))
        assertTrue(x.contains("<MontoExento>20.00</MontoExento>"))
        assertTrue(x.contains("<ITBIS1>18</ITBIS1>")); assertTrue(x.contains("<TotalITBIS1>9.00</TotalITBIS1>"))
        assertTrue(x.contains("<ITBIS2>16</ITBIS2>")); assertTrue(x.contains("<TotalITBIS2>7.20</TotalITBIS2>"))
        assertTrue(x.contains("<TotalITBIS>16.20</TotalITBIS>"))
        assertTrue(x.contains("<MontoTotal>131.20</MontoTotal>"))
        // XSD order: IndicadorFacturacion then NombreItem
        val byName = Regex("<IndicadorFacturacion>(\\d)</IndicadorFacturacion>\\s*<NombreItem>([^<]+)</NombreItem>").findAll(x)
            .associate { it.groupValues[2] to it.groupValues[1] }
        assertEquals(mapOf("Café" to "1", "Arroz" to "2", "Agua" to "4"), byName)
    }

    private fun signMixed(key: String, rnc: String?, name: String?): String {
        val db = JdbcDb.migrated(); val settings = SettingsRepo(db); val seq = SequenceRepo(db)
        val sales = SalesRepo(db, FiscalRepo(db), CashRepo(db), settings)
        val signer = RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second })
        val proc = EcfProcessor(db, settings, seq, { true }, { signer }, allowSimulated = true)
        setup(db, settings, seq)
        val t = mixedTotals()
        val id = sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), rnc, name, null))
        proc.prepareAll()
        val q = db.query("SELECT * FROM e_cf_queue WHERE sale_id=?", id).single()
        assertEquals(q.str("last_error"), "SIGNED", q.str("state"))
        return q.str("xml_signed")!!
    }

    @Test fun mixed_cart_e32_is_xsd_valid_with_indicators_1_2_and_4() {
        val x = signMixed("mix32", null, null)
        val errs = xsdErrors("e32.xsd", x)
        assertTrue(errs.joinToString("\n"), errs.isEmpty())
        assertTrue(x.contains("<TipoeCF>32</TipoeCF>"))
        assertMixedXml(x)
    }

    @Test fun mixed_cart_e31_is_xsd_valid_with_indicators_1_2_and_4() {
        val x = signMixed("mix31", "131000002", "ACME Dominicana SRL")
        val errs = xsdErrors("e31.xsd", x)
        assertTrue(errs.joinToString("\n"), errs.isEmpty())
        assertTrue(x.contains("<TipoeCF>31</TipoeCF>"))
        assertTrue(x.contains("<RNCComprador>131000002</RNCComprador>"))
        assertMixedXml(x)
    }

    @Test fun receipt_lists_itbis_18_and_16_separately() {
        val d = ReceiptData("Bar", null, null, null, "SALE", 32, null, "27-11-2026 13:00", null, null,
            listOf(ReceiptData.Line("1", "Café", 5000), ReceiptData.Line("1", "Arroz", 4500), ReceiptData.Line("1", "Agua", 2000)),
            11500, 0, 1620, 13120, listOf("Efectivo" to 13120), 0, null, null, null, null, false, null, 0, null, 900, 720)
        val txt = ReceiptRenderer.preview(ReceiptRenderer.blocks(d, 32, true), 32)
        assertTrue(txt, txt.contains("ITBIS 18%"))
        assertTrue(txt, txt.contains("ITBIS 16%"))
        assertTrue(txt, txt.contains("9.00"))
        assertTrue(txt, txt.contains("7.20"))
    }

    @Test fun receipt_from_a_mixed_sale_breaks_out_both_rates() {
        val db = JdbcDb.migrated(); val settings = SettingsRepo(db)
        val sales = SalesRepo(db, FiscalRepo(db), CashRepo(db), settings)
        val t = mixedTotals()
        val id = sales.checkout(CheckoutRequest("mix-rcpt", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null, null))
        val s = sales.sale(id)!!; val lines = sales.lines(id)
        val i18 = lines.filter { it.str("tax_class") == "ITBIS_STANDARD" }.sumOf { it.long("itbis_minor") ?: 0L }
        val i16 = lines.filter { it.str("tax_class") == "ITBIS_REDUCED" }.sumOf { it.long("itbis_minor") ?: 0L }
        assertEquals(900L, i18); assertEquals(720L, i16)
        assertEquals("ITBIS_STANDARD", lines[0].str("tax_class"))
        assertEquals("ITBIS_REDUCED", lines[1].str("tax_class"))
        assertEquals("ITBIS_EXEMPT", lines[2].str("tax_class"))
        val d = ReceiptData("Bar Prueba", "101000001", null, null, s.str("kind")!!, s.int("ecf_type")!!, null, "27-11-2026 13:00",
            null, null, lines.map { ReceiptData.Line(Money.formatQty(it.long("qty_milli")!!), it.str("description")!!, it.long("gross_minor")!!) },
            s.long("subtotal_minor")!!, s.long("discount_minor")!!, s.long("itbis_minor")!!, s.long("total_minor")!!,
            listOf("Efectivo" to t.totalMinor), 0, null, null, null, null, false, null, 0, null, i18, i16)
        val txt = ReceiptRenderer.preview(ReceiptRenderer.blocks(d, 32, true), 32)
        assertTrue(txt, txt.contains("ITBIS 18%") && txt.contains("9.00"))
        assertTrue(txt, txt.contains("ITBIS 16%") && txt.contains("7.20"))
        assertTrue(txt, txt.contains("Café") && txt.contains("Arroz") && txt.contains("Agua"))
        assertTrue(txt, txt.contains("131.20"))
    }
}
