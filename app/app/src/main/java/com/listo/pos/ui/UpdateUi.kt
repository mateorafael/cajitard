package com.listo.pos.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.data.Backup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Friendly "hay una versión nueva" card. Shown on the sales screen only while the cart is empty. */
@Composable
fun UpdateCard(vm: AppVm, modifier: Modifier = Modifier, alwaysShow: Boolean = false) {
    val t = vm.t; val ctx = LocalContext.current
    val u = vm.upd; val m = u.manifest
    val visible = m != null && (alwaysShow || (!vm.updHidden && vm.cart.isEmpty()))
    AnimatedVisibility(visible, modifier) { if (m != null) {
        val required = com.listo.pos.update.UpdateCore.isRequired(m, vm.installedCode)
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(IntrinsicSize.Min).shadow(4.dp, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp)).background(C.Paper).testTag("update_card")) {
            Box(Modifier.width(10.dp).fillMaxHeight().background(C.Accent))
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(C.AccentSoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.SystemUpdate, null, tint = C.Warn, modifier = Modifier.size(36.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(t("upd_title"), fontSize = 23.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                    Text(t("upd_version").format(m.versionName, vm.installedName), fontSize = 17.sp, color = C.Muted)
                    if (required) Text(t("upd_required"), fontSize = 17.sp, color = C.Danger, fontWeight = FontWeight.Bold)
                    if (m.notes.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp)); Text(t("upd_whats_new"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                        m.notes.take(6).forEach { Text("•  $it", fontSize = 18.sp, color = C.Ink, lineHeight = 24.sp) }
                    }
                    Spacer(Modifier.height(12.dp))
                    when (u) {
                        is UpdUi.Downloading -> {
                            Text(t("upd_downloading").format(u.pct), fontSize = 18.sp, color = C.PrimaryDark, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(progress = { u.pct / 100f }, modifier = Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)),
                                color = C.Primary, trackColor = C.PrimarySoft)
                        }
                        is UpdUi.Ready -> {
                            Text(t("upd_ready"), fontSize = 18.sp, color = C.Ink, lineHeight = 24.sp); Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                BubbleButton(t("upd_install"), Modifier.weight(1f)) { vm.install(ctx) }
                                if (!required && !alwaysShow) OutlineBubble(t("upd_later"), Modifier.weight(1f)) { vm.updHidden = true }
                            }
                        }
                        is UpdUi.Failed -> {
                            Text(t(u.msgKey), fontSize = 18.sp, color = C.Danger, lineHeight = 24.sp); Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                BubbleButton(t("upd_retry"), Modifier.weight(1f)) { vm.startUpdate(ctx) }
                                if (!required && !alwaysShow) OutlineBubble(t("upd_later"), Modifier.weight(1f)) { vm.updHidden = true }
                            }
                        }
                        else -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            BubbleButton(t("upd_update"), Modifier.weight(1f).testTag("update_go")) { vm.startUpdate(ctx) }
                            if (!required && !alwaysShow) OutlineBubble(t("upd_later"), Modifier.weight(1f)) { vm.updHidden = true }
                        }
                    }
                }
            }
        }
    } }
    if (vm.updNeedPerm) UpdatePermissionDialog(vm)
}

