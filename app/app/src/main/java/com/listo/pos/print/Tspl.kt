package com.listo.pos.print

/** TSPL for Rongta/TSC-class label printers (what RLabel uses on mobile). */
class Tspl(val paperMm: Int) {
    private val widthMm = when {
        paperMm >= 100 -> 104
        paperMm >= 80 -> 80
        else -> 58
    }

    fun encode(blocks: List<Block>): ByteArray {
        val sb = StringBuilder()
        sb.append("SIZE $widthMm mm, 150 mm\r\n")
        sb.append("GAP 3 mm, 0\r\n")
        sb.append("DIRECTION 1\r\n")
        sb.append("CLS\r\n")
        var y = 20
        fun q(s: String) = s.replace("\"", "'").replace("^", " ").replace("\r", " ").replace("\n", " ")
        for (bl in blocks) when (bl) {
            is Block.Text -> {
                val font = if (bl.big) "4" else "3"
                sb.append("TEXT 24,$y,\"$font\",0,1,1,\"${q(bl.text.take(42))}\"\r\n")
                y += if (bl.big) 48 else 32
            }
            is Block.Pair2 -> {
                sb.append("TEXT 24,$y,\"3\",0,1,1,\"${q(bl.left.take(28))}\"\r\n")
                sb.append("TEXT 520,$y,\"3\",0,1,1,\"${q(bl.right.take(12))}\"\r\n")
                y += 32
            }
            Block.Rule -> { sb.append("BAR 24,$y,${(widthMm * 8) - 48},3\r\n"); y += 16 }
            is Block.Qr -> { sb.append("QRCODE 24,$y,L,5,A,0,\"${q(bl.data)}\"\r\n"); y += 180 }
            is Block.Raster -> y += bl.heightPx + 8
            Block.Feed -> y += 40
            Block.Cut -> {}
        }
        sb.append("PRINT 1,1\r\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }
}
