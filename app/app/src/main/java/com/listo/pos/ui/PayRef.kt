package com.listo.pos.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Optional payment reference (card voucher / bank transfer) with plain help + explainer. */
@Composable
fun PayRefField(vm: AppVm, method: String, value: String, onChange: (String) -> Unit) {
    val t = vm.t; var help by remember { mutableStateOf(false) }
    val k = if (method == "CARD") "card" else "transfer"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(t("ref_${k}_label"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.weight(1f))
        TextButton(onClick = { help = true }, modifier = Modifier.semantics { contentDescription = "ref_help" }) {
            Icon(Icons.AutoMirrored.Rounded.HelpOutline, null); Spacer(Modifier.width(6.dp)); Text(t("what_is_this"), fontSize = 17.sp)
        }
    }
    Field(t("ref_optional"), value, { onChange(it.filter { c -> c.isLetterOrDigit() || c == '-' }.take(40)) }, help = t("ref_${k}_hint"))
    if (help) AlertDialog(onDismissRequest = { help = false },
        title = { Text(t("ref_${k}_title"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (method == "CARD") VoucherPicture() else BankPicture()
            Text(t("ref_${k}_body"), fontSize = 18.sp, lineHeight = 25.sp)
        } },
        confirmButton = { BubbleButton(t("understood")) { help = false } })
}

/** Drawn card-machine voucher with the approval/reference number highlighted. */
@Composable
fun VoucherPicture() {
    val mono = FontFamily.Monospace
    Surface(shape = RoundedCornerShape(6.dp), color = Color(0xFFFFFEF7), border = BorderStroke(1.dp, Color(0xFFCCC8B8)), shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "voucher" }) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("COLMADO EJEMPLO", fontFamily = mono, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text("VENTA  ·  VISA ****4321", fontFamily = mono, fontSize = 14.sp)
            Text("MONTO RD$ 1,180.00", fontFamily = mono, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            Text("REF: 001234", fontFamily = mono, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.background(Color(0xFFFFE066), RoundedCornerShape(4.dp)).border2().padding(horizontal = 8.dp, vertical = 2.dp))
            Text("APROBACIÓN: 845210", fontFamily = mono, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 4.dp).background(Color(0xFFFFE066), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
            Text("- - - - - - - - - - - -", fontFamily = mono, fontSize = 13.sp, color = Color.Gray)
        }
    }
}

private fun Modifier.border2() = this

@Composable
fun BankPicture() {
    Surface(shape = RoundedCornerShape(18.dp), color = C.Paper, border = BorderStroke(2.dp, C.Line), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "bank_app" }) {
        Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.PhoneIphone, null, tint = C.Primary, modifier = Modifier.size(36.dp))
            Icon(Icons.Rounded.CheckCircle, null, tint = C.Ok, modifier = Modifier.size(40.dp))
            Text("Transferencia exitosa", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("RD$ 1,180.00", fontSize = 15.sp)
            Text("No. de confirmación: 98765432", fontWeight = FontWeight.Bold, fontSize = 16.sp,
                modifier = Modifier.padding(top = 4.dp).background(Color(0xFFFFE066), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
        }
    }
}
