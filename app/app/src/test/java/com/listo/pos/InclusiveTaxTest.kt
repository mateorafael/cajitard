package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

/** Shelf prices include ITBIS: the customer pays exactly price × qty; base/ITBIS are derived from that gross. */
class InclusiveTaxTest {
    private fun inc(k: String, qty: Long, price: Long, tc: TaxClass = TaxClass.ITBIS_STANDARD, d: Discount? = null) =
        CartLine(k, null, k, qtyMilli = qty, unitPriceMinor = price, taxClass = tc, taxBp = bpOf(tc), discount = d, priceIncludesTax = true)
    private fun bpOf(tc: TaxClass) = when (tc) { TaxClass.ITBIS_STANDARD -> 1800; TaxClass.ITBIS_REDUCED -> 1600; TaxClass.ITBIS_EXEMPT -> 0 }

    private fun assertConsistent(t: CartTotals) {
        t.lines.forEach { lt ->
            assertEquals("base+itbis==charge", lt.chargeMinor, lt.netMinor + lt.itbisMinor)
            assertEquals("fiscal gross-disc==net", lt.netMinor, lt.grossMinor - lt.discountMinor)
            assertEquals("customer gross-disc==charge", lt.chargeMinor, lt.chargeGrossMinor - lt.chargeDiscountMinor)
            if (lt.line.taxClass == TaxClass.ITBIS_EXEMPT) assertEquals(0L, lt.itbisMinor)
        }
        assertEquals(t.totalMinor, t.lines.sumOf { it.chargeMinor })
        assertEquals(t.totalMinor, t.lines.sumOf { it.chargeGrossMinor } - t.chargeDiscountMinor)
        assertEquals(t.totalMinor, t.subtotalMinor - t.discountMinor + t.itbisMinor)
        assertEquals(t.itbisMinor, t.lines.sumOf { it.itbisMinor })
    }

    @Test fun two_coffees_at_50_is_exactly_100() {
        val t = CartMath.totals(listOf(inc("cafe", 2000, 5000)))
        assertEquals(10000L, t.lines[0].chargeMinor); assertEquals(10000L, t.totalMinor)
        assertEquals(8475L, t.lines[0].netMinor); assertEquals(1525L, t.lines[0].itbisMinor) // 100/1.18 = 84.745… → 84.75
        assertConsistent(t)
    }
    @Test fun screenshot_cart_is_347_50() {
        val t = CartMath.totals(listOf(inc("Café", 2000, 5000), inc("Empanada", 1000, 7500), inc("Refresco", 1000, 6000), inc("Arroz", 2500, 4500, TaxClass.ITBIS_EXEMPT)))
        assertEquals(listOf(10000L, 7500L, 6000L, 11250L), t.lines.map { it.chargeMinor })
        assertEquals(34750L, t.totalMinor); assertConsistent(t)
    }
    @Test fun random_prices_and_qtys_line_gross_is_price_times_qty() {
        val r = Random(42)
        repeat(5000) {
            val tc = TaxClass.entries[r.nextInt(3)]
            val price = r.nextLong(1, 5_000_000); val bulk = r.nextBoolean()
            val qty = if (bulk) r.nextLong(1, 20_000) else r.nextLong(1, 50) * 1000
            val t = CartMath.totals(listOf(inc("x", qty, price, tc)))
            val expected = if (bulk) Money.extend(qty, price) else price * (qty / 1000)
            assertEquals(expected, t.lines[0].chargeMinor); assertEquals(expected, t.totalMinor)
            assertEquals(t.lines[0].netMinor, Money.removeTax(expected, bpOf(tc)))
            assertConsistent(t)
        }
    }
    @Test fun random_mixed_carts_with_discounts_never_lose_a_cent() {
        val r = Random(7)
        repeat(2000) {
            val lines = List(r.nextInt(1, 8)) { i ->
                val d = when (r.nextInt(4)) { 0 -> Discount.Percent(r.nextInt(1, 5000)); 1 -> Discount.Amount(r.nextLong(1, 500)); else -> null }
                inc("l$i", if (r.nextBoolean()) r.nextLong(1, 9) * 1000 else r.nextLong(1, 9999), r.nextLong(1, 200_000), TaxClass.entries[r.nextInt(3)], d)
            }
            val g = when (r.nextInt(3)) { 0 -> Discount.Percent(r.nextInt(1, 3000)); 1 -> Discount.Amount(r.nextLong(1, 2000)); else -> null }
            val t = CartMath.totals(lines, g)
            val grossSum = lines.sumOf { Money.extend(it.qtyMilli, it.unitPriceMinor) }
            assertEquals(grossSum, t.lines.sumOf { it.chargeGrossMinor })
            assertEquals(grossSum - t.chargeDiscountMinor, t.totalMinor)
            assertConsistent(t)
        }
    }
    @Test fun discounts_are_in_customer_money() {
        val t = CartMath.totals(listOf(inc("a", 1000, 10000, d = Discount.Amount(1000)), inc("b", 1000, 5000)), Discount.Percent(1000))
        // a: 100-10=90; global 10% of 140 = 14 split 90:50 → 9 + 5; total = 140 - 14 = 126.00
        assertEquals(12600L, t.totalMinor); assertEquals(2400L, t.chargeDiscountMinor)
        assertEquals(listOf(8100L, 4500L), t.lines.map { it.chargeMinor }); assertConsistent(t)
    }
    @Test fun bulk_qty_rounded_once() {
        val t = CartMath.totals(listOf(inc("arroz", 2_345, 6_381)))
        assertEquals(14963L, t.totalMinor); assertConsistent(t)
    }
    @Test fun mixed_18_16_exempt() {
        val t = CartMath.totals(listOf(inc("a", 3000, 3333), inc("b", 1000, 9999, TaxClass.ITBIS_REDUCED), inc("c", 1000, 1234, TaxClass.ITBIS_EXEMPT)))
        assertEquals(9999L + 9999L + 1234L, t.totalMinor)
        assertEquals(Money.removeTax(9999, 1800), t.taxableStdMinor); assertEquals(9999 - Money.removeTax(9999, 1800), t.itbisStdMinor)
        assertEquals(Money.removeTax(9999, 1600), t.taxableRedMinor); assertEquals(1234L, t.exemptMinor)
        assertConsistent(t)
    }
    @Test fun exclusive_lines_still_consistent() {
        val t = CartMath.totals(listOf(CartLine("x", null, "x", qtyMilli = 2000, unitPriceMinor = 7500, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, discount = Discount.Amount(500))))
        assertEquals(14500L + 2610L, t.totalMinor); assertConsistent(t)
    }

