package com.listo.pos.ui

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.core.Money
import com.listo.pos.data.Cuadre
import com.listo.pos.print.Block
import com.listo.pos.print.BluetoothSppTransport
import com.listo.pos.print.PrintJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Local time / date for the cuadre ("8:15 a. m.", "lun 9 nov"). */
object CuadreFmt {
    private fun loc(lang: String) = if (lang == "en") Locale.US else Locale.forLanguageTag("es-DO")
    fun time(iso: String, lang: String, z: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("h:mm a", loc(lang)).format(Instant.parse(iso).atZone(z))
    fun day(iso: String, lang: String, z: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern(if (lang == "en") "EEE MMM d" else "EEE d 'de' MMM", loc(lang)).format(Instant.parse(iso).atZone(z))

    /** The small summary that is printed or shared: label/value pairs. */
    fun items(r: Cuadre.Refund) = r.lines.joinToString(", ") { "${it.description} × ${Money.formatQty(it.qtyMilli)}" }
    fun paidBack(r: Cuadre.Refund, t: (String) -> String) = r.payments.entries.filter { it.value != 0L }
        .joinToString(" + ") { t("cq_back_amount").format(Money.formatRd(it.value), t("cq_by_${it.key}")) }

    fun summary(v: Cuadre.View, t: (String) -> String, lang: String = "es"): List<Pair<String, String>> = buildList {
        add(t("cq_step1") to Money.formatRd(v.drawer.opening))
        // Same rule as Reportes: "Ventas" without propina, propina apart, then the total collected with propina (split by method).
        add(t("cq_step2") to Money.formatRd(v.salesNoTip))
        if (v.tip != 0L || v.salesTip != 0L) {
            add(t("cq_tip") to Money.formatRd(v.tip))
            add("  " + t("cq_tip_cash_short") to Money.formatRd(v.tipCash))
            add(t("cq_total_with_tip") to Money.formatRd(v.salesTotal))
        }
        listOf("CASH", "CARD", "TRANSFER", "STORE_CREDIT").forEach { m -> v.byMethod[m]?.takeIf { it != 0L }?.let { add("  " + t("pay_$m") to Money.formatRd(it)) } }
        if (v.refunds.isNotEmpty()) {
            add(t("cq_refunds_n").format(v.refunds.size) to "-" + Money.formatRd(v.refundsTotal))
            v.refunds.sortedBy { it.at }.forEach { r ->
                add("  " + time(r.at, lang) + " " + items(r) to "-" + Money.formatRd(r.amount))
                r.payments.filter { it.value != 0L }.forEach { (m, a) -> add("    " + t("pay_$m") to "-" + Money.formatRd(a)) }
            }
            add(t("cq_net") to Money.formatRd(v.netTotal))
        }
        if (v.drawer.cashRefunds != 0L) add(t("cq_cash_refunds") to "-" + Money.formatRd(v.drawer.cashRefunds))
        if (v.drawer.other != 0L) add(t("cq_other") to Money.formatRd(v.drawer.other))
        val exp = v.closed?.expected ?: v.drawer.expected
        add(t("cq_should_have") to Money.formatRd(exp))
        if (v.tipCash != 0L) add("  " + t("cq_tip_in_drawer") to Money.formatRd(v.tipCash))
        v.closed?.let { c ->
            add(t("cq_counted") to Money.formatRd(c.counted))
            add(t("cq_result") to resultText(c.difference, t))
        }
    }
    fun resultText(diff: Long, t: (String) -> String) = when (Cuadre.result(diff)) {
        Cuadre.Result.EXACT -> t("cq_exact"); Cuadre.Result.OVER -> t("cq_over").format(Money.formatRd(diff)); Cuadre.Result.SHORT -> t("cq_short").format(Money.formatRd(-diff))
    }
    fun shareText(v: Cuadre.View, t: (String) -> String, business: String?, dateLabel: String, lang: String = "es") =
        (listOfNotNull(business, t("cq_title") + " · " + dateLabel, "") + summary(v, t, lang).map { "${it.first}: ${it.second}" }).joinToString("\n")
}

@Composable
fun CashScreen(vm: AppVm, poll: Boolean = true, showRefunds: Boolean = false) {
    val t = vm.t; val g = vm.g ?: return; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf<Cuadre.View?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var reopen by remember { mutableStateOf(false) }       // after closing: "Abrir otra vez" shows step 1 again
    var msg by remember { mutableStateOf<String?>(null) }
    var refundsOpen by remember { mutableStateOf(showRefunds) }
    LaunchedEffect(tick) {
        view = withContext(vm.dbx) { g.cash.cuadre() }
        if (poll) while (true) { delay(15_000); view = withContext(vm.dbx) { g.cash.cuadre() } }   // "Ventas en el día" stays live
    }
    fun act(block: suspend () -> Unit) = scope.launch { runCatching { withContext(vm.dbx) { block() } }.onFailure { msg = it.message }; tick++ }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("cash"), t("back"), vm::back)
        val v = view ?: return@Column
        val closedView = v.isClosed && !reopen
        val active = if (closedView) 0 else if (v.isClosed || !v.openedByUser) 1 else 3
        val lang = vm.lang
        val step1: @Composable (Modifier) -> Unit = { m ->
            StepCard(1, t("cq_step1"), active == 1, done = !closedView && v.openedByUser && !v.isClosed || closedView, m) {
                OpenStep(v, closedView, t, lang) { amt -> reopen = false; msg = null; act { g.cash.openWith(amt) } }
            }
        }
        val step2: @Composable (Modifier) -> Unit = { m ->
            StepCard(2, t("cq_step2"), false, done = closedView, m) { SalesStep(v, t, refundsOpen) { refundsOpen = !refundsOpen } }
        }
        val step3: @Composable (Modifier) -> Unit = { m ->
            StepCard(3, t("cq_step3"), active == 3, done = closedView, m) {
                if (closedView) ClosedStep(v, t, lang,
                    onPrint = { scope.launch { msg = t("printing"); msg = runCatching { printCuadre(ctx, g, v, t, lang); t("printed") }.getOrElse { t("print_failed") + ": " + it.message } } },
                    onShare = { scope.launch {
                        val biz = withContext(vm.dbx) { g.settings.business()?.let { it.tradeName ?: it.legalName } }
                        val text = CuadreFmt.shareText(v, t, biz, CuadreFmt.day(v.closed!!.closedAt, lang), lang)
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), t("share"))) } },
                    onReopen = { reopen = true })
                else CloseStep(v, t) { counted -> msg = null; reopen = false; act { g.cash.close(counted, null) } }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 900.dp
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(if (wide) 24.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (!closedView && !v.openedByUser) Text(t("cq_never_blocks"), fontSize = 17.sp, color = C.Muted)
                if (wide) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    step1(Modifier.weight(1f).fillMaxHeight()); step2(Modifier.weight(1f).fillMaxHeight()); step3(Modifier.weight(1f).fillMaxHeight())
                } else { step1(Modifier.fillMaxWidth()); step2(Modifier.fillMaxWidth()); step3(Modifier.fillMaxWidth()) }
                AnimatedVisibility(refundsOpen && v.refunds.isNotEmpty(), enter = fadeIn(tween(200)) + expandVertically(), exit = fadeOut(tween(150)) + shrinkVertically()) {
                    RefundsSection(v, t, lang, wide) { vm.go(Screen.FacturaDetail(it)) }
                }
                msg?.let { Para(it, C.Warn) }
            }
        }
    }
}

