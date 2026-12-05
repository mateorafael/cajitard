package com.listo.pos.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.core.Rnc
import com.listo.pos.data.*
import com.listo.pos.ecf.DgiiConfig
import com.listo.pos.ecf.DgiiEndpoints
import com.listo.pos.ecf.TestResult
import com.listo.pos.security.CertStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Configurar DGII": one tiny step per screen, a big picture, an everyday comparison, a "¿Qué es esto?" on every step,
 * a progress bar and checkmarks. Nothing is pre-configured by the developer; only the verified DGII URLs are prefilled.
 */
enum class WizStep(val key: String, val icons: List<ImageVector>, val tint: Color) {
    HOLA("hola", listOf(Icons.Rounded.Storefront, Icons.Rounded.ReceiptLong, Icons.Rounded.AccountBalance), Color(0xFF0F6E66)),
    NOMBRE("nombre", listOf(Icons.Rounded.Storefront, Icons.Rounded.Badge), Color(0xFF3B5BDB)),
    RNC("rnc", listOf(Icons.Rounded.Badge, Icons.Rounded.Pin), Color(0xFF3B5BDB)),
    CONTACTO("contacto", listOf(Icons.Rounded.Place, Icons.Rounded.Call), Color(0xFF3B5BDB)),
    ITBIS("itbis", listOf(Icons.Rounded.ReceiptLong, Icons.Rounded.Percent), Color(0xFFC2410C)),
    FIRMA("firma", listOf(Icons.Rounded.Draw, Icons.Rounded.VerifiedUser), Color(0xFF7C3AED)),
    ARCHIVO("archivo", listOf(Icons.Rounded.UploadFile, Icons.Rounded.Key), Color(0xFF7C3AED)),
    CLAVE("clave", listOf(Icons.Rounded.Key, Icons.Rounded.Lock), Color(0xFF7C3AED)),
    NUMEROS("numeros", listOf(Icons.Rounded.MenuBook, Icons.Rounded.Numbers), Color(0xFFBE185D)),
    AMBIENTE("ambiente", listOf(Icons.Rounded.SportsSoccer, Icons.Rounded.EmojiEvents), Color(0xFF15803D)),
    RECIBIR("recibir", listOf(Icons.Rounded.MoveToInbox, Icons.Rounded.Cloud, Icons.Rounded.Link), Color(0xFFF38020)),
    PRUEBA("prueba", listOf(Icons.Rounded.WifiTethering, Icons.Rounded.CheckCircle), Color(0xFF15803D)),
    LISTO("listo", listOf(Icons.Rounded.Celebration, Icons.Rounded.TaskAlt), Color(0xFF15803D));
}

/** Holds the answers while the owner walks through the tiny steps. */
class WizState {
    var legal by mutableStateOf(""); var trade by mutableStateOf(""); var rnc by mutableStateOf("")
    var addr by mutableStateOf(""); var phone by mutableStateOf(""); var itbis by mutableStateOf(true)
    var path by mutableStateOf("DIRECT")
    var p12 by mutableStateOf<ByteArray?>(null); var p12Name by mutableStateOf("")
    var cert by mutableStateOf<CertStore.Info?>(null)
    val seen = mutableStateListOf<WizStep>()
    var loaded by mutableStateOf(false)
}

