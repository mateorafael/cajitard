package com.listo.pos.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.core.Discount
import com.listo.pos.core.Money
import com.listo.pos.data.PaymentIn

private val methods = listOf("CASH" to Icons.Rounded.Payments, "CARD" to Icons.Rounded.CreditCard, "TRANSFER" to Icons.Rounded.PhoneIphone, "STORE_CREDIT" to Icons.Rounded.MenuBook)

@Composable
fun CheckoutScreen(vm: AppVm) {
    val t = vm.t; val tot = vm.totals
    val payments = remember { mutableStateListOf<PaymentIn>() }
    var method by remember { mutableStateOf("CASH") }
    var given by remember { mutableStateOf<Long?>(null) }      // cash handed over
    var typing by remember { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    var disc by remember { mutableStateOf("") }; var discPct by remember { mutableStateOf(true) }
    var rnc by remember { mutableStateOf(vm.replacing?.rnc ?: "") }; var buyer by remember { mutableStateOf(vm.replacing?.buyer ?: "") }
    var ref by remember { mutableStateOf("") }
    var splitAmt by remember { mutableStateOf("") }   // "Dividir pago": how much is paid with the selected method (any method)
    var busy by remember { mutableStateOf(false) }
    val paid = payments.sumOf { it.amountMinor }
    val remaining = tot.totalMinor - paid
    val rncOk = rnc.isEmpty() || (rnc.all(Char::isDigit) && rnc.length in setOf(9, 11))
    val cashGiven = if (typing.isNotEmpty()) Money.parseMinor(typing) else given
    val change = if (method == "CASH" && cashGiven != null) cashGiven - remaining else 0L
    val cashShort = method == "CASH" && cashGiven != null && cashGiven < remaining
    fun current(): PaymentIn = if (method == "CASH") PaymentIn("CASH", remaining, tenderedMinor = maxOf(cashGiven ?: remaining, remaining))
        else PaymentIn(method, remaining, reference = ref.ifBlank { null })

    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("checkout"), t("back"), vm::back)
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // Left: total + how they pay
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Surface(shape = CardShape, color = C.Primary, shadowElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(24.dp)) {
                        Text(if (paid > 0) t("remaining") else t("to_charge"), color = Color.White.copy(alpha = .85f), fontSize = 19.sp)
                        Text(Money.formatRd(remaining), style = PriceStyle, fontSize = 56.sp, color = Color.White)
                        Text("${vm.cart.size} ${t("items_lc")}" + (if (tot.shownDiscountMinor > 0) " · ${t("discount")} -${Money.formatRd(tot.shownDiscountMinor)}" else "") +
                            (if (tot.tipMinor > 0) " · ${t("tip_incl")} ${Money.formatRd(tot.tipMinor)}" else ""),
                            color = Color.White.copy(alpha = .85f), fontSize = 17.sp)
                    }
                }
                Text(t("how_pay"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                methods.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { (m, ic) -> MethodTile(t(m), ic, method == m, Modifier.weight(1f)) { method = m; typing = ""; given = null } }
                } }
                if (payments.isNotEmpty()) CardBox(Modifier.fillMaxWidth()) {
                    Text(t("payments"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    payments.forEachIndexed { i, p -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t(p.method), Modifier.weight(1f), fontSize = 18.sp); Text(Money.formatRd(p.amountMinor), style = PriceStyle, fontSize = 18.sp)
                        RoundIcon(Icons.Rounded.Close, t("remove"), visual = 44) { payments.removeAt(i) } } }
                }
                TextButton(onClick = { more = !more }, modifier = Modifier.heightIn(min = TAP.dp)) {
                    Icon(if (more) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = C.Primary)
                    Spacer(Modifier.width(6.dp)); Text(t("more_options"), color = C.Primary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                AnimatedVisibility(more) { CardBox(Modifier.fillMaxWidth()) {
                    Text(t("global_discount"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Field(if (discPct) "%" else "RD$", disc, { disc = it.filter { c -> c.isDigit() || c == '.' }.take(9) }, Modifier.weight(1f), numeric = true)
                        BubbleButton(if (discPct) "%" else "RD$", color = C.Chip, textColor = C.Ink, minH = 64) { discPct = !discPct }
                        BubbleButton(t("apply"), minH = 64) {
                            val v = Money.parseMinor(disc)?.takeIf { it > 0 }
                            vm.globalDiscount = v?.let { if (discPct) Discount.Percent(it.toInt().coerceAtMost(10_000)) else Discount.Amount(it) }
                            payments.clear(); given = null; typing = "" }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(t("buyer_optional"), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Field("RNC / Cédula", rnc, { rnc = it.filter(Char::isDigit).take(11) }, numeric = true, help = t("rnc_help"), error = if (rncOk) null else t("rnc_invalid"))
                    if (rnc.isNotEmpty()) Field(t("legal_name"), buyer, { buyer = it })
                    Spacer(Modifier.height(8.dp))
                    Field(t("split_amount"), splitAmt, { splitAmt = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, numeric = true)
                    OutlineBubble(t("split_pay"), Modifier.fillMaxWidth(), icon = Icons.Rounded.CallSplit) {
                        // Works from any method: card / transfer / crédito first, or cash first (the cash given is used if no amount is typed).
                        val amt = splitPart(method, Money.parseMinor(splitAmt), cashGiven, remaining)
                        if (amt != null) { payments += if (method == "CASH") PaymentIn("CASH", amt, tenderedMinor = amt) else PaymentIn(method, amt, reference = ref.ifBlank { null })
                            splitAmt = ""; typing = ""; given = null; ref = "" }
                    }
                    Para(t("split_help"), C.Muted)
                } }
            }
            // Right: amount given / change / finish
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
              Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (method == "CASH") {
                    Text(t("how_much_given"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                    val quick = listOf(remaining to t("exact"), 50_000L to "500", 100_000L to "1,000", 200_000L to "2,000")
                    quick.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        row.forEach { (v, l) -> val on = typing.isEmpty() && given == v
                            BubbleButton(if (l == t("exact")) l else "RD$ $l", Modifier.weight(1f).height(84.dp), color = if (on) C.Ink else C.Paper, textColor = if (on) Color.White else C.Ink,
                                sub = if (l == t("exact")) Money.formatRd(remaining) else null) { given = v; typing = "" } }
                    } }
                    Field(t("other_amount_given"), typing, { typing = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, numeric = true)
                    Surface(shape = CardShape, color = if (cashShort) Color(0xFFFDECEA) else Color(0xFFE5F5EA), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(20.dp)) {
                            Text(if (cashShort) t("missing") else t("change"), fontSize = 20.sp, color = if (cashShort) C.Danger else C.Ok, fontWeight = FontWeight.Bold)
                            Text(Money.formatRd(kotlin.math.abs(change)), style = PriceStyle, fontSize = 56.sp, color = if (cashShort) C.Danger else C.Ok)
                        }
                    }
                } else {
                    CardBox(Modifier.fillMaxWidth(), pad = 20) {
                        Icon(methods.first { it.first == method }.second, null, tint = C.Primary, modifier = Modifier.size(48.dp))
                        Text(t("pay_hint_$method"), fontSize = 19.sp, color = C.Ink, modifier = Modifier.padding(vertical = 8.dp))
                        if (method == "CARD" || method == "TRANSFER") PayRefField(vm, method, ref) { ref = it }
                    }
                }
                if (vm.setup?.complete != true) Para(t("sale_queued_note"), C.Muted)
              }
                PayButton(t("finish_sale") + " " + Money.formatRd(remaining), tot.lines.isNotEmpty() && !busy && rncOk && (remaining == 0L || !cashShort)) {
                    busy = true
                    val all = payments.toList() + if (remaining > 0) listOf(current()) else emptyList()
                    vm.checkout(all, rnc.ifBlank { null }, buyer.ifBlank { null })
                }
            }
        }
    }
    LaunchedEffect(vm.toast) { if (vm.toast != null) busy = false }
    LaunchedEffect(tot.totalMinor) { if (payments.sumOf { it.amountMinor } > tot.totalMinor) payments.clear() }
}

