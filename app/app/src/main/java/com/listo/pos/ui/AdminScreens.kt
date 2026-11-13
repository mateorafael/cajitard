package com.listo.pos.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.print.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun MenuScreen(vm: AppVm) {
    val t = vm.t
    val main = listOf(
        Triple(t("catalog"), Icons.Rounded.Edit, Screen.Catalog),
        Triple(t("cash"), Icons.Rounded.AccountBalanceWallet, Screen.Cash), Triple(t("invoices"), Icons.Rounded.ReceiptLong, Screen.Facturas),
        Triple(t("received_invoices"), Icons.Rounded.MoveToInbox, Screen.Recibidas),
        Triple(t("sales_history"), Icons.Rounded.History, Screen.Sales),
        Triple(t("analytics"), Icons.Rounded.Insights, Screen.Analytics), Triple(t("printer"), Icons.Rounded.Print, Screen.Printer),
        Triple(t("dgii_wizard"), Icons.Rounded.VerifiedUser, Screen.Wizard), Triple(t("sub_title"), Icons.Rounded.WorkspacePremium, Screen.Subscription), Triple(t("settings"), Icons.Rounded.Settings, Screen.Settings),
        Triple(t("backup_title"), Icons.Rounded.Backup, Screen.Backup), Triple(t("upd_menu"), Icons.Rounded.SystemUpdate, Screen.Updates),
        Triple(t("guide_title"), Icons.AutoMirrored.Rounded.MenuBook, Screen.Guide))
    val extra = listOf(t("stock") to Screen.Stock, t("ecf_queue") to Screen.Queue, t("taxes") to Screen.Taxes, t("help") to Screen.Help)
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("menu"), t("back"), vm::back)
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(androidx.compose.foundation.lazy.grid.GridCells.Adaptive(200.dp), contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items(main.size, key = { it }) { i -> val (l, ic, s) = main[i]
                val gate = vm.subGate(); val subWarn = s == Screen.Subscription && (gate.warn || gate.blocked)
                val warn = s == Screen.Wizard && vm.setup?.complete != true
                MenuTile(l, ic, if (subWarn) C.Danger else if (warn) C.Accent else C.Cats(i), if (subWarn) t("sub_badge") else if (warn) t("pending_short") else null) { if (s == Screen.Pos) vm.home() else vm.go(s) } }
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    extra.forEach { (l, s) -> OutlineBubble(l) { vm.go(s) } } }
            }
        }
    }
}

