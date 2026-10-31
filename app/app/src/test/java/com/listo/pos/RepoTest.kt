package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import org.junit.Assert.*
import org.junit.Test

class RepoTest {
    val db = JdbcDb.migrated()
    val settings = SettingsRepo(db); val fiscal = FiscalRepo(db); val cash = CashRepo(db); val seq = SequenceRepo(db)
    val sales = SalesRepo(db, fiscal, cash, settings)
    fun cart(price: Long = 10000, qty: Long = 1000) = CartMath.totals(listOf(CartLine("k", null, "Cargo", qtyMilli = qty, unitPriceMinor = price, taxClass = TaxClass.ITBIS_STANDARD, taxBp = fiscal.rateBp(TaxClass.ITBIS_STANDARD))))

    @Test fun migrations_seed_itbis_18() { assertEquals(1800, fiscal.rateBp(TaxClass.ITBIS_STANDARD)); assertTrue(fiscal.fcThresholdMinor() > 0) }
    @Test fun rate_change_is_dated() {
        fiscal.changeRate(TaxClass.ITBIS_STANDARD, 1600, "2030-01-01")
        assertEquals(1800, fiscal.rateBp(TaxClass.ITBIS_STANDARD, "2029-12-31")); assertEquals(1600, fiscal.rateBp(TaxClass.ITBIS_STANDARD, "2030-01-01"))
    }
    @Test fun sequence_validation_and_gapless_allocation() {
        assertTrue(seq.add("TESTECF", 32, 1, 3, null, null) is SequenceRepo.AddResult.Ok)
        assertEquals(SequenceRepo.AddResult.Invalid("seq_err_overlap"), seq.add("TESTECF", 32, 3, 9, null, null))
        assertEquals(SequenceRepo.AddResult.Invalid("seq_err_order"), seq.add("TESTECF", 31, 9, 3, null, null))
        assertEquals(SequenceRepo.AddResult.Invalid("seq_err_type"), seq.add("TESTECF", 99, 1, 3, null, null))
        assertEquals(SequenceRepo.AddResult.Invalid("seq_err_date"), seq.add("TESTECF", 31, 1, 3, "31/12/2030", null))
        assertEquals(listOf("E320000000001", "E320000000002", "E320000000003", null), List(4) { seq.allocate("TESTECF", 32, null) })
        assertFalse(seq.hasUsable("TESTECF", 32))
    }
    @Test fun expired_range_not_used() {
        seq.add("TESTECF", 32, 1, 10, "2020-01-01", null); assertNull(seq.allocate("TESTECF", 32, null))
    }
    @Test fun checkout_is_idempotent_and_queues_pending_setup() {
        val t = cart()
        val req = CheckoutRequest("key-1", t, listOf(PaymentIn("CASH", t.totalMinor, 20000)), null, null, null)
        val a = sales.checkout(req); val b = sales.checkout(req)
        assertEquals(a, b); assertEquals(1L, db.scalarLong("SELECT COUNT(*) FROM sales"))
        val q = db.one("SELECT * FROM e_cf_queue WHERE sale_id=?", a)!!
        assertEquals("PENDING_SETUP", q.str("state")); assertNull(q.str("encf")); assertEquals(32, q.int("ecf_type")); assertEquals("RFCE", q.str("submission_kind"))
        assertEquals(t.totalMinor, cash.expected(cash.current()!!))
    }
    @Test fun buyer_rnc_gives_type_31() {
        val t = cart(); val id = sales.checkout(CheckoutRequest("k", t, listOf(PaymentIn("CARD", t.totalMinor)), "131234567", "ACME", null))
        assertEquals(31, db.one("SELECT ecf_type FROM sales WHERE id=?", id)!!.int("ecf_type"))
    }
    @Test fun payments_must_match_total() {
        val t = cart(); assertThrows(IllegalArgumentException::class.java) { sales.checkout(CheckoutRequest("x", t, listOf(PaymentIn("CASH", 1)), null, null, null)) }
        assertEquals(0L, db.scalarLong("SELECT COUNT(*) FROM sales"))
    }
    @Test fun refund_creates_34_and_negative_cash() {
        val t = cart(); val id = sales.checkout(CheckoutRequest("k", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null, null))
        val r = sales.refund(id, "CASH", "r1"); assertEquals(r, sales.refund(id, "CASH", "r1"))
        assertEquals(34, db.one("SELECT ecf_type FROM e_cf_queue WHERE sale_id=?", r)!!.int("ecf_type"))
        assertEquals(0L, cash.expected(cash.current()!!))
        assertThrows(IllegalArgumentException::class.java) { sales.refund(id, "CASH", "r2") }
    }
    @Test fun cash_close_discrepancy() {
        cash.open(5000); cash.movement("PAY_OUT", 1000, "hielo")
        val r = cash.close(3900, null); assertEquals(4000, r.expected); assertEquals(-100, r.discrepancy); assertNull(cash.current())
    }
    @Test fun stock_and_analytics() {
        val cat = CatalogRepo(db); val item = Item(UuidV7.new(), null, "Arroz", null, "BULK", "LB", 4500, false, 3000, TaxClass.ITBIS_EXEMPT, true, 0)
        cat.upsertItem(item); StockRepo(db).move(item.id, 10_000, "PURCHASE", 3000, null)
        val t = CartMath.totals(listOf(CartLine("k", item.id, "Arroz", "LB", 2_500, 4500, TaxClass.ITBIS_EXEMPT, 0, unitCostMinor = 3000)))
        sales.checkout(CheckoutRequest("s", t, listOf(PaymentIn("TRANSFER", t.totalMinor)), null, null, null))
        assertEquals(7_500, StockRepo(db).onHand(item.id))
        val m = AnalyticsRepo(db).month(AnalyticsRepo(db).months().first())
        assertEquals(11250, m.netMinor); assertEquals(1, m.tickets); assertEquals(7500L, m.cogsMinor); assertEquals(11250L, m.paymentMix["TRANSFER"])
    }
}
