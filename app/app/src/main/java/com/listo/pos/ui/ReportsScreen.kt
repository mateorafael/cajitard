package com.listo.pos.ui

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.TrendingDown
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.listo.pos.core.Money
import com.listo.pos.data.*
import com.listo.pos.export.PdfReport
import com.listo.pos.export.XlsxWriter
import com.listo.pos.export.XlsxWriter.Cell
import com.listo.pos.export.XlsxWriter.Sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Report period chips. CUSTOM = dates picked by the owner. */
enum class RPeriod(val key: String) { TODAY("rp_today"), YESTERDAY("rp_yesterday"), WEEK("rp_week"), MONTH("rp_month"), LAST_MONTH("rp_last_month"), CUSTOM("rp_custom") }

/** [from, toExcl) in local days + how to compare it. Pure, so it's unit-tested. */
data class RWindow(val from: LocalDate, val toExcl: LocalDate, val byMonth: Boolean) {
    val days get() = ChronoUnit.DAYS.between(from, toExcl)
    val grain get() = when { days <= 1 -> Grain.HOUR; days <= 62 -> Grain.DAY; else -> Grain.MONTH }
    companion object {
        fun of(p: RPeriod, today: LocalDate, custom: Pair<LocalDate, LocalDate>? = null): RWindow = when (p) {
            RPeriod.TODAY -> RWindow(today, today.plusDays(1), false)
            RPeriod.YESTERDAY -> RWindow(today.minusDays(1), today, false)
            RPeriod.WEEK -> RWindow(today.minusDays(6), today.plusDays(1), false)
            RPeriod.MONTH -> RWindow(today.withDayOfMonth(1), today.plusDays(1), true)
            RPeriod.LAST_MONTH -> YearMonth.from(today).minusMonths(1).let { RWindow(it.atDay(1), it.plusMonths(1).atDay(1), true) }
            RPeriod.CUSTOM -> (custom ?: (today to today)).let { (a, b) -> RWindow(minOf(a, b), maxOf(a, b).plusDays(1), false) }
        }
    }
}

/** Fills the gaps between SQL buckets so the chart has one bar per hour/day/month. */
fun fillSeries(w: RWindow, got: List<Bucket>): List<Bucket> {
    val m = got.associateBy { it.key }
    val keys = when (w.grain) {
        Grain.HOUR -> (0..23).map { "%02d".format(it) }
        Grain.DAY -> (0 until w.days).map { w.from.plusDays(it).toString() }
        Grain.MONTH -> generateSequence(YearMonth.from(w.from)) { it.plusMonths(1) }.takeWhile { !it.atDay(1).isAfter(w.toExcl.minusDays(1)) }.map { it.toString() }.toList()
    }
    return keys.map { m[it] ?: Bucket(it, 0, 0) }
}

