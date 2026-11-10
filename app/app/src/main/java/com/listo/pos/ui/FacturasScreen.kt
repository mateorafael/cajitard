package com.listo.pos.ui

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.listo.pos.EcfWorker
import com.listo.pos.Graph
import com.listo.pos.core.Money
import com.listo.pos.data.*
import com.listo.pos.export.PdfReport
import com.listo.pos.export.XlsxWriter
import com.listo.pos.export.XlsxWriter.Cell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class InvPeriod { TODAY, WEEK, MONTH, LAST_MONTH, CUSTOM }

class InvUi {
    var period by mutableStateOf(InvPeriod.TODAY)
    var customFrom by mutableStateOf<LocalDate?>(null); var customTo by mutableStateOf<LocalDate?>(null)
    var status by mutableStateOf<InvStatus?>(null)
    var types by mutableStateOf<Set<Int>>(emptySet())
    var search by mutableStateOf("")
    fun filter(today: LocalDate = LocalDate.now()): InvFilter {
        val (a, b) = when (period) {
            InvPeriod.TODAY -> InvRange.today(today); InvPeriod.WEEK -> InvRange.thisWeek(today)
            InvPeriod.MONTH -> InvRange.thisMonth(today); InvPeriod.LAST_MONTH -> InvRange.lastMonth(today)
            InvPeriod.CUSTOM -> InvRange.days(customFrom ?: today, customTo ?: customFrom ?: today)
        }
        return InvFilter(a, b, status, types, search)
    }
}

private val dt = DateTimeFormatter.ofPattern("dd/MM/yy HH:mm")
fun localTime(iso: String): String = runCatching { dt.format(Instant.parse(iso).atZone(ZoneId.systemDefault())) }.getOrDefault(iso)
private fun pillColor(s: InvStatus) = when (s) { InvStatus.ACCEPTED -> C.Ok; InvStatus.PENDING -> C.Warn; InvStatus.REJECTED -> C.Danger; InvStatus.NOT_SETUP -> C.Muted; InvStatus.VOIDED -> C.Muted }
private fun statusKey(s: InvStatus?) = when (s) { null -> "inv_all"; InvStatus.ACCEPTED -> "inv_accepted"; InvStatus.PENDING -> "inv_pending"; InvStatus.REJECTED -> "inv_rejected"; InvStatus.NOT_SETUP -> "inv_not_setup"; InvStatus.VOIDED -> "inv_voided" }
private fun pillKey(s: InvStatus) = "inv_s_" + s.name.lowercase()
fun rd(m: Long) = (if (m < 0) "-" else "") + Money.formatRd(kotlin.math.abs(m))
private fun typeKey(type: Int) = when (type) { 31 -> "inv_t31"; 32 -> "inv_t32"; 34 -> "inv_t34"; else -> "inv_tother" }

@Composable
fun Pill(text: String, color: Color) = Text(text, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold,
    modifier = Modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 12.dp, vertical = 5.dp))

