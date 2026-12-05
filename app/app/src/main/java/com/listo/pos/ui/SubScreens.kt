package com.listo.pos.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.core.Money
import com.listo.pos.sub.Gate
import com.listo.pos.sub.SubCore
import com.listo.pos.sub.SubView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val RedBg = Color(0xFFFDECEA)

fun subDate(lang: String, ms: Long): String =
    DateTimeFormatter.ofPattern(if (lang == "en") "MMMM d, yyyy" else "d 'de' MMMM 'de' yyyy", if (lang == "en") Locale.US else Locale("es", "DO"))
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))
fun subDateShort(lang: String, ms: Long): String =
    DateTimeFormatter.ofPattern("d MMM yyyy", if (lang == "en") Locale.US else Locale("es", "DO")).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms)).replace(".", "")
fun subDateTime(lang: String, ms: Long): String =
    DateTimeFormatter.ofPattern(if (lang == "en") "MMM d, h:mm a" else "d MMM, h:mm a", if (lang == "en") Locale.US else Locale("es", "DO"))
        .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

/** Whole days left, counting a started day as a day: 5 DÍAS … 1 DÍA, and 0 once access is lost. */
fun subDaysLeft(ms: Long): Int = if (ms <= 0) 0 else ((ms + SubCore.DAY - 1) / SubCore.DAY).toInt()
fun subDaysText(t: (String) -> String, days: Int): String = if (days == 1) t("sub_alert_day") else t("sub_alert_days").format(days)