private val Teal2 = Color(0xFF14918A)
private val payColors = mapOf("CASH" to Color(0xFF15803D), "CARD" to Color(0xFF3B5BDB), "TRANSFER" to Color(0xFF7C3AED), "STORE_CREDIT" to Color(0xFFC2410C))
private val cardShape = RoundedCornerShape(24.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalyticsScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val zone = ZoneId.systemDefault()
    var period by rememberSaveable { mutableStateOf(RPeriod.TODAY) }
    var custom by remember { mutableStateOf<Pair<LocalDate, LocalDate>?>(null) }
    var picking by remember { mutableStateOf(false) }
    /** Stats together with the window they were computed for: the chart must never pair new-period labels with old-period buckets. */
    var st by remember { mutableStateOf<Pair<ReportStats, RWindow>?>(null) }
    var loading by remember { mutableStateOf(true) }
    val today = LocalDate.now(zone)
    val w = remember(period, custom, today) { RWindow.of(period, today, custom) }
    val loc = if (vm.lang == "en") Locale.ENGLISH else Locale.forLanguageTag("es-DO")
    val dfmt = DateTimeFormatter.ofPattern("d MMM", loc)
    val label = if (w.days == 1L) DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", loc).format(w.from).let { if (vm.lang == "en") DateTimeFormatter.ofPattern("EEEE, MMMM d", loc).format(w.from) else it }
        else "${dfmt.format(w.from)} – ${dfmt.format(w.toExcl.minusDays(1))}"
    LaunchedEffect(w) {
        loading = true
        st = withContext(vm.dbx) {
            val (pf, pt) = Periods.previous(w.from, w.toExcl, Instant.now(), zone, w.byMonth)
            g.reports.stats(label, Periods.utc(w.from, zone), Periods.utc(w.toExcl, zone), pf, pt, w.grain) to w
        }
        loading = false
    }
    fun share(f: File, mime: String) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), t("share")))
    }
    val fileTag = "${w.from}_${w.toExcl.minusDays(1)}"
    fun pdf(s: ReportStats) = scope.launch {
        val f = withContext(Dispatchers.IO) { File(ctx.cacheDir, "export").apply { mkdirs() }.resolve("cajitard-$fileTag.pdf").also { f -> f.outputStream().use { PdfReport.write("CajitaRD · ${s.label}", statSections(t, s.base), it) } } }
        share(f, "application/pdf") }
    fun xlsx(s: ReportStats) = scope.launch {
        val f = withContext(vm.dbx) {
            val sections = statSections(t, s.base); val rows = g.reports.salesRows(s.fromUtc, s.toUtc)
            val sum = Sheet(t("summary"), sections.flatMap { (h, r) -> listOf<List<Cell>>(listOf(Cell.S(h))) + r.map { p -> listOf<Cell>(Cell.S(p.first), Cell.S(p.second)) } })
            val sales = Sheet(t("sales_history"), listOf<List<Cell>>(rows.firstOrNull()?.keys?.map { k -> Cell.S(k) }.orEmpty()) +
                rows.map { r -> r.values.map<Any?, Cell> { v -> if (v is Number) Cell.N(v.toDouble()) else Cell.S(v?.toString().orEmpty()) } })
            File(ctx.cacheDir, "export").apply { mkdirs() }.resolve("cajitard-$fileTag.xlsx").also { f -> f.outputStream().use { XlsxWriter.write(listOf(sum, sales), it) } }
        }
        share(f, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet") }

    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("analytics"), t("back"), vm::back) { OutlineBubble(t("invoices"), icon = Icons.AutoMirrored.Rounded.ReceiptLong) { vm.go(Screen.Facturas) } }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RPeriod.entries.forEach { p -> PeriodChip(t(p.key), p == period, if (p == RPeriod.CUSTOM) Icons.Rounded.CalendarMonth else null) {
                if (p == RPeriod.CUSTOM) picking = true else period = p } }
        }
        AnimatedContent(st, transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) }, contentKey = { it?.first?.fromUtc + it?.first?.toUtc }, label = "report") { sw ->
            val s = sw?.first
            if (sw == null || s == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = C.Primary) }
            else ReportBody(vm, s, sw.second, period, loading, onPdf = { pdf(s) }, onXlsx = { xlsx(s) })
        }
    }
    if (picking) {
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = custom?.first?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
            initialSelectedEndDateMillis = custom?.second?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
        DatePickerDialog(onDismissRequest = { picking = false },
            confirmButton = { TextButton(enabled = state.selectedStartDateMillis != null, onClick = {
                fun d(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                val a = d(state.selectedStartDateMillis!!); val b = state.selectedEndDateMillis?.let(::d) ?: a
                custom = a to b; period = RPeriod.CUSTOM; picking = false }) { Text(t("rp_apply"), fontSize = 18.sp) } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(t("cancel"), fontSize = 18.sp) } }) {
            DateRangePicker(state, Modifier.heightIn(max = 520.dp), title = { Text(t("rp_pick"), Modifier.padding(start = 24.dp, top = 16.dp), fontSize = 18.sp) })
        }
    }
}

