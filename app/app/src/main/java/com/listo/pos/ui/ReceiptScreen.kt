package com.listo.pos.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.Graph
import com.listo.pos.core.Money
import com.listo.pos.data.*
import com.listo.pos.print.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File

object ReceiptLoader {
    fun load(g: Graph, saleId: String, es: Boolean): ReceiptData {
        val s = g.sales.sale(saleId)!!; val q = g.ecf.queueRow(saleId); val b = g.settings.business()
        val pays = g.sales.payments(saleId)
        val sim = q?.str("track_id")?.startsWith("SIM-") == true   // old simulated documents keep saying SIMULADO; nothing new can be simulated
        val lines = g.sales.lines(saleId)
        val rate = lines.filter { (it.long("itbis_minor") ?: 0L) != 0L }.mapNotNull { it.int("tax_rate_bp") }.distinct().singleOrNull()
        val i18 = lines.filter { it.str("tax_class") == "ITBIS_STANDARD" }.sumOf { it.long("itbis_minor") ?: 0L }
        val i16 = lines.filter { it.str("tax_class") == "ITBIS_REDUCED" }.sumOf { it.long("itbis_minor") ?: 0L }
        return ReceiptData(
            b?.tradeName ?: b?.legalName ?: g.settings.get("biz.display") ?: "CajitaRD", b?.rnc, b?.address, b?.phone,
            s.str("kind")!!, s.int("ecf_type")!!, q?.str("encf"),
            DrTime.receipt(s.str("created_at")!!),
            s.str("buyer_rnc"), s.str("buyer_name"),
            lines.map { ReceiptData.Line(Money.formatQty(it.long("qty_milli")!!), it.str("description")!!, it.long("gross_minor")!!) },
            s.long("subtotal_minor")!!, s.long("discount_minor")!!, s.long("itbis_minor")!!, s.long("total_minor")!! + (s.long("tip_minor") ?: 0),
            pays.map { I18n.t(if (es) "es" else "en", it.str("method")!!) to it.long("amount_minor")!! }, pays.sumOf { it.long("change_minor") ?: 0 },
            q?.str("qr_url"), q?.str("security_code"), q?.str("signed_at"), if (sim) "SIMULATED" else q?.str("state"), q?.int("is_contingency") == 1,
            g.settings.get("receipt.footer"), s.long("tip_minor") ?: 0, rate, i18, i16)
    }

    fun logo(ctx: Context, paperMm: Int, lang: String? = null): Block.Raster? {
        val f = File(ctx.filesDir, "logo.png"); if (!f.exists()) return null
        val src = BitmapFactory.decodeFile(f.path) ?: return null
        val maxW = PrintJob.logoMaxPx(paperMm, lang)
        val w = minOf(maxW, src.width) / 8 * 8; val h = (src.height * w.toFloat() / src.width).toInt().coerceAtLeast(1)
        val bm = android.graphics.Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h); bm.getPixels(px, 0, w, 0, 0, w, h)
        val gray = IntArray(px.size) { val c = px[it]; val a = c ushr 24
            if (a < 128) 255 else ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000 }
        return EscPos.toRaster(gray, w, h)
    }

    suspend fun print(ctx: Context, g: Graph, saleId: String, es: Boolean) = withContext(Dispatchers.IO) {
        val addr = g.settings.get("printer.address") ?: error(I18n.t(if (es) "es" else "en", "no_printer"))
        val paper = g.settings.get("printer.paper")?.toIntOrNull() ?: 58
        val lang = PrintJob.lang(g.settings.get("printer.name"), paper, g.settings.get("printer.lang"))
        val cols = if (paper >= 80) 48 else 32
        val bytes = PrintJob.encode(ReceiptRenderer.blocks(load(g, saleId, es), cols, es, logo(ctx, paper, lang)), paper, lang)
        BluetoothSppTransport(ctx).send(addr, bytes)
        g.ecf.markDelivered(saleId)   // the customer has the signed RI: a later correction needs a Nota de Crédito
    }
}

@Composable
fun ReceiptScreen(vm: AppVm, saleId: String) {
    val t = vm.t; val ctx = LocalContext.current; val g = vm.g ?: return
    var data by remember { mutableStateOf<ReceiptData?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(saleId, vm.lang) { data = withContext(vm.dbx) { ReceiptLoader.load(g, saleId, vm.lang == "es") } }
    val paper = remember { mutableStateOf(58) }
    LaunchedEffect(Unit) { paper.value = withContext(vm.dbx) { g.settings.get("printer.paper")?.toIntOrNull() ?: 58 } }
    val cols = if (paper.value >= 80) 48 else 32
    val text = data?.let { ReceiptRenderer.preview(ReceiptRenderer.blocks(it, cols, vm.lang == "es"), cols) }.orEmpty()
    Column(Modifier.fillMaxSize()) {
        BackBar(t("receipt"), t("new_sale"), { vm.home() })
        Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(text, fontFamily = FontFamily.Monospace, fontSize = 14.sp, modifier = Modifier.weight(1f).background(androidx.compose.ui.graphics.Color.White).padding(12.dp).verticalScroll(rememberScrollState()))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                data?.let { d -> if (d.encf == null) Para(t("receipt_pending_note"), C.Warn) else Para("e-NCF ${d.encf} · ${t("state")}: ${t("st_" + (d.ecfState ?: ""))}") }
                BubbleButton("🖨 " + t("print"), Modifier.fillMaxWidth()) {
                    msg = t("printing"); scope.launch2 { msg = runCatching { ReceiptLoader.print(ctx, g, saleId, vm.lang == "es"); t("printed") }.getOrElse { t("print_failed") + ": " + it.message } }
                }
                OutlineBubble(t("share"), Modifier.fillMaxWidth()) {
                    vm.markDelivered(saleId)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), t("share")))
                }
                BubbleButton(t("new_sale"), Modifier.fillMaxWidth(), color = C.Ok) { vm.home() }
                msg?.let { Para(it) }
            }
        }
    }
}

fun kotlinx.coroutines.CoroutineScope.launch2(block: suspend () -> Unit) { launch { block() } }
