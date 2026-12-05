package com.listo.pos.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.listo.pos.core.*
import com.listo.pos.data.Item
import com.listo.pos.data.OptionGroup

@Composable
fun PosScreen(vm: AppVm) {
    val t = vm.t
    val cat = vm.catalog
    val sel = vm.selectedCat
    val folder = sel?.let { id -> cat.categories.firstOrNull { it.id == id } }
    val visible by remember(cat, folder) { derivedStateOf { if (folder == null) vm.looseItems() else vm.itemsIn(folder.id) } }
    var picking by remember { mutableStateOf<Item?>(null) }
    var chooser by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = folder != null) { vm.selectedCat = null }
    val onPlus: () -> Unit = { if (folder != null) vm.go(Screen.EditItem(null, folder.id)) else chooser = true }
    val hasAny = cat.items.isNotEmpty() || cat.categories.isNotEmpty()
    var openAmount by remember { mutableStateOf(false) }
    var editLine by remember { mutableStateOf<CartLine?>(null) }
    LaunchedEffect(vm.g) { vm.warmRates() }
    val onTap: (Item) -> Unit = { i -> if (i.isBulk) picking = i else vm.addItem(i) }   // "opciones de producto" are hidden in v8

    SubLaunchDialog(vm)
    Column(Modifier.fillMaxSize().background(C.Bg)) {
        TopBar(vm)
        SubBanner(vm)    // red countdown while the subscription is unpaid (5-day grace)
        UpdateCard(vm)   // hidden while a sale is in progress (cart not empty)
        vm.replacing?.let { r ->
            Row(Modifier.fillMaxWidth().background(C.Accent).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t("hold_editing").replace("{x}", r.label), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = C.Ink, modifier = Modifier.weight(1f))
                OutlineBubble(t("hold_edit_cancel")) { vm.cancelEdit() }
            }
        }
        BoxWithConstraints(Modifier.weight(1f)) {
            val wide = maxWidth > 760.dp; val panelW = if (maxWidth > 1000.dp) 400.dp else 360.dp
            if (wide) Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f)) {
                    if (hasAny) CategoryTabs(vm, onPlus)
                    ItemGrid(visible, folder, vm, Modifier.weight(1f), onTap, { vm.go(Screen.EditFolder(it)) }) { openAmount = true }
                }
                CartPanel(vm, Modifier.width(panelW)) { editLine = it }
            } else Column(Modifier.fillMaxSize()) {
                if (hasAny) CategoryTabs(vm, onPlus)
                ItemGrid(visible, folder, vm, Modifier.weight(1.4f), onTap, { vm.go(Screen.EditFolder(it)) }) { openAmount = true }
                CartPanel(vm, Modifier.weight(1f)) { editLine = it }
            }
        }
    }
    picking?.let { ItemDialog(vm, it, emptyList()) { picking = null } }
    if (chooser) AddChooser(vm, { chooser = false }, { chooser = false; vm.go(Screen.EditItem(null)) }, { chooser = false; vm.go(Screen.EditFolder(null)) })
    if (openAmount) OpenAmountDialog(vm) { openAmount = false }
    editLine?.let { l -> LineDialog(vm, l) { editLine = null } }
}

