package com.listo.pos.qa

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.Graph
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 0.9.22 on screen: empty home without "Cargar ejemplos", DGII step 1 without "Modo demostración". Shots in screens/qa/. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class QaR22ComposeTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens/qa".also { java.io.File(it).mkdirs() }
    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app)
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.setup != null) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun settle() { rule.waitForIdle(); repeat(10) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(40) }; rule.waitForIdle() }

    @Test fun e01_empty_home_has_no_load_examples() {
        val vm = vm(); assertTrue(vm.catalog.items.isEmpty())
        rule.setContent { ListoTheme { PosScreen(vm) } }; settle()
        rule.onNodeWithText("Agrega tu primer producto", useUnmergedTree = true).assertExists()
        rule.onAllNodesWithText("Cargar ejemplos", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onRoot().captureRoboImage("$out/inicio-vacio-sin-ejemplos.png")
    }
    @Test fun e02_dgii_step_1_has_no_demo_mode() {
        val vm = vm()
        rule.setContent { ListoTheme { DgiiWizardScreen(vm, 0) } }; settle()
        rule.onAllNodesWithText("demostración", substring = true, ignoreCase = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onAllNodesWithText("Demo", substring = true, useUnmergedTree = true).assertCountEquals(0)
        rule.onRoot().captureRoboImage("$out/dgii-paso1-sin-demostracion.png")
    }
}
