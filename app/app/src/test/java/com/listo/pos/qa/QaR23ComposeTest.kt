package com.listo.pos.qa

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.Graph
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.loadDemo
import com.listo.pos.ui.*
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/** 0.9.23: the Ventas list shows Dominican time (UTC-4), never the raw UTC ISO stamp. Shot in screens/qa/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class QaR23ComposeTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens/qa".also { java.io.File(it).mkdirs() }
    private val saved = Clock.nowMs
    @After fun reset() { Clock.nowMs = saved; Graph.reset() }

    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun settle() { rule.waitForIdle(); repeat(10) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(40) }; rule.waitForIdle() }

    @Test fun ventas_list_shows_rd_time_not_raw_utc() {
        Clock.nowMs = { Instant.parse("2026-11-20T16:30:00Z").toEpochMilli() }
        val vm = vm()
        val item = vm.catalog.items.first { it.name == "Café" }
        val line = CartLine("Café", item.id, "Café", qtyMilli = 1000, unitPriceMinor = item.priceMinor, taxClass = item.taxClass,
            taxBp = vm.g!!.fiscal.rateBp(item.taxClass), priceIncludesTax = false)
        val tot = CartMath.totals(listOf(line))
        vm.g!!.sales.checkout(CheckoutRequest("r23-utc", tot, listOf(PaymentIn("CASH", tot.totalMinor)), null, null, null))
        rule.setContent { ListoTheme { SalesScreen(vm) } }; settle()
        rule.onNodeWithText("20/11/26 12:30", substring = true, useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("2026-11-20T16", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onRoot().captureRoboImage("$out/ventas-hora-rd.png")
    }
}
