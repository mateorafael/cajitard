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
import com.listo.pos.sub.SubStore
import com.listo.pos.sub.SubView
import kotlinx.coroutines.Dispatchers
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
    object Cloudflare : Screen; data class WizardAt(val step: Int) : Screen
    object Subscription : Screen; object SubInvoices : Screen; object SubWizard : Screen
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
    /** Prices are always without ITBIS. The cashier picks 18% / 16% / Exento on each cart line. */
    val totals by derivedStateOf { CartMath.totals(cart, globalDiscount, tipBp) }
    val canCharge get() = CartMath.allLinesHaveTax(cart)
    fun setLineTax(key: String, tc: TaxClass) {
        val bp = when (tc) {
            TaxClass.ITBIS_STANDARD -> rate(tc).takeIf { it > 0 } ?: 1800
            TaxClass.ITBIS_REDUCED -> rate(tc).takeIf { it > 0 } ?: 1600
            TaxClass.ITBIS_EXEMPT -> 0
        }
        cart = cart.map { if (it.key == key) it.copy(taxClass = tc, taxBp = bp, priceIncludesTax = false) else it }
    }
    fun setTip(on: Boolean) { tipOn = on; tipWaived = false; io { settings.set("tip.enabled", if (on) "1" else "0") } }
    var setup by mutableStateOf<SetupStatus?>(null); private set
    var toast by mutableStateOf<String?>(null)
    /** Generated once per checkout attempt so a double tap / retry never double-books the sale. */
    var checkoutKey: String = UuidV7.new(); private set


    // CajitaRD Relay receiving stays OFF (Rafael's relay answers 410). Receiving now lives in the business's OWN Cloudflare (Screen.Cloudflare).
    // Existing relay.token (if any) is still used only as optional proof of RNC for Suscripción.
    var relayState by mutableStateOf<RelayClient.State?>(null)
    fun relayStart() { relayState = null }
    fun relayStop() {}
    fun relayRestart() {}

    // ---------- Cloudflare e-CF inbox of the business (health + pull while the app is open; nothing on CajitaRD's servers) ----------
    var cfView by mutableStateOf<com.listo.pos.cf.CfNode.View?>(null); private set
    /** Bumped when new received e-CF were saved, so "Facturas recibidas" reloads. */
    var receivedTick by mutableIntStateOf(0); private set
    var cfSyncing by mutableStateOf(false); private set
    fun cfRefresh() = io { val v = cf.view(); withContext(Dispatchers.Main) { cfView = v } }
    fun cfSync() = viewModelScope.launch {
        val gr = g ?: return@launch
        if (cfSyncing) return@launch
        cfSyncing = true
        val n = withContext(Dispatchers.IO) {
            val v = gr.cf.view()
            if (!v.installed || v.base == null) return@withContext 0
            val up = gr.cf.health()
            if (up && v.tested) runCatching { gr.cf.pullInbox() }.getOrDefault(0) else 0
        }
        cfView = withContext(dbx) { gr.cf.view() }; cfSyncing = false
        if (n > 0) { receivedTick++; toast = t("rcv_new").format(n) }
    }


    // ---------- Suscripción (license per RNC at the relay; see sub/SubCore.kt for the only locking rules) ----------
    var subSnap by mutableStateOf(SubStore.Snap(null, null, 0L, null))
    var subBusy by mutableStateOf(false); private set
    /** Key of a friendly message (I18n) to show on the Suscripción screen, or null. */
    var subMsg by mutableStateOf<String?>(null)
    /** The owner pressed Suscribirme / Administrar and is paying in the browser: re-check when the app comes back. */
    var subPayPending by mutableStateOf(false); private set
    /** Wall-clock tick (every minute) so countdowns and gates recompose. */
    var subTick by mutableLongStateOf(0L); private set
    /** Red launch prompt: shown once per app start when the grace countdown is running. */
    var subLaunchPrompt by mutableStateOf(false)
    private var subLaunchChecked = false
    var subBase: String = "https://cajitard-relay.cajitard.workers.dev"
    var subClientFactory: (suspend () -> com.listo.pos.sub.SubClient)? = null

    fun subGate(): com.listo.pos.sub.Gate { subTick; return com.listo.pos.sub.SubCore.gate(subSnap.view, subSnap.lastOkMs, subSnap.maxSeenMs, clock()) }
    /** RNC + name of this business: the DGII setup, else what the owner typed on the Suscripción screen. */
    suspend fun subIdentity(): Pair<String?, String?> = g?.let { gr -> withContext(dbx) {
        gr.settings.business()?.let { it.rnc to (it.tradeName ?: it.legalName) } ?: SubStore(gr.settings).manualRnc() } } ?: (null to null)

    /** RNC of the DGII setup (business profile), or null. The subscription must use this one. */
    suspend fun subDgiiRnc(): String? = g?.let { gr -> withContext(dbx) { gr.settings.business()?.rnc } }

    private suspend fun subClient(gr: Graph): com.listo.pos.sub.SubClient {
        subClientFactory?.let { return it() }
        val base = withContext(dbx) { gr.settings.get("sub.base") } ?: subBase
        val (rurl, rtok) = withContext(dbx) { gr.settings.get("relay.url") to gr.settings.get("relay.token")?.let { runCatching { CertStore.decrypt(it) }.getOrNull() } }
        val token = rtok?.takeIf { rurl?.trimEnd('/') == base.trimEnd('/') }
        return com.listo.pos.sub.SubClient(base, object : com.listo.pos.sub.SubProof {
            override fun token(rnc: String) = token?.takeIf { it.startsWith("$rnc.") }
            override fun certDerB64() = if (CertStore.has()) java.util.Base64.getEncoder().encodeToString(CertStore.cert().encoded) else null
            override fun sign(msg: ByteArray) = if (CertStore.has()) java.security.Signature.getInstance("SHA256withRSA").run { initSign(CertStore.key()); update(msg); sign() } else null
        })
    }
    private fun subErrKey(e: Throwable): String = when ((e as? com.listo.pos.sub.SubError)?.code) {
        "sin_certificado" -> "sub_err_cert"; "certificado_distinto" -> "sub_err_cert_other"; "pagos_no_disponibles" -> "sub_soon"
        "codigo_invalido" -> "sub_err_code"; "demasiados_intentos" -> "sub_err_many"; "gratis" -> "sub_err_gratis"; "ya_activa" -> "sub_err_active"
        "sin_suscripcion" -> "sub_err_nomanage"; "rnc" -> "sub_err_rnc"; "no_encontrada" -> "sub_inv_err_missing"
        "rnc_invalido" -> "sub_cf_bad"; "sin_ecf", "no_disponible" -> "sub_ecf_none"
        null -> if (e is java.io.IOException) "sub_err_offline" else "sub_err_generic"
        else -> if ((e as com.listo.pos.sub.SubError).http == 0) "sub_err_offline" else "sub_err_generic"
    }
    fun subLoad() = viewModelScope.launch { val gr = g ?: return@launch; subSnap = withContext(dbx) { SubStore(gr.settings).load() } }

    /** On launch (force) and then once a day; never blocks the UI and stays silent when offline. */
    fun checkSub(force: Boolean = false) = viewModelScope.launch {
        val gr = g ?: return@launch
        val store = SubStore(gr.settings); val now = clock()
        val snap = withContext(dbx) { store.load().also { store.touch(now) } }
        subSnap = snap.copy(maxSeenMs = maxOf(snap.maxSeenMs, now))
        if (!store.needsCheck(now, snap, force)) { afterSubCheck(); return@launch }
        val (rnc, name) = subIdentity()
        if (rnc == null) { afterSubCheck(); return@launch }
        subBusy = true
        val r = runCatching { subClient(gr).statusJson(rnc, name) }
        subBusy = false
        if (r.isSuccess && SubView.parse(r.getOrThrow()) != null) withContext(dbx) { store.saveOk(r.getOrThrow(), clock()) } else withContext(dbx) { store.saveTry(clock()) }
        r.exceptionOrNull()?.let { if (force) subMsg = subErrKey(it) }
        subSnap = withContext(dbx) { store.load() }
        afterSubCheck()
    }
    private fun afterSubCheck() { if (!subLaunchChecked) { subLaunchChecked = true; if (subGate().warn) subLaunchPrompt = true } }

    private fun openUrl(ctx: android.content.Context, url: String) {
        if (!url.startsWith("https://") && !url.startsWith("http://127.0.0.1") && !url.startsWith("http://10.0.2.2")) { subMsg = "sub_err_generic"; return }
        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { subMsg = "sub_err_generic" }
    }
    private fun subRun(block: suspend (Graph, String, String?) -> Unit) = viewModelScope.launch {
        val gr = g ?: return@launch; subMsg = null
        val (rnc, name) = subIdentity()
        if (rnc == null || !Regex("^(\\d{9}|\\d{11})$").matches(rnc)) { subMsg = "sub_err_rnc"; return@launch }
        subBusy = true
        try { block(gr, rnc, name) } catch (e: Exception) { subMsg = subErrKey(e) } finally { subBusy = false }
    }
    /** The owner typed an RNC because the DGII setup has none yet. */
    // ---- Mis facturas: the paid charges (cached in settings so the list also opens offline); a tap downloads the PDF and shares it
    var subInvoices by mutableStateOf<List<com.listo.pos.sub.InvRow>>(emptyList())
    /** Hands the downloaded PDF to the user (share sheet). Tests replace it. */
    var subShareFile: (android.content.Context, java.io.File) -> Unit = { ctx, f ->
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("application/pdf").putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), t("share")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun subOpenInvoices() { subMsg = null; go(Screen.SubInvoices); viewModelScope.launch { val gr = g ?: return@launch
        if (subInvoices.isEmpty()) withContext(dbx) { gr.settings.get("sub.invoices") }?.let { com.listo.pos.sub.SubInvoices.parse(it) }?.let { subInvoices = it }
        subRun { g2, rnc, name ->
            val j = subClient(g2).invoicesJson(rnc, name); val rows = com.listo.pos.sub.SubInvoices.parse(j) ?: throw com.listo.pos.sub.SubError("respuesta")
            withContext(dbx) { g2.settings.set("sub.invoices", j) }; subInvoices = rows } } }
    fun subOpenInvoice(ctx: android.content.Context, id: String) { if (subInvoices.none { it.id == id }) return
        subRun { gr, rnc, name ->
            val (fname, bytes) = subClient(gr).invoicePdf(rnc, name, id)
            val f = withContext(Dispatchers.IO) { java.io.File(ctx.cacheDir, "export").apply { mkdirs() }.resolve(fname).also { it.writeBytes(bytes) } }
            subShareFile(ctx, f) } }
    /** Hands the e-CF PDF to the printer (Android print dialog). Tests replace it. */
    var subPrintFile: (android.content.Context, java.io.File) -> Unit = { ctx, f -> printPdf(ctx, f, t("sub_ecf_title")) }
    /** Factura e-CF of one charge: share sheet ([print] = false) or print dialog. */
    fun subOpenEcf(ctx: android.content.Context, id: String, print: Boolean) { if (subInvoices.none { it.id == id && it.ecf != null }) return
        subRun { gr, rnc, name ->
            val (fname, bytes) = subClient(gr).ecfPdf(rnc, name, id)
            val f = withContext(Dispatchers.IO) { java.io.File(ctx.cacheDir, "export").apply { mkdirs() }.resolve(fname).also { it.writeBytes(bytes) } }
            if (print) subPrintFile(ctx, f) else subShareFile(ctx, f) } }
    /** "RNC para crédito fiscal": empty = factura de consumo (E32). A 9-digit RNC must pass the DGII check digit (the relay checks it too). */
    fun subSaveBuyerRnc(raw: String) { val d = raw.filter(Char::isDigit)
        if (d.isNotEmpty() && !(d.length == 11 || (d.length == 9 && com.listo.pos.core.Rnc.rncDigitOk(d)))) { subMsg = "sub_cf_bad"; return }
        subRun { gr, rnc, name -> subClient(gr).saveBuyerRnc(rnc, name, d); subMsg = if (d.isEmpty()) "sub_cf_cleared" else "sub_cf_saved"; checkSub(force = true) } }
    fun subSaveManual(rnc: String, name: String) { val r = rnc.filter { it.isDigit() }; viewModelScope.launch { val gr = g ?: return@launch
        withContext(dbx) { SubStore(gr.settings).saveManual(r, name.trim()) }; subMsg = null; checkSub(force = true) } }
    /** [then] runs once the HandyPay page was opened (the wizard uses it to go back to Suscripción, which refreshes on return). */
    fun subSubscribe(ctx: android.content.Context, annual: Boolean, then: (() -> Unit)? = null) = subRun { gr, rnc, name ->
        val url = subClient(gr).checkoutUrl(rnc, name, annual); subPayPending = true; openUrl(ctx, url); if (subMsg == null) then?.invoke() }
    fun subManage(ctx: android.content.Context) = subRun { gr, rnc, name -> val url = subClient(gr).portalUrl(rnc, name); subPayPending = true; openUrl(ctx, url) }
    /** With no RNC saved yet, [rncIn]/[nameIn] (typed on the Suscripción screen) are used, checked, and saved only when the code works. */
    fun subRedeem(code: String, rncIn: String? = null, nameIn: String? = null) = viewModelScope.launch {
        val gr = g ?: return@launch; subMsg = null
        val (idRnc, idName) = subIdentity()
        val typed = rncIn?.filter { it.isDigit() }
        val rnc = idRnc ?: typed
        val name = if (idRnc != null) idName else nameIn?.trim()?.ifEmpty { null }
        if (rnc == null || !Regex("^(\\d{9}|\\d{11})$").matches(rnc)) { subMsg = "sub_err_rnc"; return@launch }
        subBusy = true
        try {
            val store = SubStore(gr.settings); val json = subClient(gr).redeemJson(rnc, name, code)
            if (SubView.parse(json) != null) withContext(dbx) { if (idRnc == null) store.saveManual(rnc, name.orEmpty()); store.saveOk(json, clock()) }
            subSnap = withContext(dbx) { store.load() }; subMsg = "sub_code_ok"
        } catch (e: Exception) { subMsg = subErrKey(e) } finally { subBusy = false }
    }
    /** Back from the browser: look again right away. */
    fun subResume() { if (subPayPending) { subPayPending = false; checkSub(force = true) } else checkSub() }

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
    fun refreshSetup() = io { val s = ecf.setupStatus(); val c = cf.view(); withContext(Dispatchers.Main) { setup = s; cfView = c } }

    // ---------- cart (pure Kotlin math; no DB on the hot path) ----------
    private var rates: Map<TaxClass, Int> = emptyMap()
    private fun rate(tc: TaxClass): Int = rates[tc] ?: g?.fiscal?.rateBp(tc)?.also { rates = rates + (tc to it) } ?: 0
    fun warmRates() = io { val r = TaxClass.entries.associateWith { fiscal.rateBp(it) }; withContext(Dispatchers.Main) { rates = r } }

    fun addItem(i: Item, qtyMilli: Long = 1000, picks: List<OptionPick> = emptyList()) {
        val unit = i.priceMinor + picks.sumOf { it.deltaMinor }   // same basis as the item price (option deltas follow it)
        val desc = i.name + if (picks.isEmpty()) "" else " (" + picks.joinToString(", ") { it.name } + ")"
        val existing = cart.indexOfFirst { it.itemId == i.id && it.options == picks && it.discount == null && !i.isBulk }
        cart = if (existing >= 0) cart.toMutableList().also { it[existing] = it[existing].copy(qtyMilli = it[existing].qtyMilli + qtyMilli) }
        else cart + CartLine(UuidV7.new(), i.id, desc, i.unit, qtyMilli, unit, taxClass = null, taxBp = 0, options = picks, discount = null, unitCostMinor = i.costMinor, isService = i.isService, priceIncludesTax = false)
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

    fun addOpenAmount(amountMinor: Long, desc: String) {
        cart = cart + CartLine(UuidV7.new(), null, desc, "UND", 1000, amountMinor, taxClass = null, taxBp = 0, isOpenAmount = true, priceIncludesTax = false)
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
        val rows = sales.lines(saleId); val lines = EditCart.fromLines(rows)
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
        if (subGate().blocked) { withContext(Dispatchers.Main) { toast = t("sub_blocked_title"); go(Screen.Subscription) }; return@io }   // only NEW sales are gated
        if (!canCharge) { withContext(Dispatchers.Main) { toast = t("tax_pick_hint") }; return@io }
        val req = CheckoutRequest(checkoutKey, CartMath.totals(cart, globalDiscount, tipBp), payments, buyerRnc, buyerName)
        val old = replacing
        // The corrected sale replaces the old one (deleted, number voided, or credit note if it was already given), in ONE transaction.
        // If the old one reached the DGII while the cashier was editing, nothing is charged: it would be the same sale twice.
        val id = if (old == null) sales.checkout(req) else db.tx { if (!sales.correctable(old.saleId)) null else sales.checkout(req).also { sales.voidInWindow(old.saleId, "edit-" + it) } }
        if (id == null) { withContext(Dispatchers.Main) { replacing = null; clearCart(); toast = t("hold_too_late") }; return@io }
        if (old != null) withContext(Dispatchers.Main) { replacing = null }
        runCatching { ecf.prepareAll() }       // allocate + sign right away when DGII is configured (works offline)
        EcfWorker.kick(getApplication())
        ecf.holdEndMs(id)?.let { EcfWorker.kickAt(getApplication(), id, it) }
        withContext(Dispatchers.Main) { clearCart(); stack.clear(); stack.add(Screen.Pos); stack.add(Screen.Receipt(id)) }
    }

    // Runs last, so every property above is initialized before the start-up coroutine can touch it.
    init {
        viewModelScope.launch {
            val graph = withContext(Dispatchers.IO) { Graph.get(app) }   // DB open + migrations off the main thread
            lang = withContext(Dispatchers.IO) { graph.settings.get("ui.lang") } ?: "es"
            tipOn = withContext(Dispatchers.IO) { graph.settings.get("tip.enabled") } == "1"
            g = graph
            reloadCatalog(); refreshSetup()
            importPending(app)
            subLoad()
            launch { while (true) { subTick = clock(); kotlinx.coroutines.delay(60_000) } }
            launch { while (true) { cfSync(); kotlinx.coroutines.delay(10 * 60_000) } }   // health check + pull every 10 min while open
            io { cash.currentOrOpen() }        // the cash session is automatic and invisible (fondo 0 unless set later)
            runCatching { EcfWorker.schedule(app) }
        }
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
