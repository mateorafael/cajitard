package com.listo.pos.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.listo.pos.data.Category
import com.listo.pos.data.Item


/** Round "+" next to the "Todo" chip. */
@Composable
fun PlusButton(label: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    Surface(onClick = onClick, interactionSource = src, shape = RoundedCornerShape(20.dp), color = C.Accent, shadowElevation = 3.dp,
        modifier = Modifier.size(TAP.dp).graphicsLayer { scaleX = s; scaleY = s }.semantics { contentDescription = label }) {
        Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Add, null, tint = C.Ink, modifier = Modifier.size(40.dp)) }
    }
}

/** A tipo de producto in the sales grid: looks like a folder, shows a peek of what is inside. */
@Composable
fun FolderTile(name: String, art: String?, inside: List<Item>, countFmt: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    val (c1, c2) = Art.tint(name).let { it[0] to it[1] }
    val count = countFmt.format(inside.size)
    Column(Modifier.graphicsLayer { scaleX = s; scaleY = s }.semantics(mergeDescendants = true) { contentDescription = "$name, $count" }) {
        // folder tab
        Box(Modifier.padding(start = 18.dp).width(78.dp).height(14.dp).clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp)).background(c2))
        Surface(onClick = onClick, interactionSource = src, shape = RoundedCornerShape(topStart = 4.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 22.dp),
            shadowElevation = 2.dp, color = Color.Transparent, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.background(Brush.linearGradient(listOf(c1, c2)))) {
                Box(Modifier.fillMaxWidth().aspectRatio(1.18f).padding(14.dp)) {
                    Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = .22f)), contentAlignment = Alignment.Center) {
                        Icon(Art.categoryIcon(art), null, tint = Color.White, modifier = Modifier.size(38.dp)) }
                    Row(Modifier.align(Alignment.BottomEnd), horizontalArrangement = Arrangement.spacedBy((-14).dp)) {
                        inside.take(3).forEach { i ->
                            Surface(shape = CircleShape, border = BorderStroke(2.dp, Color.White), modifier = Modifier.size(52.dp)) {
                                ProductPicture(i, Modifier.fillMaxSize(), i.name) } }
                    }
                }
                Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .12f)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(name, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(count, fontSize = 16.sp, color = Color.White.copy(alpha = .9f), maxLines = 1)
                }
            }
        }
    }
}

/** Shown on top of an open folder: back control, name, edit. */
@Composable
fun FolderHeader(vm: AppVm, folder: Category, onBack: () -> Unit, onEdit: () -> Unit) {
    val t = vm.t
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Surface(onClick = onBack, shape = RoundedCornerShape(20.dp), color = C.Paper, border = BorderStroke(1.dp, C.Line), shadowElevation = 1.dp,
            modifier = Modifier.heightIn(min = TAP.dp).semantics { contentDescription = t("back_to_all") }) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = C.Primary, modifier = Modifier.size(30.dp)); Spacer(Modifier.width(10.dp))
                Text(t("back_to_all"), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = C.Primary) }
        }
        Spacer(Modifier.width(16.dp))
        Icon(Art.categoryIcon(folder.art), null, tint = C.Primary, modifier = Modifier.size(34.dp)); Spacer(Modifier.width(8.dp))
        Text(if (vm.lang == "en") folder.nameEn ?: folder.name else folder.name, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = TAP.dp)) {
            Icon(Icons.Rounded.Edit, null, tint = C.Muted); Spacer(Modifier.width(6.dp)); Text(t("edit_folder"), color = C.Muted, fontSize = 17.sp) }
    }
}

/** Dashed "add here" tile at the end of a folder. */
@Composable
fun AddHereTile(label: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    Surface(onClick = onClick, interactionSource = src, shape = CardShape, color = C.PrimarySoft, border = BorderStroke(2.dp, C.Primary),
        modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = s; scaleY = s }.semantics(mergeDescendants = true) { contentDescription = label }) {
        Column(Modifier.fillMaxWidth().aspectRatio(.92f).padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(72.dp).clip(CircleShape).background(C.Primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Add, null, tint = Color.White, modifier = Modifier.size(44.dp)) }
            Spacer(Modifier.height(12.dp))
            Text(label, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = C.PrimaryDark, textAlign = TextAlign.Center)
        }
    }
}

