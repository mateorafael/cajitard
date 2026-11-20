package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.data.Item
import com.listo.pos.data.scalarLong
import com.listo.pos.ui.*
import com.listo.pos.core.TaxClass
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** v8: folders ("tipos de producto"), "+" chooser, simple taxes, invisible cash session. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class V8Test {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens"
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    /** Graph is a process singleton; give every test its own fresh database. */
    @org.junit.Before fun freshGraph() { Graph::class.java.getDeclaredField("g").apply { isAccessible = true }.set(null, null) }
    private fun idle() { repeat(15) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }; rule.waitForIdle() }
    private fun until(what: String, ok: () -> Boolean) { repeat(250) { if (ok()) return; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }; fail("timeout: $what") }
    private fun vm(demo: Boolean): AppVm {
        if (demo) Graph.get(app).let { g -> g.catalog.loadDemo()
            g.catalog.upsertItem(Item("loose-hielo", null, "Funda de hielo", null, "PRODUCT", "UND", 5000, true, null, TaxClass.ITBIS_STANDARD, false, 0, null, null)) }
        val vm = AppVm(app); until("vm") { vm.g != null && (!demo || vm.catalog.items.size == 7) }; return vm
    }
    /** Same routing as MainActivity for the screens these tests touch. */
    @Composable private fun Router(v: AppVm) = ListoTheme { when (val s = v.screen) {
        Screen.Pos -> PosScreen(v); Screen.Menu -> MenuScreen(v); Screen.Taxes -> TaxesScreen(v); Screen.Catalog -> CatalogScreen(v)
        is Screen.EditItem -> EditItemScreen(v, s.id, s.folder); is Screen.EditFolder -> EditFolderScreen(v, s.id); else -> PosScreen(v) } }

    @Test fun empty_state_two_buttons() {
        val v = vm(false); rule.setContent { Router(v) }; idle()
        rule.onNodeWithContentDescription("Agrega tu primer producto").assertExists()
        rule.onNodeWithContentDescription("Agrega tu primer tipo de producto").assertExists()
        rule.onNodeWithText("CajitaRD").assertDoesNotExist(); rule.onNodeWithText("Toca para vender").assertDoesNotExist()
        rule.onRoot().captureRoboImage("$out/v8-inicio-vacio.png")
    }

    @Test fun cash_session_opens_by_itself() {
        val v = vm(false); until("cash") { v.g!!.cash.current() != null }
        assertEquals(0L, v.g!!.db.scalarLong("SELECT opening_float_minor FROM cash_sessions"))
    }

    @Test fun top_level_shows_folders_and_loose_items_then_folder_navigation() {
        val v = vm(true); rule.setContent { Router(v) }; idle()
        rule.onAllNodesWithText("Bebidas", useUnmergedTree = true).onFirst().assertExists()
        rule.onNodeWithText("Funda de hielo", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Refresco", useUnmergedTree = true).assertDoesNotExist()      // lives inside Bebidas
        rule.onRoot().captureRoboImage("$out/v8-inicio-carpetas.png")
        rule.onAllNodes(hasContentDescription("Bebidas", substring = true)).onFirst().performClick(); idle()
        val bebidas = v.catalog.categories.first { it.name == "Bebidas" }.id
        assertEquals(bebidas, v.selectedCat)
        rule.onNodeWithText("Refresco", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Funda de hielo", useUnmergedTree = true).assertDoesNotExist()
        rule.onAllNodesWithText("Agregar producto aquí", useUnmergedTree = true).onFirst().assertExists()
        rule.onRoot().captureRoboImage("$out/v8-carpeta.png")
        rule.onNodeWithContentDescription("Volver").performClick(); idle()
        assertNull(v.selectedCat); rule.onNodeWithText("Funda de hielo", useUnmergedTree = true).assertExists()
    }

    @Test fun add_product_inside_folder_gets_that_tipo() {
        val v = vm(true); val comida = v.catalog.categories.first { it.name == "Comida" }.id
        v.selectedCat = comida; rule.setContent { Router(v) }; idle()
        rule.onAllNodes(hasContentDescription("Agregar producto aquí")).onFirst().performClick(); idle()
        assertEquals(Screen.EditItem(null, comida), v.screen)
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("Pastelito"); rule.onAllNodes(hasSetTextAction())[1].performTextInput("35"); idle()
        rule.onNodeWithContentDescription("Guardar").performScrollTo().performClick(); idle()
        until("saved") { v.catalog.items.any { it.name == "Pastelito" } }
        val it = v.catalog.items.first { it.name == "Pastelito" }
        assertEquals(comida, it.categoryId); assertEquals(3500L, it.priceMinor); assertFalse(it.priceIncludesTax); assertEquals(TaxClass.ITBIS_STANDARD, it.taxClass)
        assertEquals(Screen.Pos, v.screen)
    }

    @Test fun plus_chooser_and_new_folder() {
        val v = vm(true); rule.setContent { Router(v) }; idle()
        rule.onNodeWithContentDescription("Agregar").performClick(); idle()
        rule.onNodeWithText("¿Qué quieres agregar?").assertExists()
        rule.onRoot().captureRoboImage("$out/v8-mas-elegir.png")
        rule.onNodeWithContentDescription("Agregar tipo de producto").performClick(); idle()
        assertEquals(Screen.EditFolder(null), v.screen)
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("Limpieza"); idle()
        rule.onNodeWithContentDescription("Crear y abrir").performScrollTo().performClick(); idle()
        until("folder") { v.catalog.categories.any { it.name == "Limpieza" } && v.selectedCat == v.catalog.categories.first { it.name == "Limpieza" }.id }
        // inside a folder "+" goes straight to a new product in it
        idle(); rule.onAllNodes(hasContentDescription("Agregar producto aquí")).onFirst().performClick(); idle()
        assertEquals(Screen.EditItem(null, v.selectedCat), v.screen)
    }

    @Test fun deleting_folder_keeps_products() {
        val v = vm(true); val g = v.g!!; val bebidas = v.catalog.categories.first { it.name == "Bebidas" }.id
        v.deleteFolder(bebidas); until("reload") { v.catalog.categories.none { it.id == bebidas } }
        assertEquals(7, v.catalog.items.size); assertTrue(v.looseItems().any { it.name == "Refresco" })
        assertEquals(0L, g.db.scalarLong("SELECT COUNT(*) FROM items WHERE category_id=?", bebidas))
    }

    @Test fun menu_and_taxes_screens() {
        val v = vm(true); v.go(Screen.Menu); rule.setContent { Router(v) }; idle()
        rule.onNodeWithText("Vender").assertDoesNotExist(); rule.onNodeWithText("Opciones de producto").assertDoesNotExist()
        rule.onNodeWithText("Editar productos").assertExists(); rule.onNodeWithText("Cuadre de caja").assertExists()
        rule.onRoot().captureRoboImage("$out/v8-menu.png")
        v.go(Screen.Taxes); idle()
        rule.onNodeWithText("Precios sin ITBIS").assertExists()   // prices are without ITBIS; the 18% switch at checkout adds it
        rule.onNodeWithText("Cambiar tasa", substring = true).assertDoesNotExist()
        rule.onRoot().captureRoboImage("$out/v8-impuestos.png")
    }
}
