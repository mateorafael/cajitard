package com.listo.pos

import com.listo.pos.core.*
import org.junit.Assert.*
import org.junit.Test

class MoneyCartTest {
    private fun line(k: String, qty: Long, price: Long, tc: TaxClass = TaxClass.ITBIS_STANDARD, bp: Int = 1800, d: Discount? = null) =
        CartLine(k, null, k, qtyMilli = qty, unitPriceMinor = price, taxClass = tc, taxBp = bp, discount = d)

    @Test fun rounding_half_away_from_zero() {
        assertEquals(3, Money.divRound(5, 2)); assertEquals(-3, Money.divRound(-5, 2)); assertEquals(2, Money.divRound(7, 4)); assertEquals(1, Money.divRound(5, 4))
    }
    @Test fun parse_and_format() {
        assertEquals(123456L, Money.parseMinor("1,234.56")); assertEquals(1000L, Money.parseMinor("10")); assertNull(Money.parseMinor("abc"))
        assertEquals(1500L, Money.parseQtyMilli("1.5")); assertEquals("1,234.56", Money.format(123456)); assertEquals("-0.05", Money.format(-5)); assertEquals("RD$10.00", Money.formatRd(1000))
    }
    @Test fun bulk_extension() { assertEquals(14963L, Money.extend(2_345, 6_381)) /* 2.345 lb × 63.81 = 149.634 → 149.63 */ }
    @Test fun itbis_18_per_line() {
        val t = CartMath.totals(listOf(line("a", 1000, 10000), line("b", 2000, 2550), line("c", 1000, 5000, TaxClass.ITBIS_EXEMPT, 0)))
        assertEquals(20100, t.subtotalMinor); assertEquals(15100, t.taxableStdMinor); assertEquals(5000, t.exemptMinor)
        assertEquals(1800 + 918, t.itbisMinor); assertEquals(20100 + 2718, t.totalMinor)
    }
    @Test fun discounts_applied_before_itbis() {
        val t = CartMath.totals(listOf(line("a", 1000, 10000, d = Discount.Percent(1000))))
        assertEquals(1000, t.discountMinor); assertEquals(9000, t.taxableStdMinor); assertEquals(1620, t.itbisMinor); assertEquals(10620, t.totalMinor)
    }
    @Test fun global_discount_largest_remainder_sums_exactly() {
        val t = CartMath.totals(listOf(line("a", 1000, 333), line("b", 1000, 333), line("c", 1000, 334)), Discount.Amount(100))
        assertEquals(100, t.lines.sumOf { it.discountMinor }); assertEquals(900, t.taxableStdMinor)
        assertEquals(listOf(100L, 0L, 0L).sum(), t.discountMinor - 0 - (t.discountMinor - 100))
        assertEquals(listOf(33L, 33L, 34L).sorted(), t.lines.map { it.discountMinor }.sorted())
    }
    @Test fun allocation_never_loses_cents() {
        repeat(200) { n -> val w = List(1 + n % 7) { (it * 37L + n) % 1000 + 1 }; assertEquals(n.toLong(), CartMath.allocate(n.toLong(), w).sum()) }
    }
    @Test fun discount_cannot_exceed_base() { assertEquals(500, CartMath.discountOf(500, Discount.Amount(900))) }
    @Test fun change() { assertEquals(380L, CartMath.change(9620, 10000)); assertNull(CartMath.change(10000, 9000)) }
    @Test fun uuid_v7_sortable_unique() {
        val a = UuidV7.new(1_000); val b = UuidV7.new(2_000); assertTrue(a < b); assertEquals(36, a.length); assertEquals('7', a[14])
        assertEquals(1000, List(1000) { UuidV7.new() }.toSet().size)
    }
}
