package com.listo.pos.qa

import com.listo.pos.loadDemo
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.listo.pos.Graph
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.print.ReceiptRenderer
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 0.9.21: switch 16% (canasta básica) × Editar venta × recibo, propina igual en Cuadre y Reportes, Dividir pago desde cualquier método, RNC de la DGII. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QaR21Test {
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
    private fun tax(vm: AppVm, tc: TaxClass = TaxClass.ITBIS_STANDARD) { vm.cart.forEach { vm.setLineTax(it.key, tc) } }
    private fun pay(vm: AppVm) { if (vm.cart.any { it.taxClass == null }) tax(vm); val before = sales(vm); vm.checkout(listOf(PaymentIn("CASH", vm.totals.totalMinor)), null, null); until { sales(vm) > before }; idle(); vm.clearCart() }
    private fun lastId(vm: AppVm) = vm.g!!.sales.recent(1).single().str("id")!!

    @Test fun r01_line_can_be_18_16_or_exempt() {
        val vm = vm(); vm.addItem(item(vm, "Café"))                 // RD$50 sin ITBIS
        assertNull(vm.cart.single().taxClass); assertFalse(vm.canCharge); assertEquals(5000L, vm.totals.totalMinor)
        tax(vm, TaxClass.ITBIS_REDUCED); assertEquals(5800L, vm.totals.totalMinor)
        assertEquals(800L, vm.totals.itbisRedMinor); assertEquals(0L, vm.totals.itbisStdMinor)
        tax(vm, TaxClass.ITBIS_STANDARD); assertEquals(5900L, vm.totals.totalMinor)
        tax(vm, TaxClass.ITBIS_EXEMPT); assertEquals(5000L, vm.totals.totalMinor); assertEquals(5000L, vm.totals.exemptMinor)
        vm.setTip(true); tax(vm, TaxClass.ITBIS_REDUCED); assertEquals("propina 10% sin ITBIS on top of 16%", 5000L + 800 + 500, vm.totals.totalMinor)
    }
    @Test fun r02_mixed_rates_in_one_cart() {
        val vm = vm(); vm.addItem(item(vm, "Café")); vm.addItem(item(vm, "Pan"))
        val cafe = vm.cart.first { it.description == "Café" }
        val pan = vm.cart.first { it.description == "Pan" }
        vm.setLineTax(cafe.key, TaxClass.ITBIS_STANDARD)
        vm.setLineTax(pan.key, TaxClass.ITBIS_REDUCED)
        assertEquals(Money.pct(cafe.unitPriceMinor, 1800), vm.totals.itbisStdMinor)
        assertEquals(Money.pct(pan.unitPriceMinor, 1600), vm.totals.itbisRedMinor)
        assertTrue(vm.canCharge)
    }
    @Test fun r03_16_sale_is_stored_reduced_and_receipt_says_itbis_16() {
        val vm = vm(); vm.addItem(item(vm, "Café")); vm.addItem(item(vm, "Pan")); tax(vm, TaxClass.ITBIS_REDUCED); pay(vm)
        val id = lastId(vm); val g = vm.g!!
        g.sales.lines(id).forEach { assertEquals("ITBIS_REDUCED", it.str("tax_class")); assertEquals(1600, it.int("tax_rate_bp")) }
        val s = g.sales.sale(id)!!; assertEquals(Money.pct(s.long("taxable_minor")!!, 1600), s.long("itbis_minor"))
        val txt = ReceiptRenderer.preview(ReceiptRenderer.blocks(ReceiptLoader.load(g, id, true), 32, true), 32)
        assertTrue(txt, txt.contains("ITBIS 16%")); assertFalse(txt, txt.contains("ITBIS 18%"))
    }
    @Test fun r04_receipt_says_itbis_18_for_a_normal_sale() {
        val vm = vm(); vm.addItem(item(vm, "Café")); pay(vm)
        val txt = ReceiptRenderer.preview(ReceiptRenderer.blocks(ReceiptLoader.load(vm.g!!, lastId(vm), true), 32, true), 32)
        assertTrue(txt, txt.contains("ITBIS 18%"))
    }
    @Test fun r05_edit_keeps_the_original_16_then_restores_the_default() {
        val vm = vm(); vm.g!!.settings.set(SendHold.KEY, "30")
        vm.addItem(item(vm, "Café")); tax(vm, TaxClass.ITBIS_REDUCED); val before = vm.totals.totalMinor; pay(vm)
        val id = lastId(vm)
        vm.editSale(id); until { vm.replacing != null }; idle()
        assertEquals("editing keeps that sale's 16%", TaxClass.ITBIS_REDUCED, vm.cart.single().taxClass); assertEquals(before, vm.totals.totalMinor)
        pay(vm)
        val newId = lastId(vm); vm.g!!.sales.lines(newId).forEach { assertEquals("the corrected sale is still 16%", "ITBIS_REDUCED", it.str("tax_class")) }
    }
    @Test fun r06_edit_of_an_18_sale_keeps_18_on_the_line() {
        val vm = vm(); vm.g!!.settings.set(SendHold.KEY, "30")
        vm.addItem(item(vm, "Café")); tax(vm, TaxClass.ITBIS_STANDARD); pay(vm); val id = lastId(vm)
        vm.editSale(id); until { vm.replacing != null }; idle()
        assertEquals(TaxClass.ITBIS_STANDARD, vm.cart.single().taxClass)
        vm.cancelEdit(); assertTrue(vm.cart.isEmpty())
    }
    @Test fun r07_reports_and_cuadre_split_16_and_18() {
        val vm = vm(); vm.addItem(item(vm, "Café")); pay(vm)            // 50 + 9.00
        vm.addItem(item(vm, "Café")); tax(vm, TaxClass.ITBIS_REDUCED); pay(vm)       // 50 + 8.00
        val g = vm.g!!
        val st = g.reports.stats("x", "2000-01-01T00:00:00Z", "2100-01-01T00:00:00Z", "2000-01-01T00:00:00Z", "2000-01-01T00:00:00Z", Grain.MONTH)
        assertEquals(1700L, st.base.itbisMinor); assertEquals(5900L + 5800L, st.totalMinor)
        assertEquals(5900L + 5800L, g.cash.cuadre().salesNoTip)
        val i16 = g.db.scalarLong("SELECT SUM(itbis_minor) FROM sale_lines WHERE tax_class='ITBIS_REDUCED'"); assertEquals(800L, i16)
    }

    // ---- propina: Cuadre and Reportes say the same thing
    @Test fun r08_cuadre_sales_without_tip_equal_reports_total_and_cash_stays_right() {
        val vm = vm(); vm.setTip(true); vm.addItem(item(vm, "Café")); pay(vm)    // 50 + 9 + 5 propina = 64
        val g = vm.g!!; val c = g.cash.cuadre()
        val st = g.reports.stats("x", "2000-01-01T00:00:00Z", "2100-01-01T00:00:00Z", "2000-01-01T00:00:00Z", "2000-01-01T00:00:00Z", Grain.MONTH)
        assertEquals(6400L, c.salesTotal); assertEquals(500L, c.salesTip); assertEquals(5900L, c.salesNoTip)
        assertEquals("Cuadre Ventas == Reportes Total vendido", st.totalMinor, c.salesNoTip); assertEquals(st.tipMinor, c.tip)
        assertEquals("cash count includes the propina paid in cash", 6400L, c.drawer.expected - c.drawer.opening)
        assertEquals(5900L, c.netTotal)
        val sum = com.listo.pos.ui.CuadreFmt.summary(c, vm.t).toMap()
        assertEquals(Money.formatRd(5900), sum[vm.t("cq_step2")]); assertEquals(Money.formatRd(6400), sum[vm.t("cq_total_with_tip")])
        // a full refund: both go to 0 and the drawer goes back to the opening
        g.sales.refund(lastId(vm), "CASH", "rf")
        val c2 = g.cash.cuadre(); val st2 = g.reports.stats("x", "2000-01-01T00:00:00Z", "2100-01-01T00:00:00Z", "2000-01-01T00:00:00Z", "2000-01-01T00:00:00Z", Grain.MONTH)
        assertEquals(0L, c2.netTotal); assertEquals(0L, st2.totalMinor); assertEquals(0L, c2.tip); assertEquals(c2.drawer.opening, c2.drawer.expected)
    }

    // ---- Dividir pago from any method
    @Test fun r09_split_part_works_from_any_method() {
        assertEquals(3000L, splitPart("CARD", 3000, null, 6400))
        assertEquals(3000L, splitPart("TRANSFER", 3000, null, 6400))
        assertEquals(3000L, splitPart("STORE_CREDIT", 3000, null, 6400))
        assertEquals(2000L, splitPart("CASH", 2000, 50000, 6400))
        assertEquals("cash first without a typed amount uses the cash given", 4000L, splitPart("CASH", null, 4000, 6400))
        assertNull("a part must leave something for the other method", splitPart("CARD", 6400, null, 6400))
        assertNull(splitPart("CARD", null, null, 6400)); assertNull(splitPart("CARD", 0, null, 6400))
    }
    @Test fun r10_card_first_then_cash_is_stored_and_cash_drawer_only_gets_cash() {
        val vm = vm(); vm.addItem(item(vm, "Café")); tax(vm); val tot = vm.totals.totalMinor   // 5900
        val card = splitPart("CARD", 2000, null, tot)!!
        val before = sales(vm)
        vm.checkout(listOf(PaymentIn("CARD", card, reference = "1234"), PaymentIn("CASH", tot - card, tenderedMinor = 5000)), null, null); until { sales(vm) > before }; idle()
        val g = vm.g!!; val id = lastId(vm)
        assertEquals(mapOf("CARD" to 2000L, "CASH" to 3900L), g.sales.payments(id).associate { it.str("method")!! to it.long("amount_minor")!! })
        assertEquals(1100L, g.sales.payments(id).sumOf { it.long("change_minor") ?: 0 })
        assertEquals(3900L, g.cash.cuadre().drawer.cashSales)
    }

    // ---- wizard step 2 uses the DGII RNC
    @Test fun r11_dgii_rnc_is_the_subscription_rnc() {
        val vm = vm()
        kotlinx.coroutines.runBlocking { assertNull(vm.subDgiiRnc()) }
        vm.g!!.settings.saveBusiness(SettingsRepo.Business("Colmado SRL", "Colmado", "131000002", "Calle 1", null, "TESTECF"))
        kotlinx.coroutines.runBlocking { assertEquals("131000002", vm.subDgiiRnc()); assertEquals("131000002", vm.subIdentity().first) }
    }
}
