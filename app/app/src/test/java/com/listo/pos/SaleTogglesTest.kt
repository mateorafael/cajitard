package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import org.junit.Assert.*
import org.junit.Test
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.transform.stream.StreamSource
import javax.xml.validation.SchemaFactory

/** Sale-level toggles "18% ITBIS" / "10% Propina legal": prices are without ITBIS; both are added on top of the subtotal. */
class SaleTogglesTest {
    private val db = JdbcDb.migrated(); private val settings = SettingsRepo(db); private val seq = SequenceRepo(db)
    private val sales = SalesRepo(db, FiscalRepo(db), CashRepo(db), settings)
    private val signer = RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second })
    private val proc = EcfProcessor(db, settings, seq, { true }, { signer }, allowSimulated = true)

    // Product settings no longer matter: an "ITBIS included" 18% item and an exempt item are both treated as prices without ITBIS.
    private val cart = listOf(
        CartLine("a", null, "Pizza", qtyMilli = 2000, unitPriceMinor = 50000, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, priceIncludesTax = true),
        CartLine("b", null, "Agua", qtyMilli = 1000, unitPriceMinor = 10000, taxClass = TaxClass.ITBIS_EXEMPT, taxBp = 0))
    private fun totals(itbis: Boolean, tip: Boolean, global: Discount? = null) =
        CartMath.totals(CartMath.withToggles(cart, itbis, 1800), global, if (tip) CartMath.TIP_BP else 0)

    @Test fun four_combinations() {
        // subtotal sin ITBIS = 2×500 + 100 = 1,100.00
        val both = totals(true, true)
        assertEquals(110000L, both.taxableMinor); assertEquals(0L, both.exemptMinor)
        assertEquals(19800L, both.itbisMinor); assertEquals(11000L, both.tipMinor); assertEquals(140800L, both.totalMinor)
        val itbisOnly = totals(true, false)
        assertEquals(19800L, itbisOnly.itbisMinor); assertEquals(0L, itbisOnly.tipMinor); assertEquals(129800L, itbisOnly.totalMinor)
        val tipOnly = totals(false, true)
        assertEquals(0L, tipOnly.taxableMinor); assertEquals(110000L, tipOnly.exemptMinor)
        assertEquals(0L, tipOnly.itbisMinor); assertEquals(11000L, tipOnly.tipMinor); assertEquals(121000L, tipOnly.totalMinor)
        val none = totals(false, false)
        assertEquals(0L, none.itbisMinor); assertEquals(0L, none.tipMinor); assertEquals(110000L, none.totalMinor)
        // line amounts shown are without ITBIS
        assertEquals(listOf(100000L, 10000L), both.lines.map { it.netMinor })
        // discounts come off before ITBIS and propina
        val d = totals(true, true, Discount.Percent(1000))
        assertEquals(99000L, d.taxableMinor); assertEquals(17820L, d.itbisMinor); assertEquals(9900L, d.tipMinor)
    }

    private fun setup() {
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
    private fun ecf(itbis: Boolean, tip: Boolean, rnc: String? = null): String {
        val t = totals(itbis, tip)
        sales.checkout(CheckoutRequest("k$itbis$tip$rnc", t, listOf(PaymentIn("CASH", t.totalMinor)), rnc, rnc?.let { "ACME Dominicana SRL" }, null))
        proc.prepareAll()
        val q = db.query("SELECT * FROM e_cf_queue ORDER BY created_at").last()
        assertEquals(q.str("last_error"), "SIGNED", q.str("state"))
        return q.str("xml_signed")!!
    }

    @Test fun ecf_itbis_on_is_gravado_18_and_valid() {
        setup()
        val x = ecf(true, true)
        assertTrue(xsdErrors("e32.xsd", x).joinToString("\n"), xsdErrors("e32.xsd", x).isEmpty())
        assertEquals(2, Regex("<IndicadorFacturacion>1</IndicadorFacturacion>").findAll(x).count())
        assertTrue(x.contains("<MontoGravadoTotal>1100.00</MontoGravadoTotal>")); assertTrue(x.contains("<MontoGravadoI1>1100.00</MontoGravadoI1>"))
        assertTrue(x.contains("<ITBIS1>18</ITBIS1>")); assertTrue(x.contains("<TotalITBIS>198.00</TotalITBIS>")); assertTrue(x.contains("<TotalITBIS1>198.00</TotalITBIS1>"))
        assertTrue(x.contains("<OtrosImpuestosAdicionales>110.00</OtrosImpuestosAdicionales>")); assertTrue(x.contains("<MontoTotal>1408.00</MontoTotal>"))
        assertFalse(x.contains("<MontoExento>"))
        val y = ecf(true, false, "131000002")
        assertTrue(xsdErrors("e31.xsd", y).joinToString("\n"), xsdErrors("e31.xsd", y).isEmpty())
        assertFalse(y.contains("ImpuestoAdicional")); assertTrue(y.contains("<MontoTotal>1298.00</MontoTotal>"))
    }

    @Test fun ecf_itbis_off_is_exento_and_valid() {
        setup()
        val x = ecf(false, true)
        assertTrue(xsdErrors("e32.xsd", x).joinToString("\n"), xsdErrors("e32.xsd", x).isEmpty())
        assertEquals(2, Regex("<IndicadorFacturacion>4</IndicadorFacturacion>").findAll(x).count())
        assertTrue(x.contains("<MontoExento>1100.00</MontoExento>")); assertFalse(x.contains("<MontoGravadoTotal>")); assertFalse(x.contains("<TotalITBIS>"))
        assertTrue(x.contains("<OtrosImpuestosAdicionales>110.00</OtrosImpuestosAdicionales>")); assertTrue(x.contains("<MontoTotal>1210.00</MontoTotal>"))
        val y = ecf(false, false, "131000002")
        assertTrue(xsdErrors("e31.xsd", y).joinToString("\n"), xsdErrors("e31.xsd", y).isEmpty())
        assertFalse(y.contains("ImpuestoAdicional")); assertTrue(y.contains("<MontoTotal>1100.00</MontoTotal>"))
    }

    @Test fun edit_rebuilds_prices_without_itbis() {
        val t = totals(true, false, Discount.Amount(1000))
        val id = sales.checkout(CheckoutRequest("e1", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null, null))
        val again = CartMath.totals(CartMath.withToggles(EditCart.fromLines(sales.lines(id)), true, 1800))
        // per-unit price rounding can move a line by at most a centavo
        assertTrue(Math.abs(t.taxableMinor - again.taxableMinor) <= 1); assertTrue(Math.abs(t.totalMinor - again.totalMinor) <= 2)
        assertEquals(TaxClass.ITBIS_STANDARD, again.lines.first().line.taxClass)
    }
}
