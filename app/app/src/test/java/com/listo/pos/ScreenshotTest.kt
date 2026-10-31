package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.ui.*
import com.listo.pos.data.one
import com.listo.pos.data.str
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens"

    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun fill(vm: AppVm) {
        val it = vm.catalog.items.associateBy { it.name }
        vm.addItem(it.getValue("Café")); vm.addItem(it.getValue("Café")); vm.addItem(it.getValue("Empanada"))
        vm.addItem(it.getValue("Refresco")); vm.addItem(it.getValue("Arroz (lb)"), 2500)
    }

    @Test fun sale_empty_cart() { val v = vm(); rule.setContent { ListoTheme { PosScreen(v) } }; rule.waitForIdle(); rule.onRoot().captureRoboImage("$out/1-venta.png") }
    @Test fun sale_with_cart() { val v = vm(); fill(v); rule.setContent { ListoTheme { PosScreen(v) } }; rule.waitForIdle(); rule.onRoot().captureRoboImage("$out/2-venta-con-carrito.png") }
    @Test fun payment() { val v = vm(); fill(v); rule.setContent { ListoTheme { CheckoutScreen(v) } }; rule.waitForIdle(); rule.onRoot().captureRoboImage("$out/3-cobrar.png") }

    @Test fun invoices() {
        val v = vm(); val g = v.g!!
        val items = v.catalog.items.associateBy { it.name }
        fun line(n: String, q: Long) = items.getValue(n).let { com.listo.pos.core.CartLine(n, it.id, n, qtyMilli = q, unitPriceMinor = it.priceMinor, taxClass = it.taxClass,
            taxBp = g.fiscal.rateBp(it.taxClass), priceIncludesTax = true) }
        val carts = listOf(listOf(line("Café", 2000), line("Empanada", 1000)) to null, listOf(line("Refresco", 3000)) to null,
            listOf(line("Arroz (lb)", 2500), line("Café", 1000)) to "131234567", listOf(line("Empanada", 4000), line("Refresco", 4000)) to "101000001",
            listOf(line("Café", 1000)) to null, listOf(line("Empanada", 2000), line("Arroz (lb)", 1000)) to null)
        val states = listOf("ACCEPTED", "ACCEPTED", "ACCEPTED", "FAILED_RETRYABLE", "REJECTED", "PENDING_SETUP")
        listOf(31, 32, 34).forEach { g.seq.add("TESTECF", it, 1, 500, "2099-12-31", null) }
        val ids = carts.mapIndexed { i, (c, rnc) -> val t = com.listo.pos.core.CartMath.totals(c)
            g.sales.checkout(com.listo.pos.data.CheckoutRequest("shot-$i", t, listOf(com.listo.pos.data.PaymentIn("CASH", t.totalMinor)), rnc, rnc?.let { if (it.startsWith("13")) "Colmado La Esquina SRL" else "Ferretería Duarte" }, null)) }
        val refund = g.sales.refund(ids[1], "CASH", "shot-r")
        (ids + refund).forEachIndexed { i, id -> val st = states.getOrElse(i) { "ACCEPTED" }
            val type = g.db.one("SELECT ecf_type FROM sales WHERE id=?", id)!!.str("ecf_type")!!.toInt()
            val encf = if (st == "PENDING_SETUP") null else g.seq.allocate("TESTECF", type, id)
            g.db.exec("UPDATE e_cf_queue SET state=?, encf=?, qr_url=? WHERE sale_id=?", st, encf, encf?.let { "https://example.invalid/qr?encf=$it" }, id) }
        rule.setContent { ListoTheme { FacturasScreen(v) } }
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(30) }; rule.waitForIdle()
        rule.onRoot().captureRoboImage("$out/4-facturas.png")
    }
}
