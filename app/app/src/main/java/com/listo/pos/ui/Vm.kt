package com.listo.pos.ui

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.listo.pos.EcfWorker
import com.listo.pos.Graph
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.SetupStatus
import com.listo.pos.relay.RelayClient
import com.listo.pos.security.CertStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    object Pos : Screen; object Checkout : Screen; data class Receipt(val saleId: String) : Screen
    object Menu : Screen; object Catalog : Screen; data class EditItem(val id: String?, val folder: String? = null) : Screen; data class EditFolder(val id: String?) : Screen; object Options : Screen
    object Settings : Screen; object Printer : Screen; object Taxes : Screen
    object Wizard : Screen; object Help : Screen; object Guide : Screen; object Updates : Screen; object Backup : Screen
    object Cash : Screen; object Stock : Screen; object Analytics : Screen; object Queue : Screen; object Sales : Screen
    object Facturas : Screen; data class FacturaDetail(val saleId: String) : Screen
    object Recibidas : Screen; data class RecibidaDetail(val id: String) : Screen
}

@Immutable data class CatalogState(val categories: List<Category> = emptyList(), val items: List<Item> = emptyList(), val groupsByItem: Map<String, List<OptionGroup>> = emptyMap())

class AppVm(app: Application) : AndroidViewModel(app) {
    var g: Graph? by mutableStateOf(null); private set
    /** Serial DB dispatcher: writes and the reads that follow them run in order. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val dbx = Dispatchers.IO.limitedParallelism(1)
    val stack = mutableStateListOf<Screen>(Screen.Pos)
    val screen get() = stack.last()
    /** Facturas filters survive opening a detail and coming back. */
    val inv = InvUi()
    var lang by mutableStateOf("es")
    val t: (String) -> String get() = { I18n.t(lang, it) }

    var catalog by mutableStateOf(CatalogState()); private set
    /** Open "tipo de producto" folder on the sales screen (null = top level: folders + products without a tipo). */
    var selectedCat by mutableStateOf<String?>(null)
    var cart by mutableStateOf<List<CartLine>>(emptyList()); private set
    var globalDiscount by mutableStateOf<Discount?>(null)
    /** Propina legal 10% on every sale (setting "tip.enabled"; off unless the business turns it on). */
    var tipOn by mutableStateOf(false); private set
    /** Per-sale "Para llevar": this sale goes without propina. Resets to off (propina charged) with every new cart. */
    var tipWaived by mutableStateOf(false); private set
    fun waiveTip(waived: Boolean) { tipWaived = waived }
    private val tipBp get() = if (tipOn && !tipWaived) CartMath.TIP_BP else 0
    val totals by derivedStateOf { CartMath.totals(cart, globalDiscount, tipBp) }
    fun setTip(on: Boolean) { tipOn = on; io { settings.set("tip.enabled", if (on) "1" else "0") } }
    var setup by mutableStateOf<SetupStatus?>(null); private set
    var toast by mutableStateOf<String?>(null)
    /** Generated once per checkout attempt so a double tap / retry never double-books the sale. */
    var checkoutKey: String = UuidV7.new(); private set

    init {
        viewModelScope.launch {
            val graph = withContext(Dispatchers.IO) { Graph.get(app) }   // DB open + migrations off the main thread
            lang = withContext(Dispatchers.IO) { graph.settings.get("ui.lang") } ?: "es"
            tipOn = withContext(Dispatchers.IO) { graph.settings.get("tip.enabled") } == "1"
            g = graph
            reloadCatalog(); refreshSetup()
            importPending(app)
            io { cash.currentOrOpen() }        // the cash session is automatic and invisible (fondo 0 unless set later)
            runCatching { EcfWorker.schedule(app) }
            if (wantRelay) relayStart()
        }
    }

