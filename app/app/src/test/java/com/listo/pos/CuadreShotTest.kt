package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.core.*
import com.listo.pos.data.CheckoutRequest
import com.listo.pos.data.PaymentIn
import com.listo.pos.ui.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/** Renders the 3-step Cuadre de caja (not opened / opened with sales / closed with a difference) to /workspace/listo-pos/screens/cuadre-*.png */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class CuadreShotTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens"
    private val saved = Clock.nowMs
    @After fun reset() { Clock.nowMs = saved; Graph.reset() }
    private val z = ZoneId.systemDefault(); private val today = LocalDate.now(z)
    private fun at(h: Int, m: Int) { Clock.nowMs = { today.atTime(h, m).atZone(z).toInstant().toEpochMilli() } }

    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); app.deleteDatabase("listo.db"); app.databaseList().forEach { app.deleteDatabase(it) }
        at(7, 50); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6 && vm.g!!.cash.current() != null) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }

    private var k = 0
    private fun sell(v: AppVm, name: String, qty: Long, method: String): String {
        val g = v.g!!; val it = v.catalog.items.first { it.name == name }
        val t = CartMath.totals(listOf(CartLine(name, it.id, name, qtyMilli = qty * 1000, unitPriceMinor = it.priceMinor, taxClass = it.taxClass, taxBp = g.fiscal.rateBp(it.taxClass), priceIncludesTax = true)))
        return g.sales.checkout(CheckoutRequest("cq-${k++}", t, listOf(PaymentIn(method, t.totalMinor)), null, null, null))
    }

    private val ids = mutableListOf<String>()
    private fun seed(v: AppVm) {
        val g = v.g!!; val names = v.catalog.items.map { it.name }
        at(8, 15); g.cash.openWith(1_000_00)
        val plan = listOf(Triple(0, 2L, "CASH"), Triple(1, 1L, "CASH"), Triple(2, 3L, "CARD"), Triple(3, 2L, "CASH"), Triple(4, 1L, "TRANSFER"),
            Triple(5, 4L, "CASH"), Triple(0, 1L, "CARD"), Triple(1, 2L, "CASH"), Triple(2, 1L, "CASH"), Triple(3, 3L, "TRANSFER"), Triple(4, 2L, "CASH"))
        ids.clear()
        plan.forEachIndexed { i, (n, q, m) -> at(9 + i, (i * 13) % 60); ids += sell(v, names[n % names.size], q, m) }
        at(15, 40); g.sales.refund(ids[0], "CASH", "cq-r")
    }

    private fun shot(v: AppVm, name: String, open: Boolean = false) {
        rule.setContent { ListoTheme { CashScreen(v, poll = false, showRefunds = open) } }
        repeat(30) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(30) }; rule.waitForIdle()
        rule.onRoot().captureRoboImage("$out/$name")
    }

    @Config(qualifiers = "w1280dp-h800dp-xhdpi") @Test fun not_opened() { val v = vm(); shot(v, "cuadre-1-sin-abrir.png") }
    @Config(qualifiers = "w1280dp-h800dp-xhdpi") @Test fun opened_with_sales() { val v = vm(); seed(v); at(17, 30); shot(v, "cuadre-2-abierta-con-ventas.png") }
    @Config(qualifiers = "w1280dp-h800dp-xhdpi") @Test fun closed_short() {
        val v = vm(); seed(v); at(18, 5)
        val g = v.g!!; val exp = g.cash.expected(g.cash.current()!!); g.cash.close(exp - 150_00, null)
        shot(v, "cuadre-3-cerrada-faltan.png")
    }
    @Config(qualifiers = "w411dp-h1400dp-xhdpi") @Test fun phone() { val v = vm(); seed(v); at(17, 30); shot(v, "cuadre-telefono.png") }

    private fun seedRefunds(v: AppVm) { seed(v); at(16, 5); v.g!!.sales.refund(ids[2], "CARD", "cq-r2"); at(17, 30) }
    @Config(qualifiers = "w1280dp-h800dp-xhdpi") @Test fun refunds() { val v = vm(); seedRefunds(v); shot(v, "cuadre-devoluciones.png") }
    @Config(qualifiers = "w1280dp-h1000dp-xhdpi") @Test fun refunds_open() { val v = vm(); seedRefunds(v); shot(v, "cuadre-devoluciones-abiertas.png", open = true) }
    @Config(qualifiers = "w411dp-h2000dp-xhdpi") @Test fun refunds_phone() { val v = vm(); seedRefunds(v); shot(v, "cuadre-devoluciones-telefono.png", open = true) }
}