/** One-time "Instalar apps desconocidas" steps, in plain words. */
@Composable
fun UpdatePermissionDialog(vm: AppVm) {
    val t = vm.t; val ctx = LocalContext.current
    AlertDialog(onDismissRequest = { vm.updNeedPerm = false },
        title = { Text(t("upd_perm_title"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold) },
        text = { Column { Text(t("upd_perm_intro"), fontSize = 18.sp, lineHeight = 25.sp); Spacer(Modifier.height(10.dp))
            Text(t("upd_perm_steps"), fontSize = 20.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, color = C.Ink) } },
        confirmButton = { BubbleButton(t("upd_perm_go")) { runCatching { ctx.startActivity(com.listo.pos.update.Updater.permissionIntent(ctx)) } } },
        dismissButton = { TextButton(onClick = { vm.updNeedPerm = false }) { Text(t("cancel"), fontSize = 18.sp) } })
}

/** Menú → "Buscar actualizaciones". */
@Composable
fun UpdatesScreen(vm: AppVm) {
    val t = vm.t
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("upd_menu"), t("back"), onBack = { vm.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            CardBox {
                Text(t("upd_current").format(vm.installedName), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                Para(t("upd_auto"), C.Muted)
                Spacer(Modifier.height(8.dp))
                BubbleButton(if (vm.upd is UpdUi.Checking) t("upd_checking") else t("upd_check_now"), Modifier.fillMaxWidth().testTag("update_check"),
                    enabled = vm.upd !is UpdUi.Checking && vm.upd !is UpdUi.Downloading) { vm.checkUpdates(force = true) }
                when (vm.upd) {
                    UpdUi.UpToDate -> Text(t("upd_uptodate"), fontSize = 20.sp, color = C.Ok, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp).testTag("update_status"))
                    UpdUi.Offline -> Text(t("upd_offline"), fontSize = 20.sp, color = C.Warn, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp).testTag("update_status"))
                    else -> {}
                }
            }
            if (vm.upd.manifest != null && vm.cart.isNotEmpty()) Banner(t("upd_finish_sale"))
            UpdateCard(vm, alwaysShow = true)
        }
    }
}

/** Menú → "Respaldo": save/restore the whole business in one file (Descargas). */
@Composable
fun BackupScreen(vm: AppVm) {
    val t = vm.t; val ctx = LocalContext.current
    var msg by remember { mutableStateOf<Pair<String, Color>?>(null) }
    var pending by remember { mutableStateOf<android.net.Uri?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Backup.MIME)) { uri ->
        if (uri != null) runCatching { ctx.contentResolver.openOutputStream(uri) }.getOrNull()?.let { out ->
            vm.exportBackup(out) { ok -> msg = if (ok) t("backup_saved") to C.Ok else t("backup_failed") to C.Danger }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pending = uri }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("backup_title"), t("back"), onBack = { vm.back() })
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CardBox {
                Para(t("backup_intro"))
                Spacer(Modifier.height(8.dp))
                BubbleButton(t("backup_export"), Modifier.fillMaxWidth().testTag("backup_export")) {
                    save.launch(Backup.suggestedName(SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date())))
                }
                Spacer(Modifier.height(8.dp))
                OutlineBubble(t("backup_import"), Modifier.fillMaxWidth().testTag("backup_import")) { open.launch(arrayOf("*/*")) }
                Spacer(Modifier.height(8.dp))
                Para(t("backup_note"), C.Muted)
                msg?.let { (m, c) -> Text(m, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c, modifier = Modifier.testTag("backup_msg")) }
            }
        }
    }
    pending?.let { uri -> AlertDialog(onDismissRequest = { pending = null },
        title = { Text(t("backup_import"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold) },
        text = { Text(t("backup_confirm"), fontSize = 19.sp, lineHeight = 26.sp) },
        confirmButton = { BubbleButton(t("backup_yes"), color = C.Danger) {
            pending = null
            val input = runCatching { ctx.contentResolver.openInputStream(uri) }.getOrNull()
            if (input == null) msg = t("backup_failed") to C.Danger
            else vm.restoreBackup(ctx.applicationContext, input) { r -> msg = when (r) {
                Backup.Check.Ok -> t("backup_done") to C.Ok; Backup.Check.TooNew -> t("backup_too_new") to C.Danger
                Backup.Check.NotABackup -> t("backup_bad") to C.Danger; null -> t("backup_failed") to C.Danger } }
        } },
        dismissButton = { TextButton(onClick = { pending = null }) { Text(t("cancel"), fontSize = 18.sp) } }) }
}