    @Test fun saved_sale_and_ecf_amounts_sum_correctly() {
        val db = JdbcDb.migrated(); val settings = SettingsRepo(db); val seq = SequenceRepo(db)
        val sales = SalesRepo(db, FiscalRepo(db), CashRepo(db), settings)
        settings.saveBusiness(SettingsRepo.Business("Colmado Prueba SRL", null, "101000001", "Calle 1", null, "TESTECF"))
        val t = CartMath.totals(listOf(inc("Café", 2000, 5000), inc("Empanada", 1000, 7500, d = Discount.Amount(500)), inc("Jugo", 1000, 6000, TaxClass.ITBIS_REDUCED), inc("Arroz", 2500, 4500, TaxClass.ITBIS_EXEMPT)), Discount.Amount(333))
        val id = sales.checkout(CheckoutRequest("k1", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null))
        val s = db.one("SELECT * FROM sales WHERE id=?", id)!!; val ls = sales.lines(id)
        assertEquals(t.totalMinor, s.long("total_minor"))
        assertEquals(s.long("total_minor"), ls.sumOf { it.long("net_minor")!! + it.long("itbis_minor")!! })
        assertEquals(s.long("itbis_minor"), ls.sumOf { it.long("itbis_minor")!! })
        ls.forEach { assertEquals(it.long("net_minor"), it.long("gross_minor")!! - it.long("discount_minor")!!) }
        val doc = EcfProcessor(db, settings, seq, { true }, { NoSigner }).buildDoc(s, ls, settings.business()!!, 32, "E320000000001", null, null)
        assertEquals(doc.totalMinor, doc.taxedStdMinor + doc.taxedRedMinor + doc.exemptMinor + doc.itbisStdMinor + doc.itbisRedMinor)
        assertEquals(t.totalMinor, doc.totalMinor)
        assertEquals(doc.taxedStdMinor + doc.taxedRedMinor + doc.exemptMinor, doc.lines.sumOf { it.amountMinor })
        val xml = EcfXmlBuilder.build(doc, "30-10-2026 10:00:00")
        assertTrue(xml.contains("<MontoTotal>${Money.xml(t.totalMinor)}</MontoTotal>"))
    }
}
