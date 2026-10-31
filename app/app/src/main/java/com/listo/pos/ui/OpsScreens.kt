package com.listo.pos.ui

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.compose.material.icons.rounded.ReceiptLong
import com.listo.pos.EcfWorker
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.export.*
import com.listo.pos.export.XlsxWriter.Cell
import com.listo.pos.export.XlsxWriter.Sheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun CashScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return
    var session by remember { mutableStateOf<String?>(null) }; var expected by remember { mutableStateOf(0L) }
    var ledger by remember { mutableStateOf<List<Row>>(emptyList()) }; var tick by remember { mutableStateOf(0) }
    var amt by remember { mutableStateOf("") }; var reason by remember { mutableStateOf("") }; var note by remember { mutableStateOf("") }
    var counted by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tick) { withContext(vm.dbx) { val s = g.cash.currentOrOpen(); Triple(s, s?.let { g.cash.expected(it) } ?: 0L, s?.let { g.cash.entries(it) }.orEmpty()) }
        .let { session = it.first; expected = it.second; ledger = it.third } }
    val m = Money.parseMinor(amt)
    Column(Modifier.fillMaxSize()) {
        BackBar(t("cash"), t("back"), vm::back)
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
            result?.let { Para(it, C.Warn) }
            run {   // v8: the session opens itself (fondo 0); this screen is only the optional "cuadre del día"
                Para(t("cuadre_intro"), C.Muted)
                Text(t("expected_in_drawer") + ": " + Money.formatRd(expected), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                ledger.forEach { r -> Para("${r.str("created_at")?.take(16)} · ${t("cash_" + r.str("entry_type"))} · ${Money.format(r.long("amount_minor") ?: 0)}" + (r.str("reason")?.let { " · $it" } ?: "")) }
                Field(t("amount"), amt, { amt = it }, numeric = true); Field(t("reason"), reason, { reason = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BubbleButton(t("cash_in"), Modifier.weight(1f), enabled = m != null && m > 0) { val a = m!!; val r = reason; amt = ""; reason = ""; vm.io { cash.movement("PAY_IN", a, r) }; tick++ }
                    BubbleButton(t("cash_out"), Modifier.weight(1f), enabled = m != null && m > 0) { val a = m!!; val r = reason; amt = ""; reason = ""; vm.io { cash.movement("PAY_OUT", a, r) }; tick++ }
                }
                Section(t("close_drawer")); Para(t("close_help"), C.Muted)
                Field(t("counted_cash"), counted, { counted = it }, numeric = true)
                Field(t("note"), note, { note = it })
                BubbleButton(t("close_with_counted"), Modifier.fillMaxWidth(), color = C.Primary, enabled = Money.parseMinor(counted) != null) {
                    val c = Money.parseMinor(counted)!!; val n = note; counted = ""
                    vm.io { val r = cash.close(c, n.ifBlank { null })
                        withContext(Dispatchers.Main) { result = t("closed_result").format(Money.formatRd(r.expected), Money.formatRd(r.counted), Money.formatRd(r.discrepancy)); tick++ } }
                }
            }
        }
    }
}

@Composable
fun StockScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return
    var levels by remember { mutableStateOf<List<Row>>(emptyList()) }; var tick by remember { mutableStateOf(0) }
    var sel by remember { mutableStateOf<Row?>(null) }; var qty by remember { mutableStateOf("") }; var reason by remember { mutableStateOf("PURCHASE") }; var cost by remember { mutableStateOf("") }
    LaunchedEffect(tick) { levels = withContext(vm.dbx) { g.stock.levels() } }
    Column(Modifier.fillMaxSize()) {
        BackBar(t("stock"), t("back"), vm::back)
        LazyColumn(Modifier.padding(12.dp)) {
            if (levels.isEmpty()) item { Para(t("stock_empty"), C.Muted) }
            items(levels, key = { it.str("id")!! }) { r ->
                BubbleButton("${r.str("name")}: ${Money.formatQty(r.long("qty") ?: 0)} ${r.str("unit")}", Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    color = if ((r.long("qty") ?: 0) <= 0) C.Warn else if (sel?.str("id") == r.str("id")) C.Ink else C.Primary, minH = 64) { sel = r }
            }
            sel?.let { s -> item {
                Section(t("stock_move") + ": " + s.str("name"))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("PURCHASE", "ADJUSTMENT", "WASTE", "INITIAL").forEach { k ->
                    BubbleButton(t("sm_$k"), Modifier.weight(1f), color = if (reason == k) C.Primary else C.Chip, textColor = if (reason == k) androidx.compose.ui.graphics.Color.White else C.Ink, minH = 64) { reason = k } } }
                Field(t("quantity") + " (" + s.str("unit") + ")", qty, { qty = it }, numeric = true, help = t("qty_help"))
                if (reason == "PURCHASE") Field(t("unit_cost"), cost, { cost = it }, numeric = true)
                val q = Money.parseQtyMilli(qty)
                BubbleButton(t("save"), Modifier.fillMaxWidth(), color = C.Ok, enabled = q != null && q != 0L) {
                    val id = s.str("id")!!; val rs = reason; val signed = if (rs == "WASTE") -kotlin.math.abs(q!!) else q!!; val c = Money.parseMinor(cost)
                    qty = ""; cost = ""; vm.io { stock.move(id, signed, rs, c, null) }; tick++
                }
            } }
        }
    }
}