@Composable
private fun SmallChip(label: String, on: Boolean, onClick: () -> Unit) =
    BubbleButton(label, color = if (on) C.Primary else C.Chip, textColor = if (on) Color.White else C.Ink, minH = 64, onClick = onClick)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FacturasScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return; val ui = vm.inv; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val f = ui.filter()
    var rows by remember { mutableStateOf<List<InvRow>>(emptyList()) }
    var sum by remember { mutableStateOf<InvSummary?>(null) }
    var counts by remember { mutableStateOf<Map<InvStatus?, Long>>(emptyMap()) }
    var end by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val pageSize = 60
    LaunchedEffect(f) {   // all queries off the main thread, first page only
        val r = withContext(vm.dbx) { Triple(g.invoices.page(f, pageSize, 0), g.invoices.summary(f), g.invoices.statusCounts(f)) }
        rows = r.first; sum = r.second; counts = r.third; end = r.first.size < pageSize
    }
    val list = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 5 } ?: false } }
    LaunchedEffect(nearEnd, rows.size) {
        if (nearEnd && !end && !loading && rows.isNotEmpty()) {
            loading = true; val more = withContext(vm.dbx) { g.invoices.page(f, pageSize, rows.size) }
            rows = rows + more; end = more.size < pageSize; loading = false
        }
    }
    fun share(file: File, mime: String) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), t("share")))
    }
    val periodLabel = when (ui.period) { InvPeriod.CUSTOM -> "${ui.customFrom ?: ""} – ${ui.customTo ?: ui.customFrom ?: ""}"; else -> t("inv_p_" + ui.period.name.lowercase()) }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("invoices"), t("back"), vm::back) {
            OutlineBubble("PDF", icon = Icons.Rounded.PictureAsPdf) { scope.launch {
                val file = withContext(vm.dbx) { InvoiceExport.pdf(ctx.cacheDir, g, f, t, periodLabel) }; share(file, "application/pdf") } }
            Spacer(Modifier.width(8.dp))
            OutlineBubble("Excel", icon = Icons.Rounded.TableChart) { scope.launch {
                val file = withContext(vm.dbx) { InvoiceExport.xlsx(ctx.cacheDir, g, f, t) }; share(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet") } }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InvPeriod.entries.forEach { p -> SmallChip(if (p == InvPeriod.CUSTOM && ui.period == p) "📅 $periodLabel" else t("inv_p_" + p.name.lowercase()), ui.period == p) {
                            if (p == InvPeriod.CUSTOM) picking = true else ui.period = p } }
                    }
                    OutlinedTextField(ui.search, { ui.search = it }, Modifier.width(260.dp), singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        placeholder = { Text(t("inv_search"), maxLines = 1, overflow = TextOverflow.Ellipsis) }, shape = RoundedCornerShape(18.dp),
                        keyboardOptions = KeyboardOptions.Default)
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    (listOf<InvStatus?>(null) + InvStatus.entries).forEach { s -> SmallChip("${t(statusKey(s))} · ${counts[s] ?: 0}", ui.status == s) { ui.status = s } }
                }
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("inv_x_type") + ":", fontSize = 17.sp, color = C.Muted)
                    listOf(32, 31, 34).forEach { ty -> SmallChip(t(typeKey(ty)), ty in ui.types) { ui.types = if (ty in ui.types) ui.types - ty else ui.types + ty } }
                }
            }
            item {
                val s = sum
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SumCard(t("inv_count"), "${s?.count ?: 0}", null, Modifier.weight(1f))
                    SumCard(t("inv_sold"), Money.formatRd(s?.soldMinor ?: 0), null, Modifier.weight(1.2f))
                    SumCard("ITBIS", Money.formatRd(s?.itbisMinor ?: 0),
                        "18%: ${Money.format(s?.itbis18Minor ?: 0)} · 16%: ${Money.format(s?.itbis16Minor ?: 0)} · ${t("inv_exempt")}: ${Money.format(s?.exemptMinor ?: 0)}", Modifier.weight(1.6f))
                    SumCard(t("inv_credit_notes"), Money.formatRd(s?.creditNotesMinor ?: 0), "${s?.creditNotesCount ?: 0}", Modifier.weight(1.1f))
                }
            }
            if (rows.isEmpty()) item { CardBox(Modifier.fillMaxWidth()) { Para(t("inv_empty"), C.Muted) } }
            items(rows, key = { it.saleId }) { r -> InvRowView(r, t) { vm.go(Screen.FacturaDetail(r.saleId)) } }
            if (loading) item { Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        }
    }
    if (picking) {
        val st = rememberDateRangePickerState()
        DatePickerDialog(onDismissRequest = { picking = false }, confirmButton = {
            TextButton(onClick = {
                fun d(ms: Long?) = ms?.let { Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate() }
                d(st.selectedStartDateMillis)?.let { ui.customFrom = it; ui.customTo = d(st.selectedEndDateMillis) ?: it; ui.period = InvPeriod.CUSTOM }
                picking = false }) { Text(t("ok")) } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(t("cancel")) } }) {
            DateRangePicker(st, Modifier.height(480.dp))
        }
    }
}