/** Big red banner (sales screen + Suscripción) while the unpaid grace countdown runs: PAGAR SUSCRIPCIÓN · 5 DÍAS · PERDERÁS ACCESO A LA DGII · Pagar ahora. */
@Composable
fun SubBanner(vm: AppVm, modifier: Modifier = Modifier, alsoWhenBlocked: Boolean = false) {
    val g = vm.subGate(); val t = vm.t
    val unpaidBlock = alsoWhenBlocked && g.blocked && g.reason == Gate.Reason.UNPAID
    if (!g.warn && !unpaidBlock) return
    Row(modifier.fillMaxWidth().background(C.Danger).padding(horizontal = 16.dp, vertical = 10.dp).testTag("sub_banner").semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.WarningAmber, null, tint = Color.White, modifier = Modifier.size(40.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t("sub_alert_title"), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            Text(t("sub_alert_lose"), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        Text(subDaysText(t, if (g.blocked) 0 else subDaysLeft(g.remainingMs)), color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 16.dp).testTag("sub_days"))
        BubbleButton(t("sub_pay_now"), color = Color.White, textColor = C.Danger, minH = 56) { vm.go(Screen.Subscription) }
    }
}

/** Red prompt shown once when the app starts and the countdown is running. */
@Composable
fun SubLaunchDialog(vm: AppVm) {
    if (!vm.subLaunchPrompt) return
    val g = vm.subGate(); val t = vm.t
    if (!g.warn) { vm.subLaunchPrompt = false; return }
    AlertDialog(onDismissRequest = { vm.subLaunchPrompt = false }, containerColor = RedBg, modifier = Modifier.testTag("sub_launch"),
        icon = { Icon(Icons.Rounded.WarningAmber, null, tint = C.Danger, modifier = Modifier.size(52.dp)) },
        title = { Text(t("sub_alert_title"), fontSize = 28.sp, fontWeight = FontWeight.ExtraBold, color = C.Danger, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
        text = { Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text(subDaysText(t, subDaysLeft(g.remainingMs)), fontSize = 64.sp, fontWeight = FontWeight.Black, color = C.Danger)
            Text(t("sub_alert_lose"), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = C.Danger, textAlign = TextAlign.Center)
        } },
        confirmButton = { BubbleButton(t("sub_pay_now"), color = C.Danger) { vm.subLaunchPrompt = false; vm.go(Screen.Subscription) } },
        dismissButton = { TextButton(onClick = { vm.subLaunchPrompt = false }, modifier = Modifier.heightIn(min = 56.dp)) { Text(t("sub_not_now"), fontSize = 18.sp, color = C.Muted) } })
}

/** New sales are blocked: friendly red screen. Everything else in the app keeps working. */
@Composable
fun SubBlockScreen(vm: AppVm) {
    val t = vm.t; val g = vm.subGate()
    val offline = g.reason == Gate.Reason.OFFLINE
    Column(Modifier.fillMaxSize().background(RedBg)) {
        BackBar(t("sub_title"), t("back"), vm::back)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(104.dp).clip(CircleShape).background(C.Danger), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Lock, null, tint = Color.White, modifier = Modifier.size(58.dp)) }
            Spacer(Modifier.height(20.dp))
            if (offline) {
                Text(t("sub_blocked_offline_title"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = C.Danger, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(t("sub_blocked_offline_body").format(vm.subSnap.view?.offlineDays ?: 7), fontSize = 20.sp, color = C.Ink, textAlign = TextAlign.Center, lineHeight = 28.sp, modifier = Modifier.widthIn(max = 560.dp))
            } else {   // same words as the countdown banner, at 0
                Text(t("sub_alert_title"), fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = C.Danger, textAlign = TextAlign.Center)
                Text(subDaysText(t, 0), fontSize = 72.sp, fontWeight = FontWeight.Black, color = C.Danger, modifier = Modifier.testTag("sub_days"))
                Text(t("sub_alert_lose"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = C.Danger, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(t("sub_blocked_body"), fontSize = 19.sp, color = C.Ink, textAlign = TextAlign.Center, lineHeight = 27.sp, modifier = Modifier.widthIn(max = 560.dp))
            }
            Spacer(Modifier.height(24.dp))
            if (offline) BubbleButton(t("sub_check_now"), color = C.Danger, modifier = Modifier.widthIn(min = 280.dp), icon = Icons.Rounded.Refresh) { vm.checkSub(force = true) }
            else BubbleButton(t("sub_pay_now"), color = C.Danger, modifier = Modifier.widthIn(min = 280.dp), icon = Icons.Rounded.CreditCard) { vm.go(Screen.Subscription) }
            Spacer(Modifier.height(10.dp))
            if (offline) OutlineBubble(t("sub_title")) { vm.go(Screen.Subscription) }
            Spacer(Modifier.height(16.dp))
            Text(t("sub_keep_safe"), fontSize = 17.sp, color = C.Muted, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 560.dp))
        }
    }
}

private enum class Show { ACTIVE, UNTIL, NONE, FREE, OVERDUE, UNKNOWN }

@Composable
fun SubscriptionScreen(vm: AppVm) {
    val t = vm.t; val lang = vm.lang; val ctx = LocalContext.current
    val snap = vm.subSnap; val v: SubView? = snap.view; val g = vm.subGate()
    var identity by remember { mutableStateOf<Pair<String?, String?>>(null to null) }
    LaunchedEffect(vm.g, snap.view?.rnc, vm.subTick) { identity = vm.subIdentity() }
    LaunchedEffect(Unit) { vm.subMsg = null; vm.checkSub(force = true) }
    var codeOpen by remember { mutableStateOf(true) }; var code by remember { mutableStateOf("") }
    var rncIn by remember { mutableStateOf("") }; var nameIn by remember { mutableStateOf("") }
    val now = maxOf(vm.clock(), snap.maxSeenMs)
    val show = when {
        v == null -> Show.UNKNOWN
        v.state == "free" -> Show.FREE
        SubCore.access(v, now) == "ok" -> if (v.cancelAtPeriodEnd) Show.UNTIL else Show.ACTIVE
        v.state == "none" -> Show.NONE
        else -> Show.OVERDUE
    }
    val red = g.warn || g.blocked || show == Show.OVERDUE
    val (chipText, chipColor) = when (show) {
        Show.ACTIVE -> t("sub_status_active") to C.Ok
        Show.UNTIL -> t("sub_status_until").format(v?.periodEnd?.let { subDate(lang, it) } ?: "") to C.Warn
        Show.FREE -> t("sub_status_free") to C.Ok
        Show.NONE, Show.UNKNOWN -> t("sub_status_none") to (if (red) C.Danger else C.Muted)
        Show.OVERDUE -> t("sub_status_overdue") to C.Danger
    }
    val explain = t(when (show) { Show.ACTIVE -> "sub_explain_active"; Show.UNTIL -> "sub_explain_until"; Show.FREE -> "sub_explain_free"; Show.NONE -> "sub_explain_none"; Show.OVERDUE -> "sub_explain_overdue"; Show.UNKNOWN -> if ((identity.first ?: v?.rnc) == null) "sub_explain_no_rnc" else "sub_explain_unknown" })
    val monthly = v?.monthlyCents ?: 100000L   // monthly plan only (no annual option on Android)
    val payOk = v?.paymentsAvailable == true
    Column(Modifier.fillMaxSize().background(C.Bg).testTag("sub_screen")) {
        BackBar(t("sub_title"), t("back"), vm::back) { if (vm.subBusy) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 4.dp) }
        SubBanner(vm, alsoWhenBlocked = true)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
          Column(Modifier.widthIn(max = 720.dp).align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // ---- status
            Surface(shape = CardShape, color = if (red) RedBg else C.Paper, border = BorderStroke(if (red) 2.dp else 1.dp, if (red) C.Danger else C.Line), shadowElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(64.dp).clip(CircleShape).background(chipColor.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
                        Icon(when (show) { Show.FREE -> Icons.Rounded.CardGiftcard; Show.ACTIVE -> Icons.Rounded.CheckCircle; Show.UNTIL -> Icons.Rounded.Schedule; else -> Icons.Rounded.ErrorOutline }, null, tint = chipColor, modifier = Modifier.size(38.dp)) }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(chipText, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, color = chipColor, modifier = Modifier.testTag("sub_status"))
                        Text(explain, fontSize = 18.sp, color = C.Ink, lineHeight = 25.sp)
                    }
                }
            }
            // ---- Mis facturas: one compact folder row (opens the list of paid charges)
            if ((identity.first ?: v?.rnc) != null) Surface(onClick = { vm.subOpenInvoices() }, shape = CardShape, color = C.Paper, border = BorderStroke(1.dp, C.Line), shadowElevation = 1.dp,
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).testTag("sub_invoices_row")) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(C.PrimarySoft), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Folder, null, tint = C.Primary) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) { Text(t("sub_inv_title"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink); Text(t("sub_inv_row_help"), fontSize = 16.sp, color = C.Muted) }
                    Icon(Icons.Rounded.ChevronRight, null, tint = C.Muted)
                }
            }
            // ---- who
            val rnc = identity.first ?: v?.rnc
            if (rnc == null) {
                // No RNC yet: one big button opens the step-by-step setup (price → negocio y RNC → pagar con HandyPay)
                BubbleButton(t("sub_start"), modifier = Modifier.fillMaxWidth().testTag("sub_start"), minH = 96, icon = Icons.Rounded.CreditCard,
                    sub = t("sub_price_month").format(Money.formatRd(monthly))) { vm.subMsg = null; vm.go(Screen.SubWizard) }
            } else CardBox {
                InfoRow(t("sub_business"), identity.second ?: v?.name ?: "—", null)
                HorizontalDivider(color = C.Line, modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(t("sub_rnc"), rnc, t("sub_rnc_help"))
                HorizontalDivider(color = C.Line, modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(t("sub_price"), t("sub_price_month").format(Money.formatRd(monthly)), t("sub_price_help"))
                HorizontalDivider(color = C.Line, modifier = Modifier.padding(vertical = 8.dp))
                InfoRow(t("sub_next"), if (show == Show.FREE) t("sub_next_free") else if ((show == Show.ACTIVE || show == Show.UNTIL) && v?.periodEnd != null) subDate(lang, v.periodEnd) else "—", t("sub_next_help"))
            }
            // ---- RNC para crédito fiscal (Rafael's e-CF for each charge: E31 with this RNC, else E32)
            if (rnc != null && show != Show.FREE && v?.ecfAvailable == true) SubBuyerRncCard(vm, v.buyerRnc)
            // ---- actions
            if (show != Show.FREE && rnc != null) {
                CardBox {
                    if (!(show == Show.ACTIVE)) {
                        BubbleButton(t("sub_btn_subscribe"), enabled = payOk && !vm.subBusy, modifier = Modifier.fillMaxWidth().testTag("sub_subscribe"), icon = Icons.Rounded.CreditCard,
                            sub = t("sub_price_month").format(Money.formatRd(monthly))) { vm.subSubscribe(ctx, annual = false) }
                        if (!payOk && v != null) { Text(t("sub_soon"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = C.Warn, modifier = Modifier.padding(top = 8.dp)); Text(t("sub_soon_help"), fontSize = 17.sp, color = C.Muted) }
                        else if (payOk) Text(t("sub_pay_hint"), fontSize = 17.sp, color = C.Muted, modifier = Modifier.padding(top = 8.dp))
                        Spacer(Modifier.height(12.dp))
                    }
                    OutlineBubble(t("sub_btn_manage"), modifier = Modifier.fillMaxWidth().testTag("sub_manage"), icon = Icons.Rounded.Settings) { if (payOk && v?.canManage == true && !vm.subBusy) vm.subManage(ctx) else vm.subMsg = if (!payOk) "sub_soon" else "sub_err_nomanage" }
                    Text(t("sub_manage_help"), fontSize = 17.sp, color = C.Muted, modifier = Modifier.padding(top = 6.dp))
                }
            }
            // ---- promo code: always there (also before an RNC is saved: then it uses the RNC typed above)
            if (show != Show.FREE) {
                CardBox {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.CardGiftcard, null, tint = C.Primary); Spacer(Modifier.width(10.dp))
                        Text(t("sub_code_have"), fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { codeOpen = !codeOpen }, modifier = Modifier.heightIn(min = 56.dp).testTag("sub_code_toggle")) { Text(if (codeOpen) t("sub_close") else t("sub_code_open"), fontSize = 18.sp) }
                    }
                    if (codeOpen) {
                        Field(t("sub_code_label"), code, { code = it.uppercase().take(40) }, modifier = Modifier.testTag("sub_code"))
                        if (rnc == null && code.isNotBlank()) {   // no RNC saved: ask for it here so a code works without going through payment
                            Field(t("sub_rnc"), rncIn, { rncIn = it.filter(Char::isDigit).take(11) }, numeric = true, help = t("sub_rnc_ask_help"), modifier = Modifier.testTag("sub_code_rnc"))
                            Field(t("sub_name_ask"), nameIn, { nameIn = it }, help = t("sub_name_ask_help"), modifier = Modifier.testTag("sub_code_name"))
                        }
                        Spacer(Modifier.height(8.dp))
                        BubbleButton(t("sub_code_use"), enabled = code.trim().length >= 4 && !vm.subBusy, modifier = Modifier.fillMaxWidth().testTag("sub_code_use")) { if (rnc == null) vm.subRedeem(code, rncIn, nameIn) else vm.subRedeem(code) }
                    }
                }
            }
            vm.subMsg?.takeIf { !it.startsWith("sub_cf_") }?.let { k -> Surface(shape = RoundedCornerShape(18.dp), color = if (k == "sub_code_ok") C.PrimarySoft else C.AccentSoft, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                Column(Modifier.padding(14.dp)) {
                    Text(t(k), fontSize = 18.sp, color = C.Ink, lineHeight = 25.sp)
                    if (k == "sub_err_cert") OutlineBubble(t("sub_go_dgii"), Modifier.padding(top = 8.dp)) { vm.go(Screen.Wizard) } } } }
            // ---- footer
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(snap.lastOkMs?.let { t("sub_checked").format(subDateTime(lang, it)) } ?: t("sub_never_checked"), fontSize = 16.sp, color = C.Muted, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.checkSub(force = true) }, modifier = Modifier.heightIn(min = 56.dp)) { Icon(Icons.Rounded.Refresh, null); Spacer(Modifier.width(6.dp)); Text(t("sub_refresh"), fontSize = 18.sp) }
            }
            Text(t("sub_keep_safe"), fontSize = 17.sp, color = C.Muted, lineHeight = 24.sp)
            Spacer(Modifier.height(16.dp))
          }
        }
    }
}

