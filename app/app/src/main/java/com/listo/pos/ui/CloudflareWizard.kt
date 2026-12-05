package com.listo.pos.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.cf.CfError
import com.listo.pos.cf.CfNode
import com.listo.pos.cf.P12Keys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Cloudflare": the business's own e-CF inbox (buzón) on its FREE Cloudflare account. Same weight as "Configurar DGII":
 * one small step per screen, big picture, "¿Qué es esto?" and "Necesito ayuda" on every step, progress saved (cf.step).
 */
enum class CfStep(val key: String, val icons: List<ImageVector>, val tint: Color) {
    PORQUE("cf_why", listOf(Icons.Rounded.MoveToInbox, Icons.Rounded.Cloud, Icons.Rounded.Schedule), Color(0xFFF38020)),
    CUENTA("cf_account", listOf(Icons.Rounded.PersonAdd, Icons.Rounded.MarkEmailRead), Color(0xFFF38020)),
    TOKEN("cf_token", listOf(Icons.Rounded.Key, Icons.Rounded.ContentCopy), Color(0xFF7C3AED)),
    CONECTAR("cf_connect", listOf(Icons.Rounded.Link, Icons.Rounded.Language), Color(0xFF3B5BDB)),
    INSTALAR("cf_install", listOf(Icons.Rounded.CloudUpload, Icons.Rounded.Draw), Color(0xFF0F6E66)),
    PRUEBA("cf_test", listOf(Icons.Rounded.WifiTethering, Icons.Rounded.CheckCircle), Color(0xFF15803D)),
    LISTO("cf_done", listOf(Icons.Rounded.TaskAlt, Icons.Rounded.AccountBalance), Color(0xFF15803D));
}

