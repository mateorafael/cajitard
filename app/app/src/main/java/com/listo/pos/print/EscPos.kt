package com.listo.pos.print

import java.io.ByteArrayOutputStream

/** Receipt as a list of blocks, independent of the printer. */
sealed interface Block {
    data class Text(val text: String, val align: Int = 0, val bold: Boolean = false, val big: Boolean = false) : Block
    data class Pair2(val left: String, val right: String, val bold: Boolean = false) : Block
    object Rule : Block
    data class Qr(val data: String, val module: Int = 5) : Block
    /** 1-bit raster, row-major, width multiple of 8. */
    data class Raster(val widthPx: Int, val heightPx: Int, val bits: ByteArray) : Block
    object Feed : Block
    object Cut : Block
}

/** Pure ESC/POS encoder (Epson-compatible command set). Paper: 58mm = 32 cols, 80mm = 48 cols (Font A). */
class EscPos(val paperMm: Int) {
    val cols = if (paperMm >= 80) 48 else 32
    private val out = ByteArrayOutputStream()
    private fun b(vararg v: Int) { v.forEach { out.write(it) } }

    fun encode(blocks: List<Block>): ByteArray {
        b(0x1B, 0x40)            // ESC @ init
        b(0x1B, 0x74, 16)        // ESC t 16 = WPC1252 (accents, ñ). Printer-dependent.
        for (bl in blocks) when (bl) {
            is Block.Text -> { align(bl.align); bold(bl.bold); size(bl.big); text(bl.text); b(0x0A); size(false); bold(false) }
            is Block.Pair2 -> { align(0); bold(bl.bold); text(pair(bl.left, bl.right)); b(0x0A); bold(false) }
            Block.Rule -> { align(0); text("-".repeat(cols)); b(0x0A) }
            is Block.Qr -> { align(1); qr(bl.data, bl.module); b(0x0A); align(0) }
            is Block.Raster -> { align(1); raster(bl); align(0) }
            Block.Feed -> b(0x1B, 0x64, 3)
            Block.Cut -> { b(0x1B, 0x64, 3); b(0x1D, 0x56, 0x42, 0x00) } // GS V B 0 = feed & partial cut
        }
        return out.toByteArray()
    }

    fun pair(l: String, r: String): String {
        val room = cols - r.length - 1
        val left = if (l.length > room) l.take(maxOf(room, 1)) else l
        return left + " ".repeat(maxOf(1, cols - left.length - r.length)) + r
    }
    fun wrap(s: String): List<String> = s.chunked(cols)

    private fun align(a: Int) = b(0x1B, 0x61, a)
    private fun bold(on: Boolean) = b(0x1B, 0x45, if (on) 1 else 0)
    private fun size(big: Boolean) = b(0x1D, 0x21, if (big) 0x11 else 0x00)
    private fun text(s: String) = out.write(s.toByteArray(charset("windows-1252")))

    /** GS ( k — QR model 2, error correction M. */
    private fun qr(data: String, module: Int) {
        val d = data.toByteArray(Charsets.US_ASCII)
        b(0x1D, 0x28, 0x6B, 4, 0, 0x31, 0x41, 0x32, 0x00)        // model 2
        b(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x43, module.coerceIn(1, 16)) // module size
        b(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x45, 0x31)              // EC level M
        val n = d.size + 3
        b(0x1D, 0x28, 0x6B, n and 0xFF, n shr 8, 0x31, 0x50, 0x30); out.write(d) // store
        b(0x1D, 0x28, 0x6B, 3, 0, 0x31, 0x51, 0x30)              // print
    }

    /** GS v 0 raster bit image. */
    private fun raster(r: Block.Raster) {
        val xBytes = r.widthPx / 8
        b(0x1D, 0x76, 0x30, 0x00, xBytes and 0xFF, xBytes shr 8, r.heightPx and 0xFF, r.heightPx shr 8)
        out.write(r.bits)
        b(0x0A)
    }

    companion object {
        /** Threshold grayscale (0..255, row-major) into a raster no wider than the paper (384px@58mm, 576px@80mm). */
        fun toRaster(gray: IntArray, w: Int, h: Int): Block.Raster {
            val wb = (w + 7) / 8; val bits = ByteArray(wb * h)
            for (y in 0 until h) for (x in 0 until w) if (gray[y * w + x] < 128) {
                val i = y * wb + x / 8; bits[i] = (bits[i].toInt() or (0x80 shr (x % 8))).toByte()
            }
            return Block.Raster(wb * 8, h, bits)
        }
    }
}