@Composable
fun DgiiWizardScreen(vm: AppVm, startStep: Int = 0) {
    val t = vm.t; val g = vm.g ?: return
    val steps = WizStep.entries
    var i by remember { mutableIntStateOf(startStep.coerceIn(0, steps.size - 1)) }
    var helpOpen by remember { mutableStateOf(false) }
    val w = remember { WizState() }
    val s = vm.setup
    LaunchedEffect(Unit) {
        withContext(vm.dbx) { Triple(g.settings.business(), g.settings.get("biz.itbis"), g.settings.get("dgii.mode")) }.let { (b, it2, mode) ->
            b?.let { w.legal = it.legalName; w.trade = it.tradeName.orEmpty(); w.rnc = it.rnc; w.addr = it.address.orEmpty(); w.phone = it.phone.orEmpty() }
            w.itbis = it2 != "0"; if (mode == "PROVIDER") w.path = "PROVIDER" }
        w.cert = runCatching { CertStore.info() }.getOrNull(); w.loaded = true
    }
    LaunchedEffect(i) { vm.refreshSetup() }
    val step = steps[i]
    fun done(st: WizStep): Boolean = when (st) {
        WizStep.HOLA -> st in w.seen
        WizStep.NOMBRE -> s?.business == true || w.legal.isNotBlank() && st in w.seen
        WizStep.RNC -> s?.business == true || Rnc.usable(w.rnc) && st in w.seen
        WizStep.CONTACTO, WizStep.ITBIS -> s?.business == true
        WizStep.FIRMA -> st in w.seen || s?.certificate == true || s?.mode == "PROVIDER"
        WizStep.ARCHIVO, WizStep.CLAVE -> s?.certificate == true || s?.mode == "PROVIDER"
        WizStep.NUMEROS -> s?.ranges == true
        WizStep.AMBIENTE -> s?.environment == true
        WizStep.RECIBIR -> s?.receiving == true && s.directory
        WizStep.PRUEBA -> s?.tested == true
        WizStep.LISTO -> s?.complete == true
    }
    fun next() { if (step !in w.seen) w.seen += step; if (i < steps.size - 1) i++ }
    // provider path has no file/password steps
    fun advance() { next(); if (w.path == "PROVIDER" && steps[i] == WizStep.CLAVE) i++ }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("dgii_wizard"), t("back"), { if (i == 0) vm.back() else { i--; if (w.path == "PROVIDER" && steps[i] == WizStep.CLAVE) i-- } }) {
            OutlineBubble("?") { vm.go(Screen.Help) }
        }
        WizProgress(vm, i, steps.size, steps.map(::done)) { i = it }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp).animateContentSize()) {
            StepPicture(step)
            Text(t("wz_${step.key}_t"), fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink, lineHeight = 36.sp,
                modifier = Modifier.padding(top = 16.dp).semantics { heading() })
            Text(t("wz_${step.key}_a"), fontSize = 20.sp, color = C.Muted, lineHeight = 28.sp, modifier = Modifier.padding(vertical = 8.dp))
            TextButton(onClick = { helpOpen = true }, modifier = Modifier.semantics { contentDescription = "wz_help" }) {
                Icon(Icons.AutoMirrored.Rounded.HelpOutline, null, Modifier.size(26.dp)); Spacer(Modifier.width(8.dp)); Text(t("what_is_this"), fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(8.dp))
            if (w.loaded) when (step) {
                WizStep.HOLA -> StepHola(vm, ::next)
                WizStep.NOMBRE -> StepNombre(vm, w, ::next)
                WizStep.RNC -> StepRnc(vm, w, ::next)
                WizStep.CONTACTO -> StepContacto(vm, w, ::next)
                WizStep.ITBIS -> StepItbis(vm, w, ::next)
                WizStep.FIRMA -> StepFirma(vm, w, ::next)
                WizStep.ARCHIVO -> StepArchivo(vm, w, ::advance)
                WizStep.CLAVE -> StepClave(vm, w, ::next)
                WizStep.NUMEROS -> StepNumeros(vm, ::next)
                WizStep.AMBIENTE -> StepAmbiente(vm, w, ::next)
                WizStep.RECIBIR -> StepRecibir(vm, ::next)
                WizStep.PRUEBA -> StepPrueba(vm, ::next)
                WizStep.LISTO -> StepListo(vm, steps.dropLast(1).map { it to done(it) }) { idx -> i = idx }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (helpOpen) AlertDialog(onDismissRequest = { helpOpen = false },
        title = { Text(t("what_is_this"), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(t("wz_${step.key}_q"), fontSize = 19.sp, lineHeight = 27.sp) } },
        confirmButton = { BubbleButton(t("understood")) { helpOpen = false } })
}

@Composable
internal fun WizProgress(vm: AppVm, i: Int, n: Int, done: List<Boolean>, jump: (Int) -> Unit) {
    Surface(color = C.Paper, shadowElevation = 1.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(vm.t("wz_step_of").format(i + 1, n), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite })
                Text(vm.t("wz_done_n").format(done.count { it }, n), fontSize = 17.sp, color = C.Ok, fontWeight = FontWeight.Bold)
            }
            LinearProgressIndicator(progress = { (i + 1f) / n }, color = C.Primary, trackColor = C.Chip,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(12.dp).clip(RoundedCornerShape(6.dp)))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                done.forEachIndexed { k, d ->
                    Surface(onClick = { jump(k) }, shape = CircleShape, color = when { d -> C.Ok; k == i -> C.Primary; else -> C.Chip },
                        border = if (k == i) BorderStroke(3.dp, C.Accent) else null,
                        modifier = Modifier.size(44.dp).semantics { contentDescription = "paso ${k + 1}" + if (d) " listo" else "" }) {
                        Box(contentAlignment = Alignment.Center) {
                            if (d) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(26.dp))
                            else Text("${k + 1}", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if (k == i) Color.White else C.Ink)
                        }
                    }
                }
            }
        }
    }
}