@Composable
fun CloudflareScreen(vm: AppVm, startStep: Int? = null) {
    val t = vm.t; val g = vm.g ?: return
    val steps = CfStep.entries
    var v by remember { mutableStateOf<CfNode.View?>(null) }
    var i by remember { mutableIntStateOf(-1) }
    var helpOpen by remember { mutableStateOf(false) }; var needHelp by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        val nv = withContext(vm.dbx) { g.cf.view() }; v = nv
        if (i < 0) i = (startStep ?: if (nv.green) CfStep.LISTO.ordinal else nv.step).coerceIn(0, steps.size - 1)
        vm.cfRefresh()
    }
    if (i < 0) return
    LaunchedEffect(i) { val k = i; withContext(vm.dbx) { g.cf.saveStep(k) } }
    val vv = v ?: return
    fun done(s: CfStep) = when (s) {
        CfStep.PORQUE -> i > 0 || vv.connected
        CfStep.CUENTA, CfStep.TOKEN -> vv.connected
        CfStep.CONECTAR -> vv.connected && vv.subdomain != null
        CfStep.INSTALAR -> vv.installed
        CfStep.PRUEBA, CfStep.LISTO -> vv.green
    }
    val step = steps[i]
    fun next() { tick++; if (i < steps.size - 1) i++ }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("cf_title"), t("back"), { if (i == 0) vm.back() else i-- }) { OutlineBubble("?") { needHelp = true } }
        WizProgress(vm, i, steps.size, steps.map(::done)) { i = it }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp).animateContentSize()) {
            StepPicture(step.icons, step.tint)
            Text(t("${step.key}_t"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink, lineHeight = 36.sp,
                modifier = Modifier.padding(top = 16.dp).semantics { heading() })
            Text(t("${step.key}_a"), fontSize = 20.sp, color = C.Muted, lineHeight = 28.sp, modifier = Modifier.padding(vertical = 8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { helpOpen = true }, modifier = Modifier.semantics { contentDescription = "cf_what" }) {
                    Icon(Icons.AutoMirrored.Rounded.HelpOutline, null, Modifier.size(26.dp)); Spacer(Modifier.width(8.dp)); Text(t("what_is_this"), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = { needHelp = true }, modifier = Modifier.semantics { contentDescription = "cf_need_help" }) {
                    Icon(Icons.Rounded.SupportAgent, null, Modifier.size(26.dp)); Spacer(Modifier.width(8.dp)); Text(t("cf_need_help"), fontSize = 19.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(8.dp))
            when (step) {
                CfStep.PORQUE -> CfPorque(vm, ::next)
                CfStep.CUENTA -> CfCuenta(vm, ::next)
                CfStep.TOKEN -> CfToken(vm, ::next)
                CfStep.CONECTAR -> CfConectar(vm, vv, { tick++ }, ::next)
                CfStep.INSTALAR -> CfInstalar(vm, vv, { tick++ }, ::next)
                CfStep.PRUEBA -> CfPrueba(vm, vv, { tick++ }, ::next)
                CfStep.LISTO -> CfListo(vm, vv) { tick++ }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (helpOpen) AlertDialog(onDismissRequest = { helpOpen = false },
        title = { Text(t("what_is_this"), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(t("${step.key}_q"), fontSize = 19.sp, lineHeight = 27.sp) } },
        confirmButton = { BubbleButton(t("understood")) { helpOpen = false } })
    if (needHelp) AlertDialog(onDismissRequest = { needHelp = false },
        title = { Text(t("cf_need_help"), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(t("${step.key}_help"), fontSize = 19.sp, lineHeight = 27.sp)
            Spacer(Modifier.height(12.dp)); Text(t("cf_help_saved"), fontSize = 17.sp, color = C.Muted, lineHeight = 24.sp)
        } },
        dismissButton = { OutlineBubble(t("guide_title")) { needHelp = false; vm.go(Screen.Guide) } },
        confirmButton = { BubbleButton(t("understood")) { needHelp = false } })
}

// ---------------------------------------------------------------- small pieces

@Composable private fun Numbered(n: Int, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(C.PrimarySoft), contentAlignment = Alignment.Center) {
            Text("$n", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Primary) }
        Spacer(Modifier.width(12.dp))
        Text(text, fontSize = 19.sp, color = C.Ink, lineHeight = 27.sp, modifier = Modifier.weight(1f).padding(top = 3.dp))
    }
}

/** Simple drawing of a Cloudflare page: browser bar + the fields/buttons to touch (highlighted in amber with a finger). */
@Composable private fun MockPage(url: String, rows: List<Pair<String, String?>>, tap: Set<Int>) {
    Surface(shape = RoundedCornerShape(20.dp), color = C.Paper, border = BorderStroke(2.dp, C.Line), shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics { contentDescription = "illustration" }) {
        Column {
            Row(Modifier.fillMaxWidth().background(C.Chip).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(Color(0xFFEF4444), Color(0xFFF59E0B), Color(0xFF22C55E)).forEach { Box(Modifier.padding(end = 6.dp).size(12.dp).clip(CircleShape).background(it)) }
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(C.Paper).padding(horizontal = 14.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp), tint = C.Ok); Spacer(Modifier.width(6.dp))
                        Text(url, fontSize = 16.sp, color = C.Ink, maxLines = 1) }
                }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0xFFF38020)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Cloud, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(8.dp)); Text("Cloudflare", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = C.Ink)
                }
                rows.forEachIndexed { k, (label, value) ->
                    val hot = k in tap
                    val isButton = value == null
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (isButton) (if (hot) Color(0xFFF38020) else C.Chip) else C.Paper)
                            .border(if (hot) 3.dp else 1.dp, if (hot) C.Accent else C.Line, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp)) {
                            if (isButton) Text(label, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if (hot) Color.White else C.Ink)
                            else Column { Text(label, fontSize = 14.sp, color = C.Muted); Text(value!!, fontSize = 17.sp, color = C.Ink, fontFamily = FontFamily.Monospace) }
                        }
                        Box(Modifier.width(44.dp), contentAlignment = Alignment.Center) { if (hot) Icon(Icons.Rounded.TouchApp, null, tint = C.Accent, modifier = Modifier.size(34.dp)) }
                    }
                }
            }
        }
    }
}

private fun open(ctx: android.content.Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

@Composable private fun GreenCard(text: String, sub: String? = null) {
    Surface(shape = CardShape, color = Color(0xFFE7F6EC), border = BorderStroke(2.dp, C.Ok), modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = C.Ok, modifier = Modifier.size(48.dp)); Spacer(Modifier.width(14.dp))
            Column { Text(text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = C.Ok); if (sub != null) Text(sub, fontSize = 17.sp, color = C.Ink, lineHeight = 23.sp) }
        }
    }
}

