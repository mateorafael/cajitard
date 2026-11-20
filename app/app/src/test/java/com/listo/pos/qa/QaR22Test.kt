package com.listo.pos.qa

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.listo.pos.*
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import com.listo.pos.print.ReceiptRenderer
import com.listo.pos.ui.ReceiptLoader
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 0.9.22: no demo in the app. An old "Modo demostración" setting is turned off (data untouched) and the app never simulates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QaR22Test {
    @Test fun d03_graph_turns_demo_off_at_start_and_keeps_the_data() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); val g = Graph.get(app); g.catalog.loadDemo(); g.settings.set("dgii.mode", "DEMO"); Graph.reset()
        val g2 = Graph.get(app)
        assertEquals("NONE", g2.settings.get("dgii.mode")); assertEquals("products are kept", 6, g2.catalog.items().size)
        assertNull(g2.ecf.transport())
    }
    @Test fun d04_receipt_says_simulado_only_for_documents_that_really_went_through_the_simulator() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); val g = Graph.get(app)
        g.settings.saveBusiness(SettingsRepo.Business("Colmado SRL", null, "101000001", "Calle 1", null, "TESTECF")); g.cash.currentOrOpen()
        val t = CartMath.totals(listOf(CartLine("a", null, "x", qtyMilli = 1000, unitPriceMinor = 10000, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800)))
        val a = g.sales.checkout(CheckoutRequest("k1", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null))
        val b = g.sales.checkout(CheckoutRequest("k2", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null))
        g.seq.add("TESTECF", 32, 1, 100, null, null)
        val range = g.db.one("SELECT id FROM encf_sequence_ranges")!!.str("id")
        listOf(Triple(a, "E320000000001", "SIM-E320000000001"), Triple(b, "E320000000002", "abc-123")).forEachIndexed { i, (sid, encf, track) ->
            g.db.exec("INSERT INTO encf_allocations(encf,range_id,seq_value,sale_id,state,allocated_at) VALUES(?,?,?,?,'ASSIGNED',?)", encf, range, i + 1, sid, Clock.iso())
            g.db.exec("UPDATE e_cf_queue SET encf=?, state='ACCEPTED', track_id=? WHERE sale_id=?", encf, track, sid) }   // a: made with the old demo; b: real
        g.settings.set("dgii.mode", "DEMO")   // even with the old setting still there
        fun txt(id: String) = ReceiptRenderer.preview(ReceiptRenderer.blocks(ReceiptLoader.load(g, id, true), 32, true), 32)
        assertTrue(txt(a).contains("SIMULADO")); assertFalse(txt(b).contains("SIMULADO"))
    }
    @Test fun d05_no_demo_texts_left_in_the_app() {
        for (lang in listOf("es", "en")) for (k in listOf("load_demo", "demo_mode", "demo_mode_help", "demo_on", "demo_off", "ts_simulated"))
            assertEquals("$lang/$k removed", k, com.listo.pos.ui.I18n.t(lang, k))
        assertFalse(com.listo.pos.ui.I18n.t("es", "faq_a9").contains("demostración", ignoreCase = true))
    }
}