/** Big friendly picture: the step's icons in coloured circles joined by arrows. */
@Composable
fun StepPicture(step: WizStep) = StepPicture(step.icons, step.tint)

@Composable
fun StepPicture(icons: List<ImageVector>, tint: Color) {
    Box(Modifier.fillMaxWidth().height(170.dp).clip(RoundedCornerShape(32.dp)).background(tint.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            icons.forEachIndexed { k, ic ->
                if (k > 0) Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = tint.copy(alpha = 0.6f), modifier = Modifier.size(40.dp))
                Box(Modifier.size(if (k == 0) 120.dp else 96.dp).clip(CircleShape).background(if (k == 0) tint else Color.White), contentAlignment = Alignment.Center) {
                    Icon(ic, null, tint = if (k == 0) Color.White else tint, modifier = Modifier.size(if (k == 0) 68.dp else 54.dp))
                }
            }
        }
    }
}

@Composable internal fun NextButton(vm: AppVm, enabled: Boolean = true, label: String? = null, onClick: () -> Unit) =
    BubbleButton(label ?: vm.t("wz_next"), Modifier.fillMaxWidth().padding(top = 16.dp), color = C.Ok, enabled = enabled, icon = Icons.AutoMirrored.Rounded.ArrowForward, onClick = onClick)

@Composable internal fun Choice(label: String, sub: String, on: Boolean, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = CardShape, color = if (on) C.PrimarySoft else C.Paper, border = BorderStroke(if (on) 3.dp else 1.dp, if (on) C.Primary else C.Line),
        modifier = modifier.semantics { selected = on; contentDescription = label }) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = C.Primary, modifier = Modifier.size(44.dp)); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) { Text(label, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink); Text(sub, fontSize = 17.sp, color = C.Muted) }
            if (on) Icon(Icons.Rounded.CheckCircle, null, tint = C.Ok, modifier = Modifier.size(36.dp))
        }
    }
}

private fun saveBiz(vm: AppVm, w: WizState) {
    val b = SettingsRepo.Business(w.legal.trim(), w.trade.ifBlank { null }, w.rnc, w.addr.ifBlank { null }, w.phone.ifBlank { null }, "TESTECF")
    val it2 = w.itbis
    vm.io { settings.saveBusiness(b.copy(env = settings.business()?.env ?: "TESTECF")); settings.set("biz.itbis", if (it2) "1" else "0") }
    vm.refreshSetup()
}