@Composable internal fun CfStatusCard(vm: AppVm, v: CfNode.View?) {
    val t = vm.t
    val (txt, col, ic) = when {
        v == null || !v.installed -> Triple(t("cf_status_missing"), C.Warn, Icons.Rounded.CloudOff)
        v.down -> Triple(t("cf_status_down"), C.Danger, Icons.Rounded.CloudOff)
        v.green -> Triple(t("cf_status_ok"), C.Ok, Icons.Rounded.CloudDone)
        else -> Triple(t("cf_status_untested"), C.Warn, Icons.Rounded.Cloud)
    }
    Surface(shape = CardShape, color = col.copy(alpha = .10f), border = BorderStroke(2.dp, col), modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ic, null, tint = col, modifier = Modifier.size(40.dp)); Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(txt, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = col)
                v?.healthOkMs?.takeIf { v.installed }?.let { Text(t("cf_last_check").format(localTime(java.time.Instant.ofEpochMilli(it).toString())), fontSize = 16.sp, color = C.Muted) }
            }
        }
    }
}

@Composable internal fun UrlRows(vm: AppVm, urls: CfNode.Urls) {
    val t = vm.t; val clip = LocalClipboardManager.current
    listOf(Triple(t("ep_relay_rec"), urls.recepcion, "cf_field_rec"), Triple(t("ep_relay_apr"), urls.aprobacion, "cf_field_apr"), Triple(t("ep_relay_auth"), urls.autenticacion, "cf_field_auth")).forEach { (label, u, field) ->
        CardBox(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text(label, fontSize = 18.sp, color = C.Ink, fontWeight = FontWeight.Bold)
            Text(t(field), fontSize = 15.sp, color = C.Muted, lineHeight = 21.sp)
            Text(u, fontSize = 17.sp, color = C.Ink, fontFamily = FontFamily.Monospace, lineHeight = 23.sp, modifier = Modifier.padding(vertical = 4.dp))
            OutlineBubble(t("cf_copy"), icon = Icons.Rounded.ContentCopy) { clip.setText(AnnotatedString(u)); vm.toast = t("cf_copied") }
        }
    }
}

// ---------------------------------------------------------------- steps

@Composable private fun CfPorque(vm: AppVm, next: () -> Unit) {
    val t = vm.t
    CardBox(Modifier.fillMaxWidth()) { listOf("cf_why_1", "cf_why_2", "cf_why_3").forEachIndexed { k, s -> Numbered(k + 1, t(s)) } }
    Para(t("cf_why_free"), C.Ok)
    NextButton(vm, label = t("wz_start"), onClick = next)
}

@Composable private fun CfCuenta(vm: AppVm, next: () -> Unit) {
    val t = vm.t; val ctx = LocalContext.current
    BubbleButton(t("cf_open_signup"), Modifier.fillMaxWidth(), color = Color(0xFFF38020), icon = Icons.Rounded.OpenInBrowser, sub = "dash.cloudflare.com/sign-up") { open(ctx, "https://dash.cloudflare.com/sign-up") }
    MockPage("dash.cloudflare.com/sign-up", listOf(t("cf_m_email") to "tu@correo.com", t("cf_m_password") to "••••••••••", "Sign up" to null), setOf(0, 1, 2))
    (1..5).forEach { Numbered(it, t("cf_account_$it")) }
    MockPage("Gmail · Cloudflare", listOf(t("cf_m_mail_subject") to "Verify your email address", "Verify email" to null), setOf(1))
    Para(t("cf_no_password"), C.Muted)
    NextButton(vm, label = t("cf_account_ready"), onClick = next)
}

@Composable private fun CfToken(vm: AppVm, next: () -> Unit) {
    val t = vm.t; val ctx = LocalContext.current
    BubbleButton(t("cf_open_tokens"), Modifier.fillMaxWidth(), color = Color(0xFFF38020), icon = Icons.Rounded.OpenInBrowser, sub = "dash.cloudflare.com/profile/api-tokens") {
        open(ctx, "https://dash.cloudflare.com/profile/api-tokens") }
    (1..4).forEach { Numbered(it, t("cf_token_$it")) }
    MockPage("dash.cloudflare.com/profile/api-tokens", listOf("Token name" to "CajitaRD",
        "Account · Workers Scripts" to "Edit", "Account · Workers KV Storage" to "Edit", "Account · Account Settings" to "Read",
        "Account Resources" to "Include · " + t("cf_m_your_account")), setOf(1, 2, 3))
    (5..8).forEach { Numbered(it, t("cf_token_$it")) }
    MockPage("dash.cloudflare.com/profile/api-tokens", listOf("Continue to summary" to null, "Create Token" to null, t("cf_m_token") to "Ab3x••••••••••••••  Copy"), setOf(1, 2))
    Para(t("cf_token_safe"), C.Muted)
    NextButton(vm, label = t("cf_token_copied"), onClick = next)
}

