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

/** Renders the Reportes screen (tablet + phone, with data and empty) to /workspace/listo-pos/screens/reportes-*.png */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ReportesShotTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens"
    private val saved = Clock.nowMs
    @After fun reset() { Clock.nowMs = saved; Graph.reset() }

    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); app.deleteDatabase("listo.db"); app.databaseList().forEach { app.deleteDatabase(it) }
        Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }

    private fun seed(v: AppVm) {
        val g = v.g!!; val items = v.catalog.items.associateBy { it.name }; val z = ZoneId.systemDefault(); val today = LocalDate.now(z)
        fun line(n: String, q: Long) = items.getValue(n).let { CartLine(n, it.id, n, qtyMilli = q, unitPriceMinor = it.priceMinor, taxClass = it.taxClass, taxBp = g.fiscal.rateBp(it.taxClass), priceIncludesTax = true) }
        val baskets = listOf(listOf(line("Café", 2000), line("Empanada", 1000)), listOf(line("Refresco", 3000)), listOf(line("Arroz (lb)", 2500), line("Café", 1000)),
            listOf(line("Empanada", 4000), line("Refresco", 4000)), listOf(line("Café", 1000)), listOf(line("Empanada", 2000), line("Arroz (lb)", 1000)))
        val methods = listOf("CASH", "CASH", "CARD", "TRANSFER", "CASH", "CARD")
        var k = 0
        fun sale(d: LocalDate, h: Int, i: Int) { Clock.nowMs = { d.atTime(h, (i * 7) % 60).atZone(z).toInstant().toEpochMilli() }
            val t = CartMath.totals(baskets[i % baskets.size])
            g.sales.checkout(CheckoutRequest("rs-${k++}", t, listOf(PaymentIn(methods[i % methods.size], t.totalMinor)), null, null, null)) }
        val hours = listOf(7, 8, 8, 9, 11, 12, 12, 12, 13, 13, 15, 17, 18, 18, 19)
        hours.forEachIndexed { i, h -> sale(today, minOf(h, 23), i) }
        hours.take(10).forEachIndexed { i, h -> sale(today.minusDays(1), h, i + 2) }
        for (d in 2..6) hours.take(6 + d).forEachIndexed { i, h -> sale(today.minusDays(d.toLong()), h, i + d) }
        Clock.nowMs = saved
    }

    private fun shot(v: AppVm, name: String) {
        rule.setContent { ListoTheme { AnalyticsScreen(v) } }
        repeat(30) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(30) }; rule.waitForIdle()
        rule.onRoot().captureRoboImage("$out/$name")
    }

    @Config(qualifiers = "w1024dp-h1500dp-xhdpi") @Test fun tablet() { val v = vm(); seed(v); shot(v, "reportes-tablet.png") }
    @Config(qualifiers = "w411dp-h2600dp-xhdpi") @Test fun phone() { val v = vm(); seed(v); shot(v, "reportes-telefono.png") }
    @Config(qualifiers = "w1024dp-h640dp-xhdpi") @Test fun empty() { val v = vm(); shot(v, "reportes-vacio.png") }
}