fun statSections(t: (String) -> String, s: MonthStats): List<Pair<String, List<Pair<String, String>>>> = listOf(
    t("summary") to listOfNotNull(
        t("gross_sales") to Money.formatRd(s.grossMinor), t("discounts") to Money.formatRd(s.discountMinor), t("refunds") to Money.formatRd(s.refundsMinor),
        t("net_sales") to Money.formatRd(s.netMinor), "ITBIS" to Money.formatRd(s.itbisMinor), t("tickets") to s.tickets.toString(), t("avg_ticket") to Money.formatRd(s.avgTicketMinor),
        s.cogsMinor?.let { t("cogs") to Money.formatRd(it) }),
    t("payment_mix") to s.paymentMix.map { (k, v) -> t("pay_$k") to Money.formatRd(v) },
    t("top_items") to s.topItems.map { (d, q, n) -> "$d × ${Money.formatQty(q)}" to Money.formatRd(n) })

@Composable
fun QueueScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return; val ctx = LocalContext.current
    var counts by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }; var list by remember { mutableStateOf<List<Row>>(emptyList()) }; var tick by remember { mutableStateOf(0) }
    var anecf by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(tick) { withContext(vm.dbx) { anecf = g.ecf.pendingAnecf(); g.ecf.counts() to g.ecf.list() }.let { counts = it.first; list = it.second } }
    Column(Modifier.fillMaxSize()) {
        BackBar(t("ecf_queue"), t("back"), vm::back) { OutlineBubble(t("send_now")) { EcfWorker.kick(ctx); tick++ } }
        LazyColumn(Modifier.padding(12.dp)) {
            item { Para(counts.entries.joinToString("  ·  ") { "${t("q_" + it.key)}: ${it.value}" }.ifEmpty { t("queue_empty") }) }
            if (anecf.isNotEmpty()) item { CardBox(Modifier.fillMaxWidth()) {
                Text(t("anecf_title"), fontSize = 19.sp, fontWeight = FontWeight.Bold); Para(t("anecf_help"), C.Muted)
                Text(anecf.joinToString("  "), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 16.sp) } }
            items(list, key = { it.str("id")!! }) { r ->
                val state = r.str("state")!!
                Column(Modifier.padding(vertical = 6.dp)) {
                    Text("${r.str("encf") ?: "—"} · E${r.int("ecf_type")} · ${t("q_$state")}", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Para("${r.str("created_at")?.take(16)} · ${t("attempts")}: ${r.int("attempts")}" + (r.str("last_error")?.let { " · $it" } ?: ""), C.Muted)
                    if (state in setOf("FAILED_RETRYABLE", "DEAD", "REJECTED")) OutlineBubble(t("retry")) { val id = r.str("id")!!; vm.io { ecf.retryNow(id) }; EcfWorker.kick(ctx); tick++ }
                }
            }
        }
    }
}

@Composable
fun SalesScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return; val ctx = LocalContext.current
    var list by remember { mutableStateOf<List<Row>>(emptyList()) }; var tick by remember { mutableStateOf(0) }
    var confirm by remember { mutableStateOf<Row?>(null) }
    LaunchedEffect(tick) { list = withContext(vm.dbx) { g.sales.recent(200) } }
    Column(Modifier.fillMaxSize()) {
        BackBar(t("sales_history"), t("back"), vm::back)
        LazyColumn(Modifier.padding(12.dp)) {
            items(list, key = { it.str("id")!! }) { r ->
                Row(Modifier.heightIn(min = 72.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${r.str("created_at")?.take(16)} · ${Money.formatRd(r.long("total_minor") ?: 0)}", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        Para((if (r.str("kind") == "REFUND") t("refund") + " · " else "") + (r.str("encf") ?: "") + " · " + t("q_" + (r.str("ecf_state") ?: "")), C.Muted)
                    }
                    OutlineBubble(t("view")) { vm.go(Screen.Receipt(r.str("id")!!)) }
                    if (r.str("kind") != "REFUND") { Spacer(Modifier.width(6.dp)); OutlineBubble(t("refund")) { confirm = r } }
                }
            }
        }
    }
    confirm?.let { r ->
        androidx.compose.material3.AlertDialog(onDismissRequest = { confirm = null },
            title = { Text(t("refund_confirm"), fontSize = 22.sp) },
            text = { Text(t("refund_explain").format(Money.formatRd(r.long("total_minor") ?: 0)), fontSize = 18.sp) },
            confirmButton = { BubbleButton(t("refund_cash"), color = C.Danger) { val id = r.str("id")!!; confirm = null
                vm.io { sales.refund(id, "CASH", UuidV7.new()); ecf.prepareAll() }; EcfWorker.kick(ctx); tick++ } },
            dismissButton = { OutlineBubble(t("cancel")) { confirm = null } })
    }
}