/** One numbered step: big rounded card, teal ring when it's the step to do now, green check when done. */
@Composable
private fun StepCard(n: Int, title: String, active: Boolean, done: Boolean, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val border by animateColorAsState(if (active) C.Primary else C.Line, tween(300), label = "b")
    val badge by animateColorAsState(when { done -> C.Ok; active -> C.Primary; else -> C.Chip }, tween(300), label = "c")
    val lift by animateDpAsState(if (active) 6.dp else 1.dp, tween(300), label = "s")
    Surface(modifier, shape = RoundedCornerShape(28.dp), color = if (active) C.Paper else Color(0xFFFBFBFA),
        shadowElevation = lift, border = BorderStroke(if (active) 3.dp else 1.dp, border)) {
        Column(Modifier.animateContentSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(badge), contentAlignment = Alignment.Center) {
                    if (done) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(32.dp))
                    else Text("$n", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = if (active) Color.White else C.Muted)
                }
                Spacer(Modifier.width(14.dp))
                Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.semantics { heading() })
            }
            content()
        }
    }
}

/** Big RD$ input. */
@Composable
private fun MoneyInput(value: String, onChange: (String) -> Unit, label: String, onDone: () -> Unit) {
    OutlinedTextField(value, { s -> onChange(s.filter { it.isDigit() || it == '.' || it == ',' }) }, singleLine = true,
        label = { Text(label, fontSize = 17.sp) }, prefix = { Text("RD$ ", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = C.Muted) },
        textStyle = MaterialTheme.typography.headlineMedium.copy(fontSize = 34.sp, fontFeatureSettings = "tnum"),
        shape = RoundedCornerShape(20.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = C.Paper, unfocusedContainerColor = C.Paper, focusedBorderColor = C.Primary, unfocusedBorderColor = Color(0xFFD5D9D1)),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth().heightIn(min = 84.dp))
}