@Composable
private fun MenuTile(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: androidx.compose.ui.graphics.Color, badge: String?, onClick: () -> Unit) {
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }; val sc = pressScale(src)
    Surface(onClick = onClick, interactionSource = src, shape = CardShape, color = C.Paper, shadowElevation = 2.dp, border = androidx.compose.foundation.BorderStroke(1.dp, C.Line),
        modifier = Modifier.fillMaxWidth().height(170.dp).graphicsLayer { scaleX = sc; scaleY = sc }.semantics { contentDescription = label + (badge?.let { ". $it" } ?: "") }) {
        Box {
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(76.dp).clip(RoundedCornerShape(24.dp)).background(tint.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(42.dp)) }
                Spacer(Modifier.height(12.dp))
                Text(label, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink, maxLines = 2, lineHeight = 22.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            if (badge != null) Box(Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(50)).background(C.AccentSoft).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text(badge, fontSize = 14.sp, color = C.Warn, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
fun CatalogScreen(vm: AppVm) {
    val t = vm.t; val cat = vm.catalog
    var deleting by remember { mutableStateOf<Item?>(null) }
    val folderName = cat.categories.associate { it.id to it.name }
    val ctx = LocalContext.current
    val importPick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importUri(ctx, uri) }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("catalog"), t("back"), vm::back) {
            OutlineBubble(if (vm.importing) t("importing") else t("import_products"), icon = Icons.Rounded.FileDownload) {
                if (!vm.importing) importPick.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Para(t("catalog_help"), C.Muted) }
            if (cat.items.isEmpty()) item { Para(t("catalog_empty")) }
            items(cat.items, key = { "i" + it.id }) { i ->
                Surface(shape = CardShape, color = C.Paper, shadowElevation = 1.dp, onClick = { vm.go(Screen.EditItem(i.id)) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp).semantics(mergeDescendants = true) { contentDescription = i.name }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Surface(shape = RoundedCornerShape(16.dp), modifier = Modifier.size(72.dp)) { ProductPicture(i, Modifier.fillMaxSize()) }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(i.name, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ink, maxLines = 1)
                            Text(Money.formatRd(i.priceMinor) + (if (i.isBulk) " / " + i.unit.lowercase() else "") +
                                "  ·  " + (i.categoryId?.let(folderName::get) ?: t("no_folder")) + "  ·  " + t("short_" + i.taxClass.name), fontSize = 17.sp, color = C.Muted, maxLines = 1)
                        }
                        OutlineBubble(t("edit"), icon = Icons.Rounded.Edit) { vm.go(Screen.EditItem(i.id)) }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { deleting = i }, modifier = Modifier.heightIn(min = TAP.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, null, tint = C.Danger); Spacer(Modifier.width(4.dp)); Text(t("remove"), color = C.Danger, fontSize = 18.sp) }
                    }
                }
            }
        }
    }
    deleting?.let { d -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text(t("delete_item_q").format(d.name), fontSize = 22.sp) },
        text = { Text(t("delete_item_explain"), fontSize = 18.sp) },
        confirmButton = { BubbleButton(t("remove"), color = C.Danger) { vm.io { catalog.deactivateItem(d.id) }; vm.reloadCatalog(); deleting = null } },
        dismissButton = { OutlineBubble(t("cancel")) { deleting = null } }) }
}

