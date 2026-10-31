package com.listo.pos.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.core.Money
import com.listo.pos.relay.ReceivedEcf
import com.listo.pos.relay.RelayClient
import com.listo.pos.security.CertStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

private fun motivoKey(m: Int?) = "rcv_motivo_" + (m ?: 0)

/** "Facturas recibidas": what suppliers sent you through CajitaRD Relay. Append-only, kept 10 years. */
@Composable
fun RecibidasScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return
    var list by remember { mutableStateOf<List<ReceivedEcf>?>(null) }
    LaunchedEffect(vm.relayState) { list = withContext(vm.dbx) { g.received.list() } }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("received_invoices"), t("back"), vm::back)
        RelayStatusStrip(vm)
        val items = list ?: return@Column
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(120.dp).clip(CircleShape).background(C.PrimarySoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.MoveToInbox, null, tint = C.Primary, modifier = Modifier.size(64.dp)) }
                Spacer(Modifier.height(20.dp))
                Text(t("rcv_empty"), fontSize = 21.sp, color = C.Ink, textAlign = TextAlign.Center, lineHeight = 29.sp)
                if (vm.relayState == null) BubbleButton(t("relay_connect_cta"), Modifier.padding(top = 20.dp)) { vm.go(Screen.Wizard) }
            }
            return@Column
        }
        val month = java.time.YearMonth.now()
        val thisMonth = items.filter { it.estado == 0 && runCatching { java.time.YearMonth.from(Instant.parse(it.receivedAt).atZone(ZoneId.systemDefault())) == month }.getOrDefault(false) }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                CardBox(Modifier.fillMaxWidth()) {
                    Text(t("rcv_month").format(thisMonth.size), fontSize = 18.sp, color = C.Muted)
                    Text(rd(thisMonth.sumOf { it.montoTotalMinor ?: 0 }), style = PriceStyle, fontSize = 34.sp, color = C.Ink)
                    Text(t("rcv_keep"), fontSize = 16.sp, color = C.Muted, lineHeight = 22.sp)
                }
            }
            items(items, key = { it.id }) { r -> ReceivedBubble(vm, r) { vm.go(Screen.RecibidaDetail(r.id)) } }
        }
    }
}

@Composable
private fun ReceivedBubble(vm: AppVm, r: ReceivedEcf, onClick: () -> Unit) {
    val t = vm.t; val ok = r.estado == 0
    Surface(onClick = onClick, shape = CardShape, color = C.Paper, shadowElevation = 2.dp, border = androidx.compose.foundation.BorderStroke(1.dp, C.Line),
        modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).semantics(mergeDescendants = true) { role = Role.Button }) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(CircleShape).background(if (ok) C.PrimarySoft else Color(0xFFFDE7E5)), contentAlignment = Alignment.Center) {
                Text((r.razonSocialEmisor ?: "?").trim().take(1).uppercase(), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = if (ok) C.Primary else C.Danger) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(r.razonSocialEmisor ?: (t("rcv_supplier") + " " + (r.rncEmisor ?: "")), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(r.encf, localTime(r.receivedAt)).joinToString(" · "), fontSize = 17.sp, color = C.Muted, maxLines = 1)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(if (ok) t("rcv_ok") else t("rcv_rejected"), if (ok) C.Ok else C.Danger)
                    if (r.late) Pill(t("rcv_late"), C.Warn)
                }
            }
            Text(r.montoTotalMinor?.let(::rd) ?: "—", style = PriceStyle, fontSize = 24.sp, color = C.Ink)
        }
    }
}

@Composable
fun RecibidaDetailScreen(vm: AppVm, id: String) {
    val t = vm.t; val g = vm.g ?: return; val ctx = LocalContext.current
    var r by remember { mutableStateOf<ReceivedEcf?>(null) }
    LaunchedEffect(id) { r = withContext(vm.dbx) { g.received.get(id) } }
    val x = r ?: return
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(x.encf ?: t("received_invoices"), t("back"), vm::back)
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CardBox(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(x.razonSocialEmisor ?: "—", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.weight(1f))
                    Pill(if (x.estado == 0) t("rcv_ok") else t("rcv_rejected"), if (x.estado == 0) C.Ok else C.Danger)
                }
                if (x.estado != 0) Para(t(motivoKey(x.motivo)), C.Danger)
                if (x.late) Para(t("rcv_late_help"), C.Warn)
                Line("RNC", x.rncEmisor); Line("e-NCF", x.encf); Line(t("rcv_date"), x.fechaEmision); Line(t("rcv_arrived"), localTime(x.receivedAt))
                Line("ITBIS", x.itbisMinor?.let(Money::formatRd))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("total"), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(x.montoTotalMinor?.let(::rd) ?: "—", style = PriceStyle, fontSize = 30.sp) }
            }
            Para(t("rcv_keep"), C.Muted)
            OutlineBubble(t("rcv_share_xml"), Modifier.fillMaxWidth()) {
                val i = Intent(Intent.ACTION_SEND).apply { type = "text/xml"; putExtra(Intent.EXTRA_SUBJECT, "${x.rncEmisor}${x.encf}.xml"); putExtra(Intent.EXTRA_TEXT, x.xml) }
                ctx.startActivity(Intent.createChooser(i, t("rcv_share_xml")))
            }
        }
    }
}

