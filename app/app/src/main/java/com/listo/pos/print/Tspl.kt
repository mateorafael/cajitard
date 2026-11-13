package com.listo.pos.print

/** TSPL for Rongta/TSC-class label printers (what RLabel uses on mobile). */
class Tspl(val paperMm: Int) {
    private val widthMm = Label.widthMm(paperMm)
    private val widthDots = Label.widthDotsTspl(paperMm)

    fun encode(blocks: List<Block>): ByteArray {
        val body = StringBuilder()
        var y = 20
        fun q(s: String) = s.replace("\"", "'").replace("^", " ").replace("\r", " ").replace("\n", " ")
        fun textAt(x: Int, font: String, s: String) {
            body.append("TEXT $x,$y,\"$font\",0,1,1,\"${q(s)}\"\r\n")
        }
        for (bl in blocks) when (bl) {
            is Block.Text -> {
                val font = if (bl.big) Label.TSPL_BIG else Label.TSPL_BODY
                val step = (if (bl.big) Label.TSPL_BIG_H else Label.TSPL_BODY_H) + Label.PAD
                for (line in Label.wrap(bl.text, Label.chars(widthDots, if (bl.big) Label.TSPL_BIG_W else Label.TSPL_BODY_W))) {
                    textAt(Label.MARGIN, font, line)
                    y += step
                }
            }
            is Block.Pair2 -> {
                val (lefts, rx, right) = Label.pairLines(bl.left, bl.right, widthDots)
                val step = Label.TSPL_BODY_H + Label.PAD
                lefts.forEachIndexed { i, line ->
                    textAt(Label.MARGIN, Label.TSPL_BODY, line)
                    if (i == 0) textAt(rx, Label.TSPL_BODY, right)
                    y += step
                }
            }
            Block.Rule -> { body.append("BAR ${Label.MARGIN},$y,${widthDots - Label.MARGIN * 2},3\r\n"); y += 16 }
            is Block.Qr -> {
                val mag = 5
                body.append("QRCODE ${Label.MARGIN},$y,L,$mag,A,0,\"${q(bl.data)}\"\r\n")
                y += Label.qrAdvance(bl.data, 'L', mag)
            }
            is Block.Raster -> y += bl.heightPx + 8
            Block.Feed -> y += 40
            Block.Cut -> {}
        }
        val lengthMm = ((y + 40 + 7) / 8).coerceAtLeast(40)
        return buildString {
            append("SIZE $widthMm mm, $lengthMm mm\r\n")
            append("GAP 3 mm, 0\r\n")
            append("DIRECTION 1\r\n")
            append("CLS\r\n")
            append(body)
            append("PRINT 1,1\r\n")
        }.toByteArray(Charsets.ISO_8859_1)
    }
}