@Composable
private fun SumCard(label: String, value: String, sub: String?, modifier: Modifier) = CardBox(modifier, pad = 14) {
    Text(label, fontSize = 15.sp, color = C.Muted, maxLines = 1)
    Text(value, style = PriceStyle, fontSize = 24.sp, color = C.Ink, maxLines = 1)
    sub?.let { Text(it, fontSize = 13.sp, color = C.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

@Composable
private fun InvRowView(r: InvRow, t: (String) -> String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Paper).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1.3f)) {
            Text(r.encf ?: t("inv_no_encf"), fontWeight = FontWeight.Bold, fontSize = 18.sp, fontFamily = FontFamily.Monospace, color = if (r.encf == null) C.Muted else C.Ink)
            Text(t(typeKey(r.type)) + " · " + localTime(r.createdAt), fontSize = 14.sp, color = C.Muted)
        }
        Column(Modifier.weight(1.2f)) {
            Text(r.buyerName ?: t("inv_final_consumer"), fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.buyerRnc?.let { "RNC $it" } ?: "—", fontSize = 14.sp, color = C.Muted)
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
            Text(rd(r.totalMinor), style = PriceStyle, fontSize = 19.sp)
            Text("ITBIS " + Money.format(r.itbisMinor), fontSize = 14.sp, color = C.Muted)
        }
        Column(Modifier.width(190.dp), horizontalAlignment = Alignment.End) {
            Pill(t(pillKey(r.status)), pillColor(r.status))
            HoldBadge(r.holdUntil, r.state, t)
        }
    }
}

/** "Se envía a la DGII en 23 min" while the correction window is open (refreshes every 20 s). */
@Composable
fun HoldBadge(holdUntil: String?, state: String?, t: (String) -> String) {
    if (holdUntil == null || state !in SendHold.UNSENT) return
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(holdUntil) { while (true) { kotlinx.coroutines.delay(20_000); now = System.currentTimeMillis() } }
    val left = SendHold.minutesLeft(holdUntil, now) ?: return
    Text("⏳ " + t("hold_badge").replace("{n}", left.toString()), fontSize = 14.sp, color = C.Warn, fontWeight = FontWeight.Bold, maxLines = 1)
}