@Composable
private fun TopBar(vm: AppVm) {
    val t = vm.t
    Surface(color = C.Paper, shadowElevation = 2.dp) {
        Row(Modifier.fillMaxWidth().height(84.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.semantics { contentDescription = "CajitaRD" }) { Logo(52) }
            Spacer(Modifier.weight(1f))
            if (vm.cfView?.down == true) { Banner(t("cf_banner_down"), t("cf_banner_check")) { vm.go(Screen.Cloudflare) }; Spacer(Modifier.width(8.dp)) }
            else if (vm.setup?.complete == false) { Banner(t("banner_pending"), t("configure")) { vm.go(Screen.Wizard) }; Spacer(Modifier.width(8.dp)) }
            TextButton(onClick = { vm.setLanguage(if (vm.lang == "es") "en" else "es") }, modifier = Modifier.heightIn(min = TAP.dp)) {
                Icon(Icons.Rounded.Translate, null, tint = C.Muted); Spacer(Modifier.width(6.dp))
                Text(if (vm.lang == "es") "EN" else "ES", color = C.Muted, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            }
            FilledTonalButton(onClick = { vm.go(Screen.Menu) }, shape = RoundedCornerShape(18.dp), modifier = Modifier.heightIn(min = 60.dp).semantics { contentDescription = t("menu") },
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = C.PrimarySoft, contentColor = C.PrimaryDark)) {
                Icon(Icons.Rounded.GridView, null, Modifier.size(26.dp)); Spacer(Modifier.width(8.dp)); Text(t("menu"), fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun CategoryTabs(vm: AppVm, onPlus: () -> Unit) {
    val sel = vm.selectedCat
    LazyRow(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        item(key = "all") { CatTab(vm.t("all"), Icons.Rounded.Apps, sel == null) { vm.selectedCat = null } }
        item(key = "plus") { PlusButton(if (sel != null) vm.t("add_product_here") else vm.t("add_new"), onPlus) }
        items(vm.catalog.categories, key = { it.id }) { c ->
            CatTab(if (vm.lang == "en") c.nameEn ?: c.name else c.name, Art.categoryIcon(c.art), sel == c.id) { vm.selectedCat = c.id }
        }
    }
}

@Composable
private fun CatTab(label: String, icon: ImageVector, on: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (on) C.Primary else C.Paper, tween(180), label = "tab")
    val fg by animateColorAsState(if (on) Color.White else C.Ink, tween(180), label = "tabfg")
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    Surface(onClick = onClick, interactionSource = src, shape = RoundedCornerShape(20.dp), color = bg, shadowElevation = if (on) 3.dp else 1.dp,
        border = if (on) null else BorderStroke(1.dp, C.Line),
        modifier = Modifier.height(TAP.dp).graphicsLayer { scaleX = s; scaleY = s }.semantics { selected = on; contentDescription = label }) {
        Row(Modifier.padding(start = 10.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Color.White.copy(alpha = .18f) else C.PrimarySoft), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = if (on) Color.White else C.Primary, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(label, color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ItemGrid(items: List<Item>, folder: com.listo.pos.data.Category?, vm: AppVm, modifier: Modifier, onTap: (Item) -> Unit,
                     onFolderForm: (String?) -> Unit, onOpenAmount: () -> Unit) {
    val t = vm.t
    if (vm.catalog.items.isEmpty() && vm.catalog.categories.isEmpty()) { EmptyCatalog(vm, modifier) { onFolderForm(null) }; return }
    LazyVerticalGrid(GridCells.Adaptive(176.dp), modifier.semantics { contentDescription = "grid" }, contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (folder != null) {
            item(key = "folder-head", span = { GridItemSpan(maxLineSpan) }) { FolderHeader(vm, folder, { vm.selectedCat = null }, { onFolderForm(folder.id) }) }
            if (items.isEmpty()) item(key = "folder-empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(t("folder_empty"), fontSize = 18.sp, color = C.Muted, modifier = Modifier.padding(vertical = 4.dp)) }
        } else {
            items(vm.catalog.categories, key = { "f" + it.id }, contentType = { "folder" }) { c ->
                FolderTile(if (vm.lang == "en") c.nameEn ?: c.name else c.name, c.art, vm.itemsIn(c.id), vm.t("products_count")) { vm.selectedCat = c.id }
            }
        }
        items(items, key = { it.id }, contentType = { "item" }) { i ->
            ProductTile(i, if (vm.lang == "en") i.nameEn ?: i.name else i.name,
                Money.formatRd(i.priceMinor) + if (i.isBulk) " /${i.unit.lowercase()}" else "", vm.countOf(i.id)) { onTap(i) }
        }
        if (folder != null) item(key = "add-here", contentType = "add") { AddHereTile(t("add_product_here")) { vm.go(Screen.EditItem(null, folder.id)) } }
        item(key = "open", contentType = "open") { OtherAmountTile(vm.t("open_amount"), onOpenAmount) }
    }
}

@Composable
fun ProductTile(item: Item, name: String, price: String, count: Long, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    Box(Modifier.graphicsLayer { scaleX = s; scaleY = s }) {
        Surface(onClick = onClick, interactionSource = src, shape = CardShape, color = C.Paper, shadowElevation = 2.dp,
            border = if (count > 0) BorderStroke(3.dp, C.Primary) else BorderStroke(1.dp, C.Line),
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = "$name, $price" + if (count > 0) ", $count" else "" }) {
            Column {
                ProductPicture(item, Modifier.fillMaxWidth().aspectRatio(1.18f).clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)), name)
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(name, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = C.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(price, style = PriceStyle, fontSize = 21.sp, color = C.Primary, maxLines = 1)
                }
            }
        }
        CountBadge(count, Modifier.align(Alignment.TopEnd).padding(10.dp))
    }
}

@Composable
private fun CountBadge(count: Long, modifier: Modifier) {
    val pop = remember { Animatable(1f) }
    LaunchedEffect(count) { if (count > 0) { pop.snapTo(1.35f); pop.animateTo(1f, spring(dampingRatio = 0.4f, stiffness = 500f)) } }
    AnimatedVisibility(count > 0, modifier, enter = scaleIn(spring(0.5f)) + fadeIn(), exit = scaleOut() + fadeOut()) {
        Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }.size(46.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(C.Accent)
            .padding(2.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
            Text(count.toString(), fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = C.Ink)
        }
    }
}

@Composable
private fun OtherAmountTile(label: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    Surface(onClick = onClick, interactionSource = src, shape = CardShape, color = C.Paper, shadowElevation = 1.dp, border = BorderStroke(2.dp, Color(0xFFF5D7A8)),
        modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = s; scaleY = s }.semantics(mergeDescendants = true) { contentDescription = label }) {
        Column {
            AddPictureTile(Modifier.fillMaxWidth().aspectRatio(1.18f).clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)))
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(label, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = C.Ink, maxLines = 1)
                Text("RD$ ···", style = PriceStyle, fontSize = 21.sp, color = C.Warn)
            }
        }
    }
}

@Composable
private fun EmptyCatalog(vm: AppVm, modifier: Modifier, onNewFolder: () -> Unit) {
    val t = vm.t
    Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        CardBox(Modifier.widthIn(max = 620.dp), pad = 32) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(132.dp).clip(CircleShape).background(C.PrimarySoft), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(92.dp).clip(CircleShape).background(C.Primary), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.AddAPhoto, null, tint = Color.White, modifier = Modifier.size(48.dp)) }
                }
                Spacer(Modifier.height(20.dp))
                Text(t("empty_title"), style = MaterialTheme.typography.headlineMedium, color = C.Ink)
                Text(t("empty_catalog"), fontSize = 18.sp, color = C.Muted, modifier = Modifier.padding(top = 8.dp, bottom = 24.dp))
                BubbleButton(t("add_first"), Modifier.fillMaxWidth().height(96.dp), icon = Icons.Rounded.PhotoCamera) { vm.go(Screen.EditItem(null)) }
                Spacer(Modifier.height(12.dp))
                BubbleButton(t("add_first_folder"), Modifier.fillMaxWidth().height(96.dp), color = C.Accent, textColor = C.Ink, icon = Icons.Rounded.CreateNewFolder) { onNewFolder() }
                Text(t("folder_explain"), fontSize = 16.sp, color = C.Muted, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp))
            }
        }
    }
}