@Composable
fun EditItemScreen(vm: AppVm, id: String?, folder: String? = null) {
    val t = vm.t; val g = vm.g ?: return
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val iid = remember { id ?: UuidV7.new() }
    var loaded by remember { mutableStateOf(id == null) }
    var name by remember { mutableStateOf("") }; var nameEn by remember { mutableStateOf("") }; var desc by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }; var cost by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("PRODUCT") }; var unit by remember { mutableStateOf("UND") }
    var tc by remember { mutableStateOf(TaxClass.ITBIS_STANDARD) }; var incl by remember { mutableStateOf(true) }
    var track by remember { mutableStateOf(false) }; var catId by remember { mutableStateOf(folder) }
    var image by remember { mutableStateOf<String?>(null) }; var art by remember { mutableStateOf<String?>(null) }
    var more by remember { mutableStateOf(false) }; var taxHelp by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        if (id != null) withContext(vm.dbx) { g.catalog.item(id) }.let { i ->
            i?.let { name = it.name; nameEn = it.nameEn.orEmpty(); price = Money.xml(it.priceMinor); cost = it.costMinor?.let(Money::xml).orEmpty()
                kind = it.kind; unit = it.unit; tc = it.taxClass; incl = it.priceIncludesTax; track = it.trackStock; catId = it.categoryId; image = it.image; art = it.art; desc = it.description.orEmpty() }
            loaded = true }
    }
    val camUri = remember { runCatching { ImageStore.cameraUri(ctx) }.getOrNull() }
    val takePic = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok && camUri != null) scope.launch { ImageStore.save(ctx, camUri, iid)?.let { image = it } } }
    val pickPic = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { ImageStore.save(ctx, uri, iid)?.let { image = it } } }
    if (!loaded) return
    val priceMinor = Money.parseMinor(price)
    val preview = Item(iid, catId, name, null, kind, unit, priceMinor ?: 0, incl, null, tc, track, 0, image, art)
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(if (id == null) t("new_item") else t("edit_item"), t("back"), vm::back) {
            if (id != null) TextButton(onClick = { vm.io { catalog.deactivateItem(id) }; vm.reloadCatalog(); vm.back() }, modifier = Modifier.heightIn(min = TAP.dp)) {
                Icon(Icons.Rounded.DeleteOutline, null, tint = C.Danger); Spacer(Modifier.width(6.dp)); Text(t("remove"), color = C.Danger, fontSize = 18.sp) }
        }
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Column(Modifier.width(300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CardShape, shadowElevation = 2.dp, modifier = Modifier.size(300.dp)) {
                    ProductPicture(preview, Modifier.fillMaxSize(), name.ifBlank { "?" }) }
                BubbleButton(t("take_photo"), Modifier.fillMaxWidth(), icon = Icons.Rounded.PhotoCamera, enabled = camUri != null) { camUri?.let { takePic.launch(it) } }
                OutlineBubble(t("pick_photo"), Modifier.fillMaxWidth(), icon = Icons.Rounded.PhotoLibrary) {
                    pickPic.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                Text(t("or_picture"), fontSize = 16.sp, color = C.Muted)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (Art.keys + Art.emojis).forEach { a -> Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).clickable { art = a; image = null }) { ArtTile(a, name, Modifier.fillMaxSize()) } }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(t("name"), name, { name = it }, big = true)
                Field(t("price") + if (kind == "BULK") " / ${unit.lowercase()}" else " (RD$)", price, { price = it }, numeric = true, big = true,
                    error = if (price.isNotEmpty() && priceMinor == null) t("invalid_amount") else null)
                Field(t("description_optional"), desc, { desc = it })
                Section(t("folder_q"))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip(t("no_folder"), catId == null) { catId = null }
                    vm.catalog.categories.forEach { c -> Chip(c.name, catId == c.id) { catId = c.id } } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Section(t("tax_q")); Spacer(Modifier.weight(1f))
                    TextButton(onClick = { taxHelp = true }, modifier = Modifier.heightIn(min = TAP.dp)) {
                        Icon(Icons.Rounded.HelpOutline, null, tint = C.Primary); Spacer(Modifier.width(6.dp)); Text(t("what_is_this"), color = C.Primary, fontSize = 18.sp, fontWeight = FontWeight.Bold) } }
                TaxChoice(vm, tc) { tc = it }
                TextButton(onClick = { more = !more }, modifier = Modifier.heightIn(min = TAP.dp)) {
                    Icon(if (more) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = C.Primary); Spacer(Modifier.width(6.dp))
                    Text(t("more_options"), color = C.Primary, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
                androidx.compose.animation.AnimatedVisibility(more) { CardBox(Modifier.fillMaxWidth()) {
                    Section(t("kind"))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("PRODUCT", "SERVICE", "BULK").forEach { k -> Chip(t("kind_$k"), kind == k, Modifier.weight(1f)) {
                            kind = k; if (k == "BULK" && unit == "UND") unit = "LB"; if (k != "BULK") unit = "UND" } } }
                    if (kind == "BULK") Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        listOf("LB", "KG", "L", "GAL").forEach { u -> Chip(u, unit == u, Modifier.weight(1f)) { unit = u } } }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = TAP.dp)) { Switch(incl, { incl = it }); Text("  " + t("price_includes_itbis"), fontSize = 18.sp) }
                    Field(t("cost_optional"), cost, { cost = it }, numeric = true)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = TAP.dp)) { Switch(track, { track = it }); Text("  " + t("track_stock"), fontSize = 18.sp) }
                    Field(t("name_en"), nameEn, { nameEn = it })
                } }
                Spacer(Modifier.height(8.dp))
                PayButton(t("save"), name.isNotBlank() && priceMinor != null) {
                    val item = preview.copy(name = name.trim(), nameEn = nameEn.ifBlank { null }, description = desc.trim().ifBlank { null }, priceMinor = priceMinor!!, costMinor = Money.parseMinor(cost))
                    vm.io { catalog.upsertItem(item) }; vm.reloadCatalog(); vm.back()   // option-group links are left untouched (hidden feature)
                }
            }
        }
    }
    if (taxHelp) TaxExplainDialog(vm) { taxHelp = false }
}