/** Amount of one part of a split payment, or null if it isn't a valid part (must be > 0 and leave something to pay with another method). */
fun splitPart(method: String, typed: Long?, cashGiven: Long?, remaining: Long): Long? {
    val amt = typed ?: if (method == "CASH") minOf(cashGiven ?: 0, remaining) else 0
    return amt.takeIf { it in 1 until remaining }
}

@Composable
private fun MethodTile(label: String, icon: ImageVector, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    Surface(onClick = onClick, interactionSource = src, shape = CardShape, color = if (on) C.Primary else C.Paper, shadowElevation = if (on) 4.dp else 1.dp,
        border = if (on) null else BorderStroke(1.dp, C.Line),
        modifier = modifier.height(132.dp).graphicsLayer { scaleX = s; scaleY = s }.semantics { selected = on; contentDescription = label }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(if (on) Color.White.copy(alpha = .2f) else C.PrimarySoft), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = if (on) Color.White else C.Primary, modifier = Modifier.size(36.dp)) }
            Spacer(Modifier.height(8.dp))
            Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = if (on) Color.White else C.Ink)
        }
    }
}

@Composable
fun Line2(l: String, r: String, big: Boolean = false) = Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(l, Modifier.weight(1f), fontSize = if (big) 26.sp else 19.sp, fontWeight = if (big) FontWeight.Bold else FontWeight.Normal)
    Text(r, fontSize = if (big) 26.sp else 19.sp, fontWeight = if (big) FontWeight.Bold else FontWeight.Normal)
}