@Composable
private fun CartPanel(vm: AppVm, modifier: Modifier, onEdit: (CartLine) -> Unit) {
    val t = vm.t; val tot = vm.totals
    Surface(modifier.fillMaxHeight(), color = C.Paper, shadowElevation = 6.dp) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t("cart"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = C.Ink)
                if (vm.cart.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.clip(RoundedCornerShape(50)).background(C.PrimarySoft).padding(horizontal = 10.dp, vertical = 2.dp)) {
                        Text(vm.cart.size.toString(), color = C.PrimaryDark, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                }
                Spacer(Modifier.weight(1f))
                if (vm.cart.isNotEmpty()) TextButton(onClick = { vm.clearCart() }, modifier = Modifier.heightIn(min = TAP.dp)) {
                    Icon(Icons.Rounded.DeleteSweep, null, tint = C.Muted); Spacer(Modifier.width(6.dp)); Text(t("clear"), color = C.Muted, fontSize = 17.sp) }
            }
            if (tot.lines.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(96.dp).clip(CircleShape).background(C.Bg), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.ShoppingCart, null, tint = Color(0xFFB4BBB2), modifier = Modifier.size(48.dp)) }
                    Text(t("cart_empty"), fontSize = 18.sp, color = C.Muted, modifier = Modifier.padding(top = 12.dp))
                }
            } else LazyColumn(Modifier.weight(1f)) {
                items(tot.lines, key = { it.line.key }) { lt -> CartRow(vm, lt, onEdit); HorizontalDivider(Modifier.padding(start = 92.dp), color = C.Line) }
            }
            // Sticky total + pay
            Column(Modifier.fillMaxWidth().background(C.Paper).padding(16.dp)) {
                HorizontalDivider(color = C.Line, modifier = Modifier.padding(bottom = 12.dp))
                // Prices are without ITBIS; each line has 18% / 16% / Exento, and 10% propina stays global.
                if (tot.discountMinor > 0) Row { Text(t("discount"), Modifier.weight(1f), fontSize = 17.sp, color = C.Ok); Text("-" + Money.formatRd(tot.discountMinor), fontSize = 17.sp, color = C.Ok, style = PriceStyle) }
                Row { Text(t("cart_subtotal"), Modifier.weight(1f), fontSize = 17.sp, color = C.Muted); Text(Money.formatRd(tot.netBeforeItbisMinor), fontSize = 17.sp, color = C.Ink, style = PriceStyle) }
                if (tot.itbisStdMinor > 0) Row { Text(t("cart_itbis_added"), Modifier.weight(1f), fontSize = 17.sp, color = C.Ink); Text("+" + Money.formatRd(tot.itbisStdMinor), fontSize = 17.sp, color = C.Ink, style = PriceStyle) }
                if (tot.itbisRedMinor > 0) Row { Text(t("cart_itbis16"), Modifier.weight(1f), fontSize = 17.sp, color = C.Ink); Text("+" + Money.formatRd(tot.itbisRedMinor), fontSize = 17.sp, color = C.Ink, style = PriceStyle) }
                if (tot.exemptMinor > 0) Row { Text(t("tax_exempt"), Modifier.weight(1f), fontSize = 17.sp, color = C.Muted); Text(Money.formatRd(tot.exemptMinor), fontSize = 17.sp, color = C.Muted, style = PriceStyle) }
                ToggleLine(t("toggle_tip"), vm.tipOn, tot.tipMinor) { vm.setTip(it) }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(t("total"), Modifier.weight(1f), fontSize = 19.sp, color = C.Muted)
                    Text(Money.formatRd(tot.totalMinor), style = PriceStyle, fontSize = 30.sp, color = C.Ink)
                }
                if (vm.cart.isNotEmpty() && !vm.canCharge) {
                    Text(t("tax_pick_hint"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = C.Warn, modifier = Modifier.padding(top = 8.dp))
                }
                Spacer(Modifier.height(12.dp))
                PayButton(t("charge") + " " + Money.formatRd(tot.totalMinor), vm.canCharge) { vm.go(Screen.Checkout) }
            }
        }
    }
}

