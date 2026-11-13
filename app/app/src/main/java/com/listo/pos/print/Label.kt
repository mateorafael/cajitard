package com.listo.pos.print

import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

/** Shared 203 dpi (8 dots/mm) metrics for TSPL and ZPL label jobs. */
internal object Label {
    const val MARGIN = 24
    const val PAD = 8

    /** TSPL built-in fonts at mag 1,1: font 4 = 24×32 (~4 mm), font 5 = 32×48 (~6 mm). */
    const val TSPL_BODY = "4"
    const val TSPL_BIG = "5"
    const val TSPL_BODY_W = 24
    const val TSPL_BODY_H = 32
    const val TSPL_BIG_W = 32
    const val TSPL_BIG_H = 48

    /** ZPL font 0 heights matched to those sizes (~4 mm body, ~6 mm title).
     *  Width estimates are ~0.6 of the height (proportional font 0), used only for wrapping. */
    const val ZPL_BODY_H = 34
    const val ZPL_BIG_H = 48
    const val ZPL_BODY_W = 20
    const val ZPL_BIG_W = 28

    fun widthMm(paperMm: Int) = when {
        paperMm >= 100 -> 104
        paperMm >= 80 -> 80
        else -> 58
    }

    fun widthDotsTspl(paperMm: Int) = widthMm(paperMm) * 8

    fun widthDotsZpl(paperMm: Int) = when {
        paperMm >= 100 -> 812
        paperMm >= 80 -> 576
        else -> 384
    }

    fun chars(widthDots: Int, charW: Int): Int =
        ((widthDots - MARGIN * 2) / charW).coerceAtLeast(8)

    fun wrap(s: String, maxChars: Int): List<String> {
        if (maxChars <= 0) return listOf(s)
        val out = mutableListOf<String>()
        var rest = s
        while (rest.length > maxChars) {
            val slice = rest.take(maxChars)
            val sp = slice.lastIndexOf(' ')
            val n = if (sp >= maxChars / 2) sp else maxChars
            out += rest.take(n).trimEnd()
            rest = rest.drop(n).trimStart()
        }
        if (rest.isNotEmpty()) out += rest
        return out.ifEmpty { listOf("") }
    }

    /** Left wraps; the price stays on the first line, flush right. */
    fun pairLines(left: String, right: String, widthDots: Int, charW: Int = TSPL_BODY_W): Triple<List<String>, Int, String> {
        val r = right.take(14)
        val rx = widthDots - MARGIN - r.length * charW
        val leftMax = ((rx - MARGIN - charW) / charW).coerceAtLeast(8)
        return Triple(wrap(left, leftMax), rx.coerceAtLeast(MARGIN), r)
    }

    /** Module count of a Model 2 QR for [data] at the given ECC (L/M/Q/H). */
    fun qrModules(data: String, ecc: Char): Int {
        val level = when (ecc.uppercaseChar()) {
            'L' -> ErrorCorrectionLevel.L
            'M' -> ErrorCorrectionLevel.M
            'H' -> ErrorCorrectionLevel.H
            else -> ErrorCorrectionLevel.Q
        }
        return try {
            Encoder.encode(data, level).matrix.width
        } catch (_: Exception) {
            77 // version 15; big enough for a long DGII URL if encoding fails
        }
    }

    /** Y advance after a QR: modules × mag, plus a 4-module quiet zone and [spacing] dots. */
    fun qrAdvance(data: String, ecc: Char, mag: Int, spacing: Int = 16): Int {
        val m = mag.coerceAtLeast(1)
        return qrModules(data, ecc) * m + 4 * m + spacing
    }
}
