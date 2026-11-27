package com.listo.pos.core

enum class TaxClass { ITBIS_STANDARD, ITBIS_REDUCED, ITBIS_EXEMPT }

/** Discount applied BEFORE ITBIS. Either a fixed amount or a percentage (basis points). */
sealed interface Discount {
    data class Amount(val minor: Long) : Discount
    data class Percent(val bp: Int) : Discount
}

data class OptionPick(val optionId: String?, val name: String, val deltaMinor: Long)

data class CartLine(
    val key: String,
    val itemId: String?,           // null = Cargo Libre
    val description: String,
    val unit: String = "UND",
    val qtyMilli: Long,
    val unitPriceMinor: Long,      // incl. options; ITBIS-inclusive when [priceIncludesTax], else pre-ITBIS base
    val taxClass: TaxClass? = null, // null = cashier has not chosen 18% / 16% / Exento yet
    val taxBp: Int = 0,
    val options: List<OptionPick> = emptyList(),
    val discount: Discount? = null,
    val unitCostMinor: Long? = null,
    val isOpenAmount: Boolean = false,
    val isService: Boolean = false,
    /** Shelf price already contains ITBIS: the customer pays exactly price × qty; base/ITBIS are derived from that gross. */
    val priceIncludesTax: Boolean = false,
)

/**
 * [grossMinor]/[discountMinor]/[netMinor] are pre-ITBIS (fiscal) amounts: gross - discount == net.
 * [chargeGrossMinor]/[chargeDiscountMinor]/[chargeMinor] are what the customer sees: chargeGross - chargeDiscount == charge == net + itbis.
 */
data class LineTotals(
    val line: CartLine,
    val grossMinor: Long,
    val discountMinor: Long,      // line + allocated global
    val netMinor: Long,
    val itbisMinor: Long,
    val chargeGrossMinor: Long = grossMinor,
    val chargeDiscountMinor: Long = discountMinor,
) {
    val chargeMinor get() = netMinor + itbisMinor
    /** Discount to SHOW next to the line: the pre-ITBIS amount (same number as the receipt), except old ITBIS-included prices. */
    val shownDiscountMinor get() = if (line.priceIncludesTax) chargeDiscountMinor else discountMinor
}

data class CartTotals(
    val lines: List<LineTotals>,
    val subtotalMinor: Long,
    val discountMinor: Long,
    val taxableStdMinor: Long,
    val taxableRedMinor: Long,
    val exemptMinor: Long,
    val itbisStdMinor: Long,
    val itbisRedMinor: Long,
    /** Propina legal rate (1000 = 10%) and amount; 0 when the business doesn't charge it. */
    val tipBp: Int = 0,
    val tipMinor: Long = 0,
) {
    val taxableMinor get() = taxableStdMinor + taxableRedMinor
    val itbisMinor get() = itbisStdMinor + itbisRedMinor
    /** Pre-ITBIS net of every line, including ones that still have no rate chosen. */
    val netBeforeItbisMinor get() = lines.sumOf { it.netMinor }
    /** Fiscal total of the goods/services (what sales.total_minor stores): base + ITBIS, without propina. */
    val goodsTotalMinor get() = lines.sumOf { it.chargeMinor }
    /** What the customer pays: goods + propina legal. */
    val totalMinor get() = goodsTotalMinor + tipMinor
    /** Customer-facing discount (what the cashier typed / sees). */
    val chargeDiscountMinor get() = lines.sumOf { it.chargeDiscountMinor }
    /** Discount shown in the cart, at checkout and on the receipt (always the same pre-ITBIS number). */
    val shownDiscountMinor get() = lines.sumOf { it.shownDiscountMinor }
}

object CartMath {
    fun discountOf(base: Long, d: Discount?): Long = when (d) {
        null -> 0
        is Discount.Amount -> d.minor.coerceIn(0, maxOf(base, 0))
        is Discount.Percent -> Money.pct(base, d.bp.coerceIn(0, 10_000))
    }

    /**
     * Pre-ITBIS discounts: per-line first, then a global discount allocated across lines
     * proportionally to their net (largest-remainder, so the allocation sums exactly).
     * ITBIS is then computed per line on the discounted base.
     */
    /** Propina legal (Código de Trabajo art. 228): 10% of the consumo before ITBIS, after discounts. */
    const val TIP_BP = 1000
    fun tipOf(netBeforeItbisMinor: Long, tipBp: Int): Long = if (tipBp <= 0 || netBeforeItbisMinor <= 0) 0 else Money.pct(netBeforeItbisMinor, tipBp)

