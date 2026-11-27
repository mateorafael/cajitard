package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.data.Category
import com.listo.pos.data.CatalogImport
import com.listo.pos.data.scalarLong
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** "Importar productos": catalog bundle (.zip with catalog.json + fotos), safe to run twice, never touches sales. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class CatalogImportTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens"
    private val real = File("/workspace/malanoche/malanocheno-catalogo.zip")
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    @org.junit.Before fun freshGraph() { Graph::class.java.getDeclaredField("g").apply { isAccessible = true }.set(null, null) }
    private fun idle() { repeat(15) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }; rule.waitForIdle() }
    private fun until(what: String, ok: () -> Boolean) { repeat(400) { if (ok()) return; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }; fail("timeout: $what") }
    @Composable private fun Router(v: AppVm) = ListoTheme { when (val s = v.screen) {
        Screen.Pos -> PosScreen(v); Screen.Catalog -> CatalogScreen(v); Screen.Cash -> CashScreen(v, poll = false); Screen.Taxes -> TaxesScreen(v); is Screen.EditItem -> EditItemScreen(v, s.id, s.folder); else -> PosScreen(v) } }

    private fun bundle(json: String, files: Map<String, ByteArray> = emptyMap()): ByteArray = ByteArrayOutputStream().also { bo ->
        ZipOutputStream(bo).use { z -> z.putNextEntry(ZipEntry("catalog.json")); z.write(json.toByteArray()); z.closeEntry()
            files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } } }.toByteArray()

    @Test fun twice_no_duplicates_reuses_folder_by_name_and_keeps_sales() {
        val g = Graph.get(app); g.catalog.loadDemo()
        g.catalog.upsertCategory(Category("mine", "bebidas frías", null, null, 9))
        val json = """{"format":"cajitard-catalog","folders":[{"key":"b","name":"Bebidas Frías","art":"drinks"},{"key":"n","name":"Nuevos"}],
            "products":[{"sku":"X-1","name":"Jugo","folder":"b","priceMinor":11800,"priceIncludesTax":true,"photo":"fotos/a.jpg","description":"Natural"},
                        {"sku":"X-2","name":"Té","folder":"n","priceMinor":5000}]}"""
        val img = File(app.filesDir, "img")
        val r1 = CatalogImport.importZip(bundle(json, mapOf("fotos/a.jpg" to byteArrayOf(1, 2, 3))).inputStream(), g.db, g.catalog, img)
        assertEquals(2, r1.added); assertEquals(1, r1.foldersNew); assertEquals(1, r1.photos)
        val r2 = CatalogImport.importZip(bundle(json, mapOf("fotos/a.jpg" to byteArrayOf(1, 2, 3))).inputStream(), g.db, g.catalog, img)
        assertEquals(0, r2.added); assertEquals(2, r2.updated); assertEquals(0, r2.foldersNew)
        assertEquals(8L, g.db.scalarLong("SELECT COUNT(*) FROM items"))
        assertEquals(1L, g.db.scalarLong("SELECT COUNT(*) FROM categories WHERE name='Nuevos'"))
        val jugo = g.catalog.items().first { it.name == "Jugo" }
        assertEquals("mine", jugo.categoryId); assertEquals("Natural", jugo.description); assertTrue(File(jugo.image!!).exists())
        assertEquals(1, img.listFiles()!!.count { it.name.startsWith(jugo.id) })
        // re-import with a corrected price updates the existing product by SKU (no duplicate)
        val fixed = json.replace("\"priceMinor\":11800,\"priceIncludesTax\":true", "\"priceMinor\":10000,\"priceIncludesTax\":false")
        val r3 = CatalogImport.importZip(bundle(fixed, mapOf("fotos/a.jpg" to byteArrayOf(1, 2, 3))).inputStream(), g.db, g.catalog, img)
        assertEquals(0, r3.added); assertEquals(2, r3.updated); assertEquals(8L, g.db.scalarLong("SELECT COUNT(*) FROM items"))
        val jugo2 = g.catalog.items().first { it.name == "Jugo" }
        assertEquals(jugo.id, jugo2.id); assertEquals(10000L, jugo2.priceMinor); assertFalse(jugo2.priceIncludesTax)
    }

    @Test fun bad_bundle_changes_nothing() {
        val g = Graph.get(app)
        val json = """{"format":"cajitard-catalog","folders":[{"key":"b","name":"B"}],"products":[{"sku":"Y","name":"Y","folder":"b","priceMinor":1,"photo":"fotos/missing.jpg"}]}"""
        assertThrows(CatalogImport.BadBundle::class.java) { CatalogImport.importZip(bundle(json).inputStream(), g.db, g.catalog, File(app.filesDir, "img")) }
        assertEquals(0L, g.db.scalarLong("SELECT COUNT(*) FROM items")); assertEquals(0L, g.db.scalarLong("SELECT COUNT(*) FROM categories"))
    }

    /** The real Mala Noche No! bundle, dropped in the import folder like adb push does. */
    @Test fun mala_noche_bundle_from_import_folder() {
        org.junit.Assume.assumeTrue(real.exists())
        val dir = app.getExternalFilesDir("import")!!.apply { mkdirs() }
        real.copyTo(File(dir, real.name), overwrite = true)
        val v = AppVm(app); until("import") { v.g != null && v.catalog.items.size == 44 && !v.importing }
        val g = v.g!!
        assertEquals(listOf("De la casa", "Clásicos", "Sangrías", "Martinis", "Tónicas", "Mojitos", "Frozen", "Sin alcohol"), v.catalog.categories.map { it.name })
        assertEquals(setOf("Fresa virgen", "Limonada virgen", "Chinola virgen", "Piña virgen"),
            v.catalog.items.filter { it.categoryId == v.catalog.categories.first { c -> c.name == "Sin alcohol" }.id }.map { it.name }.toSet())
        assertTrue(v.catalog.items.all { it.image != null && File(it.image!!).exists() && !it.priceIncludesTax })
        // menu prices are before ITBIS; the 18% goes on top at checkout
        assertEquals(34, v.catalog.items.count { it.priceMinor == 30000L }); assertEquals(6, v.catalog.items.count { it.priceMinor == 35000L }); assertEquals(4, v.catalog.items.count { it.priceMinor == 25000L })
        val frozen = v.catalog.categories.first { it.name == "Frozen" }.id
        assertEquals(7, v.catalog.items.count { it.categoryId == frozen }); assertTrue(v.catalog.items.filter { it.categoryId == frozen }.all { it.priceMinor == 30000L })
        assertTrue(File(dir, real.name + ".importado").exists()); assertFalse(File(dir, real.name).exists())
        assertEquals(44L, g.db.scalarLong("SELECT COUNT(DISTINCT sku) FROM items WHERE sku LIKE 'MNN-%'"))
        rule.setContent { Router(v) }; idle()
        rule.onRoot().captureRoboImage("$out/import-carpetas.png")
        v.selectedCat = v.catalog.categories.first { it.name == "De la casa" }.id; idle()
        rule.onRoot().captureRoboImage("$out/import-de-la-casa.png")
        v.selectedCat = v.catalog.categories.first { it.name == "Frozen" }.id; idle()
        rule.onRoot().captureRoboImage("$out/import-frozen.png")
        v.selectedCat = v.catalog.categories.first { it.name == "Sin alcohol" }.id; idle()
        rule.onRoot().captureRoboImage("$out/import-sin-alcohol.png")
        v.go(Screen.EditItem(v.catalog.items.first { it.name == "GP Honey" }.id)); idle(); idle()
        rule.onRoot().captureRoboImage("$out/import-editar.png")
        // propina legal on: cart, cobro and cuadre
        v.home(); v.setTip(true); v.selectedCat = v.catalog.categories.first { it.name == "De la casa" }.id
        v.addItem(v.catalog.items.first { it.name == "GP Honey" }); v.addItem(v.catalog.items.first { it.name == "Paloma Fizz" })
        v.cart.forEach { v.setLineTax(it.key, com.listo.pos.core.TaxClass.ITBIS_STANDARD) }; idle()
        assertEquals(3000L + 3500L, v.totals.tipMinor); assertEquals(35400L + 41300L + 6500L, v.totals.totalMinor)
        rule.onNodeWithText("10% Propina legal", useUnmergedTree = true).assertExists()
        rule.onRoot().captureRoboImage("$out/propina-carrito.png")
        val t = v.totals
        g.sales.checkout(com.listo.pos.data.CheckoutRequest("tip-1", t, listOf(com.listo.pos.data.PaymentIn("CASH", t.totalMinor)), null, null))
        v.clearCart()
        // para llevar: this one sale goes without propina, the next one charges it again
        v.home(); v.selectedCat = v.catalog.categories.first { it.name == "De la casa" }.id
        v.addItem(v.catalog.items.first { it.name == "GP Honey" }); v.setLineTax(v.cart.single().key, com.listo.pos.core.TaxClass.ITBIS_STANDARD); idle()
        assertEquals(30000L, v.totals.taxableMinor); assertEquals(5400L, v.totals.itbisMinor); assertEquals(3000L, v.totals.tipMinor); assertEquals(38400L, v.totals.totalMinor)
        rule.onNodeWithText("Subtotal (sin ITBIS)", useUnmergedTree = true).assertExists(); rule.onNodeWithText("+RD$54.00", useUnmergedTree = true).assertExists()
        rule.onRoot().captureRoboImage("$out/precio-sin-itbis-1-trago.png")
        // per-line Exento and propina off: the total changes right away
        v.setLineTax(v.cart.single().key, com.listo.pos.core.TaxClass.ITBIS_EXEMPT); idle()
        assertEquals(0L, v.totals.itbisMinor); assertEquals(30000L, v.totals.exemptMinor); assertEquals(33000L, v.totals.totalMinor)
        rule.onAllNodesWithText("Exento", useUnmergedTree = true).onFirst().assertExists()
        v.setTip(false); idle()
        assertEquals(30000L, v.totals.totalMinor)
        rule.onRoot().captureRoboImage("$out/toggles-itbis-propina-apagados.png")
        v.setLineTax(v.cart.single().key, com.listo.pos.core.TaxClass.ITBIS_STANDARD); idle()
        assertEquals(0L, v.totals.tipMinor); assertEquals(35400L, v.totals.totalMinor); assertEquals(5400L, v.totals.itbisMinor)
        rule.onRoot().captureRoboImage("$out/propina-para-llevar.png")
        val t2 = v.totals
        val togo = g.sales.checkout(com.listo.pos.data.CheckoutRequest("tip-2", t2, listOf(com.listo.pos.data.PaymentIn("CASH", t2.totalMinor)), null, null))
        val sold = g.sales.sale(togo)!!
        assertEquals(0L, (sold["tip_minor"] as Number).toLong()); assertEquals(35400L, (sold["total_minor"] as Number).toLong())
        v.clearCart(); assertEquals(false, v.tipWaived); v.setTip(true)
        v.addItem(v.catalog.items.first { it.name == "GP Honey" }); idle(); assertEquals(3000L, v.totals.tipMinor); v.clearCart()
        v.go(Screen.Cash); idle(); idle()
        rule.onAllNodesWithText("Propina del día", useUnmergedTree = true).onFirst().assertExists()
        rule.onRoot().captureRoboImage("$out/propina-cuadre.png")
        v.go(Screen.Taxes); idle()
        rule.onRoot().captureRoboImage("$out/propina-ajuste.png")
    }
}
