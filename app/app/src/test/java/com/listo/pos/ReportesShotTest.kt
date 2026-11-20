package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.*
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
    /** Regression: "7 días" / "Este mes" used to crash; old per-product-tax sales + new toggle sales over several days. */
    @Config(qualifiers = "w1024dp-h1500dp-xhdpi") @Test fun week_and_month_with_mixed_tax_models() {
        val v = vm(); seed(v)
        val g = v.g!!; val z = ZoneId.systemDefault(); val today = LocalDate.now(z); val cafe = v.catalog.items.first { it.name == "Café" }
        for (d in 0..3) {   // new model: same product, ITBIS on/off toggled, propina, a free amount
            Clock.nowMs = { today.minusDays(d.toLong()).atTime(10, 0).atZone(z).toInstant().toEpochMilli() }
            val ls = CartMath.withToggles(listOf(CartLine("c$d", cafe.id, "Café", qtyMilli = 1000, unitPriceMinor = cafe.priceMinor, taxClass = cafe.taxClass, taxBp = 1800, priceIncludesTax = true),
                CartLine("o$d", null, "Otro monto", qtyMilli = 1000, unitPriceMinor = 10000, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, isOpenAmount = true, priceIncludesTax = true)), d % 2 == 0, 1800)
            val t = CartMath.totals(ls, null, if (d % 2 == 1) CartMath.TIP_BP else 0)
            g.sales.checkout(CheckoutRequest("nw-$d", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null, null))
        }
        Clock.nowMs = saved
        rule.setContent { ListoTheme { AnalyticsScreen(v) } }
        fun settle() { repeat(30) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(30) }; rule.waitForIdle() }
        settle()
        for (chip in listOf("7 días", "Este mes", "Mes pasado", "Ayer", "Hoy")) {
            rule.onNodeWithText(chip, useUnmergedTree = true).performClick(); settle()
            if (chip != "Mes pasado") rule.onAllNodesWithText("Más vendidos", useUnmergedTree = true).onFirst().assertExists()
            if (chip == "7 días") rule.onRoot().captureRoboImage("$out/reportes-7-dias.png")
            if (chip == "Este mes") rule.onRoot().captureRoboImage("$out/reportes-este-mes.png")
        }
    }

    @Config(qualifiers = "w1024dp-h640dp-xhdpi") @Test fun empty() { val v = vm(); shot(v, "reportes-vacio.png") }
}
