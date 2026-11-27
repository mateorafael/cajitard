package com.listo.pos.qa

import com.listo.pos.loadDemo
import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.listo.pos.Graph
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.sub.SubStore
import com.listo.pos.sub.SubView
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** QA on the real AppVm (Robolectric): switches × Editar venta × suscripción × idioma × actualizaciones, and a few Compose checks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QaVmTest {
    private val NOW = 1_800_000_000_000L; private val D = 86_400_000L
    private fun idle() { repeat(15) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) } }
    private fun until(c: () -> Boolean) { repeat(200) { if (c()) return; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) } }
    private fun vm(fresh: Boolean = true): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); if (fresh) Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun item(vm: AppVm, n: String) = vm.catalog.items.first { it.name == n }
    private fun sales(vm: AppVm) = vm.g!!.db.scalarLong("SELECT COUNT(*) FROM sales WHERE kind='SALE'")
    /** Checkout through the VM. (WorkManager is not initialised under Robolectric, so the post-sale cart reset is done by hand.) */
    private fun tax(vm: AppVm, tc: TaxClass = TaxClass.ITBIS_STANDARD) { vm.cart.forEach { vm.setLineTax(it.key, tc) } }
    private fun pay(vm: AppVm, rnc: String? = null) { if (vm.cart.any { it.taxClass == null }) tax(vm); val before = sales(vm); vm.checkout(listOf(PaymentIn("CASH", vm.totals.totalMinor)), rnc, null); until { sales(vm) > before }; idle(); vm.clearCart() }
    private fun view(state: String, periodEnd: Long?, grace: Long?) = SubView("131234567", "Colmado", state, periodEnd, grace, false, null, true, true, false, 5, 7, 100000, 1000000, "dop")


    // ---- F04 switches on the VM
    @Test fun v01_line_tax_updates_total_at_once_and_blocks_until_chosen() {
        val vm = vm(); vm.addItem(item(vm, "Café"))   // RD$50 sin ITBIS, sin tasa todavía
        assertNull(vm.cart.single().taxClass); assertFalse(vm.canCharge); assertEquals(5000L, vm.totals.totalMinor)
        tax(vm, TaxClass.ITBIS_STANDARD); assertTrue(vm.canCharge); assertEquals(5900L, vm.totals.totalMinor)
        tax(vm, TaxClass.ITBIS_EXEMPT); assertEquals(5000L, vm.totals.totalMinor); assertEquals(5000L, vm.totals.exemptMinor)
        vm.setTip(true); assertEquals(5500L, vm.totals.totalMinor)
        tax(vm, TaxClass.ITBIS_STANDARD); assertEquals(6400L, vm.totals.totalMinor)
        vm.setTip(true); idle()
        val again = vm(fresh = false); assertTrue("propina choice survives a restart", again.tipOn)
    }
    @Test fun v02_para_llevar_waives_tip_for_one_sale_only() {
        val vm = vm(); vm.setTip(true); vm.addItem(item(vm, "Café")); vm.waiveTip(true)
        assertEquals(0L, vm.totals.tipMinor); pay(vm)
        assertFalse(vm.tipWaived); vm.addItem(item(vm, "Café")); assertEquals(500L, vm.totals.tipMinor)
    }
    @Test fun v03_open_amount_gets_itbis_on_top_and_ignores_old_included_flag() {
        val vm = vm(); vm.addOpenAmount(10000, "Otro monto")
        assertNull(vm.cart.single().taxClass); assertEquals(10000L, vm.totals.totalMinor); assertFalse(vm.cart.single().priceIncludesTax)
        tax(vm, TaxClass.ITBIS_STANDARD); assertEquals(11800L, vm.totals.totalMinor)
        tax(vm, TaxClass.ITBIS_EXEMPT); assertEquals(10000L, vm.totals.totalMinor)
    }
    @Test fun v04_same_product_merges_and_qty_zero_removes() {
        val vm = vm(); val c = item(vm, "Café"); vm.addItem(c); vm.addItem(c)
        assertEquals(1, vm.cart.size); assertEquals(2L, vm.countOf(c.id))
        vm.setQty(vm.cart.single().key, 0); assertTrue(vm.cart.isEmpty())
        val rice = item(vm, "Arroz (lb)"); vm.addItem(rice, 1500); vm.addItem(rice, 500); assertEquals("bulk items never merge", 2, vm.cart.size)
    }
    @Test fun v05_line_discount_on_vm() {
        val vm = vm(); vm.addItem(item(vm, "Café")); tax(vm); vm.setLineDiscount(vm.cart.single().key, Discount.Percent(1000))
        assertEquals(500L, vm.totals.shownDiscountMinor); assertEquals(Money.pct(4500, 1800) + 4500, vm.totals.totalMinor)
    }

    // ---- F13 Editar venta × switches
    @Test fun v06_edit_sale_keeps_that_sale_line_tax() {
        val vm = vm(); vm.g!!.settings.set(SendHold.KEY, "30")
        vm.addItem(item(vm, "Café")); tax(vm, TaxClass.ITBIS_EXEMPT); pay(vm)
        val id = vm.g!!.sales.recent(1).single().str("id")!!
        vm.editSale(id); until { vm.replacing != null }; idle()
        assertEquals("editing keeps the original line rate", TaxClass.ITBIS_EXEMPT, vm.cart.single().taxClass)
        tax(vm, TaxClass.ITBIS_STANDARD); assertEquals(TaxClass.ITBIS_STANDARD, vm.cart.single().taxClass)
        vm.cancelEdit(); assertTrue(vm.cart.isEmpty())
        vm.editSale(id); until { vm.replacing != null }; idle()
        assertEquals(TaxClass.ITBIS_EXEMPT, vm.cart.single().taxClass)
        pay(vm); assertNull(vm.replacing); assertTrue(vm.cart.isEmpty())
        assertEquals("the corrected sale replaced the old one", 1L, vm.g!!.db.scalarLong("SELECT COUNT(*) FROM sales s WHERE kind='SALE' AND id NOT IN (SELECT original_sale_id FROM sales WHERE kind='VOID')"))
    }
    @Test fun v07_edit_keeps_total_to_the_centavo() {
        val vm = vm(); vm.g!!.settings.set(SendHold.KEY, "30")
        vm.addItem(item(vm, "Café"), 3000); tax(vm); vm.globalDiscount = Discount.Percent(1000)
        val before = vm.totals.totalMinor; pay(vm)
        val id = vm.g!!.sales.recent(1).single().str("id")!!
        vm.editSale(id); until { vm.replacing != null }; idle()
        assertEquals(before, vm.totals.totalMinor)
    }
    @Test fun v08_edit_when_the_sale_was_sent_meanwhile_charges_nothing() {
        // Bug found: if the e-CF left for the DGII while the cashier was editing, charging created a SECOND sale (double money).
        val vm = vm(); vm.g!!.settings.set(SendHold.KEY, "30")
        vm.addItem(item(vm, "Café")); pay(vm)
        val id = vm.g!!.sales.recent(1).single().str("id")!!
        vm.editSale(id); until { vm.replacing != null }; idle()
        vm.g!!.db.exec("UPDATE e_cf_queue SET state='SUBMITTED', attempts=1 WHERE sale_id=?", id)   // the worker sent it
        vm.checkout(listOf(PaymentIn("CASH", vm.totals.totalMinor)), null, null); until { vm.toast != null }; idle()
        assertEquals(1L, sales(vm)); assertEquals(vm.t("hold_too_late"), vm.toast); assertNull(vm.replacing); assertTrue(vm.cart.isEmpty())
    }
    @Test fun v09_edit_refused_after_sent() {
        val vm = vm(); vm.addItem(item(vm, "Café")); pay(vm)
        val id = vm.g!!.sales.recent(1).single().str("id")!!
        vm.g!!.db.exec("UPDATE e_cf_queue SET state='ACCEPTED', attempts=1 WHERE sale_id=?", id)
        vm.toast = null; vm.editSale(id); until { vm.toast != null }; assertEquals(vm.t("hold_too_late"), vm.toast); assertNull(vm.replacing)
    }

    // ---- F20 Suscripción × features
    @Test fun v10_blocked_stops_new_sale_but_not_void_refund_cuadre_reports() {
        val vm = vm(); vm.g!!.settings.set(SendHold.KEY, "30"); vm.addItem(item(vm, "Café")); pay(vm)
        val a = vm.g!!.sales.recent(1).single().str("id")!!
        vm.addItem(item(vm, "Pan")); pay(vm)
        val b = vm.g!!.sales.recent(1).single().str("id")!!
        vm.clock = { NOW + 30 * D }; vm.subSnap = SubStore.Snap(view("expired", NOW, NOW + 5 * D), NOW + 29 * D, NOW + 30 * D, null)
        assertTrue(vm.subGate().blocked)
        vm.addItem(item(vm, "Café")); tax(vm); vm.checkout(listOf(PaymentIn("CASH", vm.totals.totalMinor)), null, null); idle()
        assertEquals(2L, sales(vm)); assertEquals(Screen.Subscription, vm.screen)
        assertEquals(VoidResult.Deleted, vm.g!!.sales.voidInWindow(a, "void-a"))   // (VoidSale → same repo call; WorkManager absent under Robolectric)
        assertNotNull(vm.g!!.sales.refund(b, "CASH", "rf"))
        assertNotNull(vm.g!!.cash.cuadre()); assertNotNull(vm.g!!.reports.stats("x", "2000-01-01T00:00:00Z", "2100-01-01T00:00:00Z", "2000-01-01T00:00:00Z", "2000-01-01T00:00:00Z", Grain.MONTH))
    }
    @Test fun v11_grace_countdown_5_to_0_then_block() {
        val vm = vm(); val g = { now: Long -> com.listo.pos.sub.SubCore.gate(view("expired", NOW, NOW + 5 * D), NOW, now, now) }
        assertEquals(5L to "d", com.listo.pos.sub.SubCore.countdown(g(NOW).remainingMs))
        assertEquals(2L to "d", com.listo.pos.sub.SubCore.countdown(g(NOW + 3 * D).remainingMs))
        assertEquals(1L to "d", com.listo.pos.sub.SubCore.countdown(g(NOW + 4 * D).remainingMs))
        assertEquals("h", com.listo.pos.sub.SubCore.countdown(g(NOW + 4 * D + 1).remainingMs).second)
        assertTrue(g(NOW + 4 * D + 1).warn); assertFalse(g(NOW + 4 * D + 1).blocked)
        assertTrue(g(NOW + 5 * D).blocked)
        assertFalse("free forever never blocks", com.listo.pos.sub.SubCore.gate(view("free", null, null), NOW, NOW + 400 * D, NOW + 400 * D).blocked)
        assertFalse("setting the clock back does not extend the grace", !com.listo.pos.sub.SubCore.gate(view("expired", NOW, NOW + 5 * D), NOW, NOW + 6 * D, NOW).blocked)
        vm.clock = { NOW }; assertFalse(vm.subGate().blocked)   // never checked → open
    }
    // ---- F21 Mis facturas only with RNC; Suscribirse wizard
    // ---- F17 Idioma
    @Test fun v15_language_switch_persists_and_translates() {
        val vm = vm(); assertEquals("Opciones", vm.t("menu")); vm.setLanguage("en"); idle()
        assertEquals("Options", vm.t("menu")); assertEquals("en", vm(fresh = false).lang)
    }
    @Test fun v16_receipt_from_db_follows_language() {
        val vm = vm(); vm.setTip(true); vm.addItem(item(vm, "Café")); pay(vm)
        val id = vm.g!!.sales.recent(1).single().str("id")!!
        val es = com.listo.pos.print.ReceiptRenderer.preview(com.listo.pos.print.ReceiptRenderer.blocks(ReceiptLoader.load(vm.g!!, id, true), 32, true), 32)
        val en = com.listo.pos.print.ReceiptRenderer.preview(com.listo.pos.print.ReceiptRenderer.blocks(ReceiptLoader.load(vm.g!!, id, false), 32, false), 32)
        assertTrue(es, es.contains("Subtotal sin ITBIS") && es.contains("Propina legal 10%") && es.contains("Efectivo"))
        assertTrue(en, en.contains("Subtotal before ITBIS") && en.contains("Service charge 10%") && en.contains("Cash"))
    }

    // ---- F22 Actualizaciones
    @Test fun v17_update_refused_while_a_sale_is_open() {
        val vm = vm(); vm.upd = UpdUi.Available(com.listo.pos.update.UpdateManifest(99, "9.9.9", "https://x/a.apk", "00", 1, emptyList(), 10))
        vm.addItem(item(vm, "Café")); vm.startUpdate(ApplicationProvider.getApplicationContext())
        assertEquals(vm.t("upd_finish_sale"), vm.toast); assertTrue(vm.upd is UpdUi.Available)
    }

    // ---- F02 Carpetas
    @Test fun v18_delete_folder_keeps_products_at_top_level() {
        val vm = vm(); val cat = vm.catalog.categories.first(); val n = vm.itemsIn(cat.id).size; assertTrue(n > 0)
        val loose = vm.looseItems().size
        vm.deleteFolder(cat.id); until { vm.catalog.categories.none { it.id == cat.id } }; idle()
        assertEquals(loose + n, vm.looseItems().size); assertEquals(6, vm.catalog.items.size)
    }

    // ---- Compose: cart panel switches
}