@Composable private fun CfConectar(vm: AppVm, v: CfNode.View, changed: () -> Unit, next: () -> Unit) {
    val t = vm.t; val g = vm.g ?: return; val scope = rememberCoroutineScope()
    var tok by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }
    var sub by remember { mutableStateOf("") }; var changing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { sub = withContext(vm.dbx) { com.listo.pos.cf.CfApi.cleanSubdomain(g.settings.business()?.let { it.tradeName ?: it.legalName } ?: "") } }
    if (v.connected) GreenCard(t("cf_connected").format(v.accountName ?: "Cloudflare"), v.subdomain?.let { "https://cajitard-ecf.$it.workers.dev" })
    if (!v.connected || changing) {
        Field(t("cf_paste_token"), tok, { tok = it.trim(); err = null }, password = true, big = true, help = t("cf_paste_token_help"), error = err)
        BubbleButton(if (busy) t("cf_connecting") else t("cf_connect_btn"), Modifier.fillMaxWidth().padding(top = 8.dp), color = C.Ok, enabled = !busy && tok.length >= 20, icon = Icons.Rounded.Link) {
            busy = true; val tk = tok
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { g.cf.connect(tk) } }
                busy = false
                r.onSuccess { tok = ""; err = null; changing = false; changed() }.onFailure { e -> err = t(cfErrKey(e)) }
            }
        }
    } else if (v.connected) OutlineBubble(t("cf_change_token"), Modifier.fillMaxWidth().padding(top = 8.dp)) { changing = true }
    if (v.connected && v.subdomain == null) {
        Section(t("cf_pick_sub"))
        Para(t("cf_pick_sub_help"))
        Field(t("cf_sub_label"), sub, { sub = com.listo.pos.cf.CfApi.cleanSubdomain(it) }, big = true, help = "https://cajitard-ecf.${sub.ifBlank { "…" }}.workers.dev")
        BubbleButton(if (busy) t("wz_checking") else t("cf_sub_create"), Modifier.fillMaxWidth().padding(top = 8.dp), color = C.Ok, enabled = !busy && sub.length >= 3) {
            busy = true; val s = sub
            scope.launch {
                val r = withContext(Dispatchers.IO) { runCatching { g.cf.chooseSubdomain(s) } }
                busy = false; r.onSuccess { err = null; changed() }.onFailure { e -> vm.toast = t(if ((e as? CfError)?.http == 409 || e.message?.contains("taken", true) == true) "cf_err_sub_taken" else cfErrKey(e)) }
            }
        }
    }
    NextButton(vm, v.connected && v.subdomain != null, onClick = next)
}

internal fun cfErrKey(e: Throwable): String = when {
    e is CfError && (e.http == 401 || e.message == "token_inactivo" || e.code == 1000 || e.code == 6003 || e.code == 6111) -> "cf_err_token"
    e is CfError && (e.http == 403 || e.code == 10000 || e.message == "sin_cuenta") -> "cf_err_perm"
    e is java.io.IOException -> "cf_err_net"
    else -> "cf_err_generic"
}

