package com.listo.pos.print

/** Minimal ZPL II. Rongta's emulation is picky about ^FB; we wrap in code and use ^A0N. */
class Zpl(val paperMm: Int) {
    val cols = 48
    private val widthDots = Label.widthDotsZpl(paperMm)
    private val margin = Label.MARGIN

    fun encode(blocks: List<Block>): ByteArray {
        val body = StringBuilder()
        var y = 24
        fun esc(s: String) = s.replace("^", " ").replace("~", " ").replace("\\", " ")
        fun textAt(x: Int, s: String, h: Int) {
            body.append("^FO$x,$y^A0N,$h,$h^FD${esc(s)}^FS")
        }
        for (bl in blocks) when (bl) {
            is Block.Text -> {
                val h = if (bl.big) Label.ZPL_BIG_H else Label.ZPL_BODY_H
                val charW = if (bl.big) Label.ZPL_BIG_W else Label.ZPL_BODY_W
                for (line in Label.wrap(bl.text, Label.chars(widthDots, charW))) {
                    textAt(margin, line, h)
                    y += h + Label.PAD
                }
            }
            is Block.Pair2 -> {
                // Body size even when bold, so the price column stays aligned.
                val h = Label.ZPL_BODY_H
                val (lefts, rx, right) = Label.pairLines(bl.left, bl.right, widthDots, Label.ZPL_BODY_W)
                lefts.forEachIndexed { i, line ->
                    textAt(margin, line, h)
                    if (i == 0) textAt(rx, right, h)
                    y += h + Label.PAD
                }
            }
            Block.Rule -> { body.append("^FO$margin,$y^GB${widthDots - margin * 2},2,2^FS"); y += 16 }
            is Block.Qr -> {
                val mag = bl.module.coerceIn(2, 10)
                body.append("^FO$margin,$y^BQN,2,$mag^FDQA,${esc(bl.data)}^FS")
                y += Label.qrAdvance(bl.data, 'Q', mag)
            }
            is Block.Raster -> {
                val hex = bl.bits.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                val bpr = (bl.widthPx / 8).coerceAtLeast(1)
                body.append("^FO$margin,$y^GFA,${bl.bits.size},${bl.bits.size},$bpr,$hex^FS")
                y += bl.heightPx + 8
            }
            Block.Feed -> y += 48
            Block.Cut -> y += 80
        }
        val ll = (y + 40).coerceAtLeast(240)
        return "^XA^CI28^PW$widthDots^LL$ll^LH0,0$body^XZ".toByteArray(Charsets.UTF_8)
    }
}
