package com.listo.pos.print

/** Picks ESC/POS (58/80 mm receipts) vs ZPL (4" label printers such as Rongta RP425). */
object PrintJob {
    const val LANG_ESC = "escpos"
    const val LANG_ZPL = "zpl"

    private val LABEL = Regex("""RP4(00|10|15|20|21A?|25)|RLABEL""", RegexOption.IGNORE_CASE)

    fun isLabelPrinter(name: String?): Boolean = LABEL.containsMatchIn(name.orEmpty())

    fun lang(deviceName: String?, paperMm: Int, saved: String?): String {
        val s = saved?.lowercase()?.trim()
        if (s == LANG_ZPL || s == LANG_ESC) return s
        if (isLabelPrinter(deviceName) || paperMm >= 100) return LANG_ZPL
        return LANG_ESC
    }

    fun encode(blocks: List<Block>, paperMm: Int, lang: String): ByteArray =
        if (lang == LANG_ZPL) Zpl(paperMm).encode(blocks) else EscPos(paperMm).encode(blocks)
}
