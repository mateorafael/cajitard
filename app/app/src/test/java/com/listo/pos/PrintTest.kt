package com.listo.pos

import com.listo.pos.print.Block
import com.listo.pos.print.EscPos
import com.listo.pos.print.PrintJob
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

    @Test fun zpl_strips_caret_so_commands_cannot_be_injected() {
        val zpl = String(PrintJob.encode(listOf(Block.Text("a^FDbomb^FS")), 108, PrintJob.LANG_ZPL), Charsets.UTF_8)
        assertFalse(zpl.contains("^FDbomb"))
        assertTrue(zpl.contains("a FDbomb FS") || zpl.contains("abomb"))
    }
}
