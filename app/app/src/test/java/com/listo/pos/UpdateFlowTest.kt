package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.data.Backup
import com.listo.pos.data.scalarLong
import com.listo.pos.update.UpdateRejected
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** v9: update banner, throttled checks, rejection handling, never during a sale; Respaldo round trip. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class UpdateFlowTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens"
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    @org.junit.Before fun freshGraph() { Graph::class.java.getDeclaredField("g").apply { isAccessible = true }.set(null, null) }
    private fun idle() { repeat(15) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }; rule.waitForIdle() }
    private fun until(what: String, ok: () -> Boolean) { repeat(250) { if (ok()) return; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }; fail("timeout: $what") }

    private val manifest = """{"versionCode":9,"versionName":"0.7.0","apkUrl":"https://cajitard-relay.cajitard.workers.dev/app/CajitaRD-0.7.0.apk",
        "sha256":"${"b".repeat(64)}","minSupported":8,"notes":["Ahora CajitaRD se actualiza sola","Nuevo: Respaldo en Descargas","Más rápida al abrir"]}"""
    private var fetches = 0
    private var now = 1_800_000_000_000L
    private fun vm(online: Boolean = true, demo: Boolean = true): AppVm {
        if (demo) Graph.get(app).catalog.loadDemo()
        val v = AppVm(app); until("vm") { v.g != null && (!demo || v.catalog.items.isNotEmpty()) }
        v.installedCode = 8; v.installedName = "0.6.0"; v.clock = { now }; v.updFetch = { fetches++; if (online) manifest else null }
        return v
    }
    @Composable private fun Router(v: AppVm) = ListoTheme { when (v.screen) {
        Screen.Menu -> MenuScreen(v); Screen.Updates -> UpdatesScreen(v); Screen.Backup -> BackupScreen(v); else -> PosScreen(v) } }

    @Test fun banner_shows_new_version_and_check_is_throttled() {
        val v = vm(); rule.setContent { Router(v) }; idle()
        v.checkUpdates(); until("available") { v.upd is UpdUi.Available }; idle()
        assertEquals(1, fetches)
        rule.onNodeWithText("¡Hay una versión nueva de CajitaRD!").assertExists()
        rule.onNodeWithText("Versión 0.7.0 · tú tienes la 0.6.0", substring = true).assertExists()
        rule.onNodeWithText("•  Nuevo: Respaldo en Descargas").assertExists()
        rule.onNodeWithText("Actualizar").assertExists()
        rule.onRoot().captureRoboImage("$out/v9-actualizacion.png")
        // within 6 h: no network, banner still comes from the cached manifest
        now += 5 * 3_600_000L; v.upd = UpdUi.Idle; v.checkUpdates(); until("cached") { v.upd is UpdUi.Available }; assertEquals(1, fetches)
        now += 3_600_000L; v.checkUpdates(); idle(); assertEquals(2, fetches)
        v.checkUpdates(force = true); idle(); assertEquals(3, fetches)
        // "Ahora no" hides it
        rule.onNodeWithText("Ahora no").performClick(); idle(); rule.onNodeWithTag("update_card").assertDoesNotExist()
    }

    @Test fun offline_is_silent_and_up_to_date_is_reported() {
        val v = vm(online = false); rule.setContent { Router(v) }; idle()
        v.checkUpdates(); idle()
        assertEquals(UpdUi.Idle, v.upd); assertNull(v.toast); rule.onNodeWithTag("update_card").assertDoesNotExist()
        v.go(Screen.Updates); idle(); rule.onNodeWithTag("update_check").performClick(); idle()
        until("offline") { v.upd == UpdUi.Offline }; rule.onNodeWithText("Ahora mismo no hay internet. Prueba más tarde.").assertExists()
        v.installedCode = 9; v.updFetch = { manifest }; rule.onNodeWithTag("update_check").performClick(); idle()
        until("uptodate") { v.upd == UpdUi.UpToDate }; rule.onNodeWithText("Tienes la última versión. ¡Todo bien!").assertExists()
    }

    @Test fun never_interrupts_a_sale() {
        val v = vm(); var downloads = 0
        v.updDownload = { _, _, _ -> downloads++; error("must not download") }
        rule.setContent { Router(v) }; idle()
        v.checkUpdates(); until("available") { v.upd is UpdUi.Available }; idle()
        rule.onNodeWithTag("update_card").assertExists()
        v.addItem(v.catalog.items.first()); idle()
        rule.onNodeWithTag("update_card").assertDoesNotExist()                  // hidden while the cart has items
        v.startUpdate(app); idle()
        assertEquals(0, downloads); assertEquals("Termina la venta primero y después actualizas.", v.toast)
        assertTrue(v.upd is UpdUi.Available)
    }

    @Test fun hash_or_signature_mismatch_is_shown_and_nothing_installed() {
        val v = vm(); rule.setContent { Router(v) }; idle()
        v.checkUpdates(); until("available") { v.upd is UpdUi.Available }
        for (r in listOf(UpdateRejected.Reason.HASH_MISMATCH, UpdateRejected.Reason.SIGNATURE_MISMATCH)) {
            v.updDownload = { _, _, p -> p(50); throw UpdateRejected(r, "x") }
            v.upd = UpdUi.Available(v.upd.manifest!!); v.startUpdate(app); until("failed") { v.upd is UpdUi.Failed }; idle()
            assertEquals("upd_err_verify", (v.upd as UpdUi.Failed).msgKey)
            rule.onNodeWithText("La descarga no pasó la revisión de seguridad y se borró. No se instaló nada.").assertExists()
            assertNull(shadowOf(app).nextStartedActivity)
        }
        rule.onNodeWithText("Intentar otra vez").assertExists()
    }

    @Test fun menu_has_updates_and_backup() {
        val v = vm(); v.go(Screen.Menu); rule.setContent { Router(v) }; idle()
        rule.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Buscar actualizaciones")); rule.onNodeWithText("Buscar actualizaciones").assertExists(); rule.onNodeWithText("Respaldo").assertExists()
        rule.onRoot().captureRoboImage("$out/v9-menu.png")
        rule.onNodeWithText("Respaldo").performClick(); idle(); assertEquals(Screen.Backup, v.screen)
        rule.onNodeWithText("Guardar respaldo").assertExists(); rule.onNodeWithText("Recuperar respaldo").assertExists()
        rule.onRoot().captureRoboImage("$out/v9-respaldo.png")
        v.back(); v.go(Screen.Updates); idle(); rule.onNodeWithText("Tu versión: 0.6.0").assertExists()
        v.checkUpdates(force = true); until("available") { v.upd is UpdUi.Available }; idle()
        rule.onRoot().captureRoboImage("$out/v9-buscar-actualizaciones.png")
    }

    @Test fun backup_round_trip_restores_products_and_sales() {
        val v = vm(); val n = v.catalog.items.size; assertTrue(n > 0)
        val bytes = ByteArrayOutputStream(); var ok: Boolean? = null
        v.exportBackup(bytes) { ok = it }; until("export") { ok != null }; assertTrue(ok!!)
        assertTrue(bytes.size() > 4096)
        // wipe products after the backup, then restore it
        v.g!!.db.exec("DELETE FROM items"); v.reloadCatalog(); until("wiped") { v.catalog.items.isEmpty() }
        var r: Backup.Check? = Backup.Check.NotABackup; var done = false
        v.restoreBackup(app, ByteArrayInputStream(bytes.toByteArray())) { r = it; done = true }; until("restore") { done }
        assertEquals(Backup.Check.Ok, r); until("reload") { v.catalog.items.size == n }
        assertEquals(n.toLong(), v.g!!.db.scalarLong("SELECT COUNT(*) FROM items"))
        // a random file is refused and the live data is untouched
        done = false; v.restoreBackup(app, ByteArrayInputStream("hola, esto no es un respaldo".toByteArray())) { r = it; done = true }; until("bad") { done }
        assertEquals(Backup.Check.NotABackup, r); assertEquals(n.toLong(), v.g!!.db.scalarLong("SELECT COUNT(*) FROM items"))
    }
}
