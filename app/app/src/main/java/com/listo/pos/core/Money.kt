package com.listo.pos.core

import kotlin.math.abs

/** All money is Long minor units (centavos). Quantities are Long thousandths (DECIMAL(12,3)). Rates are basis points. */
object Money {
    /** Round a/b half away from zero, exact integer math. */
    fun divRound(a: Long, b: Long): Long {
        require(b != 0L)
        val sign = if ((a < 0) xor (b < 0)) -1 else 1
        val aa = abs(a); val bb = abs(b)
        return sign * ((aa * 2 + bb) / (bb * 2))
    }

    /** qty (thousandths) × unit price (minor) → minor, rounded half-up. */
    fun extend(qtyMilli: Long, unitMinor: Long): Long = divRound(qtyMilli * unitMinor, 1000)

    fun pct(amountMinor: Long, bp: Int): Long = divRound(amountMinor * bp, 10_000)

    /** Price that includes ITBIS → pre-tax base. */
    fun removeTax(grossMinor: Long, bp: Int): Long = divRound(grossMinor * 10_000, 10_000L + bp)

    /** "1234.5" / "1.234,50" style input → minor units. Accepts '.' or ',' as decimal sep (last one wins). */
    fun parseMinor(input: String): Long? = parseScaled(input, 2)

    fun parseQtyMilli(input: String): Long? = parseScaled(input, 3)

    private fun parseScaled(input: String, scale: Int): Long? {
        val s = input.trim().replace(" ", "").replace("RD$", "")
        if (s.isEmpty()) return null
        val neg = s.startsWith("-")
        val body = s.removePrefix("-")
        val lastSep = maxOf(body.lastIndexOf('.'), body.lastIndexOf(','))
        val (ip, fp) = if (lastSep >= 0 && body.length - lastSep - 1 <= scale) {
            body.substring(0, lastSep).replace(".", "").replace(",", "") to body.substring(lastSep + 1)
        } else body.replace(".", "").replace(",", "") to ""
        if (ip.isEmpty() && fp.isEmpty()) return null
        if (!(ip + fp).all { it.isDigit() }) return null
        val v = (if (ip.isEmpty()) 0 else ip.toLong()) * pow10(scale) + (fp.padEnd(scale, '0').ifEmpty { "0" }).toLong()
        return if (neg) -v else v
    }

    private fun pow10(n: Int): Long { var r = 1L; repeat(n) { r *= 10 }; return r }

    /** 123456 → "1,234.56" (DGII amount style uses '.' decimals). */
    fun format(minor: Long, grouping: Boolean = true): String {
        val neg = minor < 0
        val a = abs(minor)
        val ip = (a / 100).toString()
        val g = if (grouping) ip.reversed().chunked(3).joinToString(",").reversed() else ip
        return (if (neg) "-" else "") + g + "." + (a % 100).toString().padStart(2, '0')
    }

    fun formatRd(minor: Long) = "RD$" + format(minor)

    /** Plain XML decimal, e.g. 2050.00 */
    fun xml(minor: Long) = format(minor, grouping = false)

    fun formatQty(milli: Long): String {
        val a = abs(milli)
        val frac = (a % 1000).toString().padStart(3, '0').trimEnd('0')
        return (if (milli < 0) "-" else "") + (a / 1000) + if (frac.isEmpty()) "" else ".$frac"
    }

    /** e-CF CantidadItem: XSD Decimal18D1or2 allows at most 2 decimals, so 3-decimal weights are rounded half-up. */
    fun xmlQty(milli: Long): String {
        val a = abs(milli); val c = (a + 5) / 10
        return (if (milli < 0) "-" else "") + (c / 100) + "." + (c % 100).toString().padStart(2, '0')
    }
}