    // ---------- CajitaRD Relay: connected only while the app is on screen ----------
    var relayState by mutableStateOf<RelayClient.State?>(null)
    private var relayJob: Job? = null
    private var wantRelay = true
    fun relayStart() {
        wantRelay = true
        val gr = g ?: return
        if (relayJob?.isActive == true) return
        relayJob = viewModelScope.launch {
            val (url, tok) = withContext(dbx) { gr.settings.get("relay.url") to gr.settings.get("relay.token")?.let { runCatching { CertStore.decrypt(it) }.getOrNull() } }
            if (url == null || tok == null) { relayState = null; return@launch }
            RelayClient(url, tok, gr.incoming, onState = { st -> viewModelScope.launch { relayState = st } }).loop()
        }
    }
    fun relayStop() { wantRelay = false; relayJob?.cancel(); relayJob = null }
    fun relayRestart() { relayJob?.cancel(); relayJob = null; relayStart() }


    // ---------- self-update from Cloudflare (sideloaded installs) ----------
    var upd by mutableStateOf<UpdUi>(UpdUi.Idle)
    /** "Ahora no" hides the banner until the next launch or a manual check. */
    var updHidden by mutableStateOf(false)
    /** Shows the one-time "permitir instalar desde esta app" steps. */
    var updNeedPerm by mutableStateOf(false)
    var updFetch: () -> String? = { com.listo.pos.update.Updater.fetchText() }
    var updDownload: (android.content.Context, com.listo.pos.update.UpdateManifest, (Int) -> Unit) -> java.io.File =
        { c, m, p -> com.listo.pos.update.Updater.download(c, m, p) }
    var clock: () -> Long = { System.currentTimeMillis() }
    var installedCode: Int = com.listo.pos.BuildConfig.VERSION_CODE
    var installedName: String = com.listo.pos.BuildConfig.VERSION_NAME

    /** Automatic check is throttled to once per 6 h; [force] = "Buscar actualizaciones". Offline = silent. */
    fun checkUpdates(force: Boolean = false) = viewModelScope.launch {
        val gr = g ?: return@launch
        if (upd is UpdUi.Downloading) return@launch
        val (last, cached) = withContext(dbx) { gr.settings.get("update.lastCheck")?.toLongOrNull() to gr.settings.get("update.manifest") }
        val now = clock()
        val fresh = if (com.listo.pos.update.UpdateCore.shouldCheck(now, last, force)) {
            if (force) upd = UpdUi.Checking
            withContext(Dispatchers.IO) { runCatching { updFetch() }.getOrNull() }?.takeIf { com.listo.pos.update.UpdateCore.parse(it) != null }
                ?.also { txt -> withContext(dbx) { gr.settings.set("update.lastCheck", now.toString()); gr.settings.set("update.manifest", txt) } }
        } else null
        val m = (fresh ?: cached)?.let(com.listo.pos.update.UpdateCore::parse)
        val cur = upd
        upd = when {
            m != null && com.listo.pos.update.UpdateCore.isNewer(m, installedCode) -> {
                if (force) updHidden = false
                if ((cur is UpdUi.Ready && cur.m == m) || (cur is UpdUi.Available && cur.m == m)) cur else UpdUi.Available(m)
            }
            force && fresh == null -> UpdUi.Offline
            force -> UpdUi.UpToDate
            cur is UpdUi.Checking -> UpdUi.Idle
            else -> cur
        }
    }

    /** "Actualizar": download → SHA-256 + signer + version checks → system installer. Refused while a sale is open. */
    fun startUpdate(ctx: android.content.Context) {
        val m = upd.manifest ?: return
        if (cart.isNotEmpty()) { toast = t("upd_finish_sale"); return }
        if (upd is UpdUi.Downloading) return
        upd = UpdUi.Downloading(m, 0)
        viewModelScope.launch {
            upd = try {
                val f = withContext(Dispatchers.IO) { updDownload(ctx.applicationContext, m) { p -> viewModelScope.launch { if (upd is UpdUi.Downloading) upd = UpdUi.Downloading(m, p) } } }
                UpdUi.Ready(m, f)
            } catch (e: com.listo.pos.update.UpdateRejected) {
                UpdUi.Failed(m, if (e.reason == com.listo.pos.update.UpdateRejected.Reason.BAD_FILE || e.reason == com.listo.pos.update.UpdateRejected.Reason.NOT_NEWER) "upd_err_file" else "upd_err_verify")
            } catch (e: Exception) { UpdUi.Failed(m, "upd_err_net") }
            if (upd is UpdUi.Ready) install(ctx)
        }
    }

