package com.listo.pos.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/** Bundled, offline setup guide (assets/[GuideAssets.PDF]) shown with Android's PdfRenderer. */
object GuideAssets {
    const val PDF = "guia-listo-pos.pdf"
    const val INDEX = "guia-indice.tsv"

    /** Table of contents: lines "page<TAB>title" (page is 1-based). */
    fun parseIndex(text: String): List<Pair<Int, String>> = text.lineSequence().mapNotNull { l ->
        val p = l.split('\t', limit = 2); val n = p.getOrNull(0)?.trim()?.toIntOrNull()
        if (n == null || n < 1 || p.size < 2 || p[1].isBlank()) null else n to p[1].trim() }.toList()

    fun index(ctx: Context): List<Pair<Int, String>> =
        runCatching { ctx.assets.open(INDEX).bufferedReader().use { parseIndex(it.readText()) } }.getOrDefault(emptyList())

    /** PdfRenderer needs a seekable file, so the asset is copied to cache once per app version. */
    fun file(ctx: Context): File {
        val stamp = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val f = File(ctx.cacheDir, "guide-$stamp.pdf")
        if (!f.exists() || f.length() == 0L) ctx.assets.open(PDF).use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }
}

/** Page source for the viewer; the app uses [PdfPages], tests can inject a fake (Robolectric stubs PdfRenderer). */
interface GuidePages : AutoCloseable { val count: Int; fun render(i: Int, widthPx: Int): Bitmap }

class PdfPages(f: File) : GuidePages {
    private val fd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    private val r = PdfRenderer(fd)
    override val count get() = r.pageCount
    @Synchronized override fun render(i: Int, widthPx: Int): Bitmap = r.openPage(i).use { p ->
        val w = widthPx.coerceIn(400, 2000); val h = (w.toLong() * p.height / p.width).toInt()
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(AColor.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } }
    override fun close() { runCatching { r.close() }; runCatching { fd.close() } }
}

@Composable
fun GuideScreen(vm: AppVm, open: (Context) -> GuidePages = { PdfPages(GuideAssets.file(it)) }) {
    val t = vm.t; val ctx = LocalContext.current
    val doc = remember { runCatching { open(ctx) }.getOrNull() }
    DisposableEffect(doc) { onDispose { doc?.close() } }
    val toc = remember { GuideAssets.index(ctx) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var showToc by remember { mutableStateOf(false) }
    val count = doc?.count ?: 0
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("guide_title"), t("back"), vm::back) {
            if (toc.isNotEmpty()) OutlineBubble(if (showToc) t("guide_pages") else t("guide_toc")) { showToc = !showToc }
        }
        if (doc == null || count == 0) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { Para(t("guide_error"), C.Muted) }
            return@Column
        }
        if (showToc) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                toc.forEach { (p, title) -> OutlineBubble("$title · ${t("guide_page_short")} $p") { page = (p - 1).coerceIn(0, count - 1); showToc = false } }
            }
        } else {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds().testTag("guide_page")) {
                val widthPx = constraints.maxWidth
                var bmp by remember { mutableStateOf<Bitmap?>(null) }
                LaunchedEffect(page, widthPx) {
                    bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runCatching { doc.render(page, widthPx * 2) }.getOrNull() }
                }
                var scale by remember(page) { mutableFloatStateOf(1f) }
                var off by remember(page) { mutableStateOf(Offset.Zero) }
                Box(Modifier.fillMaxSize()
                    .pointerInput(page) { detectTapGestures(onDoubleTap = { scale = if (scale > 1.01f) 1f else 2.5f; off = Offset.Zero }) }
                    .pointerInput(page) { detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        val maxX = (scale - 1f) * size.width / 2f; val maxY = (scale - 1f) * size.height / 2f
                        off = if (scale == 1f) Offset.Zero else Offset((off.x + pan.x).coerceIn(-maxX, maxX), (off.y + pan.y).coerceIn(-maxY, maxY)) } }
                    .semantics { contentDescription = "${t("guide_title")}. ${t("guide_page_of").format(page + 1, count)}" }) {
                    bmp?.let { b ->
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(), enabled = scale == 1f)
                            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = off.x; translationY = off.y }) {
                            Image(b.asImageBitmap(), null, Modifier.fillMaxWidth()) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().background(C.Paper).padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f)) { if (page > 0) OutlineBubble("‹ ${t("guide_prev")}") { page-- } }
                Text(t("guide_page_of").format(page + 1, count), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.testTag("guide_indicator"))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { if (page < count - 1) BubbleButton("${t("guide_next")} ›") { page++ } }
            }
        }
    }
}