@Composable private fun StepHola(vm: AppVm, next: () -> Unit) {
    Para(vm.t("wiz_pos_works"), C.Muted)
    NextButton(vm, label = vm.t("wz_start"), onClick = next)
}

@Composable private fun StepNombre(vm: AppVm, w: WizState, next: () -> Unit) {
    val t = vm.t
    Field(t("legal_name"), w.legal, { w.legal = it }, help = t("legal_name_help"), big = true,
        error = if (w.legal.isNotEmpty() && w.legal.trim().length < 3) t("wz_name_short") else null)
    Field(t("trade_name"), w.trade, { w.trade = it }, help = t("wz_trade_help"))
    NextButton(vm, w.legal.trim().length >= 3, onClick = next)
}

@Composable private fun StepRnc(vm: AppVm, w: WizState, next: () -> Unit) {
    val t = vm.t; val c = Rnc.check(w.rnc)
    val err = when (c) { Rnc.Check.TOO_SHORT -> t("wz_rnc_short").format(w.rnc.length); Rnc.Check.BAD_LENGTH -> t("wz_rnc_10"); Rnc.Check.TOO_LONG -> t("wz_rnc_long"); else -> null }
    Field("RNC / Cédula", w.rnc, { w.rnc = it.filter(Char::isDigit).take(11) }, numeric = true, big = true, help = t("rnc_help"), error = err)
    when (c) {
        Rnc.Check.OK -> Para("✓ " + t(if (w.rnc.length == 9) "wz_rnc_ok9" else "wz_rnc_ok11"), C.Ok)
        Rnc.Check.CHECK_DIGIT_WARN -> Para("⚠ " + t("wz_rnc_digit"), C.Warn)
        else -> {}
    }
    NextButton(vm, Rnc.usable(w.rnc)) { next() }
}

@Composable private fun StepContacto(vm: AppVm, w: WizState, next: () -> Unit) {
    val t = vm.t
    val addrOk = w.addr.trim().length >= 5
    Field(t("address"), w.addr, { w.addr = it.take(100) }, help = t("wz_contacto_a"), error = if (w.addr.isNotEmpty() && !addrOk) t("wz_addr_need") else null)
    Field(t("phone"), w.phone, { w.phone = it.filter { c -> c.isDigit() || c == '-' || c == ' ' }.take(16) }, numeric = true, help = t("wz_optional"),
        error = if (w.phone.isNotEmpty() && w.phone.count(Char::isDigit) != 10) t("wz_phone_bad") else null)
    if (!addrOk) Para(t("wz_addr_need"), C.Warn)
    NextButton(vm, addrOk) { next() }
}

@Composable private fun StepItbis(vm: AppVm, w: WizState, next: () -> Unit) {
    val t = vm.t
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Choice(t("itbis_yes"), t("wz_itbis_yes_sub"), w.itbis, Icons.Rounded.Percent, Modifier.fillMaxWidth()) { w.itbis = true }
        Choice(t("itbis_no"), t("wz_itbis_no_sub"), !w.itbis, Icons.Rounded.Block, Modifier.fillMaxWidth()) { w.itbis = false }
    }
    NextButton(vm, w.legal.isNotBlank() && Rnc.usable(w.rnc), label = t("wz_save_next")) { saveBiz(vm, w); next() }
    if (w.legal.isBlank() || !Rnc.usable(w.rnc)) Para(t("wz_need_name_rnc"), C.Warn)
}

@Composable private fun StepFirma(vm: AppVm, w: WizState, next: () -> Unit) {
    val t = vm.t
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Choice(t("path_direct"), t("wz_direct_sub"), w.path == "DIRECT", Icons.Rounded.Key, Modifier.fillMaxWidth()) { w.path = "DIRECT" }
        Choice(t("path_provider"), t("wz_provider_sub"), w.path == "PROVIDER", Icons.Rounded.Business, Modifier.fillMaxWidth()) { w.path = "PROVIDER" }
    }
    NextButton(vm, onClick = next)
}

