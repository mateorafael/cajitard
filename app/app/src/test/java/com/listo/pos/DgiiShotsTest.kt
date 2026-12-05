package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import com.listo.pos.ui.WizStep
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.data.SettingsRepo
import com.listo.pos.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real screenshots of every DGII wizard step for the owner guide (merged into docs/guia-listo-pos.pdf). Example data only. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h900dp-xhdpi")
class DgiiShotsTest {
    @get:Rule val rule = createComposeRule()
    @org.junit.Before fun freshGraph() { Graph::class.java.getDeclaredField("g").apply { isAccessible = true }.set(null, null) }
    private val out = "/workspace/listo-pos/screens/dgii"
    private fun idle() { repeat(25) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) }; rule.waitForIdle() }
    private fun vm(setup: (Graph) -> Unit = {}): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val g = Graph.get(app); setup(g)
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.setup != null) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun biz(g: Graph) = g.settings.saveBusiness(SettingsRepo.Business("Colmado Ejemplo SRL", "Colmado Ejemplo", "131000002", "Calle Ejemplo 1", "8090000000", "TESTECF"))
    private fun shot(name: String, step: Int, setup: (Graph) -> Unit = {}, act: () -> Unit = {}) {
        val v = vm(setup); rule.setContent { ListoTheme { DgiiWizardScreen(v, step) } }; idle(); act(); idle()
        rule.onRoot().captureRoboImage("$out/$name.png")
    }
    @Test fun m_menu() { val v = vm(::biz); rule.setContent { ListoTheme { MenuScreen(v) } }; idle(); rule.onRoot().captureRoboImage("$out/m-menu.png") }
    @Test fun s00() = shot("00-hola", 0)
    @Test fun s01() = shot("01-nombre", 1, ::biz)
    @Test fun s02() = shot("02-rnc", 2, ::biz)
    @Test fun s02b_bad() = shot("02b-rnc-error", 2) { rule.onNodeWithText("RNC / Cédula").performTextInput("1234") }
    @Test fun s02c_help() = shot("02c-que-es-esto", 2, ::biz) { rule.onNodeWithContentDescription("wz_help").performClick() }
    @Test fun s03() = shot("03-contacto", 3, ::biz)
    @Test fun s04() = shot("04-itbis", 4, ::biz)
    @Test fun s05() = shot("05-firma", 5, ::biz)
    @Test fun s06() = shot("06-archivo", 6, ::biz)
    @Test fun s06b_provider() = shot("06b-proveedor", 6, { biz(it); it.settings.set("dgii.mode", "PROVIDER") })
    @Test fun s07() = shot("07-clave", 7, ::biz)
    @Test fun s08() = shot("08-numeros", 8, ::biz)
    @Test fun s09() = shot("09-ambiente", 9, ::biz)
    /** A DGII that answers (the guide shows a successful test, like a real configured install). */
    private val okDgii = object : com.listo.pos.ecf.FiscalTransport {
        override val label = "DGII directo"
        override fun submit(kind: String, fileName: String, xml: String) = com.listo.pos.ecf.SubmitResult.Received("T-1")
        override fun status(trackId: String) = com.listo.pos.ecf.StatusResult.Accepted
        override fun testConnection() = com.listo.pos.ecf.TestResult(true, listOf("reach_dgii" to true, "auth" to true), "HTTP=200")
    }
    @org.junit.After fun noFakeDgii() { Graph.transportForTests = null }
    @Test fun s10() { Graph.transportForTests = okDgii
        shot("11-probar", WizStep.PRUEBA.ordinal, { biz(it); it.settings.set("dgii.mode", "DIRECT") }) { rule.onNodeWithText("📡 Probar conexión").performClick(); Thread.sleep(300) } }
    @Test fun s11() = shot("12-todo-listo", WizStep.LISTO.ordinal, ::biz)
    @Test fun s09b() = shot("10-recibir", WizStep.RECIBIR.ordinal, ::biz)
    @Test fun recibidas_setup() {
        val v = vm(::biz)
        rule.setContent { ListoTheme { RecibidasScreen(v) } }
        idle()
        rule.onAllNodesWithText("Configurar Cloudflare", substring = true, useUnmergedTree = true).onFirst().assertExists()
        rule.onRoot().captureRoboImage("$out/recibidas.png")
    }
}