@Composable
private fun ToggleLine(label: String, on: Boolean, amount: Long, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).clickable { onChange(!on) }.semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically) {
        Switch(on, onChange); Spacer(Modifier.width(10.dp))
        Text(label, Modifier.weight(1f), fontSize = 17.sp, color = if (on) C.Ink else C.Muted, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
        Spacer(Modifier.width(8.dp))
        Text((if (on) "+" else "") + Money.formatRd(if (on) amount else 0), fontSize = 17.sp, color = if (on) C.Ink else C.Muted, style = PriceStyle)
    }
}

@Composable
private fun TaxRateRow(vm: AppVm, line: CartLine) {
    val t = vm.t
    Row(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TaxChip(t("tax_18"), line.taxClass == TaxClass.ITBIS_STANDARD, "tax_chip_18", Modifier.weight(1f)) { vm.setLineTax(line.key, TaxClass.ITBIS_STANDARD) }
        TaxChip(t("tax_16"), line.taxClass == TaxClass.ITBIS_REDUCED, "tax_chip_16", Modifier.weight(1f)) { vm.setLineTax(line.key, TaxClass.ITBIS_REDUCED) }
        TaxChip(t("tax_exempt"), line.taxClass == TaxClass.ITBIS_EXEMPT, "tax_chip_exento", Modifier.weight(1.15f)) { vm.setLineTax(line.key, TaxClass.ITBIS_EXEMPT) }
    }
}