@Composable
private fun Line(label: String, value: String?) = Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
    Text(label, fontSize = 18.sp, color = C.Muted, modifier = Modifier.weight(1f)); Text(value ?: "—", fontSize = 18.sp, color = C.Ink, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun RelayStatusStrip(vm: AppVm) {
    val t = vm.t; val s = vm.relayState ?: return
    val (txt, col) = when (s) {
        RelayClient.State.ONLINE -> t("relay_online") to C.Ok
        RelayClient.State.CONNECTING -> t("relay_connecting") to C.Muted
        RelayClient.State.OFFLINE -> t("relay_offline") to C.Warn
        RelayClient.State.UNAUTHORIZED -> t("relay_unauthorized") to C.Danger
    }
    Row(Modifier.fillMaxWidth().background(col).padding(horizontal = 16.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(txt, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
}

/** Wizard step 6: connect this tablet to CajitaRD Relay and show the 3 DGII addresses to copy into the Portal de Certificación. */
@Composable
fun RelayStep(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return; val scope = rememberCoroutineScope(); val clip = LocalClipboardManager.current
    var url by remember { mutableStateOf("") }; var code by remember { mutableStateOf("") }
    var urls by remember { mutableStateOf<Map<String, RelayClient.Urls>>(emptyMap()) }; var name by remember { mutableStateOf<String?>(null) }
    var env by remember { mutableStateOf("testecf") }; var msg by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    var hasCert by remember { mutableStateOf(true) }; var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) { withContext(vm.dbx) { Triple(g.settings.get("relay.url"), g.settings.get("relay.urls"), g.settings.get("relay.name") to (g.settings.business()?.env ?: "TESTECF")) }
        .let { (u, j, ne) -> url = u ?: url; urls = j?.let { s -> runCatching { RelayClient.parseUrls(com.listo.pos.relay.MiniJson.parse(s)) }.getOrNull() }.orEmpty(); name = ne.first; env = ne.second.lowercase() }
        hasCert = runCatching { CertStore.has() }.getOrDefault(false) }
    Section("📥 " + t("relay_title")); Para(t("relay_help"))
    if (!hasCert) Para(t("relay_need_cert"), C.Warn)
    if (urls.isEmpty()) {
        Field(t("relay_url"), url, { url = it.trim() }, help = t("relay_url_help"), error = if (url.isNotEmpty() && !RelayClient.allowedUrl(url)) t("relay_url_https") else null)
        Field(t("relay_code"), code, { code = it.uppercase().filter(Char::isLetterOrDigit).take(8) }, help = t("relay_code_help"), big = true)
        BubbleButton(if (busy) t("relay_connecting") else t("relay_connect"), Modifier.fillMaxWidth().padding(top = 8.dp), color = C.Ok,
            enabled = !busy && RelayClient.allowedUrl(url) && code.length == 8) {
            busy = true; msg = null; val u = url; val c = code
            scope.launch {
                val r = runCatching { RelayClient.pair(u, c, android.os.Build.MODEL ?: "Tableta") }
                r.onSuccess { p -> withContext(vm.dbx) {
                    g.settings.set("relay.url", u); g.settings.set("relay.token", CertStore.encrypt(p.token)); g.settings.set("relay.name", p.name)
                    g.settings.set("relay.urls", RelayClient.urlsToJson(p.urls)) }
                    code = ""; vm.relayRestart(); tick++ }
                r.onFailure { e -> msg = t(if (e is RelayClient.HttpError && e.code == 400) "relay_err_code" else "relay_err_net") }
                busy = false
            }
        }
    } else {
        Para("✓ " + t("relay_connected").format(name ?: url), C.Ok)
        Section(t("relay_urls")); Para(t("env_label") + ": " + t("env_" + env.uppercase()), C.Muted)
        urls[env]?.let { u ->
            listOf(t("ep_relay_rec") to u.recepcion, t("ep_relay_apr") to u.aprobacionComercial, t("ep_relay_auth") to u.autenticacion).forEach { (l, v) ->
                CardBox(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(l, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                    Text(v, fontSize = 17.sp, color = C.Primary, modifier = Modifier.padding(vertical = 6.dp))
                    OutlineBubble(t("copy")) { clip.setText(AnnotatedString(v)); vm.toast = t("copied") }
                }
            }
        }
        Para(t("relay_keep_open"), C.Muted)
        OutlineBubble(t("relay_disconnect"), Modifier.fillMaxWidth().padding(top = 8.dp)) {
            vm.relayStop(); vm.relayState = null
            vm.io { listOf("relay.url", "relay.token", "relay.name", "relay.urls").forEach { settings.set(it, null) } }
            urls = emptyMap()
        }
    }
    Para(t("relay_unverified"), C.Muted)
    msg?.let { Para(it, C.Danger) }
}