@Composable
fun Chip(label: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) =
    BubbleButton(label, modifier, color = if (on) C.Primary else C.Chip, textColor = if (on) androidx.compose.ui.graphics.Color.White else C.Ink, minH = 64, onClick = onClick)

@Composable
fun OptionsScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return
    var list by remember { mutableStateOf<List<OptionGroup>>(emptyList()) }
    var name by remember { mutableStateOf("") }; var min by remember { mutableStateOf("0") }; var max by remember { mutableStateOf("1") }
    var opts by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) { list = withContext(vm.dbx) { g.catalog.allOptionGroups() } }
    Column(Modifier.fillMaxSize()) {
        BackBar(t("option_groups"), t("back"), vm::back)
        Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
            list.forEach { og -> Para("• ${og.name} (${og.minSelect}–${og.maxSelect}): " + og.options.joinToString { it.name + if (it.deltaMinor != 0L) " +" + Money.format(it.deltaMinor) else "" }) }
            Section(t("new_group"))
            Field(t("name"), name, { name = it })
            Row { Field(t("min"), min, { min = it.filter(Char::isDigit) }, Modifier.weight(1f), numeric = true); Spacer(Modifier.width(8.dp)); Field(t("max"), max, { max = it.filter(Char::isDigit) }, Modifier.weight(1f), numeric = true) }
            Field(t("options_format"), opts, { opts = it }, help = t("options_format_help"))
            BubbleButton(t("save"), enabled = name.isNotBlank() && opts.isNotBlank()) {
                val parsed = opts.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { p ->
                    val parts = p.split('='); parts[0].trim() to (parts.getOrNull(1)?.let { Money.parseMinor(it.trim()) } ?: 0L) }
                val mn = min.toIntOrNull() ?: 0; val mx = (max.toIntOrNull() ?: 1).coerceAtLeast(maxOf(1, mn))
                val n = name
                vm.io { catalog.createOptionGroup(n, mn, mx, parsed) }; name = ""; opts = ""; tick++; vm.reloadCatalog()
            }
        }
    }
}

@Composable
fun SettingsScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return
    var footer by remember { mutableStateOf("") }; var display by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { withContext(vm.dbx) { g.settings.get("receipt.footer").orEmpty() to g.settings.get("biz.display").orEmpty() }.let { footer = it.first; display = it.second } }
    Column(Modifier.fillMaxSize()) {
        BackBar(t("settings"), t("back"), vm::back)
        Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
            Section(t("language"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BubbleButton("Español (RD)", Modifier.weight(1f), color = if (vm.lang == "es") C.Primary else C.Chip, textColor = if (vm.lang == "es") androidx.compose.ui.graphics.Color.White else C.Ink) { vm.setLanguage("es") }
                BubbleButton("English", Modifier.weight(1f), color = if (vm.lang == "en") C.Primary else C.Chip, textColor = if (vm.lang == "en") androidx.compose.ui.graphics.Color.White else C.Ink) { vm.setLanguage("en") }
            }
            Spacer(Modifier.height(12.dp)); TipCard(vm)
            Section(t("receipt"))
            Field(t("display_name"), display, { display = it }, help = t("display_name_help"))
            Field(t("receipt_footer"), footer, { footer = it })
            BubbleButton(t("save"), color = C.Ok) { val f = footer; val d = display; vm.io { settings.set("receipt.footer", f.ifBlank { null }); settings.set("biz.display", d.ifBlank { null }) }; vm.toast = t("saved") }
            Section(t("hold_title"))
            var hold by remember { mutableStateOf<Int?>(null) }
            LaunchedEffect(Unit) { hold = withContext(vm.dbx) { SendHold.minutes(g.settings) } }
            Para(t("hold_help"), C.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SendHold.CHOICES.forEach { m -> val on = hold == m
                    BubbleButton(if (m == 0) t("hold_off") else "$m min", Modifier.weight(1f), color = if (on) C.Primary else C.Chip, textColor = if (on) androidx.compose.ui.graphics.Color.White else C.Ink) {
                        hold = m; vm.io { settings.set(SendHold.KEY, m.toString()) } } }
            }
            Section(t("dgii_wizard")); Para(t("settings_dgii_note"))
            BubbleButton(t("dgii_wizard")) { vm.go(Screen.Wizard) }
        }
    }
}

