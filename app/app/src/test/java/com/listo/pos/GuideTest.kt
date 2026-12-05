package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.listo.pos.ui.*
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Ayuda con configuración": bundled offline PDF guide + PdfRenderer viewer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h640dp-xhdpi")
class GuideTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    @org.junit.Before fun freshGraph() { Graph::class.java.getDeclaredField("g").apply { isAccessible = true }.set(null, null) }
    private fun idle() { repeat(15) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }; rule.waitForIdle() }

    @Test fun bundled_pdf_and_index_are_valid() {
        val head = app.assets.open(GuideAssets.PDF).use { it.readNBytes(5) }.toString(Charsets.US_ASCII)
        assertEquals("%PDF-", head)
        val toc = GuideAssets.index(app)
        assertTrue("toc too short: $toc", toc.size >= 8)
        assertEquals(1, toc.first().first)
        assertTrue("pages must not go backwards", toc.zipWithNext().all { (a, b) -> b.first >= a.first })
        assertTrue(toc.any { it.second.contains("certificado", true) })
    }

    @Test fun parse_index_skips_garbage() {
        assertEquals(listOf(1 to "Inicio", 3 to "DGII"), GuideAssets.parseIndex("1\tInicio\nx\tmal\n0\tcero\n3\t DGII \n\n5\t"))
    }

    private val fake = object : GuidePages {
        override val count = 75
        override fun render(i: Int, widthPx: Int) = android.graphics.Bitmap.createBitmap(200, 283, android.graphics.Bitmap.Config.ARGB_8888)
        override fun close() {}
    }

    @Test fun menu_tile_opens_viewer_with_page_navigation() {
        val v = AppVm(app)
        rule.setContent { ListoTheme { when (v.screen) { Screen.Guide -> GuideScreen(v) { fake }; else -> MenuScreen(v) } } }; idle()
        rule.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).performScrollToIndex(12)   // the 13th tile (menu grew by Suscripción)
        idle(); rule.onNodeWithContentDescription("Ayuda con configuración").performScrollTo().performClick(); idle()
        assertEquals(Screen.Guide, v.screen)
        rule.onNodeWithTag("guide_indicator").assertTextEquals("Página 1 de 75")
        rule.onNodeWithText("Anterior", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Siguiente", substring = true).performClick(); idle()
        rule.onNodeWithTag("guide_indicator").assertTextEquals("Página 2 de 75")
        rule.onNodeWithTag("guide_page").performTouchInput { doubleClick() }; idle()
        rule.onNodeWithTag("guide_page").performTouchInput { pinch(center - Offset(50f, 0f), center + Offset(50f, 0f), center - Offset(200f, 0f), center + Offset(200f, 0f)) }; idle()
        rule.onNodeWithText("Anterior", substring = true).performClick(); idle()
        rule.onNodeWithTag("guide_indicator").assertTextEquals("Página 1 de 75")
        rule.onNodeWithText("Contenido").performClick(); idle()
        rule.onAllNodesWithText("certificado", substring = true, ignoreCase = true).onFirst().assertExists()
        rule.onNodeWithText("Etapa 7", substring = true).performScrollTo().performClick(); idle()
        val p7 = GuideAssets.index(app).first { it.second.startsWith("Etapa 7") }.first
        rule.onNodeWithTag("guide_indicator").assertTextEquals("Página $p7 de 75")
    }
}
