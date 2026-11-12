package com.listo.pos.print

/** Minimal ZPL II. Rongta's emulation is picky about ^A0/^FB; ^FD with default font is enough. */
class Zpl(val paperMm: Int) {
    val cols = 48
    private val widthDots = when {
        paperMm >= 100 -> 812
        paperMm >= 80 -> 576
        else -> 384
    }
    private val margin = 24

    fun encode(blocks: List<Block>): ByteArray {
        val body = StringBuilder()
        var y = 24
        fun esc(s: String) = s.replace("^", " ").replace("~", " ").replace("\\", " ")
        fun textLine(s: String, h: Int = 80) {
            body.append("^FO$margin,$y^A0N,$h,$h^FD${esc(s)}^FS")
            y += h + 12
        }
        for (bl in blocks) when (bl) {
            is Block.Text -> textLine(bl.text, if (bl.big) 96 else 80)
            is Block.Pair2 -> textLine("${bl.left}  ${bl.right}", if (bl.bold) 96 else 80)
            Block.Rule -> { body.append("^FO$margin,$y^GB${widthDots - margin * 2},2,2^FS"); y += 16 }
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
        return "^XA^PW$widthDots^LL$ll^LH0,0$body^XZ".toByteArray(Charsets.UTF_8)
    }
}
