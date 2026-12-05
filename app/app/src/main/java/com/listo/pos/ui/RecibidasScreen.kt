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
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.core.Money
import com.listo.pos.relay.ReceivedEcf
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

private fun motivoKey(m: Int?) = "rcv_motivo_" + (m ?: 0)

/**
 * "Facturas recibidas": e-CF your suppliers sent to YOUR Cloudflare inbox (it answers the DGII 24/7 with a signed acuse).
 * CajitaRD pulls them here, keeps them 10 years (append-only) and deletes the copy on Cloudflare.
 */
@Composable
fun RecibidasScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return
    var list by remember { mutableStateOf<List<ReceivedEcf>?>(null) }; var acecf by remember { mutableLongStateOf(0L) }
    LaunchedEffect(vm.receivedTick) { withContext(vm.dbx) { g.received.list() to g.received.countAcecf() }.let { (a, b) -> list = a; acecf = b } }
    LaunchedEffect(Unit) { vm.cfSync() }
    val cf = vm.cfView
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("received_invoices"), t("back"), vm::back) {
            if (cf?.green == true) OutlineBubble(if (vm.cfSyncing) t("rcv_checking") else t("rcv_check_now"), icon = Icons.Rounded.Refresh) { vm.cfSync() }
        }
        Box(Modifier.padding(horizontal = 16.dp)) { if (cf?.green != true || cf.down) CfStatusCard(vm, cf) }
        val items = list ?: return@Column
        if (items.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(120.dp).clip(CircleShape).background(C.PrimarySoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.MoveToInbox, null, tint = C.Primary, modifier = Modifier.size(64.dp)) }
                Spacer(Modifier.height(20.dp))
                Text(t(if (cf?.green == true) "rcv_empty" else "rcv_empty_setup"), fontSize = 21.sp, color = C.Ink, textAlign = TextAlign.Center, lineHeight = 29.sp)
                if (cf?.green != true) BubbleButton(t("rcv_setup_cta"), Modifier.padding(top = 20.dp), color = Color(0xFFF38020), icon = Icons.Rounded.Cloud) { vm.go(Screen.Cloudflare) }
            }
            return@Column
        }
        val month = java.time.YearMonth.now(ZoneId.of("America/Santo_Domingo"))
        val thisMonth = items.filter { it.estado == 0 && runCatching { java.time.YearMonth.from(Instant.parse(it.receivedAt).atZone(ZoneId.of("America/Santo_Domingo"))) == month }.getOrDefault(false) }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                CardBox(Modifier.fillMaxWidth()) {
                    Text(t("rcv_month").format(thisMonth.size), fontSize = 18.sp, color = C.Muted)
                    Text(rd(thisMonth.sumOf { it.montoTotalMinor ?: 0 }), style = PriceStyle, fontSize = 34.sp, color = C.Ink)
                    if (acecf > 0) Text(t("rcv_acecf_n").format(acecf), fontSize = 16.sp, color = C.Muted)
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