@Composable
private fun BigAmount(text: String, color: Color = C.Ink, size: Int = 44) =
    Text(text, style = PriceStyle, fontSize = size.sp, color = color, maxLines = 1, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })

@Composable
private fun OpenStep(v: Cuadre.View, closedView: Boolean, t: (String) -> String, lang: String, onOpen: (Long) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var amt by remember { mutableStateOf("") }
    val showDone = (v.openedByUser && !v.isClosed && !editing) || closedView
    if (showDone) {
        BigAmount(Money.formatRd(v.drawer.opening))
        val at = v.openedAt
        Text(when {
            !v.openedByUser -> t("cq_not_opened")
            at == null -> ""
            v.sessionStartedBeforeToday -> t("cq_opened_day").format(CuadreFmt.day(at, lang), CuadreFmt.time(at, lang))
            else -> t("cq_opened_at").format(CuadreFmt.time(at, lang))
        }, fontSize = 18.sp, color = C.Muted)
        if (!closedView) TextButton(onClick = { amt = Money.format(v.drawer.opening, grouping = false); editing = true }, modifier = Modifier.heightIn(min = 64.dp)) {
            Icon(Icons.Rounded.Edit, null, Modifier.size(22.dp), tint = C.Primary); Spacer(Modifier.width(6.dp))
            Text(t("cq_fix"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Primary)
        }
    } else {
        Text(t("cq_open_hint"), fontSize = 18.sp, color = C.Muted)
        val m = Money.parseMinor(amt.replace(",", ""))
        val ok = { if (m != null && m >= 0) { onOpen(m); editing = false; amt = "" } }
        MoneyInput(amt, { amt = it }, t("cq_amount"), ok)
        BubbleButton(t("cq_ok"), Modifier.fillMaxWidth(), color = C.Primary, enabled = m != null && m >= 0, minH = 84, onClick = ok)
    }
}

@Composable
private fun SalesStep(v: Cuadre.View, t: (String) -> String, open: Boolean, onToggle: () -> Unit) {
    BigAmount(Money.formatRd(v.salesNoTip), C.PrimaryDark)   // without propina, like Reportes "Total vendido"
    Text(when (v.tickets) { 0L -> t("cq_no_sales"); 1L -> t("cq_sales_one"); else -> t("cq_sales_n").format(v.tickets) }, fontSize = 18.sp, color = C.Muted)
    if (v.salesTip != 0L) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text(t("cq_total_with_tip"), fontSize = 17.sp, color = C.Muted, modifier = Modifier.weight(1f))
        Text(Money.formatRd(v.salesTotal), fontSize = 17.sp, style = PriceStyle, color = C.Ink)
    }
    val parts = listOf("CASH", "CARD", "TRANSFER", "STORE_CREDIT").mapNotNull { k -> v.byMethod[k]?.takeIf { it != 0L }?.let { k to it } }
    if (parts.isNotEmpty()) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(C.Bg).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        parts.forEach { (k, a) -> Row(Modifier.fillMaxWidth()) {
            Text(t("pay_$k"), fontSize = 17.sp, color = if (k == "CASH") C.Ink else C.Muted, fontWeight = if (k == "CASH") FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
            Text(Money.formatRd(a), fontSize = 17.sp, style = PriceStyle, color = if (k == "CASH") C.Ink else C.Muted)
        } }
    }
    if (v.tip != 0L) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(TipBg).padding(horizontal = 16.dp, vertical = 12.dp)
        .semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.VolunteerActivism, null, tint = TipInk, modifier = Modifier.size(26.dp)); Spacer(Modifier.width(10.dp))
            Text(t("cq_tip"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TipInk, modifier = Modifier.weight(1f))
            Text(Money.formatRd(v.tip), fontSize = 20.sp, style = PriceStyle, color = TipInk, fontWeight = FontWeight.Bold)
        }
        Text(t("cq_tip_sub").format(Money.formatRd(v.tipCash)), fontSize = 15.sp, color = C.Ink, lineHeight = 20.sp)
    }
    if (v.refunds.isNotEmpty()) {
        val arrow by animateFloatAsState(if (open) 180f else 0f, tween(250), label = "arrow")
        Surface(onClick = onToggle, shape = RoundedCornerShape(18.dp), color = RefundBg, border = BorderStroke(1.dp, Color(0xFFF6C9C4)),
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics { contentDescription = t("cq_refunds_line").format(v.refunds.size, Money.formatRd(v.refundsTotal)) }) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.Undo, null, tint = C.Danger, modifier = Modifier.size(24.dp)); Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(t("cq_refunds_n").format(v.refunds.size), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = C.Danger)
                    Text(t(if (open) "cq_refunds_hide" else "cq_refunds_see"), fontSize = 15.sp, color = C.Muted)
                }
                Text("−" + Money.formatRd(v.refundsTotal), fontSize = 18.sp, style = PriceStyle, color = C.Danger)
                Icon(Icons.Rounded.ExpandMore, null, tint = C.Danger, modifier = Modifier.size(28.dp).rotate(arrow))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(t("cq_net"), fontSize = 17.sp, color = C.Muted, modifier = Modifier.weight(1f))
            Text(Money.formatRd(v.netTotal), fontSize = 17.sp, style = PriceStyle, color = C.Ink)
        }
    }
}

