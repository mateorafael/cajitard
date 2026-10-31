package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ui.RPeriod
import com.listo.pos.ui.RWindow
import com.listo.pos.ui.fillSeries
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ReportTest {
    val db = JdbcDb.migrated()
    val settings = SettingsRepo(db); val fiscal = FiscalRepo(db); val cash = CashRepo(db)
    val sales = SalesRepo(db, fiscal, cash, settings); val reports = ReportRepo(db)
    val z: ZoneId = ZoneId.systemDefault()   // SQLite 'localtime' uses the process zone
    val day: LocalDate = LocalDate.of(2026, 3, 10)
    private val saved = Clock.nowMs
    @After fun reset() { Clock.nowMs = saved }

    private fun at(d: LocalDate, h: Int) { Clock.nowMs = { d.atTime(h, 15).atZone(z).toInstant().toEpochMilli() } }
    private fun line(desc: String, price: Long, qty: Long = 1000) = CartLine(desc, null, desc, qtyMilli = qty, unitPriceMinor = price, taxClass = TaxClass.ITBIS_STANDARD, taxBp = fiscal.rateBp(TaxClass.ITBIS_STANDARD))
    private var n = 0
    private fun sell(method: String, vararg l: CartLine): Pair<String, Long> { val t = CartMath.totals(l.toList())
        return sales.checkout(CheckoutRequest("k${n++}", t, listOf(PaymentIn(method, t.totalMinor)), null, null, null)) to t.totalMinor }
    private fun stats(from: LocalDate, to: LocalDate, grain: Grain = Grain.DAY): ReportStats {
        val (pf, pt) = Periods.previous(from, to, Instant.parse("2100-01-01T00:00:00Z"), z)
        return reports.stats("x", Periods.utc(from, z), Periods.utc(to, z), pf, pt, grain)
    }

    @Test fun empty_period_is_empty() {
        val s = stats(day, day.plusDays(1), Grain.HOUR)
        assertTrue(s.isEmpty); assertNull(s.changePct); assertEquals(24, s.hours.size); assertTrue(s.top.isEmpty())
    }

    @Test fun totals_mix_top_hours_and_comparison() {
        at(day.minusDays(1), 9); val (_, y) = sell("CASH", line("Café", 5000))
        at(day, 8); val (_, a) = sell("CASH", line("Café", 5000, 2000))
        at(day, 13); val (_, b) = sell("CARD", line("Empanada", 7500), line("Café", 5000))
        at(day, 13); val (_, c) = sell("TRANSFER", line("Refresco", 4000))
        val s = stats(day, day.plusDays(1), Grain.HOUR)
        assertEquals(a + b + c, s.totalMinor); assertEquals(y, s.prevTotalMinor); assertEquals(3L, s.base.tickets); assertEquals(1L, s.prevTickets)
        assertEquals((a + b + c - y) * 100.0 / y, s.changePct!!, 1e-9)
        assertEquals(mapOf("CASH" to a, "CARD" to b, "TRANSFER" to c), s.base.paymentMix)
        assertEquals("Café", s.top.first().name); assertEquals(3000L, s.top.first().qtyMilli); assertEquals(15000L, s.top.first().netMinor)
        assertEquals(b + c, s.hours[13]); assertEquals(a, s.hours[8]); assertEquals(0L, s.hours[9])
        assertEquals(listOf("08", "13"), s.series.map { it.key }); assertEquals(2L, s.series[1].tickets)
        assertEquals(listOf("" to 15000L + 7500 + 4000), s.byCategory)
    }

    @Test fun refunds_and_voids() {
        at(day, 10); val (id, a) = sell("CASH", line("Café", 5000))
        at(day, 11); val (_, b) = sell("CASH", line("Pan", 2000))
        at(day, 12); sales.refund(id, "CASH", "r1")
        val s = stats(day, day.plusDays(1))
        assertEquals(b, s.totalMinor); assertEquals(2L, s.base.tickets); assertTrue(s.base.refundsMinor != 0L)
        assertEquals(listOf("Pan"), s.top.map { it.name })   // refunded Café nets to 0 and drops out
    }

    @Test fun day_series_and_category_breakdown() {
        val cat = UuidV7.new(); val now = Clock.iso()
        db.exec("INSERT INTO categories(id,name,sort_order,created_at,updated_at) VALUES(?,?,0,?,?)", cat, "Bebidas", now, now)
        val item = UuidV7.new()
        db.exec("""INSERT INTO items(id,category_id,name,kind,unit,price_minor,tax_class,created_at,updated_at,image_path,art) VALUES(?,?,?,'PRODUCT','UND',4000,'ITBIS_STANDARD',?,?,?,?)""",
            item, cat, "Refresco", now, now, "/img/r.jpg", "soda")
        at(day, 9); sell("CASH", line("Refresco", 4000).copy(itemId = item))
        at(day.plusDays(2), 9); sell("CASH", line("Libre", 1000))
        val s = stats(day, day.plusDays(3))
        assertEquals(listOf(day.toString(), day.plusDays(2).toString()), s.series.map { it.key })
        assertEquals(listOf("Bebidas" to 4000L, "" to 1000L), s.byCategory)
        val r = s.top.first { it.name == "Refresco" }; assertEquals("/img/r.jpg", r.image); assertEquals("soda", r.art)
        val w = RWindow(day, day.plusDays(3), false)
        assertEquals(listOf(day, day.plusDays(1), day.plusDays(2)).map { it.toString() }, fillSeries(w, s.series).map { it.key })
        assertEquals(0L, fillSeries(w, s.series)[1].totalMinor)
    }

    @Test fun windows_and_previous_periods() {
        val today = LocalDate.of(2026, 10, 31)
        assertEquals(RWindow(today, today.plusDays(1), false), RWindow.of(RPeriod.TODAY, today))
        assertEquals(Grain.HOUR, RWindow.of(RPeriod.YESTERDAY, today).grain)
        assertEquals(7L, RWindow.of(RPeriod.WEEK, today).days)
        assertEquals(LocalDate.of(2026, 9, 1), RWindow.of(RPeriod.LAST_MONTH, today).from); assertEquals(LocalDate.of(2026, 10, 1), RWindow.of(RPeriod.LAST_MONTH, today).toExcl)
        assertEquals(RWindow(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 1), false), RWindow.of(RPeriod.CUSTOM, today, LocalDate.of(2026, 5, 31) to LocalDate.of(2026, 1, 1)))
        assertEquals(Grain.MONTH, RWindow.of(RPeriod.CUSTOM, today, LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 5, 31)).grain)
        // today at 14:00 compares with yesterday 00:00–14:00
        val now = today.atTime(14, 0).atZone(z).toInstant()
        assertEquals(today.minusDays(1).atStartOfDay(z).toInstant().toString() to today.minusDays(1).atTime(14, 0).atZone(z).toInstant().toString(),
            Periods.previous(today, today.plusDays(1), now, z))
        // this month to date vs last month, same number of days
        val (pf, pt) = Periods.previous(today.withDayOfMonth(1), today.plusDays(1), now, z, byMonth = true)
        assertEquals(LocalDate.of(2026, 9, 1).atStartOfDay(z).toInstant().toString(), pf)
        assertTrue(Instant.parse(pt).isAfter(LocalDate.of(2026, 9, 30).atStartOfDay(z).toInstant()))
    }

}