@Composable
private fun PeriodChip(label: String, on: Boolean, icon: ImageVector?, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) C.Primary else C.Paper, tween(220), label = "chip")
    val fg by animateColorAsState(if (on) Color.White else C.Ink, tween(220), label = "chipfg")
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = bg, border = if (on) null else BorderStroke(1.dp, C.Line), shadowElevation = if (on) 3.dp else 0.dp,
        modifier = Modifier.heightIn(min = 56.dp).semantics { contentDescription = label }) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(6.dp)) }
            Text(label, color = fg, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun ReportBody(vm: AppVm, s: ReportStats, w: RWindow, period: RPeriod, loading: Boolean, onPdf: () -> Unit, onXlsx: () -> Unit) {
    val t = vm.t
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > 820.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)), color = C.Primary, trackColor = C.PrimarySoft)
            HeroCard(t, s, period)
            if (s.isEmpty) { EmptyCard(t); ActionsCard(vm, onPdf, onXlsx, enabled = false); return@Column }
            KpiGrid(t, s, if (wide) 4 else 2)
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.height(IntrinsicSize.Max)) {
                    ChartCard(t, s, w, vm.lang, Modifier.weight(1.6f).fillMaxHeight()); PaymentsCard(t, s, Modifier.weight(1f).fillMaxHeight())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.height(IntrinsicSize.Max)) {
                    TopCard(t, s, Modifier.weight(1.6f).fillMaxHeight())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { HoursCard(t, s, Modifier.fillMaxWidth()); CategoryCard(t, s, Modifier.fillMaxWidth()) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { DetailCard(t, s, Modifier.weight(1.6f)); ActionsCard(vm, onPdf, onXlsx, true, Modifier.weight(1f)) }
            } else {
                ChartCard(t, s, w, vm.lang, Modifier.fillMaxWidth()); PaymentsCard(t, s, Modifier.fillMaxWidth()); TopCard(t, s, Modifier.fillMaxWidth())
                HoursCard(t, s, Modifier.fillMaxWidth()); CategoryCard(t, s, Modifier.fillMaxWidth()); DetailCard(t, s, Modifier.fillMaxWidth()); ActionsCard(vm, onPdf, onXlsx, true)
            }
        }
    }
}

/** 0→1 once per report, drives every entry animation (numbers count up, bars grow, donut sweeps). */
@Composable
private fun appear(key: Any, ms: Int = 900, delay: Int = 0): Float {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(ms, delay, FastOutSlowInEasing)) }
    return a.value
}

@Composable
private fun RCard(modifier: Modifier = Modifier, title: String? = null, icon: ImageVector? = null, tint: Color = C.Primary, content: @Composable ColumnScope.() -> Unit) =
    Surface(modifier, shape = cardShape, color = C.Paper, shadowElevation = 2.dp, border = BorderStroke(1.dp, C.Line)) {
        Column(Modifier.padding(20.dp)) {
            if (title != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 14.dp)) {
                if (icon != null) { Box(Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp)) }; Spacer(Modifier.width(10.dp)) }
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.semantics { heading() })
            }
            content()
        }
    }

