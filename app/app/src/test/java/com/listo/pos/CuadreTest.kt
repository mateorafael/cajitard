package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** v12 "Cuadre de caja": expected cash = apertura + ventas en efectivo − devoluciones en efectivo; difference = contado − esperado. */
class CuadreTest {
    val db = JdbcDb.migrated()
    val settings = SettingsRepo(db); val fiscal = FiscalRepo(db); val cash = CashRepo(db)
    val sales = SalesRepo(db, fiscal, cash, settings)
    val z: ZoneId = ZoneId.of("America/Santo_Domingo")
    private val saved = Clock.nowMs
    @After fun reset() { Clock.nowMs = saved }
    fun at(d: Int, h: Int, m: Int = 0) { Clock.nowMs = { LocalDateTime.of(2026, 11, d, h, m).atZone(z).toInstant().toEpochMilli() } }
    fun cart(price: Long) = CartMath.totals(listOf(CartLine("k", null, "Cargo", qtyMilli = 1000, unitPriceMinor = price, taxClass = TaxClass.ITBIS_STANDARD,
        taxBp = fiscal.rateBp(TaxClass.ITBIS_STANDARD), priceIncludesTax = true)))
    var n = 0
    fun sell(price: Long, method: String = "CASH") = cart(price).let { sales.checkout(CheckoutRequest("c${n++}", it, listOf(PaymentIn(method, it.totalMinor)), null, null, null)) }

    @Test fun math() {
        assertEquals(1_000_00 + 2_500_00 - 300_00, Cuadre.expected(1_000_00, 2_500_00, 300_00))
        assertEquals(0L, Cuadre.expected(0, 0, 0))
        assertEquals(50_00L, Cuadre.expected(0, 0, 0, other = 50_00))
        assertEquals(0L, Cuadre.difference(3_200_00, 3_200_00)); assertEquals(Cuadre.Result.EXACT, Cuadre.result(0))
        assertEquals(150_00L, Cuadre.difference(3_350_00, 3_200_00)); assertEquals(Cuadre.Result.OVER, Cuadre.result(150_00))
        assertEquals(-75_50L, Cuadre.difference(3_124_50, 3_200_00)); assertEquals(Cuadre.Result.SHORT, Cuadre.result(-75_50))
        assertEquals(Cuadre.Result.SHORT, Cuadre.result(-1)); assertEquals(Cuadre.Result.OVER, Cuadre.result(1))
    }

    @Test fun not_opened_counts_from_zero_and_never_blocks_selling() {
        at(9, 8); cash.currentOrOpen()                       // what the app does at start
        sell(500_00); sell(200_00, "CARD")
        val v = cash.cuadre(z)
        assertFalse(v.openedByUser); assertEquals(1, v.activeStep); assertNull(v.closed)
        assertEquals(0L, v.drawer.opening); assertEquals(500_00L, v.drawer.cashSales); assertEquals(500_00L, v.drawer.expected)
        assertEquals(700_00L, v.salesTotal); assertEquals(2L, v.tickets); assertEquals(mapOf("CASH" to 500_00L, "CARD" to 200_00L), v.byMethod)
    }

    @Test fun open_sell_refund_close_with_shortage() {
        at(9, 8, 15); cash.currentOrOpen(); sell(100_00)    // a sale before opening keeps its cash
        cash.openWith(1_000_00, z)
        at(9, 10); val a = sell(400_00); sell(250_00, "TRANSFER"); sell(300_00)
        at(9, 12); sales.refund(a, "CASH", "r1")
        var v = cash.cuadre(z)
        assertTrue(v.openedByUser); assertEquals(3, v.activeStep)
        assertEquals(Cuadre.Drawer(1_000_00, 800_00, 400_00, 0), v.drawer)
        assertEquals(1_000_00 + 800_00 - 400_00L, v.drawer.expected)
        assertEquals(cash.expected(cash.current()!!), v.drawer.expected)   // same as the ledger
        assertEquals(1_050_00L, v.salesTotal)                              // sold: 100+400+250+300 (before returns)
        assertEquals(mapOf("CASH" to 800_00L, "TRANSFER" to 250_00L), v.byMethod) // card 2 "Efectivo" = card 3 "ventas en efectivo"
        assertEquals(v.byMethod["CASH"], v.drawer.cashSales)
        assertEquals(400_00L, v.refundsTotal); assertEquals(650_00L, v.netTotal)
        at(9, 18); val r = cash.close(1_350_00, null)
        assertEquals(-50_00L, r.discrepancy)
        v = cash.cuadre(z)
        assertTrue(v.isClosed); assertEquals(0, v.activeStep)
        assertEquals(1_400_00L, v.closed!!.expected); assertEquals(1_350_00L, v.closed!!.counted); assertEquals(-50_00L, v.closed!!.difference)
        assertEquals(1_400_00L, v.drawer.expected)                         // closing adjustment isn't "cash that should be there"
        at(9, 19); cash.currentOrOpen(); sell(100_00)                       // app restart + sale after closing: still shows the closed day
        assertTrue(cash.cuadre(z).isClosed)
    }

    @Test fun correcting_the_opening_amount_is_append_only() {
        at(9, 8); cash.openWith(1_000_00, z); cash.openWith(1_500_00, z); cash.openWith(1_200_00, z)
        val v = cash.cuadre(z); assertEquals(1_200_00L, v.drawer.opening); assertEquals(1_200_00L, v.drawer.expected)
        assertEquals(1L, db.scalarLong("SELECT COUNT(*) FROM cash_sessions"))
        assertEquals(3L, db.scalarLong("SELECT COUNT(*) FROM cash_ledger WHERE entry_type='OPENING_FLOAT' AND session_id=?", cash.current()))
        assertEquals(1_200_00L, db.scalarLong("SELECT opening_float_minor FROM cash_sessions"))
    }

