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

/** QA Compose checks: banner rojo, Mis facturas solo con RNC, pasos de Suscribirse, interruptores del carrito, botón Opciones. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class QaComposeTest {
    @get:Rule val rule = createComposeRule()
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
    private fun pay(vm: AppVm, rnc: String? = null) { val before = sales(vm); vm.checkout(listOf(PaymentIn("CASH", vm.totals.totalMinor)), rnc, null); until { sales(vm) > before }; idle(); vm.clearCart() }
    private fun view(state: String, periodEnd: Long?, grace: Long?) = SubView("131234567", "Colmado", state, periodEnd, grace, false, null, true, true, false, 5, 7, 100000, 1000000, "dop")


    @Test fun v12_banner_texts_and_pay_now() {
        val vm = vm(); idle()   // let the VM's own start-up (subLoad) finish first, or it can overwrite the snapshot set below
        vm.subClientFactory = { throw java.io.IOException("offline") }
        vm.clock = { NOW }; vm.subSnap = SubStore.Snap(view("expired", NOW - D, NOW + 3 * D - 1000), NOW, NOW, null)
        vm.addItem(item(vm, "Café"))
        rule.setContent { ListoTheme { SubBanner(vm) } }; idle(); rule.waitForIdle()
        rule.onNodeWithText("PAGAR SUSCRIPCIÓN", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("3 DÍAS", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("PERDERÁS ACCESO A LA DGII", substring = true, useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Pagar ahora", useUnmergedTree = true).performClick(); idle()
        assertEquals(Screen.Subscription, vm.screen)
    }

    @Test fun v13_mis_facturas_only_with_rnc_and_wizard_shows_price() {
        val vm = vm(); vm.clock = { NOW }
        vm.subClientFactory = { throw java.io.IOException("offline") }
        rule.setContent { ListoTheme { when (vm.screen) { Screen.SubWizard -> SubWizardScreen(vm); else -> SubscriptionScreen(vm) } } }; idle(); rule.waitForIdle()
        rule.onNodeWithTag("sub_invoices_row").assertDoesNotExist()
        rule.onNodeWithTag("sub_start").assertExists().performClick(); idle(); rule.waitForIdle()
        assertEquals(Screen.SubWizard, vm.screen)
        rule.onNodeWithTag("sub_wz_price").assertTextContains("RD$1,000.00", substring = true).assertTextContains("ITBIS incluido", substring = true)
        rule.onNodeWithTag("sub_wz_next").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("sub_wz_next").assertIsNotEnabled()
        rule.onNodeWithTag("sub_wz_rnc").performTextInput("131234567"); rule.onNodeWithTag("sub_wz_next").assertIsEnabled()
    }
    @Test fun v14_mis_facturas_visible_with_rnc() {
        val vm = vm(); vm.clock = { NOW }; vm.subClientFactory = { throw java.io.IOException("offline") }
        SubStore(vm.g!!.settings).saveManual("131234567", "Colmado")
        rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; idle(); rule.waitForIdle()
        rule.onNodeWithTag("sub_invoices_row").assertExists()
    }

    @Test fun v19_cart_line_tax_changes_total_text_immediately() {
        val vm = vm(); vm.addItem(item(vm, "Café"))
        rule.setContent { ListoTheme { PosScreen(vm) } }; idle(); rule.waitForIdle()
        rule.onNodeWithText("Elige 18%, 16% o Exento en cada producto", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("RD$50.00", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithTag("tax_chip_18", useUnmergedTree = true).onFirst().performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("RD$59.00", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithTag("tax_chip_exento", useUnmergedTree = true).onFirst().performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("RD$50.00", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onNodeWithText("10% Propina legal", useUnmergedTree = true).performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("RD$55.00", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onNodeWithText("Opciones", useUnmergedTree = true).assertExists()
    }

}