@Composable
private fun HeroCard(t: (String) -> String, s: ReportStats, period: RPeriod) {
    val p = appear(s.fromUtc + s.toUtc, 1000)
    Box(Modifier.fillMaxWidth().clip(cardShape).background(Brush.linearGradient(listOf(Teal2, C.Primary, C.PrimaryDark))).padding(24.dp)) {
        Canvas(Modifier.matchParentSize()) {   // soft decorative circles
            drawCircle(Color.White.copy(alpha = 0.06f), size.height * 0.9f, Offset(size.width * 0.92f, size.height * 0.05f))
            drawCircle(Color.White.copy(alpha = 0.05f), size.height * 0.55f, Offset(size.width * 0.78f, size.height * 1.05f))
        }
        Column {
            Text(s.label.replaceFirstChar { it.uppercase() }, color = Color.White.copy(alpha = 0.85f), fontSize = 17.sp)
            Text(t("rp_total"), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
            Text(Money.formatRd((s.totalMinor * p).toLong()), color = Color.White, fontSize = 48.sp, style = PriceStyle, modifier = Modifier.padding(vertical = 2.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val ch = s.changePct
                if (ch != null) {
                    val up = ch >= 0
                    Row(Modifier.clip(RoundedCornerShape(50)).background(if (up) Color(0xFFDCFCE7) else Color(0xFFFEE4E2)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (up) Icons.AutoMirrored.Rounded.TrendingUp else Icons.AutoMirrored.Rounded.TrendingDown, null, tint = if (up) C.Ok else C.Danger, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(4.dp))
                        Text((if (up) "+" else "") + String.format(Locale.US, "%.0f%%", ch), color = if (up) C.Ok else C.Danger, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Text(t("rp_vs_" + period.name.lowercase()), color = Color.White.copy(alpha = 0.9f), fontSize = 16.sp)
                } else if (s.prevTotalMinor == 0L && s.totalMinor > 0) Text(t("rp_no_prev"), color = Color.White.copy(alpha = 0.9f), fontSize = 16.sp)
            }
            Text(t("rp_sales_n").format(s.base.tickets), color = Color.White.copy(alpha = 0.9f), fontSize = 17.sp, modifier = Modifier.padding(top = 10.dp))
        }
    }
}

@Composable
private fun EmptyCard(t: (String) -> String) = RCard(Modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(C.PrimarySoft), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Insights, null, tint = C.Primary, modifier = Modifier.size(52.dp)) }
        Text(t("rp_empty_t"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.padding(top = 16.dp))
        Text(t("rp_empty_b"), fontSize = 18.sp, color = C.Muted, modifier = Modifier.padding(top = 6.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

private data class Kpi(val label: String, val value: String, val icon: ImageVector, val color: Color, val sub: String? = null)

@Composable
private fun KpiGrid(t: (String) -> String, s: ReportStats, cols: Int) {
    val b = s.base
    val profit = b.cogsMinor?.let { b.netMinor - it }
    val list = listOfNotNull(
        Kpi(t("rp_k_sales"), b.tickets.toString(), Icons.Rounded.ShoppingBag, C.Primary, s.prevTickets.takeIf { it > 0 }?.let { t("rp_before").format(it.toString()) }),
        Kpi(t("avg_ticket"), Money.formatRd(b.avgTicketMinor), Icons.Rounded.Receipt, Color(0xFF3B5BDB)),
        Kpi(t("rp_k_itbis"), Money.formatRd(b.itbisMinor), Icons.Rounded.AccountBalance, Color(0xFFC2410C), t("rp_k_itbis_sub")),
        Kpi(t("discounts"), Money.formatRd(b.discountMinor), Icons.Rounded.LocalOffer, Color(0xFFBE185D)),
        Kpi(t("refunds"), Money.formatRd(kotlin.math.abs(b.refundsMinor)), Icons.AutoMirrored.Rounded.Undo, C.Danger),
        Kpi(t("net_sales"), Money.formatRd(b.netMinor), Icons.Rounded.Payments, C.Ok, t("rp_k_net_sub")),
        s.tipMinor.takeIf { it != 0L }?.let { Kpi(t("tip_line"), Money.formatRd(it), Icons.Rounded.VolunteerActivism, Color(0xFFB45309), t("rep_total_with_tip").format(Money.formatRd(s.totalMinor + it))) },
        profit?.let { Kpi(t("rp_k_profit"), Money.formatRd(it), Icons.Rounded.Savings, Color(0xFF7C3AED), t("rp_k_profit_sub")) },
    )
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        list.chunked(cols).forEachIndexed { r, row -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.height(IntrinsicSize.Max)) {
            row.forEachIndexed { c, k -> KpiCard(k, r * cols + c, Modifier.weight(1f).fillMaxHeight()) }
            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
        } }
    }
}

@Composable
private fun KpiCard(k: Kpi, i: Int, modifier: Modifier) {
    val p = appear(k.label + k.value, 450, i * 60)
    Surface(modifier.graphicsLayerAlpha(p), shape = RoundedCornerShape(20.dp), color = C.Paper, shadowElevation = 1.dp, border = BorderStroke(1.dp, C.Line)) {
        Column(Modifier.padding(16.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(k.color.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) { Icon(k.icon, null, tint = k.color, modifier = Modifier.size(22.dp)) }
            Text(k.label, fontSize = 16.sp, color = C.Muted, modifier = Modifier.padding(top = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(k.value, fontSize = 24.sp, style = PriceStyle, color = C.Ink, maxLines = 1)
            k.sub?.let { Text(it, fontSize = 14.sp, color = C.Muted, maxLines = 2) }
        }
    }
}

private fun Modifier.graphicsLayerAlpha(p: Float) = graphicsLayer { alpha = p; translationY = (1 - p) * 24f }

@Composable
private fun ChartCard(t: (String) -> String, s: ReportStats, w: RWindow, lang: String, modifier: Modifier) {
    val data = remember(s) { fillSeries(w, s.series) }
    val loc = if (lang == "en") Locale.ENGLISH else Locale.forLanguageTag("es-DO")
    fun lbl(k: String, short: Boolean): String = when (w.grain) {
        Grain.HOUR -> hourLabel(k.toInt())
        Grain.DAY -> LocalDate.parse(k).let { d -> if (w.days <= 7) DateTimeFormatter.ofPattern(if (short) "EEE" else "EEEE d MMM", loc).format(d) else if (short) d.dayOfMonth.toString() else DateTimeFormatter.ofPattern("EEEE d MMM", loc).format(d) }
        Grain.MONTH -> DateTimeFormatter.ofPattern(if (short) "MMM" else "MMMM yyyy", loc).format(YearMonth.parse(k))
    }
    var sel by remember(s) { mutableStateOf(data.indices.maxByOrNull { data[it].totalMinor } ?: -1) }
    val p = appear(s.fromUtc + s.toUtc + "chart", 900, 150)
    val tm = rememberTextMeasurer()
    RCard(modifier, t("rp_chart"), Icons.Rounded.BarChart) {
        data.getOrNull(sel)?.let { b ->
            Row(verticalAlignment = Alignment.Bottom) {
                Text(Money.formatRd(b.totalMinor), fontSize = 24.sp, style = PriceStyle, color = C.Ink)
                Spacer(Modifier.width(8.dp))
                Text("${lbl(b.key, false)} · ${t("rp_sales_n").format(b.tickets)}", fontSize = 16.sp, color = C.Muted, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        val max = (data.maxOfOrNull { it.totalMinor } ?: 0L).coerceAtLeast(1L)
        val every = when { data.size <= 12 -> 1; data.size <= 24 -> 3; else -> (data.size + 7) / 8 }
        val axis = TextStyle(fontSize = 12.sp, color = C.Muted)
        Canvas(Modifier.fillMaxWidth().height(220.dp).padding(top = 12.dp).pointerInput(data) {
            detectTapGestures { o -> val slot = size.width / data.size.coerceAtLeast(1); sel = (o.x / slot).toInt().coerceIn(0, data.size - 1) } }
            .semantics { contentDescription = t("rp_chart") }) {
            val bottom = size.height - 22.dp.toPx(); val slot = size.width / data.size.coerceAtLeast(1); val bw = (slot * 0.62f).coerceAtMost(48.dp.toPx())
            for (k in 1..3) { val y = bottom * (1 - k / 3f); drawLine(C.Line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()) }
            data.forEachIndexed { i, b ->
                val h = (b.totalMinor.coerceAtLeast(0).toFloat() / max) * bottom * p
                val x = i * slot + (slot - bw) / 2
                val col = if (i == sel) listOf(C.Accent, Color(0xFFE08A1E)) else listOf(Teal2, C.Primary)
                if (h > 0) drawRoundRect(Brush.verticalGradient(col, startY = bottom - h, endY = bottom), Offset(x, bottom - h), Size(bw, h), CornerRadius(minOf(bw / 2, 8.dp.toPx())))
                else drawRoundRect(C.Chip, Offset(x, bottom - 3.dp.toPx()), Size(bw, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
                if (i % every == 0) { val r = tm.measure(lbl(b.key, true), axis); drawText(r, topLeft = Offset((i * slot + slot / 2 - r.size.width / 2).coerceIn(0f, size.width - r.size.width), bottom + 4.dp.toPx())) }
            }
        }
    }
}

private fun hourLabel(h: Int) = when { h == 0 -> "12a"; h < 12 -> "${h}a"; h == 12 -> "12p"; else -> "${h - 12}p" }

@Composable
private fun PaymentsCard(t: (String) -> String, s: ReportStats, modifier: Modifier) {
    val mix = s.base.paymentMix.filterValues { it > 0 }.entries.sortedByDescending { it.value }
    val total = mix.sumOf { it.value }.coerceAtLeast(1)
    val p = appear(s.fromUtc + s.toUtc + "pay", 1000, 200)
    RCard(modifier, t("rp_pay"), Icons.Rounded.CreditCard, Color(0xFF15803D)) {
        if (mix.isEmpty()) { Text(t("rp_none"), color = C.Muted, fontSize = 17.sp); return@RCard }
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(170.dp)) {
                val sw = 26.dp.toPx(); var start = -90f
                drawArc(C.Chip, 0f, 360f, false, Offset(sw / 2, sw / 2), Size(size.width - sw, size.height - sw), style = Stroke(sw))
                mix.forEach { (m, v) -> val sweep = 360f * v / total * p
                    drawArc(payColors[m] ?: C.Muted, start, (sweep - 1.5f).coerceAtLeast(0.5f), false, Offset(sw / 2, sw / 2), Size(size.width - sw, size.height - sw), style = Stroke(sw, cap = StrokeCap.Butt))
                    start += sweep }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(t("rp_paid"), fontSize = 14.sp, color = C.Muted)
                Text(Money.formatRd(total), fontSize = 18.sp, style = PriceStyle, color = C.Ink)
            }
        }
        mix.forEach { (m, v) ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(payColors[m] ?: C.Muted)); Spacer(Modifier.width(10.dp))
                Text(t("pay_$m"), fontSize = 18.sp, color = C.Ink, modifier = Modifier.weight(1f))
                Text("${(v * 100 / total)}%", fontSize = 16.sp, color = C.Muted); Spacer(Modifier.width(10.dp))
                Text(Money.formatRd(v), fontSize = 18.sp, style = PriceStyle, color = C.Ink)
            }
        }
    }
}

@Composable
private fun TopCard(t: (String) -> String, s: ReportStats, modifier: Modifier) {
    val max = (s.top.maxOfOrNull { it.netMinor } ?: 1L).coerceAtLeast(1L)
    val p = appear(s.fromUtc + s.toUtc + "top", 900, 250)
    RCard(modifier, t("top_items"), Icons.Rounded.EmojiEvents, Color(0xFFE08A1E)) {
        if (s.top.isEmpty()) { Text(t("rp_none"), color = C.Muted, fontSize = 17.sp); return@RCard }
        s.top.forEachIndexed { i, it ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box { Thumb(it, Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)))
                    if (i < 3) Box(Modifier.align(Alignment.TopStart).offset((-6).dp, (-6).dp).size(22.dp).clip(CircleShape).background(listOf(Color(0xFFF2A33A), Color(0xFF9AA4AE), Color(0xFFC2783C))[i]), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) } }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(it.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = C.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(Money.formatRd(it.netMinor), fontSize = 18.sp, style = PriceStyle, color = C.Ink)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(C.Chip)) {
                            Box(Modifier.fillMaxHeight().fillMaxWidth((it.netMinor.toFloat() / max) * p).clip(RoundedCornerShape(4.dp)).background(Brush.horizontalGradient(listOf(Teal2, C.Primary)))) }
                        Spacer(Modifier.width(10.dp))
                        Text(t("rp_sold_qty").format(Money.formatQty(it.qtyMilli)), fontSize = 15.sp, color = C.Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun Thumb(p: TopProduct, modifier: Modifier) {
    val path = p.image
    if (path != null) {
        var bmp by remember(path) { mutableStateOf(ImageStore.cached(path)) }
        LaunchedEffect(path) { if (bmp == null) bmp = ImageStore.load(path) }
        bmp?.let { Image(it, null, modifier, contentScale = ContentScale.Crop); return }
    }
    ArtTile(p.art, p.name, modifier)
}

@Composable
private fun HoursCard(t: (String) -> String, s: ReportStats, modifier: Modifier) {
    val max = (s.hours.maxOrNull() ?: 0L)
    val p = appear(s.fromUtc + s.toUtc + "hours", 800, 300)
    RCard(modifier, t("rp_hours"), Icons.Rounded.Schedule, Color(0xFFC2410C)) {
        if (max <= 0L) { Text(t("rp_none"), color = C.Muted, fontSize = 17.sp); return@RCard }
        val peak = s.hours.indexOf(max)
        Text(t("rp_peak").format(hourLabel(peak) + "–" + hourLabel((peak + 1) % 24)), fontSize = 17.sp, color = C.Ink)
        val first = s.hours.indexOfFirst { it > 0 }.coerceAtMost(peak).let { minOf(it, 7) }; val last = maxOf(s.hours.indexOfLast { it > 0 }, 20)
        val tm = rememberTextMeasurer(); val axis = TextStyle(fontSize = 11.sp, color = C.Muted)
        Canvas(Modifier.fillMaxWidth().height(110.dp).padding(top = 10.dp)) {
            val n = last - first + 1; val slot = size.width / n; val bottom = size.height - 18.dp.toPx(); val bw = slot * 0.7f
            for (h in first..last) { val v = s.hours[h]; val f = v.toFloat() / max
                val x = (h - first) * slot + (slot - bw) / 2; val hh = (bottom * f * p).coerceAtLeast(3.dp.toPx())
                drawRoundRect(lerpColor(Color(0xFFFFE8CC), Color(0xFFC2410C), f), Offset(x, bottom - hh), Size(bw, hh), CornerRadius(4.dp.toPx()))
                if ((h - first) % 3 == 0) { val r = tm.measure(hourLabel(h), axis); drawText(r, topLeft = Offset((x + bw / 2 - r.size.width / 2).coerceIn(0f, size.width - r.size.width), bottom + 3.dp.toPx())) }
            }
        }
    }
}

private fun lerpColor(a: Color, b: Color, f: Float) = androidx.compose.ui.graphics.lerp(a, b, f.coerceIn(0f, 1f))

@Composable
private fun CategoryCard(t: (String) -> String, s: ReportStats, modifier: Modifier) {
    if (s.byCategory.isEmpty()) return
    val total = s.byCategory.sumOf { it.second }.coerceAtLeast(1)
    val p = appear(s.fromUtc + s.toUtc + "cat", 800, 350)
    RCard(modifier, t("rp_cats"), Icons.Rounded.Category, Color(0xFF3B5BDB)) {
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(C.Chip)) {
            s.byCategory.take(6).forEachIndexed { i, (_, v) -> Box(Modifier.fillMaxHeight().weight((v.toFloat() / total * p).coerceAtLeast(0.0001f)).background(C.Cats(i))) }
            if (p < 1f) Spacer(Modifier.weight(1.0001f - p))
        }
        s.byCategory.take(6).forEachIndexed { i, (name, v) ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(C.Cats(i))); Spacer(Modifier.width(10.dp))
                Text(name.ifEmpty { t("rp_cat_other") }, fontSize = 17.sp, color = C.Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${v * 100 / total}%", fontSize = 15.sp, color = C.Muted); Spacer(Modifier.width(10.dp))
                Text(Money.formatRd(v), fontSize = 17.sp, style = PriceStyle, color = C.Ink)
            }
        }
    }
}

@Composable
private fun DetailCard(t: (String) -> String, s: ReportStats, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    RCard(modifier, t("rp_detail"), Icons.AutoMirrored.Rounded.ReceiptLong, C.Muted) {
        Text(t("rp_detail_help"), fontSize = 16.sp, color = C.Muted)
        val rows = statSections(t, s.base).first().second
        (if (open) rows else rows.take(4)).forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(k, fontSize = 18.sp, color = C.Ink, modifier = Modifier.weight(1f)); Text(v, fontSize = 18.sp, style = PriceStyle, color = C.Ink) }
            HorizontalDivider(color = C.Line)
        }
        if (rows.size > 4) TextButton(onClick = { open = !open }) { Text(t(if (open) "rp_less" else "rp_more"), fontSize = 17.sp, color = C.Primary, fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun ActionsCard(vm: AppVm, onPdf: () -> Unit, onXlsx: () -> Unit, enabled: Boolean, modifier: Modifier = Modifier.fillMaxWidth()) {
    val t = vm.t
    RCard(modifier, t("rp_actions"), Icons.Rounded.IosShare) {
        @Composable fun A(label: String, icon: ImageVector, color: Color, on: Boolean, onClick: () -> Unit) =
            Surface(onClick = onClick, enabled = on, shape = RoundedCornerShape(18.dp), color = color.copy(alpha = if (on) 0.10f else 0.04f), modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp).heightIn(min = 64.dp)) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = if (on) color else C.Muted, modifier = Modifier.size(26.dp)); Spacer(Modifier.width(12.dp))
                    Text(label, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = if (on) C.Ink else C.Muted)
                }
            }
        A(t("rp_pdf"), Icons.Rounded.PictureAsPdf, C.Danger, enabled, onPdf)
        A(t("rp_xlsx"), Icons.Rounded.TableChart, C.Ok, enabled, onXlsx)
        A(t("rp_cash"), Icons.Rounded.AccountBalanceWallet, C.Primary, true) { vm.go(Screen.Cash) }
        A(t("rp_invoices"), Icons.AutoMirrored.Rounded.ReceiptLong, Color(0xFF3B5BDB), true) { vm.go(Screen.Facturas) }
    }
}