@Composable private fun StepArchivo(vm: AppVm, w: WizState, next: () -> Unit) {
    val t = vm.t; val ctx = LocalContext.current
    if (w.path == "PROVIDER") { ProviderFields(vm, next); return }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        w.p12 = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }; w.p12Name = uri.lastPathSegment.orEmpty().substringAfterLast('/')
    }
    w.cert?.let { Para("✓ " + t("cert_installed") + ": " + it.subject + " · " + t("expires") + " " + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(it.notAfter), C.Ok) }
    BubbleButton(t("pick_p12"), Modifier.fillMaxWidth().heightIn(min = 96.dp), icon = Icons.Rounded.UploadFile, sub = w.p12Name.ifEmpty { null }) {
        picker.launch(arrayOf("application/x-pkcs12", "application/octet-stream", "*/*"))
    }
    val name = w.p12Name.lowercase()
    if (w.p12 != null && !(name.endsWith(".p12") || name.endsWith(".pfx") || name.isEmpty() || name.all(Char::isDigit))) Para("⚠ " + t("wz_p12_ext"), C.Warn)
    if (w.p12 != null && w.p12!!.size < 500) Para("⚠ " + t("wz_p12_small"), C.Warn)
    CertHelpShort(vm)
    NextButton(vm, w.p12 != null || w.cert != null, onClick = next)
}

@Composable private fun CertHelpShort(vm: AppVm) {
    var open by remember { mutableStateOf(false) }
    OutlineBubble(vm.t("where_cert"), Modifier.fillMaxWidth().padding(top = 12.dp)) { open = !open }
    if (open) CardBox(Modifier.fillMaxWidth().padding(top = 8.dp)) { CertHelp(vm) }
}

@Composable private fun ProviderFields(vm: AppVm, next: () -> Unit) {
    val t = vm.t
    var purl by remember { mutableStateOf("") }; var pkey by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { purl = withContext(vm.dbx) { vm.g!!.settings.get("dgii.provider.url").orEmpty() } }
    Para(t("provider_help"))
    Field(t("provider_url"), purl, { purl = it.trim() }, help = t("provider_url_help"),
        error = if (purl.isNotEmpty() && !purl.startsWith("https://")) t("wz_https") else null)
    Field(t("provider_key"), pkey, { pkey = it.trim() }, password = true, help = t("provider_key_help"))
    NextButton(vm, purl.startsWith("https://") && purl.length > 10 && pkey.isNotBlank(), label = t("wz_save_next")) {
        val u = purl; val k = pkey; pkey = ""
        vm.io { settings.set("dgii.provider.url", u); settings.set("dgii.provider.key", CertStore.encrypt(k)); settings.set("dgii.mode", "PROVIDER") }
        vm.refreshSetup(); next()
    }
    Para(t("provider_unverified"), C.Warn)
}

@Composable private fun StepClave(vm: AppVm, w: WizState, next: () -> Unit) {
    val t = vm.t; val scope = rememberCoroutineScope()
    var pwd by remember { mutableStateOf("") }; var err by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    if (w.p12 == null && w.cert != null) { Para("✓ " + t("cert_ok"), C.Ok); NextButton(vm, onClick = next); return }
    if (w.p12 == null) { Para(t("wz_pick_first"), C.Warn); return }
    Field(t("cert_password"), pwd, { pwd = it; err = null }, password = true, big = true, help = t("cert_password_help"), error = err)
    BubbleButton(if (busy) t("wz_checking") else t("wz_try_pwd"), Modifier.fillMaxWidth().padding(top = 8.dp), color = C.Ok, enabled = !busy && pwd.isNotEmpty(), icon = Icons.Rounded.LockOpen) {
        val b = w.p12!!; val p = pwd.toCharArray(); busy = true
        scope.launch {
            val r = withContext(kotlinx.coroutines.Dispatchers.Default) { CertStore.import(b, p) }
            busy = false
            when (r) {
                is CertStore.ImportResult.Ok -> { pwd = ""; w.p12 = null; w.cert = r.info; vm.toast = t("cert_ok"); vm.io { settings.set("dgii.mode", "DIRECT") }; vm.refreshSetup(); next() }
                is CertStore.ImportResult.Error -> err = t("wz_" + r.key)
            }
        }
    }
    Para(t("cert_privacy"), C.Muted)
}