    /** Launches the installer for a verified download, unless a sale is in progress. */
    fun install(ctx: android.content.Context) {
        val r = upd as? UpdUi.Ready ?: return
        if (cart.isNotEmpty() || screen != Screen.Pos && screen != Screen.Updates) return   // never in the middle of a sale
        if (!com.listo.pos.update.Updater.canInstall(ctx)) { updNeedPerm = true; return }
        updNeedPerm = false
        runCatching { ctx.startActivity(com.listo.pos.update.Updater.installIntent(ctx, r.file)) }.onFailure { upd = UpdUi.Failed(r.m, "upd_err_file") }
    }

    /** Back from Android's permission page: continue if it was granted. */
    fun onResumeInstall(ctx: android.content.Context) {
        if (updNeedPerm && com.listo.pos.update.Updater.canInstall(ctx)) install(ctx)
    }

    // ---------- Respaldo ----------
    fun exportBackup(out: java.io.OutputStream, done: (Boolean) -> Unit) = viewModelScope.launch {
        val gr = g ?: return@launch done(false)
        val ok = withContext(dbx) { runCatching { out.use { com.listo.pos.data.Backup.export(gr.db, it) } }.isSuccess }
        done(ok)
    }
    fun restoreBackup(ctx: android.content.Context, input: java.io.InputStream, done: (com.listo.pos.data.Backup.Check?) -> Unit) = viewModelScope.launch {
        val gr = g ?: return@launch done(null)
        relayStop()
        val r = withContext(dbx) { runCatching { com.listo.pos.data.Backup.restore(ctx, input, gr.db.schemaVersion) { com.listo.pos.Graph.reset() } }.getOrNull() }
        g = withContext(dbx) { com.listo.pos.Graph.get(ctx.applicationContext) }   // same graph unless the DB was swapped
        if (r == com.listo.pos.data.Backup.Check.Ok) { clearCart(); selectedCat = null; reloadCatalog(); refreshSetup() }
        relayStart()
        done(r)
    }

