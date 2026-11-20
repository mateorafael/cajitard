package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.*
import org.junit.Assert.*
import org.robolectric.RuntimeEnvironment
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.sub.SubStore
import com.listo.pos.sub.SubView
import com.listo.pos.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Screens for the Suscripción feature (written to /workspace/listo-pos/screens/). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class SubScreenshotTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens"
    private val D = 86_400_000L
    private val NOW = 1_800_000_000_000L

    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    /** What the relay would answer (the screen refreshes on open, so the fake relay answers the same thing). */
    private fun v(state: String, periodEnd: Long?, grace: Long?, pay: Boolean = true, manage: Boolean = false, cancel: Boolean = false) =
        """{"rnc":"131234567","name":"Colmado La Esquina SRL","state":"$state","period_end":${periodEnd ?: "null"},"grace_ends":${grace ?: "null"},"cancel_at_period_end":$cancel,"can_manage":$manage,"enforce":true,"payments_available":$pay,"grace_days":5,"offline_days":7,""" +
        """"prices":{"currency":"dop","monthly":{"amount_cents":100000},"annual":{"amount_cents":1000000}}}"""
    private fun set(vm: AppVm, json: String, now: Long = NOW) {
        vm.clock = { now }
        val st = SubStore(vm.g!!.settings); st.saveOk(json, now - 3_600_000); st.touch(now); st.saveManual("131234567", "Colmado La Esquina SRL"); vm.subSnap = st.load()
        vm.subClientFactory = { com.listo.pos.sub.SubClient("https://relay.test", object : com.listo.pos.sub.SubProof { override fun token(rnc: String) = "$rnc.x"; override fun certDerB64(): String? = null; override fun sign(msg: ByteArray): ByteArray? = null }) { _, _, _, _ -> json } }
    }
    private fun settle() { rule.waitForIdle(); repeat(10) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(40) }; rule.waitForIdle() }
    private fun fill(vm: AppVm) { val it = vm.catalog.items.associateBy { it.name }; vm.addItem(it.getValue("Café")); vm.addItem(it.getValue("Empanada")) }

    @Test fun s1_menu_tile_with_badge() { val vm = vm(); set(vm, v("expired", NOW - 2 * D, NOW + 3 * D)); rule.setContent { ListoTheme { MenuScreen(vm) } }; settle(); rule.onNode(hasScrollToIndexAction()).performScrollToIndex(0); settle(); rule.onRoot().captureRoboImage("$out/sub-1-menu.png") }
    @Test fun s2_subscription_none() { val vm = vm(); set(vm, v("none", null, NOW + 365 * D, pay = false)); rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/sub-2-suscripcion-sin-pagar.png") }
    @Test fun s3_subscription_active() { val vm = vm(); set(vm, v("active", NOW + 21 * D, NOW + 26 * D, manage = true)); rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/sub-3-suscripcion-activa.png") }
    @Test fun s4_subscription_free() { val vm = vm(); set(vm, v("free", null, null)); rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/sub-4-gratis-para-siempre.png") }
    @Test fun s5_red_banner_on_sales_screen() { val vm = vm(); fill(vm); set(vm, v("expired", NOW - 2 * D, NOW + 3 * D)); rule.setContent { ListoTheme { PosScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/sub-5-banner-rojo-ventas.png") }
    @Test fun s6_red_banner_in_subscription() { val vm = vm(); set(vm, v("past_due", null, NOW + 3 * D + 3_600_000)); rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/sub-6-banner-rojo-suscripcion.png") }
    @Test fun s7_launch_prompt() { val vm = vm(); set(vm, v("expired", NOW - 4 * D, NOW + 1 * D)); vm.subLaunchPrompt = true; rule.setContent { ListoTheme { PosScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/sub-7-aviso-al-abrir.png") }
    @Test fun s8_block_screen_at_zero() { val vm = vm(); set(vm, v("expired", NOW - 6 * D, NOW - D)); rule.setContent { ListoTheme { SubBlockScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/sub-8-bloqueo-0-dias.png") }
    @Test fun s9_offline_block() { val vm = vm(); vm.clock = { NOW + 9 * D }; val st = SubStore(vm.g!!.settings); st.saveOk(v("active", NOW + 60 * D, NOW + 65 * D), NOW); st.touch(NOW + 9 * D); vm.subSnap = st.load(); rule.setContent { ListoTheme { SubBlockScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/sub-9-bloqueo-sin-internet.png") }
    /** First screen when no RNC is saved yet: RNC + name card, and the promo code right there (open, with a typed RNC and code). */
    @Test fun s0_no_rnc_with_code_card() { RuntimeEnvironment.setQualifiers("+w1024dp-h1100dp"); val vm = vm(); vm.clock = { NOW }; vm.subClientFactory = null; rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; settle()
        rule.onNodeWithTag("sub_code").assertExists(); rule.onNodeWithTag("sub_start").assertExists(); rule.onNodeWithText("Escribe tu RNC para empezar.", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Escribe el RNC de tu negocio", useUnmergedTree = true).assertDoesNotExist(); rule.onNodeWithTag("sub_code_rnc").assertDoesNotExist()
        rule.onRoot().captureRoboImage("$out/sub-0-sin-rnc-codigo.png")
        // typing a code with no RNC saved asks for RNC + name right inside the code card
        rule.onNodeWithTag("sub_code").performTextInput("RAFITE"); settle(); rule.onNodeWithTag("sub_code_rnc").assertExists(); rule.onNodeWithTag("sub_code_name").assertExists()
        rule.onRoot().captureRoboImage("$out/sub-0b-codigo-pide-rnc.png") }

    /** "Suscribirse" → Paso 1 (precio) → Paso 2 (negocio + RNC, saved) → Paso 3 (resumen) → Pagar con HandyPay (monthly checkout) → back to Suscripción. */
    @Test fun w_subscribe_wizard() { RuntimeEnvironment.setQualifiers("+w1024dp-h900dp"); val vm = vm(); vm.clock = { NOW }
        val calls = mutableListOf<Pair<String, String?>>()
        val status = """{"rnc":"131234567","name":"Colmado La Esquina SRL","state":"none","period_end":null,"grace_ends":null,"cancel_at_period_end":false,"can_manage":false,"enforce":true,"payments_available":true,"grace_days":5,"offline_days":7,"prices":{"currency":"dop","monthly":{"amount_cents":100000},"annual":{"amount_cents":1000000}}}"""
        vm.subClientFactory = { com.listo.pos.sub.SubClient("https://relay.test", object : com.listo.pos.sub.SubProof { override fun token(rnc: String) = "$rnc.x"; override fun certDerB64(): String? = null; override fun sign(msg: ByteArray): ByteArray? = null }) { _, u, b, _ ->
            calls += u to b; if (u.endsWith("/checkout")) """{"url":"https://checkout.handypay.test/s/abc"}""" else status } }
        vm.go(Screen.Subscription)
        rule.setContent { ListoTheme { when (vm.screen) { Screen.SubWizard -> SubWizardScreen(vm); else -> SubscriptionScreen(vm) } } }; settle()
        rule.onNodeWithTag("sub_start").performClick(); settle()
        assertEquals(Screen.SubWizard, vm.screen); rule.onNodeWithText("Paso 1 de 3", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("RD$1,000.00 al mes, ITBIS incluido", useUnmergedTree = true).assertExists()
        rule.onRoot().captureRoboImage("$out/sub-w1-lo-que-vas-a-pagar.png")
        rule.onNodeWithTag("sub_wz_next").performClick(); settle(); rule.onNodeWithText("Paso 2 de 3", useUnmergedTree = true).assertExists()
        rule.onNodeWithTag("sub_wz_name").performTextInput("Colmado La Esquina SRL"); rule.onNodeWithTag("sub_wz_rnc").performTextInput("131234567"); settle()
        rule.onRoot().captureRoboImage("$out/sub-w2-tu-negocio.png")
        rule.onNodeWithTag("sub_wz_next").performClick(); settle(); rule.onNodeWithText("Paso 3 de 3", useUnmergedTree = true).assertExists()
        assertEquals("131234567" to "Colmado La Esquina SRL", SubStore(vm.g!!.settings).manualRnc())   // saved exactly like the old Guardar
        rule.onRoot().captureRoboImage("$out/sub-w3-pagar.png")
        rule.onNodeWithTag("sub_wz_pay").performClick(); settle()
        val co = calls.last { it.first.endsWith("/checkout") }; assertTrue(co.second!!.contains("\"interval\":\"monthly\"")); assertTrue(co.second!!.contains("131234567"))
        assertTrue(vm.subPayPending); assertEquals(Screen.Subscription, vm.screen)
        // back arrow on step 2 goes to step 1, on step 1 leaves the wizard
        vm.go(Screen.SubWizard); settle(); rule.onNodeWithTag("sub_wz_next").performClick(); settle()
        rule.onNodeWithContentDescription("Atrás").performClick(); settle(); rule.onNodeWithText("Paso 1 de 3", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("Atrás").performClick(); settle(); assertEquals(Screen.Subscription, vm.screen)
    }

    /** Mis facturas: the compact folder row on Suscripción, then the list (one row per paid charge). */
    private fun invJson(): String { val d = 30L * D; val t0 = NOW - 70 * D
        fun row(n: Int, at: Long) = """{"id":"hp:$n","number":"CP-00000$n","paid_at":$at,"period_start":$at,"period_end":${at + d},"amount_cents":100000,"base_cents":84746,"itbis_cents":15254,"interval":"monthly"}"""
        return """{"invoices":[${row(1, t0)},${row(2, t0 + d)},${row(3, t0 + 2 * d)}]}""" }
    @Test fun m1_mis_facturas_folder_row() { val vm = vm(); set(vm, v("active", NOW + 21 * D, NOW + 26 * D, manage = true)); rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/misfacturas-1-carpeta.png") }
    @Test fun m2_mis_facturas_list() { val vm = vm(); set(vm, v("active", NOW + 21 * D, NOW + 26 * D, manage = true)); vm.subInvoices = com.listo.pos.sub.SubInvoices.parse(invJson())!!; vm.go(Screen.SubInvoices)
        rule.setContent { ListoTheme { SubInvoicesScreen(vm) } }; rule.waitForIdle(); rule.onRoot().captureRoboImage("$out/misfacturas-2-lista.png") }
    @Test fun m3_mis_facturas_empty() { val vm = vm(); set(vm, v("none", null, NOW + 365 * D)); vm.subClientFactory = { com.listo.pos.sub.SubClient("https://relay.test", object : com.listo.pos.sub.SubProof { override fun token(rnc: String) = "$rnc.x"; override fun certDerB64(): String? = null; override fun sign(msg: ByteArray): ByteArray? = null }, { _, _, _, _ -> """{"invoices":[]}""" }) }
        vm.go(Screen.SubInvoices); rule.setContent { ListoTheme { SubInvoicesScreen(vm) } }; settle(); rule.onRoot().captureRoboImage("$out/misfacturas-3-vacia.png") }
}