private val RefundBg = Color(0xFFFDF0EE)
private val TipBg = Color(0xFFFFF4E0)
private val TipInk = Color(0xFF9A5B00)

/** "Devoluciones de hoy": when, what had been sold, what came back, and how the money went back. */
@Composable
private fun RefundsSection(v: Cuadre.View, t: (String) -> String, lang: String, wide: Boolean, onOpenSale: (String) -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp), color = C.Paper, shadowElevation = 1.dp, border = BorderStroke(1.dp, C.Line)) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(CircleShape).background(RefundBg), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, null, tint = C.Danger, modifier = Modifier.size(28.dp)) }
                Spacer(Modifier.width(14.dp))
                Text(t("cq_refunds_today"), fontSize = if (wide) 24.sp else 21.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.weight(1f).semantics { heading() })
                if (wide) Text("−" + Money.formatRd(v.refundsTotal), fontSize = 22.sp, style = PriceStyle, color = C.Danger)
            }
            if (!wide) Text("−" + Money.formatRd(v.refundsTotal), fontSize = 22.sp, style = PriceStyle, color = C.Danger)
            v.refunds.forEachIndexed { i, r ->
                if (i > 0) HorizontalDivider(color = C.Line)
                RefundRow(r, t, lang, wide, onOpenSale)
            }
        }
    }
}

