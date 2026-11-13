package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.relay.IncomingDocs
import com.listo.pos.relay.ReceivedRepo
import com.listo.pos.ecf.RsaXmlDsigSigner
import com.listo.pos.sub.SubView
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The ONLY thing the subscription lock may stop is a NEW sale. Everything else must keep working while locked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubLockTest {
    private val NOW = 1_800_000_000_000L
    private fun idle() { repeat(15) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) } }
    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun relayView(state: String, enforce: Boolean, periodEnd: Long?, graceEnds: Long?) = SubView("131234567", "Colmado", state, periodEnd, graceEnds, false, null, enforce, true, false, 5, 7, 100000, 1000000, "dop")
    private fun lock(vm: AppVm) { vm.clock = { NOW + 30 * 86_400_000L }; vm.subSnap = com.listo.pos.sub.SubStore.Snap(relayView("expired", true, NOW, NOW + 5 * 86_400_000L), NOW + 29 * 86_400_000L, NOW + 30 * 86_400_000L, null) }
    private fun sale(g: Graph, key: String): String { val i = g.catalog.items().first(); val t = CartMath.totals(listOf(CartLine("k", i.id, i.name, qtyMilli = 1000, unitPriceMinor = i.priceMinor, taxClass = i.taxClass, taxBp = g.fiscal.rateBp(i.taxClass), priceIncludesTax = true)))
        return g.sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), null, null, null)) }

    @Test fun blocked_stops_only_new_sales_and_everything_else_keeps_working() {
        val vm = vm(); val g = vm.g!!
        val old = sale(g, "before-lock")                                                    // a sale made while paid
        lock(vm); assertTrue(vm.subGate().blocked)
        vm.addItem(vm.catalog.items.first()); val total = vm.totals.totalMinor
        vm.checkout(listOf(PaymentIn("CASH", total)), null, null); idle()
        assertEquals("NEW sale must be refused", 1L, g.db.scalarLong("SELECT COUNT(*) FROM sales"))
        assertEquals(Screen.Subscription, vm.screen)
        // devoluciones
        val refund = g.sales.refund(old, "CASH", "refund-1"); assertNotNull(refund)
        // existing data and reports
        assertEquals(2L, g.db.scalarLong("SELECT COUNT(*) FROM sales")); assertTrue(g.db.scalarLong("SELECT COUNT(*) FROM e_cf_queue") >= 2)
        assertNotNull(g.analytics.months().firstOrNull())
        // cuadre de caja
        val closed = g.cash.close(0, null); assertNotNull(closed)
        // reception of supplier e-CF (ARECF signed and stored)
        val supplier = Certs.supplier
        val rnc = "131234567"
        val ecf = "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>E310000000001</eNCF></IdDoc><Emisor><RNCEmisor>101000001</RNCEmisor>" +
            "<RazonSocialEmisor>Proveedor SRL</RazonSocialEmisor><FechaEmision>01-10-2026</FechaEmision></Emisor><Comprador><RNCComprador>$rnc</RNCComprador></Comprador>" +
            "<Totales><MontoTotal>118.00</MontoTotal><TotalITBIS>18.00</TotalITBIS></Totales></Encabezado></ECF>"
        val signed = RsaXmlDsigSigner({ supplier.first }, { supplier.second }).sign(ecf, "ECF").xml
        val docs = IncomingDocs(g.db, ReceivedRepo(g.db), { rnc }, { RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second }) })
        val ack = docs.onEcf("testecf", signed); assertTrue(ack.arecf.contains("ARECF")); assertEquals(1, ReceivedRepo(g.db).list().size)
    }
    @Test fun the_grace_period_does_not_block_and_enforcement_off_never_blocks() {
        val vm = vm(); val g = vm.g!!
        vm.clock = { NOW + 100 }
        vm.subSnap = com.listo.pos.sub.SubStore.Snap(relayView("expired", true, NOW, NOW + 5 * 86_400_000L), NOW, NOW + 100, null)
        assertTrue(vm.subGate().warn); assertFalse(vm.subGate().blocked)
        vm.addItem(vm.catalog.items.first()); vm.checkout(listOf(PaymentIn("CASH", vm.totals.totalMinor)), null, null); idle()
        vm.clearCart()   // (WorkManager is not initialised under Robolectric, so the post-sale cart reset is done by hand)
        assertEquals(1L, g.db.scalarLong("SELECT COUNT(*) FROM sales"))                    // sells normally during the 5 red days
        lock(vm); vm.subSnap = vm.subSnap.copy(view = relayView("expired", false, NOW, NOW + 5 * 86_400_000L))   // ENFORCE=0 at the relay
        assertFalse(vm.subGate().blocked); assertFalse(vm.subGate().warn)
        vm.addItem(vm.catalog.items.first()); vm.checkout(listOf(PaymentIn("CASH", vm.totals.totalMinor)), null, null); idle()
        repeat(100) { if (g.db.scalarLong("SELECT COUNT(*) FROM sales") < 2L) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) } }
        assertEquals("gate=${vm.subGate()} cart=${vm.cart.size} screen=${vm.screen} toast=${vm.toast}", 2L, g.db.scalarLong("SELECT COUNT(*) FROM sales"))
    }
}