@Composable private fun StepNumeros(vm: AppVm, next: () -> Unit) {
    val t = vm.t; val g = vm.g ?: return
    var env by remember { mutableStateOf("TESTECF") }
    var type by remember { mutableIntStateOf(32) }; var from by remember { mutableStateOf("") }; var to by remember { mutableStateOf("") }
    var exp by remember { mutableStateOf("") }; var msg by remember { mutableStateOf<String?>(null) }
    var list by remember { mutableStateOf<List<Row>>(emptyList()) }; var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) { withContext(vm.dbx) { val e = g.settings.business()?.env ?: "TESTECF"; e to g.seq.list(e) }.let { env = it.first; list = it.second } }
    list.forEach { r -> Para("✓ E${r.int("ecf_type")}: ${r.long("range_from")}–${r.long("range_to")} · ${t("next")} ${r.long("next_value")}" + (r.str("expires_on")?.let { " · ${t("expires")} $it" } ?: ""), C.Ok) }
    Text(t("wz_which_type"), fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        listOf(31, 32, 34).forEach { ty -> BubbleButton("E$ty", Modifier.weight(1f), color = if (type == ty) C.Primary else C.Chip, textColor = if (type == ty) Color.White else C.Ink, sub = t("type_$ty")) { type = ty } }
    }
    val f = from.toLongOrNull(); val tt = to.toLongOrNull()
    Field(t("range_from"), from, { from = it.filter(Char::isDigit).take(10) }, numeric = true, help = t("range_help"))
    Field(t("range_to"), to, { to = it.filter(Char::isDigit).take(10) }, numeric = true,
        error = if (f != null && tt != null && tt < f) t("wz_range_order") else null)
    val expOk = exp.isEmpty() || Regex("""\d{4}-\d{2}-\d{2}""").matches(exp) || Regex("""\d{2}-\d{2}-\d{4}""").matches(exp)
    Field(t("expiry_date"), exp, { exp = it.filter { c -> c.isDigit() || c == '-' }.take(10) }, help = t("expiry_help"), error = if (!expOk) t("wz_date_bad") else null)
    BubbleButton(t("add_range"), Modifier.fillMaxWidth().padding(top = 8.dp), enabled = f != null && tt != null && tt >= f && expOk) {
        val e = env; val ty = type; val x = exp.ifBlank { null }
        vm.io {
            val r = seq.add(e, ty, f!!, tt!!, x, null)
            withContext(kotlinx.coroutines.Dispatchers.Main) { msg = if (r is SequenceRepo.AddResult.Invalid) t(r.reasonKey) else "✓ " + t("range_added"); if (r !is SequenceRepo.AddResult.Invalid) { from = ""; to = ""; exp = "" }; tick++ }
        }
        vm.refreshSetup()
    }
    msg?.let { Para(it, if (it.startsWith("✓")) C.Ok else C.Warn) }
    NextButton(vm, onClick = next)
}