@Composable
fun PrinterScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return; val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<PrinterTransport.Device>>(emptyList()) }
    var addr by remember { mutableStateOf<String?>(null) }; var paper by remember { mutableStateOf(58) }
    var msg by remember { mutableStateOf<String?>(null) }
    fun refresh() { devices = runCatching { BluetoothSppTransport(ctx).paired() }.getOrElse { msg = t("bt_permission"); emptyList() } }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.BLUETOOTH_CONNECT] != false) refresh() else msg = t("bt_permission")
    }
    val logoPick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { withContext(vm.dbx) { ctx.contentResolver.openInputStream(uri)?.use { i -> File(ctx.filesDir, "logo.png").outputStream().use { i.copyTo(it) } } }; msg = t("saved") }
    }
    LaunchedEffect(Unit) {
        withContext(vm.dbx) { g.settings.get("printer.address") to (g.settings.get("printer.paper")?.toIntOrNull() ?: 58) }.let { addr = it.first; paper = it.second }
        if (Build.VERSION.SDK_INT >= 31) perm.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)) else refresh()
    }
    Column(Modifier.fillMaxSize()) {
        BackBar(t("printer"), t("back"), vm::back)
        Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
            Para(t("printer_help"))
            Section(t("paired_printers"))
            if (devices.isEmpty()) Para(t("no_paired"), C.Muted)
            devices.forEach { d -> BubbleButton(d.name, Modifier.fillMaxWidth().padding(vertical = 3.dp), color = if (addr == d.address) C.Ok else C.Muted, sub = d.address) {
                addr = d.address
                val label = PrintJob.isLabelPrinter(d.name)
                if (label) paper = 108
                vm.io {
                    settings.set("printer.address", d.address)
                    settings.set("printer.name", d.name)
                    if (label) { settings.set("printer.paper", "108"); settings.set("printer.lang", PrintJob.LANG_ZPL) }
                }
            } }
            Section(t("paper"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(58, 80, 108).forEach { p -> BubbleButton(if (p == 108) "4\"" else "$p mm", Modifier.weight(1f), color = if (paper == p) C.Primary else C.Chip, textColor = if (paper == p) androidx.compose.ui.graphics.Color.White else C.Ink) {
                    paper = p
                    vm.io {
                        settings.set("printer.paper", p.toString())
                        if (p >= 100) settings.set("printer.lang", PrintJob.LANG_ZPL)
                    }
                } }
            }
            Section(t("logo"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineBubble(t("choose_logo")) { logoPick.launch("image/*") }
                OutlineBubble(t("remove_logo")) { File(ctx.filesDir, "logo.png").delete(); msg = t("saved") }
            }
            BubbleButton("🖨 " + t("test_print"), Modifier.fillMaxWidth().padding(top = 12.dp), enabled = addr != null) {
                msg = t("printing")
                scope.launch { msg = runCatching { withContext(Dispatchers.IO) {
                    val name = g.settings.get("printer.name") ?: devices.firstOrNull { it.address == addr }?.name
                    val jobLang = PrintJob.lang(name, paper, g.settings.get("printer.lang") ?: if (paper >= 100) PrintJob.LANG_ZPL else null)
                    val blocks = listOfNotNull<Block>(ReceiptLoader.logo(ctx, paper, jobLang), Block.Text("CajitaRD", 1, true, true), Block.Text("Prueba de impresión / Test print", 1),
                        Block.Text("ñ á é í ó ú ¿ ¡ RD$", 1), Block.Rule, Block.Pair2("ITBIS 18%", "18.00"), Block.Qr("https://dgii.gov.do"), Block.Cut)
                    BluetoothSppTransport(ctx).send(addr!!, PrintJob.encode(blocks, paper, jobLang)) }; t("printed") }.getOrElse { t("print_failed") + ": " + it.message } }
            }
            msg?.let { Para(it, C.Warn) }
        }
    }
}