@Composable
private fun RefundRow(r: Cuadre.Refund, t: (String) -> String, lang: String, wide: Boolean, onOpenSale: (String) -> Unit) {
    val sale = (r.originalEncf?.let { t("cq_sale_encf").format(it) } ?: t("cq_sale_at").format(CuadreFmt.time(r.originalAt, lang))) +
        " · " + Money.formatRd(r.originalTotal) + (if (Cuadre.localDate(r.originalAt, ZoneId.systemDefault()) != Cuadre.localDate(r.at, ZoneId.systemDefault()))
            " · " + CuadreFmt.day(r.originalAt, lang) else "")
    val info: @Composable ColumnScope.() -> Unit = {
        Text(sale, fontSize = 17.sp, color = C.Muted)
        Text(t("cq_returned").format(CuadreFmt.items(r)), fontSize = 18.sp, color = C.Ink, fontWeight = FontWeight.Medium, lineHeight = 24.sp)
        Text(t("cq_paid_back").format(CuadreFmt.paidBack(r, t)), fontSize = 17.sp, color = if ((r.payments["CASH"] ?: 0) != 0L) C.Danger else C.Muted, fontWeight = FontWeight.SemiBold)
        if ((r.payments["CASH"] ?: 0) == 0L) Text(t("cq_not_cash"), fontSize = 15.sp, color = C.Muted)
    }
    val time: @Composable () -> Unit = { Text(CuadreFmt.time(r.at, lang), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink, style = PriceStyle) }
    val see: @Composable (Modifier) -> Unit = { m -> OutlineBubble(t("cq_see_sale"), m) { onOpenSale(r.originalId) } }
    if (wide) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.width(130.dp)) { time() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp), content = info)
        see(Modifier.widthIn(min = 180.dp))
    } else Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        time(); info(); see(Modifier.fillMaxWidth())
    }
}

@Composable
private fun ExpectedLine(v: Cuadre.View, t: (String) -> String) {
    val d = v.drawer
    Text(t("cq_should_have"), fontSize = 18.sp, color = C.Muted)
    BigAmount(Money.formatRd(d.expected), size = 36)
    val f = buildString {
        append(t("cq_formula").format(Money.formatRd(d.opening), Money.formatRd(d.cashSales)))
        if (d.cashRefunds != 0L) append(t("cq_minus_refunds").format(Money.formatRd(d.cashRefunds)))
        if (d.other != 0L) append(t("cq_plus_other").format(Money.formatRd(d.other)))
        if (v.tipCash != 0L) append(t("cq_plus_tip").format(Money.formatRd(v.tipCash)))
    }
    Text(f, fontSize = 16.sp, color = C.Muted, lineHeight = 22.sp)
    if (v.sessionStartedBeforeToday && v.openedAt != null && !v.openedByUser) Text(t("cq_since_note"), fontSize = 15.sp, color = C.Warn, lineHeight = 21.sp)
}

@Composable
private fun CloseStep(v: Cuadre.View, t: (String) -> String, onClose: (Long) -> Unit) {
    var counted by remember { mutableStateOf("") }
    ExpectedLine(v, t)
    Text(t("cq_count_hint"), fontSize = 18.sp, color = C.Ink, fontWeight = FontWeight.Medium)
    val c = Money.parseMinor(counted.replace(",", ""))
    MoneyInput(counted, { counted = it }, t("cq_counted"), { if (c != null) onClose(c) })
    c?.let { val diff = Cuadre.difference(it, v.drawer.expected)
        Text(CuadreFmt.resultText(diff, t), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = resultColor(diff)) }
    BubbleButton(t("cq_close"), Modifier.fillMaxWidth(), color = C.Primary, enabled = c != null, minH = 84) { c?.let { counted = ""; onClose(it) } }
}

