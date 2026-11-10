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
        val salesTotal: Long, val byMethod: Map<String, Long>, val tickets: Long,
        val openedByUser: Boolean, val openedAt: String?, val sessionStartedBeforeToday: Boolean,
        val drawer: Drawer, val closed: Closed?,
    ) {
        val isClosed get() = closed != null
        /** 1 = invite to open, 3 = ready to count and close, 0 = day done. Opening is optional: step 3 always works. */
        val activeStep get() = when { closed != null -> 0; !openedByUser -> 1; else -> 3 }
    }
    enum class Result { EXACT, OVER, SHORT }

    fun expected(opening: Long, cashSales: Long, cashRefunds: Long, other: Long = 0) = opening + cashSales - cashRefunds + other
    /** counted − expected: positive = sobra, negative = falta. */
    fun difference(counted: Long, expected: Long) = counted - expected
    fun result(difference: Long) = when { difference == 0L -> Result.EXACT; difference > 0 -> Result.OVER; else -> Result.SHORT }

    /** Splits a session's cash_ledger rows. CLOSING_ADJUSTMENT is the result of a count, not cash that should be there. */
    fun drawer(entries: List<Row>): Drawer {
        fun sum(t: String) = sumType(entries, t)
        return Drawer(sum("OPENING_FLOAT"), sum("SALE_CASH"), -sum("REFUND_CASH"), sum("PAY_IN") + sum("PAY_OUT") + sum("SAFE_DROP"))
    }
    fun sumType(entries: List<Row>, type: String) = entries.filter { it.str("entry_type") == type }.sumOf { it.long("amount_minor") ?: 0 }

    fun today(zone: ZoneId): LocalDate = Instant.ofEpochMilli(Clock.nowMs()).atZone(zone).toLocalDate()
    fun localDate(iso: String, zone: ZoneId): LocalDate = Instant.parse(iso).atZone(zone).toLocalDate()
}