@Composable
private fun TaxChip(label: String, selected: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp),
        color = if (selected) C.Primary else C.Paper,
        border = BorderStroke(1.5.dp, if (selected) C.Primary else C.Line),
        modifier = modifier.height(40.dp).testTag(tag).semantics { contentDescription = label }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (selected) Color.White else C.Ink, maxLines = 1)
        }
    }
}

@Composable
fun PayButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }; val s = pressScale(src)
    Button(onClick = onClick, enabled = enabled, interactionSource = src, shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(containerColor = C.Ok, disabledContainerColor = Color(0xFFDCDFDA), disabledContentColor = Color(0xFF6B7178)),
        elevation = ButtonDefaults.buttonElevation(4.dp, 0.dp, disabledElevation = 0.dp),
        modifier = Modifier.fillMaxWidth().height(96.dp).graphicsLayer { scaleX = s; scaleY = s }.semantics { contentDescription = label }) {
        Icon(Icons.Rounded.Payments, null, Modifier.size(32.dp)); Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 26.sp, style = PriceStyle, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CartRow(vm: AppVm, lt: LineTotals, onEdit: (CartLine) -> Unit) {
    val l = lt.line
    val item = vm.itemById(l.itemId)
    val dismiss = rememberSwipeToDismissBoxState(confirmValueChange = { if (it != SwipeToDismissBoxValue.Settled) { vm.setQty(l.key, 0); true } else false })
    SwipeToDismissBox(dismiss, backgroundContent = {
        Row(Modifier.fillMaxSize().background(Color(0xFFFDECEA)).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            Icon(Icons.Rounded.Delete, vm.t("remove"), tint = C.Danger, modifier = Modifier.size(32.dp)) }
    }, enableDismissFromStartToEnd = false) {
        val missing = l.taxClass == null
        Column(Modifier.fillMaxWidth().background(if (missing) C.WarnBg else C.Paper).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).clickable { onEdit(l) }) {
                    if (l.itemId == null) AddPictureTile(Modifier.fillMaxSize(), Icons.Rounded.Add) else ProductPicture(item, Modifier.fillMaxSize(), l.description)
                }
                Column(Modifier.weight(1f).padding(start = 12.dp).clickable { onEdit(l) }.semantics(mergeDescendants = true) {}) {
                    Text(l.description, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = C.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(Money.formatRd(if (l.priceIncludesTax) lt.chargeMinor else lt.netMinor), style = PriceStyle, fontSize = 18.sp, color = C.Ink)
                    if (lt.shownDiscountMinor > 0) Text("-" + Money.formatRd(lt.shownDiscountMinor), fontSize = 15.sp, color = C.Ok)
                }
                if (l.unit == "UND" && !l.isOpenAmount) {
                    val q = l.qtyMilli / 1000
                    RoundIcon(if (q <= 1) Icons.Rounded.DeleteOutline else Icons.Rounded.Remove, if (q <= 1) vm.t("remove") else "-1", visual = 52,
                        tint = if (q <= 1) C.Danger else C.Ink) { vm.setQty(l.key, l.qtyMilli - 1000) }
                    Text(q.toString(), style = PriceStyle, fontSize = 22.sp, color = C.Ink, modifier = Modifier.widthIn(min = 28.dp))
                    RoundIcon(Icons.Rounded.Add, "+1", visual = 52, bg = C.PrimarySoft, tint = C.PrimaryDark) { vm.setQty(l.key, l.qtyMilli + 1000) }
                } else {
                    Text(Money.formatQty(l.qtyMilli) + if (l.unit != "UND") " " + l.unit.lowercase() else "", fontSize = 17.sp, color = C.Muted)
                    RoundIcon(Icons.Rounded.DeleteOutline, vm.t("remove"), visual = 52, tint = C.Danger) { vm.setQty(l.key, 0) }
                }
            }
            Spacer(Modifier.height(8.dp))
            TaxRateRow(vm, l)
        }
    }
}