private fun resultColor(diff: Long) = when (Cuadre.result(diff)) { Cuadre.Result.EXACT -> C.Ok; Cuadre.Result.OVER -> C.Warn; Cuadre.Result.SHORT -> C.Danger }

@Composable
private fun ClosedStep(v: Cuadre.View, t: (String) -> String, lang: String, onPrint: () -> Unit, onShare: () -> Unit, onReopen: () -> Unit) {
    val c = v.closed!!; val diff = c.difference; val col = resultColor(diff)
    val bg = when (Cuadre.result(diff)) { Cuadre.Result.EXACT -> Color(0xFFE3F4E8); Cuadre.Result.OVER -> C.WarnBg; Cuadre.Result.SHORT -> Color(0xFFFDE8E6) }
    var shown by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(shown, enter = fadeIn(tween(250)) + scaleIn(spring(dampingRatio = 0.6f), initialScale = 0.9f)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(bg).padding(18.dp).semantics { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(CuadreFmt.resultText(diff, t), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = col, textAlign = TextAlign.Center)
        }
    }
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) { Text(t("cq_should_have"), fontSize = 16.sp, color = C.Muted); Text(Money.formatRd(c.expected), style = PriceStyle, fontSize = 24.sp, color = C.Ink) }
        Column(Modifier.weight(1f)) { Text(t("cq_counted"), fontSize = 16.sp, color = C.Muted); Text(Money.formatRd(c.counted), style = PriceStyle, fontSize = 24.sp, color = C.Ink) }
    }
    Text(t("cq_closed_at").format(CuadreFmt.time(c.closedAt, lang)), fontSize = 17.sp, color = C.Muted)
    OutlineBubble(t("cq_print"), Modifier.fillMaxWidth(), icon = Icons.Rounded.Print, onClick = onPrint)
    OutlineBubble(t("cq_share"), Modifier.fillMaxWidth(), icon = Icons.Rounded.Share, onClick = onShare)
    TextButton(onClick = onReopen, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics { contentDescription = t("cq_reopen") }) {
        Text(t("cq_reopen"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Primary)
    }
}

/** Prints the small cuadre summary on the paired Bluetooth printer (same settings as receipts). */
private suspend fun printCuadre(ctx: android.content.Context, g: com.listo.pos.Graph, v: Cuadre.View, t: (String) -> String, lang: String) = withContext(Dispatchers.IO) {
    val addr = g.settings.get("printer.address") ?: error(t("no_printer"))
    val paper = g.settings.get("printer.paper")?.toIntOrNull() ?: 58
    val jobLang = PrintJob.lang(g.settings.get("printer.name"), paper, g.settings.get("printer.lang"))
    val biz = g.settings.business()?.let { it.tradeName ?: it.legalName }
    val blocks = buildList<Block> {
        biz?.let { add(Block.Text(it, align = 1, bold = true)) }
        add(Block.Text(t("cq_title").uppercase(), align = 1, bold = true, big = true))
        add(Block.Text(CuadreFmt.day(v.closed?.closedAt ?: com.listo.pos.core.Clock.iso(), lang) + "  " + CuadreFmt.time(v.closed?.closedAt ?: com.listo.pos.core.Clock.iso(), lang), align = 1))
        add(Block.Rule)
        CuadreFmt.summary(v, t, lang).forEach { (l, r) -> add(Block.Pair2(l, r, bold = l == t("cq_result"))) }
        add(Block.Cut)
    }
    BluetoothSppTransport(ctx).send(addr, PrintJob.encode(blocks, paper, jobLang))
}