/** "+" chooser: product or tipo de producto. */
@Composable
fun AddChooser(vm: AppVm, onDismiss: () -> Unit, onProduct: () -> Unit, onFolder: () -> Unit) {
    val t = vm.t
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), color = C.Paper, modifier = Modifier.widthIn(max = 560.dp)) {
            Column(Modifier.padding(24.dp)) {
                Text(t("what_add"), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                Spacer(Modifier.height(18.dp))
                ChoiceCard(Icons.Rounded.AddAPhoto, t("add_product"), t("add_product_sub"), C.Primary, onProduct)
                Spacer(Modifier.height(12.dp))
                ChoiceCard(Icons.Rounded.CreateNewFolder, t("add_folder"), t("add_folder_sub"), Color(0xFFC2570C), onFolder)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).heightIn(min = TAP.dp)) { Text(t("cancel"), fontSize = 18.sp, color = C.Muted) }
            }
        }
    }
}

@Composable
private fun ChoiceCard(icon: ImageVector, title: String, sub: String, tint: Color, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    Surface(onClick = onClick, interactionSource = src, shape = RoundedCornerShape(24.dp), color = tint.copy(alpha = .08f), border = BorderStroke(2.dp, tint.copy(alpha = .5f)),
        modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).graphicsLayer { scaleX = s; scaleY = s }.semantics(mergeDescendants = true) { contentDescription = title }) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(68.dp).clip(RoundedCornerShape(20.dp)).background(tint), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White, modifier = Modifier.size(38.dp)) }
            Spacer(Modifier.width(16.dp))
            Column { Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink); Text(sub, fontSize = 16.sp, color = C.Muted) }
        }
    }
}

/** Create / rename / delete a tipo de producto (full screen, like editing a product). */
@Composable
fun EditFolderScreen(vm: AppVm, id: String?) {
    val t = vm.t; val c = id?.let { k -> vm.catalog.categories.firstOrNull { it.id == k } }
    var name by remember { mutableStateOf(c?.name.orEmpty()) }
    var art by remember { mutableStateOf(c?.art ?: "folder") }
    var confirmDelete by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(if (c == null) t("new_folder") else t("edit_folder") + " «" + c.name + "»", t("back"), vm::back) {
            if (c != null) TextButton(onClick = { confirmDelete = true }, modifier = Modifier.heightIn(min = TAP.dp)) {
                Icon(Icons.Rounded.DeleteOutline, null, tint = C.Danger); Spacer(Modifier.width(6.dp)); Text(t("delete_folder"), color = C.Danger, fontSize = 18.sp) }
        }
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Box(Modifier.width(240.dp)) { FolderTile(name.ifBlank { t("new_folder") }, art, c?.let { vm.itemsIn(it.id) }.orEmpty(), t("products_count")) {} }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Para(t("folder_explain"), C.Muted)
                Field(t("folder_name"), name, { name = it }, help = t("folder_name_help"), big = true)
                Text(t("folder_icon"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Art.folderArts.forEach { a -> val on = a == art
                        Box(Modifier.size(72.dp).clip(RoundedCornerShape(20.dp)).background(if (on) C.Primary else C.Chip).clickable { art = a }
                            .semantics { contentDescription = a }, contentAlignment = Alignment.Center) {
                            Icon(Art.categoryIcon(a), null, tint = if (on) Color.White else C.Ink, modifier = Modifier.size(38.dp)) } }
                }
                Spacer(Modifier.height(8.dp))
                PayButton(if (c == null) t("create_folder") else t("save"), name.isNotBlank()) {
                    if (c == null) vm.addFolder(name, art) else vm.renameFolder(c, name, art); vm.back() }
            }
        }
    }
    if (confirmDelete && c != null) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text(t("delete_folder_q").format(c.name), fontSize = 22.sp) }, text = { Text(t("delete_folder_explain"), fontSize = 18.sp) },
        confirmButton = { BubbleButton(t("delete_folder"), color = C.Danger) { confirmDelete = false; vm.deleteFolder(c.id); vm.back() } },
        dismissButton = { OutlineBubble(t("cancel")) { confirmDelete = false } })
}