/** "Suscribirse": 1) lo que vas a pagar, 2) tu negocio y RNC (saved like the old Guardar), 3) pagar con HandyPay (monthly, automatic). */
@Composable
fun SubWizardScreen(vm: AppVm) {
    val t = vm.t; val ctx = LocalContext.current; val v = vm.subSnap.view
    var step by rememberSaveable { mutableIntStateOf(1) }
    var identity by remember { mutableStateOf<Pair<String?, String?>>(null to null) }
    var dgiiRnc by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(vm.g, step) { identity = vm.subIdentity(); dgiiRnc = vm.subDgiiRnc() }
    var rncIn by rememberSaveable { mutableStateOf("") }; var nameIn by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(identity) { if (rncIn.isEmpty()) identity.first?.let { rncIn = it }; if (nameIn.isEmpty()) identity.second?.let { nameIn = it } }
    // With a DGII setup the RNC is that one (the relay checks the subscription against the RNC of the certificate): shown, not editable.
    LaunchedEffect(dgiiRnc) { dgiiRnc?.let { rncIn = it } }
    val monthly = v?.monthlyCents ?: 100000L; val price = t("sub_price_month").format(Money.formatRd(monthly))
    val back: () -> Unit = { vm.subMsg = null; if (step > 1) step-- else vm.back() }
    androidx.activity.compose.BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().background(C.Bg).testTag("sub_wizard")) {
        BackBar(t("sub_title"), t("back"), back) { if (vm.subBusy) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 4.dp) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
          Column(Modifier.widthIn(max = 720.dp).align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // step indicator
            Text(t("sub_wz_step").format(step, 3), fontSize = 17.sp, color = C.Muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("sub_wz_step"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                (1..3).forEach { i -> Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(if (i <= step) C.Primary else C.Line)) } }
            when (step) {
                1 -> CardBox {
                    Text(t("sub_wz1_title"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                    Spacer(Modifier.height(10.dp))
                    Text(price, fontSize = 28.sp, fontWeight = FontWeight.Black, color = C.PrimaryDark, modifier = Modifier.testTag("sub_wz_price"))
                    Spacer(Modifier.height(10.dp))
                    listOf("sub_wz1_b1", "sub_wz1_b2", "sub_wz1_b3").forEach { k -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = C.Ok, modifier = Modifier.size(26.dp)); Spacer(Modifier.width(10.dp))
                        Text(t(k), fontSize = 19.sp, color = C.Ink, lineHeight = 26.sp) } }
                    Spacer(Modifier.height(14.dp))
                    BubbleButton(t("sub_wz_next"), modifier = Modifier.fillMaxWidth().testTag("sub_wz_next")) { step = 2 }
                }
                2 -> CardBox {
                    Text(t("sub_wz2_title"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                    Field(t("sub_name_ask"), nameIn, { nameIn = it }, help = t("sub_name_ask_help"), modifier = Modifier.padding(top = 8.dp).testTag("sub_wz_name"))
                    if (dgiiRnc != null) Column(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("sub_wz_rnc_locked")) {
                        Text(t("sub_rnc"), fontSize = 16.sp, color = C.Muted, fontWeight = FontWeight.SemiBold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Lock, null, tint = C.Muted, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
                            Text(dgiiRnc!!, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink) }
                        Text(t("sub_rnc_from_dgii"), fontSize = 16.sp, color = C.Muted)
                    }
                    else Field(t("sub_rnc"), rncIn, { rncIn = it.filter(Char::isDigit).take(11) }, numeric = true, help = t("sub_rnc_ask_help"), modifier = Modifier.testTag("sub_wz_rnc"))
                    Spacer(Modifier.height(8.dp))
                    BubbleButton(t("sub_wz_next"), enabled = rncIn.length == 9 || rncIn.length == 11, modifier = Modifier.fillMaxWidth().testTag("sub_wz_next")) {
                        if (identity.first == null || identity.first != rncIn || identity.second != nameIn.trim()) vm.subSaveManual(rncIn, nameIn)
                        step = 3 }
                }
                else -> CardBox {
                    Text(t("sub_wz3_title"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                    Spacer(Modifier.height(8.dp))
                    InfoRow(t("sub_business"), nameIn.trim().ifEmpty { "—" }, null)
                    HorizontalDivider(color = C.Line, modifier = Modifier.padding(vertical = 8.dp))
                    InfoRow(t("sub_rnc"), rncIn, null)
                    HorizontalDivider(color = C.Line, modifier = Modifier.padding(vertical = 8.dp))
                    InfoRow(t("sub_price"), price, t("sub_wz3_auto"))
                    Spacer(Modifier.height(14.dp))
                    BubbleButton(t("sub_wz_pay"), enabled = !vm.subBusy && v?.paymentsAvailable != false, minH = 88, icon = Icons.Rounded.CreditCard, modifier = Modifier.fillMaxWidth().testTag("sub_wz_pay")) {
                        vm.subSubscribe(ctx, annual = false) { vm.back() } }
                    if (v != null && !v.paymentsAvailable) { Text(t("sub_soon"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = C.Warn, modifier = Modifier.padding(top = 8.dp)); Text(t("sub_soon_help"), fontSize = 17.sp, color = C.Muted) }
                    else Text(t("sub_pay_hint"), fontSize = 17.sp, color = C.Muted, modifier = Modifier.padding(top = 8.dp))
                }
            }
            vm.subMsg?.let { k -> Surface(shape = RoundedCornerShape(18.dp), color = C.AccentSoft, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(t(k), fontSize = 18.sp, color = C.Ink, lineHeight = 25.sp, modifier = Modifier.padding(14.dp)) } }
          }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String, help: String?, second: String? = null) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 16.sp, color = C.Muted, fontWeight = FontWeight.SemiBold)
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink)
        if (second != null) Text(second, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = C.Ink)
        if (help != null) Text(help, fontSize = 16.sp, color = C.Muted, lineHeight = 22.sp)
    }
}

/** Mis facturas: one row per paid charge (date, period, amount). Tapping a row downloads the PDF "Comprobante de pago" and opens the share sheet. */
@Composable
fun SubInvoicesScreen(vm: AppVm) {
    val t = vm.t; val lang = vm.lang; val ctx = LocalContext.current
    var ecfOpen by remember { mutableStateOf<com.listo.pos.sub.InvRow?>(null) }
    ecfOpen?.let { inv -> inv.ecf?.let { e -> EcfDialog(vm, inv, e) { ecfOpen = null } } }
    Column(Modifier.fillMaxSize().background(C.Bg).testTag("sub_invoices_screen")) {
        BackBar(t("sub_inv_title"), t("back"), vm::back) { if (vm.subBusy) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 4.dp) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
            Column(Modifier.widthIn(max = 720.dp).align(Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                vm.subMsg?.let { k -> Surface(shape = RoundedCornerShape(18.dp), color = C.AccentSoft, modifier = Modifier.fillMaxWidth()) { Text(t(k), fontSize = 18.sp, color = C.Ink, modifier = Modifier.padding(14.dp)) } }
                if (vm.subBusy && vm.subInvoices.isEmpty()) Text(t("sub_inv_loading"), fontSize = 17.sp, color = C.Muted)
                if (!vm.subBusy && vm.subInvoices.isEmpty()) CardBox { Text(t("sub_inv_empty"), fontSize = 19.sp, color = C.Ink, lineHeight = 26.sp) }
                vm.subInvoices.forEach { i ->
                    Surface(onClick = { vm.subOpenInvoice(ctx, i.id) }, shape = CardShape, color = C.Paper, border = BorderStroke(1.dp, C.Line), shadowElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp).testTag("sub_invoice_" + i.id)) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(C.PrimarySoft), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Description, null, tint = C.Primary) }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(subDateShort(lang, i.paidAt), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                                Text(t("sub_inv_period").format(subDateShort(lang, i.periodStart), subDateShort(lang, i.periodEnd)), fontSize = 16.sp, color = C.Muted)
                                Text(t("sub_inv_tap"), fontSize = 15.sp, color = C.Primary, fontWeight = FontWeight.SemiBold)
                                i.ecf?.let { e -> EcfChip(t, e, Modifier.padding(top = 8.dp).testTag("sub_ecf_" + i.id)) { ecfOpen = i } }
                            }
                            Text(Money.formatRd(i.amountCents), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                        }
                    }
                }
                if (vm.subInvoices.isNotEmpty()) Text(t(if (vm.subInvoices.any { it.ecf != null }) "sub_inv_note_ecf" else "sub_inv_note"), fontSize = 16.sp, color = C.Muted, lineHeight = 22.sp)
            }
        }
    }
}