@Composable
fun TaxesScreen(vm: AppVm) {
    val t = vm.t; val g = vm.g ?: return
    var hist by remember { mutableStateOf<List<Row>>(emptyList()) }
    var tc by remember { mutableStateOf(TaxClass.ITBIS_STANDARD) }; var rate by remember { mutableStateOf("") }; var from by remember { mutableStateOf(java.time.LocalDate.now().toString()) }
    var tick by remember { mutableStateOf(0) }; var advanced by remember { mutableStateOf(false) }
    LaunchedEffect(tick) { hist = withContext(vm.dbx) { g.fiscal.history() } }
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        BackBar(t("taxes"), t("back"), vm::back)
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CardBox(Modifier.weight(1f)) {
                    Text(t("tax_default_title"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = C.Ok, modifier = Modifier.size(32.dp)); Spacer(Modifier.width(8.dp))
                        Text(t("tax_default_value"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = C.Ok) }
                    Para(t("tax_default_body"))
                }
                CardBox(Modifier.weight(1.2f)) { Text(t("what_is_this"), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink); PriceSplit(vm); Para(t("tax_explain_body")) }
            }
            TipCard(vm)
            Text(t("tax_kinds"), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RateCard(Modifier.weight(1f), "18%", t("tax18_title"), t("tax18_body"), C.Primary)
                RateCard(Modifier.weight(1f), "16%", t("tax16_title"), t("tax16_body"), androidx.compose.ui.graphics.Color(0xFFC2570C))
                RateCard(Modifier.weight(1f), "0%", t("tax0_title"), t("tax0_body"), C.Muted)
            }
            Para(t("tax_where_change"), C.Muted)
            TextButton(onClick = { advanced = !advanced }, modifier = Modifier.heightIn(min = TAP.dp)) {
                Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = C.Muted); Spacer(Modifier.width(6.dp))
                Text(t("tax_advanced"), color = C.Muted, fontSize = 18.sp) }
            androidx.compose.animation.AnimatedVisibility(advanced) { CardBox(Modifier.fillMaxWidth()) {
                Para(t("taxes_help"))
                hist.forEach { r -> Para("${r.str("param_key")}: ${r.long("int_value")}  (${r.str("effective_from")} → ${r.str("effective_to") ?: "…"})") }
                Section(t("change_rate"))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(TaxClass.ITBIS_STANDARD, TaxClass.ITBIS_REDUCED).forEach { c ->
                    BubbleButton(t(c.name), Modifier.weight(1f), color = if (tc == c) C.Primary else C.Chip, textColor = if (tc == c) androidx.compose.ui.graphics.Color.White else C.Ink, minH = 64) { tc = c } } }
                Field(t("rate_percent"), rate, { rate = it }, numeric = true)
                Field(t("effective_from"), from, { from = it }, help = "AAAA-MM-DD")
                val bp = Money.parseMinor(rate)?.toInt()
                val dateOk = runCatching { java.time.LocalDate.parse(from) }.isSuccess
                BubbleButton(t("save"), color = C.Ok, enabled = bp != null && bp in 0..10_000 && dateOk) { val c = tc; val f = from
                    vm.io { fiscal.changeRate(c, bp!!, f) }; tick++; vm.warmRates() }
            } }
        }
    }
}

@Composable
private fun RateCard(modifier: Modifier, pct: String, title: String, body: String, tint: androidx.compose.ui.graphics.Color) =
    Surface(modifier, shape = CardShape, color = C.Paper, shadowElevation = 1.dp, border = androidx.compose.foundation.BorderStroke(2.dp, tint.copy(alpha = .35f))) {
        Column(Modifier.padding(16.dp)) {
            Box(Modifier.clip(RoundedCornerShape(16.dp)).background(tint).padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text(pct, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = androidx.compose.ui.graphics.Color.White) }
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.padding(top = 10.dp))
            Text(body, fontSize = 17.sp, color = C.Muted, lineHeight = 23.sp)
        }
    }

