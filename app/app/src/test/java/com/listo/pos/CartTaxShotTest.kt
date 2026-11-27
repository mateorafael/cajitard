package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.core.TaxClass
import com.listo.pos.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1200dp-h1100dp-xhdpi")
class CartTaxShotTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens/cart-tax".also { java.io.File(it).mkdirs() }

    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun item(vm: AppVm, n: String) = vm.catalog.items.first { it.name == n }
    private fun settle() { rule.waitForIdle(); repeat(8) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(40) }; rule.waitForIdle() }

    @Test fun a_no_rate_blocks_cobrar() {
        val v = vm()
        v.addItem(item(v, "Café"))
        v.addItem(item(v, "Empanada"))
        v.addItem(item(v, "Refresco"))
        rule.setContent { ListoTheme { PosScreen(v) } }; settle()
        rule.onRoot().captureRoboImage("$out/a-sin-tasa-cobrar-bloqueado.png")
    }

    @Test fun b_mixed_18_16_exento() {
        val v = vm()
        v.addItem(item(v, "Café"))
        v.addItem(item(v, "Empanada"))
        v.addItem(item(v, "Refresco"))
        val byName = v.cart.associateBy { it.description }
        v.setLineTax(byName.getValue("Café").key, TaxClass.ITBIS_STANDARD)
        v.setLineTax(byName.getValue("Empanada").key, TaxClass.ITBIS_REDUCED)
        v.setLineTax(byName.getValue("Refresco").key, TaxClass.ITBIS_EXEMPT)
        rule.setContent { ListoTheme { PosScreen(v) } }; settle()
        rule.onRoot().captureRoboImage("$out/b-mixto-18-16-exento.png")
    }
}