/** "RNC para crédito fiscal": optional; saved at the relay. Empty = factura de consumo (E32). */
@Composable
private fun SubBuyerRncCard(vm: AppVm, saved: String?) {
    val t = vm.t
    var cf by remember(saved) { mutableStateOf(saved.orEmpty()) }
    CardBox(Modifier.testTag("sub_cf_card")) {
        Text(t("sub_cf_title"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink)
        Field(t("sub_cf_label"), cf, { cf = it.filter(Char::isDigit).take(11) }, numeric = true, help = t("sub_cf_help"), modifier = Modifier.padding(top = 6.dp).testTag("sub_cf_rnc"))
        if (saved != null) Text(t("sub_cf_now").format(saved), fontSize = 16.sp, color = C.Ok, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        vm.subMsg?.takeIf { it.startsWith("sub_cf_") }?.let { k -> Surface(shape = RoundedCornerShape(14.dp), color = if (k == "sub_cf_bad") RedBg else C.PrimarySoft, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(t(k), fontSize = 17.sp, color = if (k == "sub_cf_bad") C.Danger else C.Ink, fontWeight = FontWeight.SemiBold, lineHeight = 23.sp, modifier = Modifier.padding(12.dp).testTag("sub_cf_msg")) } }
        Spacer(Modifier.height(8.dp))
        BubbleButton(t("sub_cf_save"), enabled = !vm.subBusy && cf != saved.orEmpty() && (cf.isEmpty() || cf.length == 9 || cf.length == 11), modifier = Modifier.fillMaxWidth().testTag("sub_cf_save")) { vm.subSaveBuyerRnc(cf) }
    }
}

private fun ecfColor(e: com.listo.pos.sub.EcfInfo) = when { e.accepted -> C.Ok; e.rejected -> C.Danger; else -> C.Warn }
private fun ecfStatus(t: (String) -> String, e: com.listo.pos.sub.EcfInfo) = t("sub_ecf_st_" + e.status).let { if (it == "sub_ecf_st_" + e.status) e.statusLabel else it }

/** Compact "Factura e-CF · E32… · estado" button on a charge row. */
@Composable
private fun EcfChip(t: (String) -> String, e: com.listo.pos.sub.EcfInfo, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = C.PrimarySoft, border = BorderStroke(1.dp, C.Primary.copy(alpha = .35f)), modifier = modifier.heightIn(min = 48.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.QrCode2, null, tint = C.Primary, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
            Text(t("sub_ecf_btn") + (e.encf?.let { " · $it" } ?: ""), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = C.PrimaryDark)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(10.dp).clip(CircleShape).background(ecfColor(e))); Spacer(Modifier.width(6.dp))
            Text(ecfStatus(t, e), fontSize = 15.sp, color = ecfColor(e), fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Factura e-CF: e-NCF, DGII status, QR; share or print the PDF. */
@Composable
private fun EcfDialog(vm: AppVm, inv: com.listo.pos.sub.InvRow, e: com.listo.pos.sub.EcfInfo, onClose: () -> Unit) {
    val t = vm.t; val ctx = LocalContext.current
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = CardShape, color = C.Paper, modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(.92f).testTag("sub_ecf_dialog")) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(e.typeName ?: t("sub_ecf_title"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                if (e.test) Surface(shape = RoundedCornerShape(14.dp), color = C.WarnBg, modifier = Modifier.fillMaxWidth()) {
                    Text(t("sub_ecf_test"), fontSize = 16.sp, color = C.Warn, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp, modifier = Modifier.padding(12.dp)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        InfoRow(t("sub_ecf_encf"), e.encf ?: "—", null)
                        Column { Text(t("sub_ecf_status"), fontSize = 16.sp, color = C.Muted, fontWeight = FontWeight.SemiBold)
                            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(12.dp).clip(CircleShape).background(ecfColor(e))); Spacer(Modifier.width(8.dp))
                                Text(ecfStatus(t, e), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ecfColor(e), modifier = Modifier.testTag("sub_ecf_status")) } }
                        InfoRow(t("sub_ecf_date"), e.issueDate?.replace('-', '/') ?: subDateShort(vm.lang, inv.paidAt), null)
                        e.buyerRnc?.let { InfoRow(t("sub_ecf_buyer"), it, null) }
                        e.securityCode?.let { InfoRow(t("sub_ecf_code"), it, null) }
                        InfoRow(t("sub_price"), Money.formatRd(inv.amountCents), null)
                    }
                    e.qrUrl?.let { url -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(start = 12.dp)) {
                        val bmp = remember(url) { qrBitmap(url, 480) }
                        androidx.compose.foundation.Image(bmp.asImageBitmap(), null, modifier = Modifier.size(180.dp).testTag("sub_ecf_qr"))
                        Text(t("sub_ecf_qr_help"), fontSize = 14.sp, color = C.Muted, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 180.dp)) } }
                }
                vm.subMsg?.let { k -> Text(t(k), fontSize = 16.sp, color = C.Danger) }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    BubbleButton(t("sub_ecf_share"), enabled = !vm.subBusy && e.encf != null, icon = Icons.Rounded.Share, modifier = Modifier.weight(1f).testTag("sub_ecf_share")) { vm.subOpenEcf(ctx, inv.id, print = false) }
                    BubbleButton(t("sub_ecf_print"), enabled = !vm.subBusy && e.encf != null, icon = Icons.Rounded.Print, modifier = Modifier.weight(1f).testTag("sub_ecf_print")) { vm.subOpenEcf(ctx, inv.id, print = true) }
                }
                OutlineBubble(t("sub_ecf_close"), Modifier.fillMaxWidth()) { onClose() }
            }
        }
    }
}