@Composable private fun StepAmbiente(vm: AppVm, w: WizState, next: () -> Unit) {
    val t = vm.t; val g = vm.g ?: return
    var env by remember { mutableStateOf("TESTECF") }; var adv by remember { mutableStateOf(false) }
    var urls by remember { mutableStateOf(List(5) { "" }) }
    LaunchedEffect(Unit) { env = withContext(vm.dbx) { g.settings.business()?.env ?: "TESTECF" } }
    LaunchedEffect(env) { urls = withContext(vm.dbx) { val d = DgiiEndpoints.defaults(env)
        listOf(g.settings.get("dgii.url.recepcion.$env") ?: d.recepcion, g.settings.get("dgii.url.recepcionFc.$env") ?: d.recepcionFc.orEmpty(), g.settings.get("dgii.url.seed.$env") ?: d.seed.orEmpty(),
            g.settings.get("dgii.url.validateSeed.$env") ?: d.validateSeed.orEmpty(), g.settings.get("dgii.url.trackStatus.$env") ?: d.trackStatus.orEmpty()) } }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("TESTECF" to Icons.Rounded.SportsSoccer, "CERTECF" to Icons.Rounded.Quiz, "ECF" to Icons.Rounded.EmojiEvents).forEach { (e, ic) ->
            Choice(t("env_$e"), t("wz_env_${e}_sub"), env == e, ic, Modifier.fillMaxWidth()) { env = e }
        }
    }
    if (env == "ECF") Para(t("env_prod_warning"), C.Danger)
    if (w.path != "PROVIDER") {
        OutlineBubble(t(if (adv) "wz_adv_hide" else "wz_adv_show"), Modifier.fillMaxWidth().padding(top = 12.dp)) { adv = !adv }
        if (adv) {
            Para(t("endpoints_help"), C.Muted)
            listOf("ep_recepcion", "ep_recepcion_fc", "ep_seed", "ep_validate_seed", "ep_status").forEachIndexed { k, l ->
                Field(t(l), urls[k], { v -> urls = urls.toMutableList().also { it[k] = v.trim() } },
                    error = if (urls[k].isNotEmpty() && !urls[k].startsWith("https://")) t("wz_https") else null)
            }
        }
    }
    NextButton(vm, label = t("wz_save_next")) {
        val e = env; val v = urls
        vm.io {
            settings.business()?.let { settings.saveBusiness(it.copy(env = e)) }
            settings.set("dgii.env", e); settings.set("dgii.env.confirmed", "1")
            listOf("recepcion", "recepcionFc", "seed", "validateSeed", "trackStatus").forEachIndexed { k, key -> settings.set("dgii.url.$key.$e", v[k].ifBlank { null }) }
        }
        vm.refreshSetup(); next()
    }
}

/** Directorio FE: the DGII requires every issuer to also receive. The URLs come from the business's own Cloudflare inbox. */
@Composable private fun StepRecibir(vm: AppVm, next: () -> Unit) {
    val t = vm.t; val g = vm.g ?: return
    var v by remember { mutableStateOf<com.listo.pos.cf.CfNode.View?>(null) }; var env by remember { mutableStateOf("certecf") }; var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick, vm.cfView) { withContext(vm.dbx) { g.cf.view() to (g.settings.business()?.env?.lowercase() ?: "testecf") }.let { (a, b) -> v = a; env = b } }
    val vv = v ?: return
    CfStatusCard(vm, vv)
    if (!vv.green) {
        Para(t("wz_recibir_need_cf"))
        BubbleButton(t("wz_recibir_go_cf"), Modifier.fillMaxWidth().padding(top = 8.dp), color = Color(0xFFF38020), icon = Icons.Rounded.Cloud) { vm.go(Screen.Cloudflare) }
        Para(t("wz_recibir_blocked"), C.Warn)
        NextButton(vm, label = t("wz_skip"), onClick = next)
        return
    }
    Text(t("wz_recibir_urls").format(t("env_" + env.uppercase())), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.padding(top = 8.dp))
    g.cf.urls(vv.base, env)?.let { UrlRows(vm, it) }
    CardBox(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(t("cf_where_title"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink)
        (1..3).forEach { Para("$it. " + t("cf_where_$it")) }
    }
    if (vv.directoryConfirmed) Para("✓ " + t("wz_recibir_confirmed"), C.Ok)
    NextButton(vm, label = t(if (vv.directoryConfirmed) "wz_next" else "wz_recibir_done")) {
        vm.io { settings.set("dgii.dir.confirmed", "1") }; vm.refreshSetup(); tick++; next()
    }
}

