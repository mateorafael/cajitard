package com.listo.pos.qa

import com.listo.pos.core.*
import org.junit.Assert.*
import org.junit.Test

/** QA F01–F06 (docs/QA-funcionalidades.md): dinero, carrito, interruptores ITBIS/Propina, Otro monto, descuentos, cambio. Pure math. */
class QaCartTest {
    private fun line(key: String, price: Long, qty: Long = 1000, incl: Boolean = false, tc: TaxClass = TaxClass.ITBIS_STANDARD, open: Boolean = false, d: Discount? = null) =
        CartLine(key, if (open) null else "id-$key", key, qtyMilli = qty, unitPriceMinor = price, taxClass = tc, taxBp = if (tc == TaxClass.ITBIS_EXEMPT) 0 else 1800,
            priceIncludesTax = incl, isOpenAmount = open, discount = d)
    private fun tot(lines: List<CartLine>, itbis: Boolean, tip: Boolean, g: Discount? = null) =
        CartMath.totals(CartMath.withToggles(lines, itbis, 1800), g, if (tip) CartMath.TIP_BP else 0)

    // ---- F01 Dinero
    @Test fun f01_1_parse_accepts_dot_comma_and_rd_prefix() {
        assertEquals(123450L, Money.parseMinor("1234.5")); assertEquals(123450L, Money.parseMinor("1.234,50"))
        assertEquals(123450L, Money.parseMinor("RD$ 1,234.50")); assertEquals(100000L, Money.parseMinor("1000"))
        assertNull(Money.parseMinor("")); assertNull(Money.parseMinor("abc"))
    }
    @Test fun f01_2_format_groups_and_negatives() {
        assertEquals("RD$1,234.56", Money.formatRd(123456)); assertEquals("-0.05", Money.format(-5)); assertEquals("1000.00", Money.xml(100000))
    }
    @Test fun f01_3_rounding_half_away_from_zero() {
        assertEquals(1L, Money.divRound(1, 2)); assertEquals(-1L, Money.divRound(-1, 2)); assertEquals(9L, Money.pct(50, 1800))  // 0.50×18% = 0.09
    }
    @Test fun f01_4_qty_parsing_and_format() { assertEquals(1500L, Money.parseQtyMilli("1.5")); assertEquals("1.5", Money.formatQty(1500)); assertEquals("2", Money.formatQty(2000)) }

    // ---- F04 Interruptores ITBIS 18% / Propina 10%
    @Test fun f04_1_itbis_on_adds_18_on_top_of_price_without_itbis() {
        val t = tot(listOf(line("a", 15000)), itbis = true, tip = false)
        assertEquals(15000L, t.taxableMinor); assertEquals(2700L, t.itbisMinor); assertEquals(17700L, t.totalMinor)
    }
    @Test fun f04_2_itbis_off_makes_everything_exempt() {
        val t = tot(listOf(line("a", 15000)), itbis = false, tip = false)
        assertEquals(0L, t.itbisMinor); assertEquals(15000L, t.exemptMinor); assertEquals(15000L, t.totalMinor)
    }
    @Test fun f04_3_tip_is_10_percent_of_subtotal_without_itbis() {
        val t = tot(listOf(line("a", 15000)), itbis = true, tip = true)
        assertEquals(1500L, t.tipMinor); assertEquals(15000L + 2700 + 1500, t.totalMinor)
        assertEquals("goods total excludes propina", 17700L, t.goodsTotalMinor)
    }
    @Test fun f04_4_old_products_saved_with_itbis_included_are_now_treated_as_without() {
        val t = tot(listOf(line("a", 11800, incl = true)), itbis = true, tip = false)
        assertEquals(13924L, t.totalMinor)   // RD$118 → 118 + 21.24 (the heads-up given to Rafael)
    }
    @Test fun f04_5_per_product_exempt_flag_is_ignored_by_the_toggle() {
        val t = tot(listOf(line("arroz", 4500, tc = TaxClass.ITBIS_EXEMPT)), itbis = true, tip = false)
        assertEquals(810L, t.itbisMinor)   // documented in QA-reporte: open question for Rafael (canasta básica)
    }
    @Test fun f04_6_four_combinations_always_add_up() {
        val ls = listOf(line("a", 33333, qty = 3000), line("b", 9999), line("c", 4567, qty = 1250))
        for (i in listOf(true, false)) for (p in listOf(true, false)) {
            val t = tot(ls, i, p)
            assertEquals(t.taxableMinor + t.exemptMinor + t.itbisMinor + t.tipMinor, t.totalMinor)
            assertEquals(t.subtotalMinor - t.discountMinor, t.taxableMinor + t.exemptMinor)
            assertEquals(t.lines.sumOf { it.itbisMinor }, t.itbisMinor)
        }
    }
    @Test fun f04_7_empty_cart_is_zero_with_both_on() { val t = tot(emptyList(), true, true); assertEquals(0L, t.totalMinor); assertEquals(0L, t.tipMinor) }