@Composable
fun FacturaDetailScreen(vm: AppVm, saleId: String) {
    val t = vm.t; val g = vm.g ?: return; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf<InvDetail?>(null) }
    var tick by remember { mutableStateOf(0) }
    var msg by remember { mutableStateOf<String?>(null) }
    var showQr by remember { mutableStateOf(false) }
    var askVoid by remember { mutableStateOf(false) }
    LaunchedEffect(saleId, tick) { d = withContext(vm.dbx) { g.invoices.detail(saleId) } }
    val x = d ?: return
    val s = x.sale; val st = InvStatus.of(x.state)
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(s.str("encf") ?: t("inv_no_encf"), t("back"), vm::back)
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1.4f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CardBox(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t(typeKey(s.int("ecf_type") ?: 0)), fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.weight(1f)); Pill(t(pillKey(st)), pillColor(st)) }
                    Para(localTime(s.str("created_at")!!) + " · " + (s.str("buyer_name") ?: t("inv_final_consumer")) + (s.str("buyer_rnc")?.let { " · RNC $it" } ?: ""), C.Muted)
                    Section(t("inv_lines"))
                    x.lines.forEach { l ->
                        Line2("${Money.formatQty(kotlin.math.abs(l.long("qty_milli") ?: 0))} × ${l.str("description") ?: ""}", Money.format((l.long("net_minor") ?: 0) + (l.long("itbis_minor") ?: 0))) }
                    Section(t("inv_taxes"))
                    fun sumBy(tc: String, col: String) = x.lines.filter { it.str("tax_class") == tc }.sumOf { it.long(col) ?: 0 }
                    Line2(t("inv_base") + " 18%", Money.format(sumBy("ITBIS_STANDARD", "net_minor"))); Line2("ITBIS 18%", Money.format(sumBy("ITBIS_STANDARD", "itbis_minor")))
                    if (sumBy("ITBIS_REDUCED", "net_minor") != 0L) { Line2(t("inv_base") + " 16%", Money.format(sumBy("ITBIS_REDUCED", "net_minor"))); Line2("ITBIS 16%", Money.format(sumBy("ITBIS_REDUCED", "itbis_minor"))) }
                    Line2(t("inv_exempt"), Money.format(sumBy("ITBIS_EXEMPT", "net_minor")))
                    val tip = s.long("tip_minor") ?: 0
                    if (tip != 0L) Line2(t("tip_line"), Money.format(tip))
                    Line2(t("total"), Money.formatRd((s.long("total_minor") ?: 0) + tip), big = true)
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BubbleButton("🖨 " + t("inv_reprint"), Modifier.fillMaxWidth()) {
                    msg = t("printing"); scope.launch2 { msg = runCatching { ReceiptLoader.print(ctx, g, saleId, vm.lang == "es"); t("printed") }.getOrElse { t("print_failed") + ": " + it.message } } }
                if (x.canCorrect) CardBox(Modifier.fillMaxWidth()) {
                    HoldBadge(x.holdUntil, x.state, t)
                    Para(t(if (x.delivered) "hold_note_delivered" else "hold_note"), C.Muted)
                    BubbleButton("✏️ " + t("hold_edit"), Modifier.fillMaxWidth(), color = C.Accent, textColor = C.Ink) { vm.editSale(saleId) }
                    Spacer(Modifier.height(8.dp))
                    BubbleButton("🗑 " + t("hold_delete"), Modifier.fillMaxWidth(), color = C.Danger) { askVoid = true }
                    if (SendHold.minutesLeft(x.holdUntil, System.currentTimeMillis()) != null && x.state != "PENDING_SETUP") { Spacer(Modifier.height(8.dp))
                        OutlineBubble(t("hold_send_now"), Modifier.fillMaxWidth()) { vm.sendNow(saleId); msg = t("inv_retry_sent"); tick++ } }
                }
                if (x.canRetry && SendHold.minutesLeft(x.holdUntil, System.currentTimeMillis()) == null) BubbleButton(t("inv_retry"), Modifier.fillMaxWidth(), color = C.Accent, textColor = C.Ink) {
                    scope.launch {
                        // Same rules as the queue: only FAILED_RETRYABLE is re-armed; pending ones are (re)prepared and the worker picks them up.
                        withContext(vm.dbx) { val qid = s.str("qid"); if (x.state == "FAILED_RETRYABLE" && qid != null) g.ecf.retryNow(qid) else runCatching { g.ecf.prepareAll() } }
                        EcfWorker.kick(ctx); msg = t("inv_retry_sent"); tick++ }
                }
                if (s.str("qr_url") != null) OutlineBubble(t("inv_view_qr"), Modifier.fillMaxWidth(), icon = Icons.Rounded.QrCode2) { showQr = true }
                else Para(t("inv_no_qr"), C.Muted)
                msg?.let { Para(it) }
                s.str("last_error")?.let { Para(t("inv_last_error") + ": " + it, C.Danger) }
                CardBox(Modifier.fillMaxWidth()) {
                    Section(t("inv_history"))
                    x.history.forEach { (at, ev) ->
                        val label = when {
                            ev.startsWith("att_") -> ev.removePrefix("att_").split("|").let { (op, info) -> t("inv_h_attempt") + " $op" + if (info.isNotBlank()) " ($info)" else "" }
                            ev.startsWith("state_") -> t("inv_h_now") + ": " + t(statusKey(InvStatus.of(ev.removePrefix("state_").takeIf { it != "null" })))
                            else -> t("inv_h_$ev")
                        }
                        Line2(label, localTime(at))
                    }
                }
            }
        }
    }
    if (askVoid) AlertDialog(onDismissRequest = { askVoid = false },
        title = { Text(t("hold_delete_q")) }, text = { Text(t(if (x.delivered) "hold_delete_nc" else "hold_delete_plain")) },
        confirmButton = { TextButton(onClick = { askVoid = false; vm.voidSale(saleId) { r -> msg = t("hold_r_" + r.name.lowercase()); tick++ } }) { Text(t("hold_delete")) } },
        dismissButton = { TextButton(onClick = { askVoid = false }) { Text(t("cancel")) } })
    if (showQr) s.str("qr_url")?.let { url ->
        val bmp = remember(url) { qrBitmap(url, 640) }
        AlertDialog(onDismissRequest = { showQr = false }, confirmButton = { TextButton(onClick = { showQr = false }) { Text(t("ok")) } },
            title = { Text(s.str("encf") ?: "") }, text = { Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Image(bmp.asImageBitmap(), "QR", Modifier.size(320.dp)); Text(url, fontSize = 11.sp, color = C.Muted, maxLines = 3) } })
    }
}