    /** Apply a uniform rate to every line (tests / helpers). Live sales set tax per line instead. */
    fun allLinesHaveTax(lines: List<CartLine>): Boolean = lines.isNotEmpty() && lines.all { it.taxClass != null }

    /**
     * Apply one rate to every line: 18% ([itbisOn]), else 16% ([itbis16On], indicador 2), else exento (indicador 4).
     * Prices are taken as WITHOUT ITBIS. 18% wins if both rate flags are on.
     */
    fun withToggles(lines: List<CartLine>, itbisOn: Boolean, itbisBp: Int, itbis16On: Boolean = false, itbis16Bp: Int = 1600): List<CartLine> = lines.map {
        when {
            itbisOn -> it.copy(taxClass = TaxClass.ITBIS_STANDARD, taxBp = itbisBp, priceIncludesTax = false)
            itbis16On -> it.copy(taxClass = TaxClass.ITBIS_REDUCED, taxBp = itbis16Bp, priceIncludesTax = false)
            else -> it.copy(taxClass = TaxClass.ITBIS_EXEMPT, taxBp = 0, priceIncludesTax = false)
        }
    }

    fun totals(lines: List<CartLine>, global: Discount? = null, tipBp: Int = 0): CartTotals {
        val gross = lines.map { Money.extend(it.qtyMilli, it.unitPriceMinor) }
        val lineDisc = lines.mapIndexed { i, l -> discountOf(gross[i], l.discount) }
        val afterLine = gross.indices.map { gross[it] - lineDisc[it] }
        val base = afterLine.sum()
        val globalDisc = discountOf(base, global)
        val alloc = allocate(globalDisc, afterLine)
        val lt = lines.mapIndexed { i, l ->
            val rate = if (l.taxClass == null || l.taxClass == TaxClass.ITBIS_EXEMPT) 0 else l.taxBp
            val after = afterLine[i] - alloc[i]
            if (l.priceIncludesTax) {
                // Customer pays exactly `after`; split it once so base + ITBIS == after (never off by a cent).
                val net = Money.removeTax(after, rate); val itbis = after - net
                val grossBase = Money.removeTax(gross[i], rate)
                LineTotals(l, grossBase, grossBase - net, net, itbis, gross[i], lineDisc[i] + alloc[i])
            } else {
                val itbis = Money.pct(after, rate)
                LineTotals(l, gross[i], lineDisc[i] + alloc[i], after, itbis, gross[i] + Money.pct(gross[i], rate), lineDisc[i] + alloc[i] + (Money.pct(gross[i], rate) - itbis))
            }
        }
        return CartTotals(
            lines = lt,
            subtotalMinor = lt.sumOf { it.grossMinor },
            discountMinor = lt.sumOf { it.discountMinor },
            taxableStdMinor = lt.filter { it.line.taxClass == TaxClass.ITBIS_STANDARD }.sumOf { it.netMinor },
            taxableRedMinor = lt.filter { it.line.taxClass == TaxClass.ITBIS_REDUCED }.sumOf { it.netMinor },
            exemptMinor = lt.filter { it.line.taxClass == TaxClass.ITBIS_EXEMPT }.sumOf { it.netMinor },
            itbisStdMinor = lt.filter { it.line.taxClass == TaxClass.ITBIS_STANDARD }.sumOf { it.itbisMinor },
            itbisRedMinor = lt.filter { it.line.taxClass == TaxClass.ITBIS_REDUCED }.sumOf { it.itbisMinor },
            tipBp = tipBp,
            tipMinor = tipOf(lt.sumOf { it.netMinor }, tipBp),
        )
    }

    /** Split [amount] over [weights] proportionally; result sums exactly to amount. */
    fun allocate(amount: Long, weights: List<Long>): List<Long> {
        val total = weights.sum()
        if (amount == 0L || total <= 0L) return weights.map { 0L }
        val raw = weights.map { it * amount }
        val floor = raw.map { it / total }
        var rest = amount - floor.sum()
        val order = weights.indices.sortedByDescending { raw[it] % total }
        val out = floor.toMutableList()
        for (i in order) { if (rest <= 0) break; out[i]++; rest-- }
        return out
    }

    /** Cash change; null if tendered insufficient. */
    fun change(totalMinor: Long, tenderedMinor: Long): Long? = (tenderedMinor - totalMinor).takeIf { it >= 0 }
}