    // ---- F05 Otro monto × ITBIS / Propina
    @Test fun f05_1_open_amount_follows_the_toggles_like_any_price() {
        val open = line("Otro", 10000, incl = true, open = true)
        assertEquals(11800L, tot(listOf(open), true, false).totalMinor)
        assertEquals(10000L, tot(listOf(open), false, false).totalMinor)
        assertEquals(12800L, tot(listOf(open), true, true).totalMinor)
    }
    @Test fun f05_2_open_amount_mixed_with_products() {
        val t = tot(listOf(line("Café", 5000, qty = 2000), line("Otro", 2550, open = true)), true, true)
        assertEquals(12550L, t.subtotalMinor); assertEquals(2259L, t.itbisMinor); assertEquals(1255L, t.tipMinor); assertEquals(16064L, t.totalMinor)
    }

    // ---- F06 Descuentos × ITBIS × Propina
    @Test fun f06_1_line_percent_discount_before_itbis_and_tip() {
        val t = tot(listOf(line("a", 10000, d = Discount.Percent(1000))), true, true)
        assertEquals(1000L, t.discountMinor); assertEquals(9000L, t.taxableMinor); assertEquals(1620L, t.itbisMinor); assertEquals(900L, t.tipMinor); assertEquals(11520L, t.totalMinor)
    }
    @Test fun f06_2_global_amount_discount_is_pre_itbis_and_allocated_exactly() {
        val t = tot(listOf(line("a", 10000), line("b", 20000), line("c", 333)), true, true, Discount.Amount(1001))
        assertEquals(1001L, t.discountMinor); assertEquals(1001L, t.lines.sumOf { it.discountMinor })
        assertEquals(30333L - 1001, t.taxableMinor); assertEquals(Money.pct(29332, 1000), t.tipMinor)
    }
    @Test fun f06_3_discount_can_not_exceed_the_sale() {
        val t = tot(listOf(line("a", 5000)), true, true, Discount.Amount(999_999))
        assertEquals(0L, t.totalMinor); assertEquals(0L, t.tipMinor); assertEquals(0L, t.itbisMinor)
        val p = tot(listOf(line("a", 5000)), true, true, Discount.Percent(20_000)); assertEquals(0L, p.totalMinor)
    }
    @Test fun f06_4_discount_shown_in_cart_equals_discount_on_receipt() {
        // Cart panel, checkout header and receipt must show the SAME discount number (pre-ITBIS).
        val t = tot(listOf(line("a", 10000)), true, false, Discount.Amount(1000))
        assertEquals(1000L, t.discountMinor)
        assertEquals("ITBIS saved by the discount is not part of the shown discount", 1000L, t.shownDiscountMinor)
        assertEquals(1000L, t.lines[0].shownDiscountMinor)
    }
    @Test fun f06_5_discount_with_itbis_off() {
        val t = tot(listOf(line("a", 10000)), false, true, Discount.Percent(5000))
        assertEquals(5000L, t.exemptMinor); assertEquals(500L, t.tipMinor); assertEquals(5500L, t.totalMinor)
    }

    // ---- F02/F03 cantidades, peso, opciones
    @Test fun f03_1_weight_items_round_per_line() {
        val t = tot(listOf(line("arroz", 4500, qty = 1234)), true, false)
        assertEquals(5553L, t.subtotalMinor); assertEquals(1000L, t.itbisMinor); assertEquals(6553L, t.totalMinor)
    }
    @Test fun f03_2_many_lines_rounding_is_per_line_and_consistent() {
        val ls = (1..25).map { line("x$it", 1999L + it, qty = 1000L + it * 37) }
        val t = tot(ls, true, true)
        assertEquals(t.lines.sumOf { it.netMinor }, t.taxableMinor)
        assertEquals(t.lines.sumOf { it.netMinor + it.itbisMinor }, t.goodsTotalMinor)
    }

    // ---- F07 Cobro: cambio y pagos divididos
    @Test fun f07_1_change() { assertEquals(2300L, CartMath.change(17700, 20000)); assertNull(CartMath.change(17700, 10000)); assertEquals(0L, CartMath.change(100, 100)) }
    @Test fun f07_2_allocate_sums_exactly() {
        for (amt in listOf(1L, 7L, 100L, 12345L)) assertEquals(amt, CartMath.allocate(amt, listOf(1L, 2L, 3L, 1000L)).sum())
        assertEquals(listOf(0L, 0L), CartMath.allocate(5, listOf(0L, 0L)))
    }
}
