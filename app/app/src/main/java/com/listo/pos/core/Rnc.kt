package com.listo.pos.core

/** Plain RNC / cédula checks. Length is a hard rule; the check digit only produces a gentle warning. */
object Rnc {
    enum class Check { EMPTY, TOO_SHORT, TOO_LONG, BAD_LENGTH, OK, CHECK_DIGIT_WARN }
    fun check(raw: String): Check {
        val d = raw.filter(Char::isDigit)
        return when {
            d.isEmpty() -> Check.EMPTY
            d.length < 9 -> Check.TOO_SHORT
            d.length == 10 -> Check.BAD_LENGTH
            d.length > 11 -> Check.TOO_LONG
            d.length == 9 -> if (rncDigitOk(d)) Check.OK else Check.CHECK_DIGIT_WARN
            else -> if (cedulaDigitOk(d)) Check.OK else Check.CHECK_DIGIT_WARN
        }
    }
    fun usable(raw: String) = check(raw).let { it == Check.OK || it == Check.CHECK_DIGIT_WARN }
    /** RNC: weights 7,9,8,6,5,4,3,2 over the first 8 digits, mod 11. */
    fun rncDigitOk(d: String): Boolean {
        val w = intArrayOf(7, 9, 8, 6, 5, 4, 3, 2)
        val s = (0 until 8).sumOf { (d[it] - '0') * w[it] }
        val r = s % 11
        val dv = when (r) { 0 -> 2; 1 -> 1; else -> 11 - r }
        return dv == d[8] - '0'
    }
    /** Cédula: Luhn over the first 10 digits (weights 1,2,…). */
    fun cedulaDigitOk(d: String): Boolean {
        var s = 0
        for (i in 0 until 10) { var p = (d[i] - '0') * (if (i % 2 == 0) 1 else 2); if (p > 9) p -= 9; s += p }
        return (10 - s % 10) % 10 == d[10] - '0'
    }
}
