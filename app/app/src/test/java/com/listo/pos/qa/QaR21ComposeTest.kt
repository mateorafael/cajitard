package com.listo.pos.qa

import com.listo.pos.loadDemo
import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.Graph
import com.listo.pos.data.SettingsRepo
import com.listo.pos.sub.SubStore
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 0.9.21 on screen: 3 switches in the cart, Suscripción only monthly, RNC locked to the DGII setup, Dividir pago starting with Tarjeta. Shots in screens/qa/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class QaR21ComposeTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens/qa".also { java.io.File(it).mkdirs() }
    private val NOW = 1_800_000_000_000L; private val D = 86_400_000L
    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun settle() { rule.waitForIdle(); repeat(10) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(40) }; rule.waitForIdle() }
    private fun item(vm: AppVm, n: String) = vm.catalog.items.first { it.name == n }
    private fun json(state: String) =
        """{"rnc":"131234567","name":"Colmado La Esquina SRL","state":"$state","period_end":null,"grace_ends":${NOW + 3 * D},"cancel_at_period_end":false,"can_manage":false,"enforce":true,"payments_available":true,"grace_days":5,"offline_days":7,""" +
        """"prices":{"currency":"dop","monthly":{"amount_cents":100000},"annual":{"amount_cents":1000000}}}"""
    private fun sub(vm: AppVm, state: String) {
        val j = json(state); vm.clock = { NOW }
        val st = SubStore(vm.g!!.settings); st.saveOk(j, NOW - 3_600_000); st.touch(NOW); st.saveManual("131234567", "Colmado La Esquina SRL"); vm.subSnap = st.load()
        vm.subClientFactory = { com.listo.pos.sub.SubClient("https://relay.test", object : com.listo.pos.sub.SubProof { override fun token(rnc: String) = "$rnc.x"; override fun certDerB64(): String? = null; override fun sign(msg: ByteArray): ByteArray? = null }) { _, _, _, _ -> j } }
    }

    @Test fun c01_cart_has_per_line_rates_and_global_propina() {
        val vm = vm(); vm.addItem(item(vm, "Café")); vm.addItem(item(vm, "Empanada"))
        rule.setContent { ListoTheme { PosScreen(vm) } }; settle()
        rule.onNodeWithText("Elige 18%, 16% o Exento en cada producto", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("18%", useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithText("16%", useUnmergedTree = true).onFirst().assertExists()
        rule.onAllNodesWithText("Exento", useUnmergedTree = true).onFirst().assertExists()
        rule.onNodeWithText("10% Propina legal", useUnmergedTree = true).assertExists()
        assertFalse(vm.canCharge)
        vm.cart.forEach { vm.setLineTax(it.key, com.listo.pos.core.TaxClass.ITBIS_REDUCED) }; settle()
        val base = vm.totals.netBeforeItbisMinor
        assertTrue(vm.canCharge)
        rule.onAllNodesWithText(com.listo.pos.core.Money.formatRd(base + com.listo.pos.core.Money.pct(base, 1600)), substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onRoot().captureRoboImage("$out/cobro-3-interruptores-16.png")
        vm.cart.forEach { vm.setLineTax(it.key, com.listo.pos.core.TaxClass.ITBIS_STANDARD) }; settle()
        rule.onRoot().captureRoboImage("$out/cobro-3-interruptores.png")
    }
    @Test fun c02_subscription_is_monthly_only() {
        val vm = vm(); sub(vm, "none")
        rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; settle()
        rule.onNodeWithTag("sub_subscribe").assertExists()
        rule.onAllNodesWithText("Anual", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("al año", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("RD$1,000.00 al mes", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onNodeWithTag("sub_subscribe").performScrollTo(); settle()
        rule.onRoot().captureRoboImage("$out/suscripcion-solo-mensual.png")
    }
    @Test fun c03_wizard_rnc_is_locked_to_the_dgii_setup() {
        val vm = vm(); vm.clock = { NOW }; vm.subClientFactory = { throw java.io.IOException("offline") }
        vm.g!!.settings.saveBusiness(SettingsRepo.Business("Colmado Ejemplo SRL", "Colmado Ejemplo", "131000002", "Calle 1", null, "TESTECF"))
        vm.go(Screen.SubWizard)
        rule.setContent { ListoTheme { SubWizardScreen(vm) } }; settle()
        rule.onNodeWithTag("sub_wz_next").performClick(); settle()
        rule.onNodeWithTag("sub_wz_rnc_locked").assertExists()
        rule.onNodeWithTag("sub_wz_rnc").assertDoesNotExist()
        rule.onNodeWithText("131000002", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Es el RNC de tu configuración DGII", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("sub_wz_next").assertIsEnabled()
        rule.onRoot().captureRoboImage("$out/suscripcion-paso2-rnc-dgii.png")
    }
    @Test fun c04_split_pay_starting_with_card() {
        val vm = vm(); vm.addItem(item(vm, "Café")); vm.setLineTax(vm.cart.single().key, com.listo.pos.core.TaxClass.ITBIS_STANDARD)    // RD$59.00
        rule.setContent { ListoTheme { CheckoutScreen(vm) } }; settle()
        rule.onNodeWithContentDescription("Tarjeta").performClick(); settle()
        rule.onNode(hasClickAction() and hasText("Más opciones")).performScrollTo().performClick(); settle()
        rule.onNode(hasSetTextAction() and hasText("Monto de esta parte")).performScrollTo().performTextInput("20"); settle()
        rule.onNode(hasClickAction() and hasText("Pagar una parte con este método")).performScrollTo().performClick(); settle()
        rule.onNodeWithText("Pagos", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("RD$39.00", substring = true, useUnmergedTree = true).onFirst().assertExists()   // what is left
    }
}