@Composable private fun StepPrueba(vm: AppVm, next: () -> Unit) {
    val t = vm.t; val g = vm.g ?: return; val scope = rememberCoroutineScope()
    var res by remember { mutableStateOf<TestResult?>(null) }; var running by remember { mutableStateOf(false) }
    BubbleButton("📡 " + t("test_connection"), Modifier.fillMaxWidth().heightIn(min = 96.dp), enabled = !running) {
        running = true; res = null
        scope.launch {
            val r = withContext(kotlinx.coroutines.Dispatchers.IO) {
                val tr = g.ecf.transport() ?: return@withContext TestResult(false, listOf("mode_missing" to false), "")
                tr.testConnection().also { r -> val env = DgiiConfig.load(g.settings).env; g.settings.set("dgii.tested.$env", if (r.ok) "1" else "0") }
            }
            res = r; running = false; vm.refreshSetup()
            if (r.ok) vm.io { ecf.prepareAll() }
        }
    }
    if (running) Para(t("testing"))
    res?.let { r ->
        Text(if (r.ok) "✓ " + t("test_ok") else "✕ " + t("test_fail"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = if (r.ok) C.Ok else C.Danger,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        r.steps.forEach { (k, ok) -> Para((if (ok) "✓ " else "✕ ") + t("ts_$k")) }
        if (!r.ok) Para(t("test_fail_help"), C.Muted)
        if (r.detail.isNotBlank()) Para(r.detail, C.Muted)
    }
    NextButton(vm, onClick = next)
}

@Composable private fun StepListo(vm: AppVm, rows: List<Pair<WizStep, Boolean>>, jump: (Int) -> Unit) {
    val t = vm.t; val all = vm.setup?.complete == true
    Para(t(if (all) "wz_listo_all" else "wz_listo_some"), if (all) C.Ok else C.Warn)
    rows.drop(1).forEach { (st, d) ->
        Surface(onClick = { jump(st.ordinal) }, shape = RoundedCornerShape(18.dp), color = C.Paper, border = BorderStroke(1.dp, C.Line),
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).semantics(mergeDescendants = true) {}) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (d) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null, tint = if (d) C.Ok else C.Muted, modifier = Modifier.size(34.dp))
                Spacer(Modifier.width(12.dp))
                Text(t("wz_${st.key}_t"), fontSize = 19.sp, color = C.Ink, modifier = Modifier.weight(1f))
                Text(t(if (d) "done" else "pending"), fontSize = 17.sp, color = if (d) C.Ok else C.Warn, fontWeight = FontWeight.Bold)
            }
        }
    }
    BubbleButton(t("finish"), Modifier.fillMaxWidth().padding(top = 16.dp), color = C.Ok) { vm.back() }
}

@Composable
private fun CertHelp(vm: AppVm) {
    val t = vm.t
    Section(t("where_cert")); listOf("cert_h1", "cert_h2", "cert_h3", "cert_h4").forEach { Para("• " + t(it)) }
    Para(t("cert_h_nopromo"), C.Muted)
}

@Composable
fun HelpScreen(vm: AppVm) {
    val t = vm.t
    Column(Modifier.fillMaxSize()) {
        BackBar(t("help"), t("back"), vm::back)
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
            (1..9).forEach { i -> Section(t("faq_q$i")); Para(t("faq_a$i")) }
            Para(t("help_guide_pdf"), C.Muted)
            BubbleButton(t("guide_title")) { vm.go(Screen.Guide) }
        }
    }
}
