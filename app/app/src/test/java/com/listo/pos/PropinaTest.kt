package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.print.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Propina legal 10%: on the pre-ITBIS consumo, apart from the fiscal total, refunded with returns, visible in the cuadre. */
class PropinaTest {
    val db = JdbcDb.migrated()
    val settings = SettingsRepo(db); val fiscal = FiscalRepo(db); val cash = CashRepo(db)
    val sales = SalesRepo(db, fiscal, cash, settings)
    val z: ZoneId = ZoneId.of("America/Santo_Domingo")
    private val saved = Clock.nowMs
    @After fun reset() { Clock.nowMs = saved }
    private fun drink(price: Long = 35400, qty: Long = 1000, disc: Discount? = null) =
        CartLine("d$price$qty", null, "Trago", qtyMilli = qty, unitPriceMinor = price, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, priceIncludesTax = true, discount = disc)

    @Test fun ten_percent_of_base_before_itbis() {
        val t = CartMath.totals(listOf(drink()), null, CartMath.TIP_BP)
        assertEquals(30000L, t.taxableMinor); assertEquals(5400L, t.itbisMinor); assertEquals(3000L, t.tipMinor)
        assertEquals(35400L, t.goodsTotalMinor); assertEquals(38400L, t.totalMinor)
        val off = CartMath.totals(listOf(drink()))
        assertEquals(0L, off.tipMinor); assertEquals(35400L, off.totalMinor)
        // after discounts, exempt lines included (propina is on the whole consumo), never on ITBIS
        val mixed = CartMath.totals(listOf(drink(41300, disc = Discount.Percent(1000)),
            CartLine("e", null, "Agua", qtyMilli = 1000, unitPriceMinor = 5000, taxClass = TaxClass.ITBIS_EXEMPT, taxBp = 0)), null, CartMath.TIP_BP)
        assertEquals(Money.pct(mixed.taxableMinor + mixed.exemptMinor, 1000), mixed.tipMinor)
    }

    @Test fun sale_stores_tip_apart_and_refund_gives_it_back() {
        val t = CartMath.totals(listOf(drink(qty = 2000)), null, CartMath.TIP_BP)
        val id = sales.checkout(CheckoutRequest("k1", t, listOf(PaymentIn("CASH", 76800, 100000)), null, null))
        val s = sales.sale(id)!!
        assertEquals(70800L, s.long("total_minor")); assertEquals(6000L, s.long("tip_minor"))
        assertEquals(76800L, sales.payments(id).sumOf { it.long("amount_minor")!! })
        val r = sales.refund(id, "CASH", "r1")
        assertEquals(-6000L, sales.sale(r)!!.long("tip_minor")); assertEquals(-70800L, sales.sale(r)!!.long("total_minor"))
        assertEquals(-76800L, sales.payments(r).sumOf { it.long("amount_minor")!! })
        assertThrows(IllegalArgumentException::class.java) {   // payments must cover the propina too
            sales.checkout(CheckoutRequest("k2", t, listOf(PaymentIn("CASH", 70800)), null, null)) }
    }

    @Test fun cuadre_shows_tip_and_cash_tip_is_in_expected() {
        Clock.nowMs = { LocalDateTime.of(2026, 11, 10, 20, 0).atZone(z).toInstant().toEpochMilli() }
        cash.openWith(1_000_00, z)
        val t = CartMath.totals(listOf(drink()), null, CartMath.TIP_BP)             // 384.00 = 354 + 30 propina
        sales.checkout(CheckoutRequest("a", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null))
        sales.checkout(CheckoutRequest("b", t, listOf(PaymentIn("CARD", t.totalMinor)), null, null))
        val mix = sales.checkout(CheckoutRequest("c", t, listOf(PaymentIn("CASH", 19200), PaymentIn("CARD", 19200)), null, null))
        var v = cash.cuadre(z)
        assertEquals(9000L, v.tip); assertEquals(3000L + 1500L, v.tipCash)
        assertEquals(1_000_00L + 38400 + 19200, v.drawer.expected)                  // cash propina sits in the drawer
        assertEquals(3 * 38400L, v.salesTotal)
        sales.refund(mix, "CASH", "r")
        v = cash.cuadre(z)
        assertEquals(6000L, v.tip); assertEquals(1500L, v.tipCash)
        assertEquals(1_000_00L + 38400 + 19200 - 38400, v.drawer.expected)
        val sum = com.listo.pos.ui.CuadreFmt.summary(v, { com.listo.pos.ui.I18n.t("es", it) })
        assertTrue(sum.any { it.first == "Propina del día" && it.second == Money.formatRd(6000) })
        assertTrue(sum.any { it.first.trim() == "Incluye propina en efectivo" })
    }

    @Test fun receipt_has_propina_line() {
        val d = ReceiptData("Mala Noche No!", null, null, null, "SALE", 32, null, "10-11-2026 20:00", null, null,
            listOf(ReceiptData.Line("1", "GP Honey", 30000)), 30000, 0, 5400, 38400, listOf("Efectivo" to 38400), 0, null, null, null, null, false, null, tip = 3000)
        val txt = ReceiptRenderer.preview(ReceiptRenderer.blocks(d, 32, true), 32)
        assertTrue(txt, txt.contains("300.00"))
        assertFalse("line price must be net, not net+ITBIS", txt.contains("354.00"))
        assertTrue(txt.contains("Propina legal 10%")); assertTrue(txt.contains("30.00")); assertTrue(txt.contains("RD$384.00"))
        val iLine = txt.indexOf("GP Honey"); val iSub = txt.indexOf("Subtotal sin ITBIS")
        val iItbis = txt.indexOf("ITBIS", iSub + 1); val iTip = txt.indexOf("Propina legal 10%"); val iTotal = txt.indexOf("TOTAL")
        assertTrue("order: line, subtotal, ITBIS, propina, total\n$txt", iLine in 0 until iSub && iSub < iItbis && iItbis < iTip && iTip < iTotal)
        val none = ReceiptRenderer.preview(ReceiptRenderer.blocks(d.copy(tip = 0, total = 35400), 32, true), 32)
        assertFalse(none.contains("Propina"))
    }

    @Test fun receipt_line_is_net_also_when_price_included_itbis() {
        // 354.00 inclusive → base 300.00 + ITBIS 54.00. The line must show the base.
        val d = ReceiptData("Mala Noche No!", null, null, null, "SALE", 32, "E320000000001", "10-11-2026 20:00", null, null,
            listOf(ReceiptData.Line("1", "Electric Margarita con alcohol", 30000), ReceiptData.Line("1", "Piña Colada virgen", 25000)),
            55000, 0, 9900, 70400, listOf("Efectivo" to 70400), 0, null, null, null, null, false, null, tip = 5500)
        val txt = ReceiptRenderer.preview(ReceiptRenderer.blocks(d, 48, true), 48)
        assertTrue(txt, txt.contains("300.00") && txt.contains("250.00"))
        assertTrue(txt.contains("Subtotal sin ITBIS") && txt.contains("550.00"))
        assertTrue(txt.contains("99.00") && txt.contains("55.00") && txt.contains("RD$704.00"))
        assertFalse(txt.contains("354.00")); assertFalse(txt.contains("295.00"))
    }
}
