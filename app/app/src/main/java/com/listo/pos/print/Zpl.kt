package com.listo.pos.print

/** ZPL II encoder for 203 dpi label printers (Rongta RP425 and similar). */
class Zpl(val paperMm: Int) {
    val cols = 48
    private val widthDots = when {
        paperMm >= 100 -> 812
        paperMm >= 80 -> 576
        else -> 384
    }
    private val margin = 24
    private val usable = (widthDots - margin * 2).coerceAtLeast(100)

    fun encode(blocks: List<Block>): ByteArray {
        val body = StringBuilder()
        var y = 24
        fun esc(s: String) = s.replace("^", " ").replace("~", " ").replace("\\", " ")
        fun textLine(s: String, align: Int, h: Int) {
            val t = esc(s)
            if (align == 1) body.append("^FO$margin,$y^A0N,$h,$h^FB$usable,1,0,C^FD$t^FS")
            else body.append("^FO$margin,$y^A0N,$h,$h^FD$t^FS")
            y += h + 8
        }
        for (bl in blocks) when (bl) {
            is Block.Text -> textLine(bl.text, bl.align, if (bl.big) 48 else if (bl.bold) 32 else 28)
            is Block.Pair2 -> {
                val h = if (bl.bold) 32 else 28
                body.append("^FO$margin,$y^A0N,$h,$h^FD${esc(bl.left)}^FS")
                body.append("^FO$margin,$y^A0N,$h,$h^FB$usable,1,0,R^FD${esc(bl.right)}^FS")
                y += h + 8
            }
            Block.Rule -> { body.append("^FO$margin,$y^GB$usable,2,2^FS"); y += 16 }
            is Block.Qr -> {
                val mod = bl.module.coerceIn(2, 10)
                body.append("^FO$margin,$y^BQN,2,$mod^FDQA,${esc(bl.data)}^FS")
                y += mod * 50 + 24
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
        return "^XA^CI28^PW$widthDots^LL$ll^LH0,0^MNN$body^XZ".toByteArray(Charsets.UTF_8)
    }
}