@Composable
private fun ItemDialog(vm: AppVm, item: Item, groups: List<OptionGroup>, close: () -> Unit) {
    val t = vm.t
    var qty by remember { mutableStateOf(if (item.isBulk) "" else "1") }
    val picked = remember { mutableStateMapOf<String, Boolean>() }
    val valid = groups.all { g -> g.options.count { picked[it.id] == true }.let { it >= g.minSelect && it <= g.maxSelect } } && (Money.parseQtyMilli(qty) ?: 0) > 0
    val add = { val picks = groups.flatMap { g -> g.options.filter { picked[it.id] == true }.map { OptionPick(it.id, it.name, it.deltaMinor) } }
        vm.addItem(item, Money.parseQtyMilli(qty)!!, picks); close() }
    AlertDialog(onDismissRequest = close, containerColor = C.Paper, shape = RoundedCornerShape(28.dp),
        icon = { ProductPicture(item, Modifier.size(96.dp).clip(RoundedCornerShape(24.dp))) },
        title = { Text(item.name, fontSize = 26.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                groups.forEach { g ->
                    Section(g.name)
                    g.options.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                        row.forEach { o ->
                            val on = picked[o.id] == true
                            Surface(onClick = {
                                if (on) picked[o.id] = false
                                else { if (g.maxSelect == 1) g.options.forEach { picked[it.id] = false }; if (g.options.count { picked[it.id] == true } < g.maxSelect) picked[o.id] = true }
                            }, shape = RoundedCornerShape(20.dp), color = if (on) C.Primary else C.Paper, border = BorderStroke(2.dp, if (on) C.Primary else C.Line),
                                modifier = Modifier.weight(1f).heightIn(min = 88.dp).semantics { selected = on }) {
                                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    ArtTile(null, o.name, Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)))
                                    Spacer(Modifier.width(12.dp))
                                    Column { Text(o.name, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = if (on) Color.White else C.Ink)
                                        if (o.deltaMinor != 0L) Text("+" + Money.formatRd(o.deltaMinor), fontSize = 16.sp, color = if (on) Color.White else C.Muted) }
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    } }
                }
                if (item.isBulk) {
                    Section(t("how_much") + " (" + item.unit.lowercase() + ")")
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.Bg).padding(16.dp)) {
                        Text(qty.ifEmpty { "0" } + " " + item.unit.lowercase(), style = PriceStyle, fontSize = 40.sp, color = C.Ink)
                        Text(Money.formatRd(((Money.parseQtyMilli(qty) ?: 0) * item.priceMinor) / 1000), style = PriceStyle, fontSize = 22.sp, color = C.Primary, modifier = Modifier.align(Alignment.CenterEnd))
                    }
                    Spacer(Modifier.height(12.dp))
                    Keypad({ c -> qty = keyInput(qty, c, 3) }, t("delete"))
                }
            }
        },
        confirmButton = { BubbleButton(t("add"), color = C.Ok, enabled = valid, icon = Icons.Rounded.AddShoppingCart) { add() } },
        dismissButton = { OutlineBubble(t("cancel"), onClick = close) })
}