fun qrBitmap(text: String, size: Int): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
    val px = IntArray(size * size) { i -> if (m[i % size, i / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.RGB_565)
}

object InvoiceExport {
    private fun dir(cache: File) = File(cache, "export").apply { mkdirs() }
    private fun all(g: Graph, f: InvFilter) = g.invoices.exportRows(f)
    fun xlsx(cache: File, g: Graph, f: InvFilter, t: (String) -> String): File {
        val head = listOf("e-NCF", t("inv_x_type"), t("inv_x_date"), t("inv_x_rnc"), t("inv_x_name"), t("inv_base") + " 18%", "ITBIS 18%", t("inv_base") + " 16%", "ITBIS 16%",
            t("inv_exempt"), "ITBIS total", t("total"), t("inv_x_status"), t("inv_x_ref"))
        fun n(m: Long?) = Cell.N((m ?: 0) / 100.0)
        val rows = all(g, f).map { r -> listOf(Cell.S(r.str("encf") ?: ""), Cell.N((r.int("ecf_type") ?: 0).toDouble()), Cell.S(localTime(r.str("created_at")!!)),
            Cell.S(r.str("buyer_rnc") ?: ""), Cell.S(r.str("buyer_name") ?: ""), n(r.long("t18")), n(r.long("i18")), n(r.long("t16")), n(r.long("i16")), n(r.long("ex")),
            n(r.long("itbis")), n(r.long("total")), Cell.S(t(statusKey(InvStatus.of(r.str("state"))))), Cell.S(r.str("ref_encf") ?: "")) }
        return dir(cache).resolve("facturas-${f.fromUtc.take(10)}.xlsx").also { file -> file.outputStream().use {
            XlsxWriter.write(listOf(XlsxWriter.Sheet(t("invoices"), listOf(head.map { h -> Cell.S(h) }) + rows)), it) } }
    }
    fun pdf(cache: File, g: Graph, f: InvFilter, t: (String) -> String, period: String): File {
        val s = g.invoices.summary(f)
        val sum = t("summary") to listOf(t("inv_count") to "${s.count}", t("inv_sold") to Money.formatRd(s.soldMinor),
            t("inv_base") + " 18%" to Money.format(s.taxed18Minor), "ITBIS 18%" to Money.format(s.itbis18Minor),
            t("inv_base") + " 16%" to Money.format(s.taxed16Minor), "ITBIS 16%" to Money.format(s.itbis16Minor),
            t("inv_exempt") to Money.format(s.exemptMinor), t("inv_credit_notes") to Money.formatRd(s.creditNotesMinor))
        val list = t("invoices") to all(g, f).map { r -> "${r.str("encf") ?: t("inv_no_encf")}  ${localTime(r.str("created_at")!!)}  ${r.str("buyer_rnc") ?: ""}  ${t(statusKey(InvStatus.of(r.str("state"))))}" to
            "${Money.format(r.long("total") ?: 0)}  (ITBIS ${Money.format(r.long("itbis") ?: 0)})" }
        return dir(cache).resolve("facturas-${f.fromUtc.take(10)}.pdf").also { file -> file.outputStream().use { PdfReport.write("CajitaRD · ${t("invoices")} · $period", listOf(sum, list), it) } }
    }
}
