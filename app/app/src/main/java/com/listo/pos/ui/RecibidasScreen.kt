package com.listo.pos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoveToInbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * CajitaRD does not receive supplier e-CF. This screen explains where to find
 * them in the DGII Oficina Virtual (official menu names from Informe Técnico e-CF
 * and FAQ e-CF Generales: Facturación Electrónica → Consulta e-NCF Recibidos).
 */
@Composable
fun RecibidasScreen(vm: AppVm) {
    val t = vm.t
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("received_invoices"), t("back"), vm::back)
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.size(88.dp).clip(CircleShape).background(C.PrimarySoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.MoveToInbox, null, tint = C.Primary, modifier = Modifier.size(48.dp))
                }
            }
            Text(t("rcv_ofv_lead"), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = C.Ink, lineHeight = 28.sp)
            CardBox(Modifier.fillMaxWidth()) {
                Text(t("rcv_ofv_how"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                Spacer(Modifier.height(8.dp))
                numbered(1, t("rcv_ofv_1"))
                numbered(2, t("rcv_ofv_2"))
                numbered(3, t("rcv_ofv_3"))
                numbered(4, t("rcv_ofv_4"))
            }
            Para(t("rcv_ofv_urls"), C.Muted)
            Para(t("rcv_ofv_urls_change"), C.Muted)
        }
    }
}

@Composable
private fun numbered(n: Int, text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Text("$n.", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Primary, modifier = Modifier.width(28.dp))
        Text(text, fontSize = 18.sp, color = C.Ink, lineHeight = 25.sp, modifier = Modifier.weight(1f))
    }
}