@Composable private fun CfInstalar(vm: AppVm, v: CfNode.View, changed: () -> Unit, next: () -> Unit) {
    val t = vm.t; val g = vm.g ?: return; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var p12 by remember { mutableStateOf<ByteArray?>(null) }; var p12Name by remember { mutableStateOf("") }
    var pwd by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }; var err by remember { mutableStateOf<String?>(null) }
    var stage by remember { mutableStateOf<CfNode.Stage?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        p12 = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }; p12Name = uri.lastPathSegment.orEmpty().substringAfterLast('/')
    }
    if (!v.connected || v.subdomain == null) { Para(t("cf_need_connect"), C.Warn); return }
    if (v.installed) GreenCard(t("cf_installed"), v.url)
    CardBox(Modifier.fillMaxWidth()) { listOf("cf_install_1", "cf_install_2", "cf_install_3").forEachIndexed { k, s -> Numbered(k + 1, t(s)) } }
    BubbleButton(t("pick_p12"), Modifier.fillMaxWidth().heightIn(min = 96.dp).padding(top = 8.dp), icon = Icons.Rounded.UploadFile, sub = p12Name.ifEmpty { null }) {
        picker.launch(arrayOf("application/x-pkcs12", "application/octet-stream", "*/*")) }
    Field(t("cert_password"), pwd, { pwd = it; err = null }, password = true, big = true, help = t("cf_pwd_help"), error = err)
    val stages = listOf(CfNode.Stage.STORAGE to "cf_stage_storage", CfNode.Stage.WORKER to "cf_stage_worker", CfNode.Stage.ADDRESS to "cf_stage_address")
    if (busy || stage != null) CardBox(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        stages.forEach { (s, k) ->
            val d = stage != null && (s.ordinal < stage!!.ordinal || (!busy && err == null))
            Para((if (d) "✓ " else if (stage == s) "… " else "○ ") + t(k), if (d) C.Ok else C.Ink)
        }
    }
    BubbleButton(if (busy) t("cf_installing") else t(if (v.installed) "cf_reinstall_btn" else "cf_install_btn"), Modifier.fillMaxWidth().padding(top = 8.dp), color = C.Ok,
        enabled = !busy && p12 != null && pwd.isNotEmpty(), icon = Icons.Rounded.CloudUpload) {
        val b = p12!!; val pw = pwd.toCharArray(); busy = true; err = null; stage = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                when (val k = P12Keys.extract(b, pw)) {
                    is P12Keys.R.Error -> Result.failure(IllegalArgumentException(k.key))
                    is P12Keys.R.Ok -> runCatching {
                        val biz = withContext(vm.dbx) { g.settings.business() } ?: throw IllegalArgumentException("cf_err_need_biz")
                        g.cf.install(k.m, biz.rnc, biz.tradeName ?: biz.legalName) { s -> scope.launch(Dispatchers.Main) { stage = s } }
                    }
                }
            }
            busy = false
            r.onSuccess { pwd = ""; p12 = null; stage = CfNode.Stage.ADDRESS; changed(); vm.refreshSetup(); next() }
             .onFailure { e -> err = if (e is IllegalArgumentException) t(if (e.message!!.startsWith("cert_")) "wz_" + e.message else e.message!!) else t(cfErrKey(e)) }
        }
    }
    Para(t("cf_key_privacy"), C.Muted)
    if (v.installed) NextButton(vm, onClick = next)
}