    fun go(s: Screen) { stack.add(s) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun home() { stack.clear(); stack.add(Screen.Pos) }

    fun io(block: suspend Graph.() -> Unit) = viewModelScope.launch {
        val gr = g ?: return@launch
        try { withContext(dbx) { gr.block() } } catch (e: Exception) { toast = e.message ?: e.javaClass.simpleName }
    }

    fun setLanguage(l: String) { lang = l; io { settings.set("ui.lang", l) } }

    fun reloadCatalog() = io {
        val cats = catalog.categories(); val items = catalog.items()
        val groups = items.associate { it.id to catalog.optionGroupsFor(it.id) }.filterValues { it.isNotEmpty() }
        withContext(Dispatchers.Main) { this@AppVm.catalog = CatalogState(cats, items, groups) }
    }
    /** Products shown at the top level: no tipo, or their tipo was deleted. */
    fun looseItems(): List<Item> { val ids = catalog.categories.map { it.id }.toSet(); return catalog.items.filter { it.categoryId == null || it.categoryId !in ids } }
    fun itemsIn(folder: String): List<Item> = catalog.items.filter { it.categoryId == folder }
    /** Creates a tipo de producto (folder) and returns its id. */
    fun addFolder(name: String, art: String?, open: Boolean = true): String {
        val id = UuidV7.new(); val sort = catalog.categories.size
        io { catalog.upsertCategory(Category(id, name.trim(), null, null, sort, art)) }; reloadCatalog()
        if (open) selectedCat = id
        return id
    }
    fun renameFolder(c: Category, name: String, art: String?) { io { catalog.upsertCategory(c.copy(name = name.trim(), art = art)) }; reloadCatalog() }
    /** Deletes the folder only; its products move to the top level (nothing is lost). */
    fun deleteFolder(id: String) { if (selectedCat == id) selectedCat = null; io { catalog.removeCategory(id) }; reloadCatalog() }
    fun refreshSetup() = io { val s = ecf.setupStatus(); withContext(Dispatchers.Main) { setup = s } }

    // ---------- cart (pure Kotlin math; no DB on the hot path) ----------
    private var rates: Map<TaxClass, Int> = emptyMap()
    private fun rate(tc: TaxClass): Int = rates[tc] ?: g?.fiscal?.rateBp(tc)?.also { rates = rates + (tc to it) } ?: 0
    fun warmRates() = io { val r = TaxClass.entries.associateWith { fiscal.rateBp(it) }; withContext(Dispatchers.Main) { rates = r } }

    fun addItem(i: Item, qtyMilli: Long = 1000, picks: List<OptionPick> = emptyList()) {
        val bp = rate(i.taxClass)
        val unit = i.priceMinor + picks.sumOf { it.deltaMinor }   // same basis as the item price (option deltas follow it)
        val desc = i.name + if (picks.isEmpty()) "" else " (" + picks.joinToString(", ") { it.name } + ")"
        val existing = cart.indexOfFirst { it.itemId == i.id && it.options == picks && it.discount == null && !i.isBulk }
        cart = if (existing >= 0) cart.toMutableList().also { it[existing] = it[existing].copy(qtyMilli = it[existing].qtyMilli + qtyMilli) }
        else cart + CartLine(UuidV7.new(), i.id, desc, i.unit, qtyMilli, unit, i.taxClass, bp, picks, null, i.costMinor, isService = i.isService, priceIncludesTax = i.priceIncludesTax)
    }
    /** Units of [itemId] in the cart (for the tile badge). */
    fun countOf(itemId: String): Long = cart.filter { it.itemId == itemId }.sumOf { if (it.unit == "UND") it.qtyMilli / 1000 else 1L }
    fun itemById(id: String?): Item? = id?.let { k -> catalog.items.firstOrNull { it.id == k } }
    // ---------- "Importar productos": catalog bundles (.zip with catalog.json + fotos) ----------
    var importing by mutableStateOf(false); private set
    private fun importMsg(r: com.listo.pos.data.CatalogImport.Result) =
        t("import_done").format(r.added + r.updated, r.foldersTotal) + if (r.updated > 0 && r.added == 0) " " + t("import_no_dupes") else ""
    /** Picks up bundles dropped (e.g. by adb) in Android/data/com.listo.pos/files/import/; each one is imported once and renamed. */
    fun importPending(ctx: android.content.Context) = viewModelScope.launch {
        val gr = g ?: return@launch
        val dir = ctx.getExternalFilesDir("import") ?: return@launch
        val zips = withContext(Dispatchers.IO) { dir.listFiles { f -> f.isFile && f.name.endsWith(".zip", true) }?.sortedBy { it.name }.orEmpty() }
        for (z in zips) {
            importing = true
            val r = withContext(dbx) { runCatching { z.inputStream().use { com.listo.pos.data.CatalogImport.importZip(it, gr.db, gr.catalog, java.io.File(ctx.filesDir, "img")) } } }
            withContext(Dispatchers.IO) { z.renameTo(java.io.File(dir, z.name + if (r.isSuccess) ".importado" else ".error")) }
            toast = r.fold(::importMsg) { t("import_failed") }
        }
        importing = false
        if (zips.isNotEmpty()) reloadCatalog()
    }
    /** "Importar productos" button: a .zip the user picks (Descargas, Drive, WhatsApp…). */
    fun importUri(ctx: android.content.Context, uri: android.net.Uri) = viewModelScope.launch {
        val gr = g ?: return@launch
        importing = true
        val r = withContext(dbx) { runCatching { ctx.contentResolver.openInputStream(uri)!!.use { com.listo.pos.data.CatalogImport.importZip(it, gr.db, gr.catalog, java.io.File(ctx.filesDir, "img")) } } }
        importing = false
        toast = r.fold(::importMsg) { t("import_failed") }
        reloadCatalog()
    }

    fun loadDemo() = io { catalog.loadDemo(); withContext(Dispatchers.Main) { reloadCatalog() } }
    fun addOpenAmount(amountMinor: Long, desc: String, tc: TaxClass) {
        cart = cart + CartLine(UuidV7.new(), null, desc, "UND", 1000, amountMinor, tc, rate(tc), isOpenAmount = true, priceIncludesTax = true) // typed amount = what the customer pays
    }
    fun setQty(key: String, qtyMilli: Long) { cart = if (qtyMilli <= 0) cart.filterNot { it.key == key } else cart.map { if (it.key == key) it.copy(qtyMilli = qtyMilli) else it } }
    fun setLineDiscount(key: String, d: Discount?) { cart = cart.map { if (it.key == key) it.copy(discount = d) else it } }
    fun clearCart() { cart = emptyList(); globalDiscount = null; tipWaived = false; checkoutKey = UuidV7.new() }

    // ---------- correction window (hold before sending to the DGII) ----------
    /** Sale being corrected with "Editar": checkout replaces it. */
    var replacing by mutableStateOf<Replacing?>(null); private set
    data class Replacing(val saleId: String, val label: String, val rnc: String?, val buyer: String?)

    fun editSale(saleId: String) = io {
        if (!sales.correctable(saleId)) { withContext(Dispatchers.Main) { toast = t("hold_too_late") }; return@io }
        val s = sales.sale(saleId)!!; val q = invoices.detail(saleId)?.sale
        val lines = EditCart.fromLines(sales.lines(saleId))
        withContext(Dispatchers.Main) {
            clearCart(); cart = lines
            tipWaived = tipOn && (s.long("tip_minor") ?: 0L) == 0L   // keep the original sale's "para llevar" choice
            replacing = Replacing(saleId, q?.str("encf") ?: Money.formatRd((s.long("total_minor") ?: 0) + (s.long("tip_minor") ?: 0)), s.str("buyer_rnc"), s.str("buyer_name"))
            home()
        }
    }
    fun cancelEdit() { replacing = null; clearCart() }

    /** "Borrar/Anular": the repo chooses delete / void number / automatic credit note. */
    fun voidSale(saleId: String, done: (VoidResult) -> Unit) = io {
        val r = sales.voidInWindow(saleId, UuidV7.new())
        if (r == VoidResult.CreditNote) runCatching { ecf.prepareAll() }
        EcfWorker.kick(getApplication())
        withContext(Dispatchers.Main) { done(r) }
    }
    fun sendNow(saleId: String) = io { ecf.sendNow(saleId); EcfWorker.kick(getApplication()) }
    fun markDelivered(saleId: String) = io { ecf.markDelivered(saleId) }

    fun checkout(payments: List<PaymentIn>, buyerRnc: String?, buyerName: String?) = io {
        val id = sales.checkout(CheckoutRequest(checkoutKey, CartMath.totals(cart, globalDiscount, tipBp), payments, buyerRnc, buyerName))
        val old = replacing
        if (old != null) {   // the corrected sale replaces the old one (deleted, number voided, or credit note if it was already given)
            val r = sales.voidInWindow(old.saleId, "edit-" + id)
            withContext(Dispatchers.Main) { replacing = null; if (r == VoidResult.AlreadySent) toast = t("hold_too_late") }
        }
        runCatching { ecf.prepareAll() }       // allocate + sign right away when DGII is configured (works offline)
        EcfWorker.kick(getApplication())
        ecf.holdEndMs(id)?.let { EcfWorker.kickAt(getApplication(), id, it) }
        withContext(Dispatchers.Main) { clearCart(); stack.clear(); stack.add(Screen.Pos); stack.add(Screen.Receipt(id)) }
    }
}

/** Self-update UI state. */
sealed interface UpdUi {
    val manifest: com.listo.pos.update.UpdateManifest? get() = null
    object Idle : UpdUi; object Checking : UpdUi; object UpToDate : UpdUi; object Offline : UpdUi
    data class Available(val m: com.listo.pos.update.UpdateManifest) : UpdUi { override val manifest get() = m }
    data class Downloading(val m: com.listo.pos.update.UpdateManifest, val pct: Int) : UpdUi { override val manifest get() = m }
    data class Ready(val m: com.listo.pos.update.UpdateManifest, val file: java.io.File) : UpdUi { override val manifest get() = m }
    data class Failed(val m: com.listo.pos.update.UpdateManifest, val msgKey: String) : UpdUi { override val manifest get() = m }
}