fun keyInput(cur: String, c: Char, decimals: Int): String = when {
    c == '⌫' -> cur.dropLast(1)
    c == '.' -> if (cur.contains('.')) cur else (cur.ifEmpty { "0" } + ".")
    cur.contains('.') && cur.substringAfter('.').length >= decimals -> cur
    cur.length >= 12 -> cur
    cur == "0" -> c.toString()
    else -> cur + c
}

@Composable
private fun OpenAmountDialog(vm: AppVm, close: () -> Unit) {
    val t = vm.t
    var amt by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = close, containerColor = C.Paper, shape = RoundedCornerShape(28.dp), title = { Text(t("open_amount"), fontSize = 24.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("RD$ " + amt.ifEmpty { "0" }, style = PriceStyle, fontSize = 40.sp, color = C.Ink)
            Field(t("description"), desc, { desc = it })
            Spacer(Modifier.height(8.dp))
            Keypad({ amt = keyInput(amt, it, 2) }, t("delete"))
        }
    }, confirmButton = { BubbleButton(t("add"), enabled = (Money.parseMinor(amt) ?: 0) > 0) {
        vm.addOpenAmount(Money.parseMinor(amt)!!, desc.ifBlank { t("open_amount") }); close() } },
        dismissButton = { OutlineBubble(t("cancel"), onClick = close) })
}

@Composable
private fun LineDialog(vm: AppVm, l: CartLine, close: () -> Unit) {
    val t = vm.t
    var qty by remember { mutableStateOf(Money.formatQty(l.qtyMilli).replace(",", "")) }
    var disc by remember { mutableStateOf("") }
    var pct by remember { mutableStateOf(true) }
    var field by remember { mutableStateOf(0) }
    AlertDialog(onDismissRequest = close, containerColor = C.Paper, shape = RoundedCornerShape(28.dp), title = { Text(l.description, fontSize = 22.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BubbleButton(t("qty") + ": " + qty, Modifier.weight(1f), color = if (field == 0) C.Primary else C.Chip, textColor = if (field == 0) Color.White else C.Ink, minH = 64) { field = 0 }
                BubbleButton(t("discount") + ": " + disc.ifEmpty { "0" } + if (pct) "%" else "", Modifier.weight(1f), color = if (field == 1) C.Primary else C.Chip, textColor = if (field == 1) Color.White else C.Ink, minH = 64) { field = 1 }
            }
            if (field == 1) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BubbleButton("%", Modifier.weight(1f), color = if (pct) C.Ink else C.Chip, textColor = if (pct) Color.White else C.Ink, minH = 64) { pct = true }
                BubbleButton("RD$", Modifier.weight(1f), color = if (!pct) C.Ink else C.Chip, textColor = if (!pct) Color.White else C.Ink, minH = 64) { pct = false }
            }
            Spacer(Modifier.height(8.dp))
            Keypad({ c -> if (field == 0) qty = keyInput(qty, c, 3) else disc = keyInput(disc, c, 2) }, t("delete"))
        }
    }, confirmButton = { BubbleButton(t("ok")) {
        Money.parseQtyMilli(qty)?.let { vm.setQty(l.key, it) }
        val d = Money.parseMinor(disc)?.takeIf { it > 0 }
        vm.setLineDiscount(l.key, d?.let { if (pct) Discount.Percent((it).toInt().coerceAtMost(10_000)) else Discount.Amount(it) })
        close() } },
        dismissButton = { Row { OutlineBubble(t("remove")) { vm.setQty(l.key, 0); close() } } })
}