@Composable private fun CfPrueba(vm: AppVm, v: CfNode.View, changed: () -> Unit, next: () -> Unit) {
    val t = vm.t; val g = vm.g ?: return; val scope = rememberCoroutineScope()
    var res by remember { mutableStateOf<List<CfNode.Check>?>(null) }; var running by remember { mutableStateOf(false) }; var waiting by remember { mutableStateOf(false) }
    if (!v.installed) { Para(t("cf_need_install"), C.Warn); return }
    if (v.green && res == null) GreenCard(t("cf_test_ok"), v.base)
    BubbleButton("📡 " + t("cf_test_btn"), Modifier.fillMaxWidth().heightIn(min = 96.dp), enabled = !running) {
        running = true; res = null; waiting = false
        scope.launch {
            var r: List<CfNode.Check> = emptyList()
            val rnc = withContext(vm.dbx) { g.settings.business()?.rnc }.orEmpty()
            for (attempt in 0 until 8) {          // a brand-new workers.dev address can take a minute or two to come online
                r = withContext(Dispatchers.IO) { g.cf.selfTest(rnc) }
                if (r.all { it.ok } || r.size > 1) break
                waiting = true; delay(15_000)
            }
            res = r; running = false; waiting = false; changed(); vm.refreshSetup()
        }
    }
    if (running) Para(t(if (waiting) "cf_test_waiting" else "testing"))
    res?.let { r ->
        val ok = r.all { it.ok }
        if (ok) GreenCard(t("cf_test_ok"), v.base) else Text("✕ " + t("cf_test_fail"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = C.Danger,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        r.forEach { c -> Para((if (c.ok) "✓ " else "✕ ") + t(c.key), if (c.ok) C.Ok else C.Danger) }
        if (!ok) Para(t("cf_test_fail_help"), C.Muted)
    }
    NextButton(vm, v.green || res?.all { it.ok } == true, onClick = next)
}

@Composable private fun CfListo(vm: AppVm, v: CfNode.View, changed: () -> Unit) {
    val t = vm.t; val g = vm.g ?: return; val scope = rememberCoroutineScope()
    var env by remember { mutableStateOf("certecf") }; var fallback by remember { mutableStateOf(v.customUrl != null) }
    var dom by remember { mutableStateOf(v.customUrl?.removePrefix("https://").orEmpty()) }; var busy by remember { mutableStateOf(false) }; var domErr by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { env = withContext(vm.dbx) { g.settings.business()?.env?.lowercase() ?: "certecf" }.let { if (it == "testecf") "certecf" else it } }
    CfStatusCard(vm, v)
    if (!v.green) { Para(t("cf_need_test"), C.Warn); return }
    EnvPicker(vm, env) { env = it }
    g.cf.urls(v.base, env)?.let { UrlRows(vm, it) }
    DgiiWhereGuide(vm)
    BubbleButton(t("cf_go_dgii"), Modifier.fillMaxWidth().padding(top = 12.dp), color = C.Ok, icon = Icons.Rounded.AccountBalance) { vm.go(Screen.WizardAt(WizStep.RECIBIR.ordinal)) }
    OutlineBubble(t("cf_check_now"), Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.Rounded.Refresh) {
        scope.launch { withContext(Dispatchers.IO) { g.cf.health() }; changed(); vm.cfSync() } }
    OutlineBubble(t("cf_fallback_q"), Modifier.fillMaxWidth().padding(top = 16.dp), icon = Icons.Rounded.Public) { fallback = !fallback }
    if (fallback) CardBox(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(t("cf_fallback_title"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink)
        (1..4).forEach { Numbered(it, t("cf_fallback_$it")) }
        MockPage("dash.cloudflare.com · Workers & Pages · cajitard-ecf", listOf("Settings" to null, "Domains & Routes · + Add" to null, "Custom domain" to "ecf.tunegocio.com"), setOf(1, 2))
        Field(t("cf_domain_label"), dom, { dom = it.trim().lowercase(); domErr = null }, help = "ecf.tunegocio.com", error = domErr)
        BubbleButton(if (busy) t("wz_checking") else t("cf_domain_use"), Modifier.fillMaxWidth().padding(top = 8.dp), color = C.Ok, enabled = !busy && dom.contains('.')) {
            busy = true; val d = dom
            scope.launch {
                val rnc = withContext(vm.dbx) { g.settings.business()?.rnc }.orEmpty()
                val ok = withContext(Dispatchers.IO) { g.cf.useCustomDomain(d, rnc) }
                busy = false; if (ok) { domErr = null; vm.toast = t("cf_domain_ok"); changed(); vm.refreshSetup() } else domErr = t("cf_domain_bad")
            }
        }
        if (v.customUrl != null) OutlineBubble(t("cf_domain_clear"), Modifier.fillMaxWidth().padding(top = 8.dp)) {
            scope.launch { withContext(vm.dbx) { g.cf.clearCustomDomain() }; dom = ""; changed(); vm.refreshSetup() } }
    }
}

/** Where each URL goes in the DGII: Portal de Certificación (postulación, URL Servicio de Prueba, URL Servicios Producción) and
 *  OFV → Facturación Electrónica → Mantenimiento Directorio FE. Names from the DGII "Proceso de Certificación para ser Emisor
 *  Electrónico" (Paso 1 d-f, Paso 7, Paso 12, §1.3), Informe Técnico e-CF §5.2 and FAQ e-CF §5. */
@Composable internal fun DgiiWhereGuide(vm: AppVm) {
    val t = vm.t
    Text(t("cf_where_title"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.padding(top = 12.dp))
    listOf("a" to 8, "b" to 2, "c" to 6).forEach { (k, n) ->
        CardBox(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(t("cf_where_${k}_t"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = C.Primary)
            (1..n).forEach { Numbered(it, t("cf_where_${k}_$it")) }
        }
    }
    Para(t("cf_where_note"), C.Muted)
}

@Composable internal fun EnvPicker(vm: AppVm, env: String, pick: (String) -> Unit) {
    val t = vm.t
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        listOf("testecf" to "env_TESTECF", "certecf" to "env_CERTECF", "ecf" to "env_ECF").forEach { (e, k) ->
            BubbleButton(t(k), Modifier.weight(1f), color = if (env == e) C.Primary else C.Chip, textColor = if (env == e) Color.White else C.Ink, minH = 64) { pick(e) } }
    }
}
