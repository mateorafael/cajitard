package com.listo.pos.data

import com.listo.pos.core.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * "Cuadre de caja" in three steps: 1) abrir caja con X, 2) ventas en el día, 3) contar y cerrar.
 * Pure math + view model so it is unit-tested without Android. All money in minor units (centavos).
 */
object Cuadre {
    /** Cash that should be in the drawer, split the way the screen explains it. */
    data class Drawer(val opening: Long, val cashSales: Long, val cashRefunds: Long, val other: Long) {
        /** apertura + ventas en efectivo − devoluciones en efectivo (+ old entradas/salidas, if any). */
        val expected get() = expected(opening, cashSales, cashRefunds, other)
    }
    data class Closed(val closedAt: String, val expected: Long, val counted: Long) { val difference get() = difference(counted, expected) }
    data class View(
        /** What was sold today (sales only, before returns) and how it was paid. */
        val salesTotal: Long, val byMethod: Map<String, Long>, val tickets: Long,
        /** Today's devoluciones (notas de crédito E34), newest first. */
        val refunds: List<Refund> = emptyList(),
        val openedByUser: Boolean, val openedAt: String?, val sessionStartedBeforeToday: Boolean,
        val drawer: Drawer, val closed: Closed?,
        /** Propina legal of the day (after returns) and the part paid in cash, which is already inside [Drawer.cashSales]. */
        val tip: Long = 0, val tipCash: Long = 0,
        /** Propina inside today's SALES ([salesTotal] is what was collected, propina included). */
        val salesTip: Long = 0,
    ) {
        /** "Ventas en el día" without propina — same rule as Reportes "Total vendido": propina belongs to the staff and is shown apart. */
        val salesNoTip get() = salesTotal - salesTip
        val isClosed get() = closed != null
        val refundsTotal get() = refunds.sumOf { it.amount }
        /** Sold minus returned, without propina (returned propina is out too) — equals Reportes "Total vendido" for today. */
        val netTotal get() = salesTotal - refundsTotal - tip
        /** 1 = invite to open, 3 = ready to count and close, 0 = day done. Opening is optional: step 3 always works. */
        val activeStep get() = when { closed != null -> 0; !openedByUser -> 1; else -> 3 }
    }
    /** One devolución: when, what had been sold, what came back and how the money went back. Amounts and quantities positive. */
    data class Refund(
        val saleId: String, val at: String, val encf: String?,
        val originalId: String, val originalAt: String, val originalEncf: String?, val originalTotal: Long,
        val lines: List<RefundLine>, val payments: Map<String, Long>,
    ) { val amount get() = payments.values.sum() }
    data class RefundLine(val description: String, val qtyMilli: Long, val unit: String?, val amount: Long)
    enum class Result { EXACT, OVER, SHORT }

    fun expected(opening: Long, cashSales: Long, cashRefunds: Long, other: Long = 0) = opening + cashSales - cashRefunds + other
    /** counted − expected: positive = sobra, negative = falta. */
    fun difference(counted: Long, expected: Long) = counted - expected
    fun result(difference: Long) = when { difference == 0L -> Result.EXACT; difference > 0 -> Result.OVER; else -> Result.SHORT }

    /** Splits a session's cash_ledger rows. CLOSING_ADJUSTMENT is the result of a count, not cash that should be there. */
    fun drawer(entries: List<Row>): Drawer {
        fun sum(t: String) = sumType(entries, t)
        // An "anulada" (void inside the correction window) cancels its sale: net it out of sales, it isn't a devolución.
        val voided = entries.filter { it.str("entry_type") == "REFUND_CASH" && it.str("reason") == "anulada" }.sumOf { it.long("amount_minor") ?: 0 }
        return Drawer(sum("OPENING_FLOAT"), sum("SALE_CASH") + voided, -(sum("REFUND_CASH") - voided), sum("PAY_IN") + sum("PAY_OUT") + sum("SAFE_DROP"))
    }
    /** Cash share of a sale's propina: tip × cash paid / (total + tip), rounded. */
    fun tipCash(tip: Long, grandTotal: Long, cashPaid: Long): Long = if (tip == 0L || grandTotal == 0L) 0 else com.listo.pos.core.Money.divRound(tip * cashPaid, grandTotal)
    fun sumType(entries: List<Row>, type: String) = entries.filter { it.str("entry_type") == type }.sumOf { it.long("amount_minor") ?: 0 }

    fun today(zone: ZoneId): LocalDate = Instant.ofEpochMilli(Clock.nowMs()).atZone(zone).toLocalDate()
    fun localDate(iso: String, zone: ZoneId): LocalDate = Instant.parse(iso).atZone(zone).toLocalDate()
}
