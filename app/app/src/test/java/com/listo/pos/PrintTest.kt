package com.listo.pos

import com.listo.pos.print.Block
import com.listo.pos.print.EscPos
import com.listo.pos.print.Label
import com.listo.pos.print.PrintJob
import com.listo.pos.print.Tspl
import org.junit.Assert.*
import org.junit.Test

class PrintTest {
    @Test fun rp425_name_selects_zpl() {
        assertEquals(PrintJob.LANG_ZPL, PrintJob.lang("RP425", 58, null))
        assertEquals(PrintJob.LANG_ZPL, PrintJob.lang("RP425-BLE", 80, null))
        assertEquals(PrintJob.LANG_ZPL, PrintJob.lang("Rongta RP421A", 58, null))
        assertTrue(PrintJob.isLabelPrinter("RP425"))
        assertFalse(PrintJob.isLabelPrinter("RP80"))
        assertFalse(PrintJob.isLabelPrinter("MTP-II"))
    }

    @Test fun paper_108_selects_zpl_even_without_name() {
        assertEquals(PrintJob.LANG_ZPL, PrintJob.lang(null, 108, null))
        assertEquals(PrintJob.LANG_ESC, PrintJob.lang(null, 80, null))
        assertEquals(PrintJob.LANG_ESC, PrintJob.lang("MTP-II", 58, null))
    }

    @Test fun saved_lang_overrides_name() {
        assertEquals(PrintJob.LANG_ESC, PrintJob.lang("RP425", 108, "escpos"))
        assertEquals(PrintJob.LANG_ZPL, PrintJob.lang("MTP-II", 58, "zpl"))
    }

    @Test fun zpl_job_is_a_label_not_escpos() {
        val blocks = listOf(Block.Text("CajitaRD", 1, true, true), Block.Pair2("ITBIS", "18.00"), Block.Qr("https://dgii.gov.do"), Block.Cut)
        assertTrue(PrintJob.preferBle("RP425"))
        assertTrue(PrintJob.preferBle("Foo-BLE"))
        assertFalse(PrintJob.preferBle("MTP-II"))
        val zpl = String(PrintJob.encode(blocks, 108, PrintJob.LANG_ZPL), Charsets.ISO_8859_1)
        assertTrue(zpl.contains("SIZE "))
        assertTrue(zpl.contains("PRINT 1,1"))
        assertTrue(zpl.contains("^XA"))
        assertTrue(zpl.contains("^XZ"))
        assertTrue(zpl.contains("CajitaRD"))
        assertTrue(zpl.contains("^BQ"))
        assertTrue(zpl.contains("https://dgii.gov.do"))
        assertFalse(zpl.contains(0x1B.toChar()))
        val esc = PrintJob.encode(blocks, 58, PrintJob.LANG_ESC)
        assertEquals(0x1B, esc[0].toInt() and 0xFF)
        assertEquals(0x40, esc[1].toInt() and 0xFF)
        assertEquals(EscPos(58).encode(blocks).toList(), esc.toList())
    }

    @Test fun logo_is_small_only_on_label_printers() {
        assertEquals(128, PrintJob.logoMaxPx(108))
        assertEquals(128, PrintJob.logoMaxPx(58, PrintJob.LANG_ZPL))
        assertEquals(256, PrintJob.logoMaxPx(58))
        assertEquals(256, PrintJob.logoMaxPx(58, PrintJob.LANG_ESC))
        assertEquals(384, PrintJob.logoMaxPx(80))
        assertEquals(384, PrintJob.logoMaxPx(80, PrintJob.LANG_ESC))
        assertEquals(128, PrintJob.logoMaxPx(80, PrintJob.LANG_ZPL))
    }

    @Test fun label_text_is_readable_middle_size() {
        val job = String(
            PrintJob.encode(listOf(Block.Text("Hola"), Block.Text("Titulo", 1, true, true)), 108, PrintJob.LANG_ZPL),
            Charsets.ISO_8859_1,
        )
        assertTrue(job.contains("\"4\",0,1,1"))
        assertTrue(job.contains("\"5\",0,1,1"))
        assertFalse(job.contains(",0,2,2"))
        assertTrue(job.contains("^CI28"))
        assertTrue(job.contains("^A0N,34,34"))
        assertTrue(job.contains("^A0N,48,48"))
        assertFalse(job.contains("^A0N,80,80"))
    }

    @Test fun wrap_breaks_on_spaces() {
        assertEquals(listOf("Electric Margarita", "con alcohol"), Label.wrap("Electric Margarita con alcohol", 20))
        assertEquals(listOf("Hola"), Label.wrap("Hola", 20))
    }

    @Test fun long_names_wrap_instead_of_being_cut() {
        val name = "Electric Margarita con alcohol"
        val job = String(
            PrintJob.encode(listOf(Block.Text(name), Block.Pair2("1 $name", "300.00")), 108, PrintJob.LANG_ZPL),
            Charsets.ISO_8859_1,
        )
        assertTrue(job.contains("Electric"))
        assertTrue(job.contains("Margarita"))
        assertTrue(job.contains("alcohol"))
        assertFalse(job.contains("Electric Margari\"")) // old 18-char cut
        assertEquals(2, Regex("300\\.00").findAll(job).count()) // once TSPL, once ZPL
        val tspl = job.substringBefore("^XA")
        // pair left wraps to a second TEXT line; price only on the first
        assertTrue(tspl.split("\"alcohol\"").size >= 2 || tspl.contains("alcohol"))
        val pairRight = Regex("""TEXT (\d+),\d+,"4",0,1,1,"300.00"""").find(tspl)!!
        val rightX = pairRight.groupValues[1].toInt()
        assertTrue(rightX > 400)
        assertTrue(rightX + 6 * 24 <= 832 - 24)
    }

    @Test fun label_length_grows_with_content() {
        val short = String(Tspl(108).encode(listOf(Block.Text("Hola"))), Charsets.ISO_8859_1)
        val long = String(Tspl(108).encode(List(20) { Block.Text("Linea $it") } + Block.Qr("https://dgii.gov.do")), Charsets.ISO_8859_1)
        val shortMm = Regex("""SIZE 104 mm, (\d+) mm""").find(short)!!.groupValues[1].toInt()
        val longMm = Regex("""SIZE 104 mm, (\d+) mm""").find(long)!!.groupValues[1].toInt()
        assertTrue("$shortMm < $longMm", shortMm < longMm)
        assertTrue(shortMm >= 40)
    }

    @Test fun zpl_strips_caret_so_commands_cannot_be_injected() {
        val zpl = String(PrintJob.encode(listOf(Block.Text("a^FDbomb^FS")), 108, PrintJob.LANG_ZPL), Charsets.UTF_8)
        assertFalse(zpl.contains("^FDbomb"))
        assertTrue(zpl.contains("a FDbomb FS") || zpl.contains("abomb"))
    }
}
