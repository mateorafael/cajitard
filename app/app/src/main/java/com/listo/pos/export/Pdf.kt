package com.listo.pos.export

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.OutputStream

/** Simple text-table PDF report using the platform PdfDocument (no library). A4 portrait. */
object PdfReport {
    fun write(title: String, sections: List<Pair<String, List<Pair<String, String>>>>, out: OutputStream) {
        val doc = PdfDocument(); val w = 595; val h = 842; val m = 40f
        val pTitle = Paint().apply { textSize = 18f; typeface = Typeface.DEFAULT_BOLD }
        val pHead = Paint().apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        val pTxt = Paint().apply { textSize = 10.5f }
        var pageNo = 1; var page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, pageNo).create()); var y = m + 10
        fun ensure(dy: Float) { if (y + dy > h - m) { doc.finishPage(page); page = doc.startPage(PdfDocument.PageInfo.Builder(w, h, ++pageNo).create()); y = m + 10 } }
        page.canvas.drawText(title, m, y, pTitle); y += 28
        for ((head, rows) in sections) {
            ensure(30f); page.canvas.drawText(head, m, y, pHead); y += 18
            for ((l, r) in rows) {
                ensure(15f); page.canvas.drawText(l.take(70), m, y, pTxt)
                page.canvas.drawText(r, w - m - pTxt.measureText(r), y, pTxt); y += 14
            }
            y += 10
        }
        doc.finishPage(page); doc.writeTo(out); doc.close()
    }
}