    @Test fun exact_close_then_open_again_same_day() {
        at(9, 8); cash.openWith(500_00, z); sell(300_00)
        at(9, 13); assertEquals(0L, cash.close(800_00, null).discrepancy)
        assertEquals(Cuadre.Result.EXACT, Cuadre.result(cash.cuadre(z).closed!!.difference))
        at(9, 14); cash.openWith(800_00, z)
        val v = cash.cuadre(z); assertFalse(v.isClosed); assertEquals(800_00L, v.drawer.expected); assertEquals(3, v.activeStep)
    }

    @Test fun auto_session_from_yesterday_rolls_over_when_opening_today() {
        at(8, 9); cash.currentOrOpen(); sell(1_000_00)
        at(9, 8); assertTrue(cash.cuadre(z).sessionStartedBeforeToday); assertEquals(0L, cash.cuadre(z).salesTotal)
        cash.openWith(300_00, z)
        val v = cash.cuadre(z); assertFalse(v.sessionStartedBeforeToday); assertEquals(300_00L, v.drawer.expected)
        val old = db.one("SELECT * FROM cash_sessions WHERE note='auto'")!!
        assertNotNull(old.str("closed_at")); assertNull(old.long("counted_minor")); assertEquals(1_000_00L, old.long("expected_minor"))
        assertEquals(1L, db.scalarLong("SELECT COUNT(*) FROM sales WHERE kind='SALE'"))   // nothing lost
    }

    @Test fun yesterdays_close_does_not_show_today() {
        at(8, 8); cash.openWith(0, z); cash.close(0, null)
        at(9, 8); cash.currentOrOpen(); assertFalse(cash.cuadre(z).isClosed)
    }

    fun cart2() = CartMath.totals(listOf(
        CartLine("a", null, "Café", qtyMilli = 2000, unitPriceMinor = 75_00, taxClass = TaxClass.ITBIS_STANDARD, taxBp = fiscal.rateBp(TaxClass.ITBIS_STANDARD), priceIncludesTax = true),
        CartLine("b", null, "Empanada", qtyMilli = 1000, unitPriceMinor = 50_00, taxClass = TaxClass.ITBIS_STANDARD, taxBp = fiscal.rateBp(TaxClass.ITBIS_STANDARD), priceIncludesTax = true)))

    @Test fun refunds_list_has_time_original_sale_items_and_money() {
        at(9, 9); cash.openWith(500_00, z)
        val t = cart2(); val sale = sales.checkout(CheckoutRequest("s1", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null, null))
        at(9, 15, 42); val r = sales.refund(sale, "CASH", "r1")
        val v = cash.cuadre(z)
        assertEquals(1, v.refunds.size); val x = v.refunds.single()
        assertEquals(r, x.saleId); assertEquals(sale, x.originalId); assertEquals(200_00L, x.originalTotal)
        assertEquals(LocalDateTime.of(2026, 11, 9, 15, 42).atZone(z).toInstant().toString(), x.at)
        assertEquals(listOf(Cuadre.RefundLine("Café", 2000, "UND", 150_00), Cuadre.RefundLine("Empanada", 1000, "UND", 50_00)), x.lines.map { it.copy(unit = "UND") })
        assertEquals(mapOf("CASH" to 200_00L), x.payments); assertEquals(200_00L, x.amount)
        assertEquals(Cuadre.Drawer(500_00, 200_00, 200_00, 0), v.drawer); assertEquals(500_00L, v.drawer.expected)
        assertEquals(sales.sale(sale)!!.str("created_at"), x.originalAt)
    }

    @Test fun card_refund_is_listed_but_does_not_touch_the_cash() {
        at(9, 9); cash.currentOrOpen(); val a = sell(300_00, "CARD"); sell(100_00)
        at(9, 11); sales.refund(a, "CARD", "r1")
        val v = cash.cuadre(z)
        assertEquals(mapOf("CARD" to 300_00L), v.refunds.single().payments)
        assertEquals(0L, v.drawer.cashRefunds); assertEquals(100_00L, v.drawer.expected)
        assertEquals(400_00L, v.salesTotal); assertEquals(100_00L, v.netTotal)
    }

    @Test fun only_todays_refunds_newest_first_including_old_sales() {
        at(8, 10); cash.currentOrOpen(); val old = sell(100_00); val oldToo = sell(50_00)
        at(8, 18); sales.refund(oldToo, "CASH", "r-yesterday")
        at(9, 9); val b = sell(200_00)
        at(9, 10); sales.refund(old, "CASH", "r-old")              // a sale from yesterday returned today
        at(9, 12); sales.refund(b, "CASH", "r-b")
        val v = cash.cuadre(z)
        assertEquals(listOf(b, old), v.refunds.map { it.originalId })
        assertEquals(300_00L, v.refundsTotal); assertEquals(200_00L, v.salesTotal)
    }

    @Test fun anulada_in_the_window_is_not_a_devolucion_and_nets_out_of_cash_sales() {
        at(9, 9); cash.openWith(100_00, z); val s1 = sell(300_00); sell(50_00)
        at(9, 10); sales.voidInWindow(s1, "v1")
        val v = cash.cuadre(z)
        assertTrue(v.refunds.isEmpty()); assertEquals(50_00L, v.salesTotal)
        assertEquals(Cuadre.Drawer(100_00, 50_00, 0, 0), v.drawer); assertEquals(150_00L, v.drawer.expected)
        assertEquals(cash.expected(cash.current()!!), v.drawer.expected)
    }
}
