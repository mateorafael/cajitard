package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

class InvoiceTest {
    val db = JdbcDb.migrated()
    val settings = SettingsRepo(db); val fiscal = FiscalRepo(db); val cash = CashRepo(db)
    val sales = SalesRepo(db, fiscal, cash, settings); val inv = InvoiceRepo(db)
    val all = InvFilter("2000-01-01T00:00:00.000Z", "2100-01-01T00:00:00.000Z")
    private fun bp(tc: TaxClass) = fiscal.rateBp(tc)
    private fun sell(lines: List<CartLine>, rnc: String? = null, at: String? = null, key: String = UuidV7.new()): String {
        val t = CartMath.totals(lines)
        val prev = Clock.nowMs; at?.let { iso -> val ms = java.time.Instant.parse(iso).toEpochMilli(); Clock.nowMs = { ms } }
        val id = try { sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), rnc, rnc?.let { "Cliente $it" }, null)) } finally { Clock.nowMs = prev }
        return id
    }
    private fun line(k: String, qty: Long, price: Long, tc: TaxClass, inc: Boolean = true, d: Discount? = null) =
        CartLine(k, null, k, qtyMilli = qty, unitPriceMinor = price, taxClass = tc, taxBp = bp(tc), discount = d, priceIncludesTax = inc)
    private fun state(saleId: String, st: String) = db.exec("UPDATE e_cf_queue SET state=? WHERE sale_id=?", st, saleId)

    @Test fun summary_equals_sum_of_lines_and_invoices_exactly() {
        val r = Random(11)
        repeat(60) { i -> sell(List(r.nextInt(1, 6)) { j -> line("l$j", if (r.nextBoolean()) r.nextLong(1, 5) * 1000 else r.nextLong(1, 3000), r.nextLong(1, 90_000),
            TaxClass.entries[r.nextInt(3)], r.nextBoolean(), if (r.nextInt(4) == 0) Discount.Percent(r.nextInt(1, 3000)) else null) }, if (i % 5 == 0) "131234567" else null) }
        val ids = db.query("SELECT id FROM sales").map { it.str("id")!! }
        ids.take(4).forEachIndexed { i, id -> sales.refund(id, "CASH", "r$i") }
        val s = inv.summary(all)
        val sl = db.one("""SELECT SUM(CASE WHEN s.kind='SALE' THEN l.net_minor+l.itbis_minor END) sold, SUM(CASE WHEN s.kind<>'SALE' THEN l.net_minor+l.itbis_minor END) cn,
            SUM(CASE WHEN s.kind='SALE' THEN l.itbis_minor END) it FROM sales s JOIN sale_lines l ON l.sale_id=s.id""")!!
        assertEquals(sl.long("sold"), s.soldMinor); assertEquals(-sl.long("cn")!!, s.creditNotesMinor); assertEquals(sl.long("it"), s.itbisMinor)
        // Header totals agree with the line sums
        assertEquals(db.scalarLong("SELECT SUM(total_minor) FROM sales WHERE kind='SALE'"), s.soldMinor)
        assertEquals(-db.scalarLong("SELECT SUM(total_minor) FROM sales WHERE kind<>'SALE'"), s.creditNotesMinor)
        assertEquals(db.scalarLong("SELECT SUM(itbis_minor) FROM sales WHERE kind='SALE'"), s.itbisMinor)
        assertEquals(s.soldMinor, s.taxed18Minor + s.itbis18Minor + s.taxed16Minor + s.itbis16Minor + s.exemptMinor)
        assertEquals(64L, s.count); assertEquals(4L, s.creditNotesCount)
        // Export rows add up to the same numbers, column by column
        val ex = inv.exportRows(all)
        assertEquals(64, ex.size)
        ex.forEach { e -> assertEquals(e.long("total"), e.long("t18")!! + e.long("i18")!! + e.long("t16")!! + e.long("i16")!! + e.long("ex")!!) }
        assertEquals(s.soldMinor - s.creditNotesMinor, ex.sumOf { it.long("total")!! })
        assertEquals(4, ex.count { it.str("kind") == "REFUND" && it.int("ecf_type") == 34 })
    }

    @Test fun status_buckets_counts_and_filter() {
        val a = List(6) { sell(listOf(line("c", 1000, 5000, TaxClass.ITBIS_STANDARD))) }
        state(a[0], "ACCEPTED"); state(a[1], "ACCEPTED_CONDITIONAL"); state(a[2], "FAILED_RETRYABLE"); state(a[3], "REJECTED"); state(a[4], "SUBMITTED") // a[5] PENDING_SETUP
        val c = inv.statusCounts(all)
        assertEquals(2L, c[InvStatus.ACCEPTED]); assertEquals(2L, c[InvStatus.PENDING]); assertEquals(1L, c[InvStatus.REJECTED]); assertEquals(1L, c[InvStatus.NOT_SETUP]); assertEquals(6L, c[null])
        InvStatus.entries.forEach { st -> assertEquals(c[st]!!.toInt(), inv.page(all.copy(status = st)).size); assertEquals(c[st], inv.summary(all.copy(status = st)).count) }
        // counts ignore the selected status but respect other filters
        assertEquals(c, inv.statusCounts(all.copy(status = InvStatus.ACCEPTED)))
        assertTrue(inv.page(all.copy(status = InvStatus.PENDING)).all { it.status == InvStatus.PENDING })
    }

    @Test fun date_type_and_search_filters() {
        val d1 = sell(listOf(line("a", 2000, 5000, TaxClass.ITBIS_STANDARD)), at = "2026-10-01T15:00:00.000Z")
        val d2 = sell(listOf(line("b", 1000, 7500, TaxClass.ITBIS_EXEMPT)), "130000001", at = "2026-10-30T15:00:00.000Z")
        val d3 = sell(listOf(line("c", 1000, 1234, TaxClass.ITBIS_REDUCED)), at = "2026-09-15T15:00:00.000Z")
        val ny = ZoneId.of("America/New_York")
        val (f, t) = InvRange.days(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), ny)
        assertEquals(setOf(d1, d2), inv.page(InvFilter(f, t)).map { it.saleId }.toSet())
        val (lf, lt) = InvRange.days(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), ny)
        assertEquals(listOf(d3), inv.page(InvFilter(lf, lt)).map { it.saleId })
        val type2 = db.one("SELECT ecf_type FROM sales WHERE id=?", d2)!!.int("ecf_type")!!
        assertEquals(listOf(d2), inv.page(all.copy(types = setOf(type2))).map { it.saleId }.filter { it == d2 })
        assertTrue(inv.page(all.copy(types = setOf(34))).isEmpty())
        assertEquals(listOf(d2), inv.page(all.copy(search = "130000001")).map { it.saleId })
        assertEquals(listOf(d1), inv.page(all.copy(search = "100.00")).map { it.saleId })
        assertEquals(listOf(d3), inv.page(all.copy(search = "12.34")).map { it.saleId })
    }

    @Test fun pages_are_stable_and_complete() {
        repeat(130) { i -> sell(listOf(line("x", 1000, 100L + i, TaxClass.ITBIS_STANDARD)), at = "2026-10-%02dT12:00:00.000Z".format(1 + i % 28)) }
        val seen = generateSequence(0) { it + 50 }.map { inv.page(all, 50, it) }.takeWhile { it.isNotEmpty() }.flatten().toList()
        assertEquals(130, seen.size); assertEquals(130, seen.map { it.saleId }.toSet().size)
        assertEquals(seen.sortedByDescending { it.createdAt }.map { it.createdAt }, seen.map { it.createdAt })
    }

    @Test fun queries_use_indexes() {
        val plan = db.query("EXPLAIN QUERY PLAN SELECT s.id FROM sales s LEFT JOIN e_cf_queue q ON q.sale_id = s.id WHERE s.created_at >= ? AND s.created_at < ? ORDER BY s.created_at DESC LIMIT 60",
            "a", "b").joinToString { it.str("detail").orEmpty() }
        assertTrue(plan, plan.contains("ix_sales_created") || plan.contains("ix_sales_type_created")); assertFalse(plan, plan.contains("SCAN q"))
        val p2 = db.query("EXPLAIN QUERY PLAN SELECT * FROM sale_lines WHERE sale_id=?", "x").joinToString { it.str("detail").orEmpty() }
        assertTrue(p2, p2.contains("INDEX"))
    }

    @Test fun ranges_cover_local_days() {
        val ny = ZoneId.of("America/New_York")
        assertEquals("2026-10-30T04:00:00.000Z" to "2026-10-31T04:00:00.000Z", InvRange.days(LocalDate.of(2026, 10, 30), LocalDate.of(2026, 10, 30), ny))
        assertEquals(LocalDate.of(2026, 9, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toString().take(16), InvRange.lastMonth(LocalDate.of(2026, 10, 30)).first.take(16))
        assertTrue("2026-10-30T04:00:00Z" >= "2026-10-30T04:00:00.000Z"); assertTrue("2026-10-30T03:59:59.999Z" < "2026-10-30T04:00:00.000Z")
    }
}