/** Drawn analogy: a RD$118 price tag is RD$100 for you + RD$18 for the DGII. */
@Composable
fun PriceSplit(vm: AppVm) {
    val t = vm.t
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 10.dp).semantics(mergeDescendants = true) {}) {
        Column(Modifier.clip(RoundedCornerShape(topStart = 30.dp, bottomStart = 30.dp, topEnd = 12.dp, bottomEnd = 12.dp)).background(C.Accent).padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Sell, null, tint = C.Ink, modifier = Modifier.size(26.dp))
            Text("RD$118", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink); Text(t("split_price"), fontSize = 14.sp, color = C.Ink) }
        Text("  =  ", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = C.Ink)
        SplitBox("RD$100", t("split_yours"), C.Primary)
        Text("  +  ", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = C.Ink)
        SplitBox("RD$18", t("split_dgii"), androidx.compose.ui.graphics.Color(0xFFC2570C))
    }
}

@Composable
private fun SplitBox(amount: String, label: String, tint: androidx.compose.ui.graphics.Color) =
    Column(Modifier.clip(RoundedCornerShape(16.dp)).background(tint.copy(alpha = .12f)).padding(horizontal = 14.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(amount, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = tint); Text(label, fontSize = 14.sp, color = C.Ink) }

/** Per-product tax choice, in plain words. */
@Composable
fun TaxChoice(vm: AppVm, tc: TaxClass, onPick: (TaxClass) -> Unit) {
    val t = vm.t
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(TaxClass.ITBIS_STANDARD to ("tax18_chip" to "tax18_chip_sub"), TaxClass.ITBIS_REDUCED to ("tax16_chip" to "tax16_chip_sub"),
            TaxClass.ITBIS_EXEMPT to ("tax0_chip" to "tax0_chip_sub")).forEach { (c, k) -> val on = tc == c
            Surface(onClick = { onPick(c) }, shape = RoundedCornerShape(20.dp), color = if (on) C.PrimarySoft else C.Paper,
                border = androidx.compose.foundation.BorderStroke(2.dp, if (on) C.Primary else C.Line),
                modifier = Modifier.fillMaxWidth().heightIn(min = TAP.dp).semantics(mergeDescendants = true) { contentDescription = t(k.first) }) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (on) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked, null, tint = if (on) C.Primary else C.Muted, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(12.dp))
                    Column { Text(t(k.first), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = C.Ink); Text(t(k.second), fontSize = 16.sp, color = C.Muted) }
                }
            }
        }
    }
}

@Composable
fun TaxExplainDialog(vm: AppVm, onDismiss: () -> Unit) {
    val t = vm.t
    AlertDialog(onDismissRequest = onDismiss, title = { Text(t("what_is_this"), fontSize = 24.sp, fontWeight = FontWeight.ExtraBold) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { PriceSplit(vm); Text(t("tax_explain_body"), fontSize = 18.sp)
            Text(t("tax16_body"), fontSize = 17.sp, color = C.Muted, modifier = Modifier.padding(top = 8.dp)) } },
        confirmButton = { BubbleButton(t("understood")) { onDismiss() } })
}


/** "Propina legal 10%": on/off with a plain explanation and a worked example. */
@Composable
fun TipCard(vm: AppVm, modifier: Modifier = Modifier) {
    val t = vm.t
    CardBox(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(androidx.compose.ui.graphics.Color(0xFFFFF4E0)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.VolunteerActivism, null, tint = androidx.compose.ui.graphics.Color(0xFF9A5B00), modifier = Modifier.size(32.dp)) }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(t("tip_title"), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
                Text(t(if (vm.tipOn) "tip_on_state" else "tip_off_state"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (vm.tipOn) C.Ok else C.Muted)
            }
            Switch(vm.tipOn, { vm.setTip(it) }, modifier = Modifier.semantics { contentDescription = t("tip_switch") })
        }
        Para(t("tip_body"))
        Para(t("tip_example"), C.Muted)
    }
}
