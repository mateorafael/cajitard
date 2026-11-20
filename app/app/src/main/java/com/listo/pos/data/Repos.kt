package com.listo.pos.data

import com.listo.pos.core.CartTotals
import com.listo.pos.core.Clock
import com.listo.pos.core.Money
import com.listo.pos.core.TaxClass
import com.listo.pos.core.UuidV7
import java.time.LocalDate
import java.time.ZoneId

// ---------------- Settings ----------------
class SettingsRepo(private val db: Db) {
    fun get(k: String): String? = db.one("SELECT value FROM app_settings WHERE key=?", k)?.str("value")
    fun set(k: String, v: String?) = db.exec(
        "INSERT INTO app_settings(key,value,updated_at) VALUES(?,?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at",
        k, v, Clock.iso())
    fun all(): Map<String, String?> = db.query("SELECT key,value FROM app_settings").associate { it.str("key")!! to it.str("value") }

    data class Business(val legalName: String, val tradeName: String?, val rnc: String, val address: String?, val phone: String?, val env: String)
    fun business(): Business? = db.one("SELECT * FROM business_profile WHERE id=1")?.let {
        Business(it.str("legal_name")!!, it.str("trade_name"), it.str("rnc")!!, it.str("address"), it.str("phone"), it.str("ecf_environment")!!)
    }
    fun saveBusiness(b: Business) = db.exec(
        """INSERT INTO business_profile(id,legal_name,trade_name,rnc,address,phone,ecf_environment,updated_at) VALUES(1,?,?,?,?,?,?,?)
           ON CONFLICT(id) DO UPDATE SET legal_name=excluded.legal_name,trade_name=excluded.trade_name,rnc=excluded.rnc,
           address=excluded.address,phone=excluded.phone,ecf_environment=excluded.ecf_environment,updated_at=excluded.updated_at""",
        b.legalName, b.tradeName, b.rnc, b.address, b.phone, b.env, Clock.iso())
}

// ---------------- Fiscal parameters ----------------
class FiscalRepo(private val db: Db) {
    /** Effective-dated lookup: the row whose [from, to) contains [date]. */
    fun rateBp(tc: TaxClass, date: String = LocalDate.now().toString()): Int =
        db.one("""SELECT int_value FROM fiscal_parameters WHERE param_key=? AND effective_from<=? AND (effective_to IS NULL OR effective_to>?)
                  ORDER BY effective_from DESC LIMIT 1""", tc.name, date, date)?.int("int_value") ?: 0
    fun fcThresholdMinor(date: String = LocalDate.now().toString()): Long =
        db.one("""SELECT int_value FROM fiscal_parameters WHERE param_key='FC_SUMMARY_THRESHOLD' AND effective_from<=? AND (effective_to IS NULL OR effective_to>?)
                  ORDER BY effective_from DESC LIMIT 1""", date, date)?.long("int_value") ?: 25_000_000L
    /** Never edits history: closes the current row and inserts a new one. */
    fun changeRate(tc: TaxClass, bp: Int, from: String) = db.tx {
        db.exec("UPDATE fiscal_parameters SET effective_to=? WHERE param_key=? AND effective_to IS NULL AND effective_from<?", from, tc.name, from)
        db.exec("INSERT INTO fiscal_parameters(id,param_key,int_value,effective_from,created_at) VALUES(?,?,?,?,?)", UuidV7.new(), tc.name, bp, from, Clock.iso())
    }
    fun history(): List<Row> = db.query("SELECT * FROM fiscal_parameters ORDER BY param_key, effective_from")
}

// ---------------- Catalog ----------------
data class Category(val id: String, val name: String, val nameEn: String?, val color: String?, val sort: Int, val art: String? = null)
data class Item(
    val id: String, val categoryId: String?, val name: String, val nameEn: String?, val kind: String, val unit: String,
    val priceMinor: Long, val priceIncludesTax: Boolean, val costMinor: Long?, val taxClass: TaxClass, val trackStock: Boolean, val sort: Int,
    val image: String? = null, val art: String? = null, val description: String? = null,
) { val isBulk get() = kind == "BULK"; val isService get() = kind == "SERVICE" }
data class OptionGroup(val id: String, val name: String, val minSelect: Int, val maxSelect: Int, val options: List<OptionRow>)
data class OptionRow(val id: String, val name: String, val deltaMinor: Long)

class CatalogRepo(private val db: Db) {
    fun categories() = db.query("SELECT * FROM categories WHERE is_active=1 ORDER BY sort_order, name").map {
        Category(it.str("id")!!, it.str("name")!!, it.str("name_en"), it.str("color"), it.int("sort_order") ?: 0, it.str("art"))
    }
    fun upsertCategory(c: Category) = db.exec(
        """INSERT INTO categories(id,name,name_en,color,sort_order,art,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?)
           ON CONFLICT(id) DO UPDATE SET name=excluded.name,name_en=excluded.name_en,color=excluded.color,sort_order=excluded.sort_order,art=excluded.art,updated_at=excluded.updated_at""",
        c.id, c.name, c.nameEn, c.color, c.sort, c.art, Clock.iso(), Clock.iso())
    fun deactivateCategory(id: String) = db.exec("UPDATE categories SET is_active=0, updated_at=? WHERE id=?", Clock.iso(), id)
    /** Deletes a tipo de producto; its products stay and move to the top level. */
    fun removeCategory(id: String) = db.tx {
        db.exec("UPDATE items SET category_id=NULL, updated_at=? WHERE category_id=?", Clock.iso(), id); deactivateCategory(id) }

    private fun mapItem(r: Row) = Item(r.str("id")!!, r.str("category_id"), r.str("name")!!, r.str("name_en"), r.str("kind")!!, r.str("unit")!!,
        r.long("price_minor")!!, r.int("price_includes_tax") == 1, r.long("cost_minor"), TaxClass.valueOf(r.str("tax_class")!!),
        r.int("track_stock") == 1, r.int("sort_order") ?: 0, r.str("image_path"), r.str("art"), r.str("description"))
    fun items(categoryId: String? = null) = (if (categoryId == null) db.query("SELECT * FROM items WHERE is_active=1 ORDER BY sort_order, name")
        else db.query("SELECT * FROM items WHERE is_active=1 AND category_id=? ORDER BY sort_order, name", categoryId)).map(::mapItem)
    fun item(id: String) = db.one("SELECT * FROM items WHERE id=?", id)?.let(::mapItem)
    fun upsertItem(i: Item) = db.exec(
        """INSERT INTO items(id,category_id,name,name_en,kind,unit,price_minor,price_includes_tax,cost_minor,tax_class,track_stock,sort_order,image_path,art,description,created_at,updated_at)
           VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET category_id=excluded.category_id,name=excluded.name,name_en=excluded.name_en,
           kind=excluded.kind,unit=excluded.unit,price_minor=excluded.price_minor,price_includes_tax=excluded.price_includes_tax,cost_minor=excluded.cost_minor,
           tax_class=excluded.tax_class,track_stock=excluded.track_stock,sort_order=excluded.sort_order,image_path=excluded.image_path,art=excluded.art,description=excluded.description,updated_at=excluded.updated_at""",
        i.id, i.categoryId, i.name, i.nameEn, i.kind, i.unit, i.priceMinor, i.priceIncludesTax, i.costMinor, i.taxClass.name, i.trackStock, i.sort, i.image, i.art, i.description, Clock.iso(), Clock.iso())

    /** First-run sample catalog (prices include 18% ITBIS). Idempotent: does nothing if any item exists. */
    fun loadDemo(): Int = db.tx {
        if (db.scalarLong("SELECT COUNT(*) FROM items") > 0) return@tx 0
        val drinks = UuidV7.new(); val food = UuidV7.new(); val grocery = UuidV7.new()
        upsertCategory(Category(drinks, "Bebidas", "Drinks", null, 0, "drinks"))
        upsertCategory(Category(food, "Comida", "Food", null, 1, "food"))
        upsertCategory(Category(grocery, "Colmado", "Groceries", null, 2, "grocery"))
        val demo = listOf(
            Triple("Café", "Coffee", Triple(drinks, 5000L, "coffee")), Triple("Refresco", "Soda", Triple(drinks, 6000L, "soda")),
            Triple("Pan", "Bread", Triple(food, 1000L, "bread")), Triple("Empanada", "Empanada", Triple(food, 7500L, "empanada")),
            Triple("Guineo", "Banana", Triple(grocery, 1500L, "banana")), Triple("Arroz (lb)", "Rice (lb)", Triple(grocery, 4500L, "rice")))
        demo.forEachIndexed { i, (es, en, x) ->
            val bulk = x.third == "rice"
            upsertItem(Item(UuidV7.new(), x.first, es, en, if (bulk) "BULK" else "PRODUCT", if (bulk) "LB" else "UND", x.second, true, null,
                if (bulk) TaxClass.ITBIS_EXEMPT else TaxClass.ITBIS_STANDARD, false, i, null, x.third))
        }
        demo.size
    }
    fun deactivateItem(id: String) = db.exec("UPDATE items SET is_active=0, updated_at=? WHERE id=?", Clock.iso(), id)

    fun optionGroupsFor(itemId: String): List<OptionGroup> = db.query(
        "SELECT g.* FROM option_groups g JOIN item_option_groups ig ON ig.group_id=g.id WHERE ig.item_id=? ORDER BY ig.sort_order", itemId).map { g ->
        OptionGroup(g.str("id")!!, g.str("name")!!, g.int("min_select")!!, g.int("max_select")!!,
            db.query("SELECT * FROM options WHERE group_id=? AND is_active=1 ORDER BY sort_order", g.str("id")).map { OptionRow(it.str("id")!!, it.str("name")!!, it.long("price_delta_minor")!!) })
    }
    fun allOptionGroups(): List<OptionGroup> = db.query("SELECT * FROM option_groups ORDER BY name").map { g ->
        OptionGroup(g.str("id")!!, g.str("name")!!, g.int("min_select")!!, g.int("max_select")!!,
            db.query("SELECT * FROM options WHERE group_id=? AND is_active=1 ORDER BY sort_order", g.str("id")).map { OptionRow(it.str("id")!!, it.str("name")!!, it.long("price_delta_minor")!!) })
    }
    fun createOptionGroup(name: String, min: Int, max: Int, options: List<Pair<String, Long>>): String = db.tx {
        val gid = UuidV7.new()
        db.exec("INSERT INTO option_groups(id,name,min_select,max_select,created_at) VALUES(?,?,?,?,?)", gid, name, min, max, Clock.iso())
        options.forEachIndexed { i, (n, d) -> db.exec("INSERT INTO options(id,group_id,name,price_delta_minor,sort_order) VALUES(?,?,?,?,?)", UuidV7.new(), gid, n, d, i) }
        gid
    }
    fun setItemGroups(itemId: String, groupIds: List<String>) = db.tx {
        db.exec("DELETE FROM item_option_groups WHERE item_id=?", itemId)
        groupIds.forEachIndexed { i, g -> db.exec("INSERT INTO item_option_groups(item_id,group_id,sort_order) VALUES(?,?,?)", itemId, g, i) }
    }
    fun itemGroupIds(itemId: String) = db.query("SELECT group_id FROM item_option_groups WHERE item_id=?", itemId).map { it.str("group_id")!! }
}

// ---------------- e-NCF sequences ----------------
class SequenceRepo(private val db: Db) {
    sealed interface AddResult { object Ok : AddResult; data class Invalid(val reasonKey: String) : AddResult }

    fun add(env: String, type: Int, from: Long, to: Long, expiresOnIn: String?, authRef: String?): AddResult {
        // Accept dd-MM-yyyy (how DGII prints it) and store ISO yyyy-MM-dd.
        val expiresOn = expiresOnIn?.trim()?.ifBlank { null }?.let { v -> Regex("""(\d{2})-(\d{2})-(\d{4})""").matchEntire(v)?.destructured?.let { (d, m, y) -> "$y-$m-$d" } ?: v }
        if (type !in listOf(31, 32, 33, 34, 41, 43, 44, 45, 46, 47)) return AddResult.Invalid("seq_err_type")
        if (from < 1 || to > 9_999_999_999L) return AddResult.Invalid("seq_err_bounds")
        if (to < from) return AddResult.Invalid("seq_err_order")
        // FechaVencimientoSecuencia is mandatory in the official XSD for E31 and E33.
        if (expiresOn == null && type in setOf(31, 33)) return AddResult.Invalid("seq_err_need_exp")
        if (expiresOn != null && runCatching { LocalDate.parse(expiresOn) }.isFailure) return AddResult.Invalid("seq_err_date")
        val overlap = db.scalarLong("SELECT COUNT(*) FROM encf_sequence_ranges WHERE environment=? AND ecf_type=? AND status<>'VOIDED' AND NOT (range_to<? OR range_from>?)",
            env, type, from, to)
        if (overlap > 0) return AddResult.Invalid("seq_err_overlap")
        db.exec("INSERT INTO encf_sequence_ranges(id,environment,ecf_type,range_from,range_to,next_value,expires_on,authorization_ref,status,created_at) VALUES(?,?,?,?,?,?,?,?,'ACTIVE',?)",
            UuidV7.new(), env, type, from, to, from, expiresOn, authRef, Clock.iso())
        return AddResult.Ok
    }

    fun list(env: String) = db.query("SELECT * FROM encf_sequence_ranges WHERE environment=? ORDER BY ecf_type, range_from", env)

    fun hasUsable(env: String, type: Int, today: String = LocalDate.now().toString()) = db.scalarLong(
        "SELECT COUNT(*) FROM encf_sequence_ranges WHERE environment=? AND ecf_type=? AND status='ACTIVE' AND next_value<=range_to AND (expires_on IS NULL OR expires_on>=?)",
        env, type, today) > 0

    /** Gapless allocation inside a transaction. Returns e-NCF like E320000000001, or null if no usable range. */
    fun allocate(env: String, type: Int, saleId: String?, today: String = LocalDate.now().toString()): String? = db.tx {
        db.exec("UPDATE encf_sequence_ranges SET status='EXPIRED' WHERE status='ACTIVE' AND expires_on IS NOT NULL AND expires_on<?", today)
        val r = db.one("""SELECT * FROM encf_sequence_ranges WHERE environment=? AND ecf_type=? AND status='ACTIVE' AND next_value<=range_to
                          ORDER BY range_from LIMIT 1""", env, type) ?: return@tx null
        val v = r.long("next_value")!!; val id = r.str("id")!!
        val exhausted = v + 1 > r.long("range_to")!!
        db.exec("UPDATE encf_sequence_ranges SET next_value=?, status=? WHERE id=?", v + 1, if (exhausted) "EXHAUSTED" else "ACTIVE", id)
        val encf = format(type, v)
        db.exec("INSERT INTO encf_allocations(encf,range_id,seq_value,sale_id,state,allocated_at) VALUES(?,?,?,?,'ASSIGNED',?)", encf, id, v, saleId, Clock.iso())
        encf
    }

    /** Usage warnings: >=90% used or expiring within 30 days. */
    fun warnings(env: String, today: LocalDate = LocalDate.now()): List<String> = list(env).filter { it.str("status") == "ACTIVE" }.mapNotNull { r ->
        val used = r.long("next_value")!! - r.long("range_from")!!; val size = r.long("range_to")!! - r.long("range_from")!! + 1
        val exp = r.str("expires_on")?.let(LocalDate::parse)
        when { used * 10 >= size * 9 -> "E${r.int("ecf_type")}: 90%"; exp != null && exp.isBefore(today.plusDays(30)) -> "E${r.int("ecf_type")}: $exp"; else -> null }
    }

    companion object { fun format(type: Int, v: Long) = String.format(java.util.Locale.ROOT, "E%02d%010d", type, v) }
}

// ---------------- Sales / checkout ----------------
data class PaymentIn(val method: String, val amountMinor: Long, val tenderedMinor: Long? = null, val reference: String? = null, val last4: String? = null)
data class CheckoutRequest(val idempotencyKey: String, val totals: CartTotals, val payments: List<PaymentIn>, val buyerRnc: String?, val buyerName: String?, val note: String? = null)

object EcfTypeRules {
    /** 31 when the buyer gives an RNC/cédula (crédito fiscal), otherwise 32 (consumo). Refunds are 34. */
    fun forSale(buyerRnc: String?) = if (!buyerRnc.isNullOrBlank()) 31 else 32
    /** Type 32 under the threshold is reported by RFCE summary instead of full e-CF reception. */
    fun submissionKind(type: Int, totalMinor: Long, thresholdMinor: Long) = if (type == 32 && totalMinor < thresholdMinor) "RFCE" else "ECF"
}

enum class VoidResult { Deleted, NumberVoided, CreditNote, AlreadySent, Done }

/** The correction window ("hold") before the queue sends an e-CF to the DGII. */
object SendHold {
    const val KEY = "ecf.holdMin"; const val DEFAULT = 30; const val MAX = 60
    val CHOICES = listOf(0, 10, 30, 60)
    /** Queue states in which nothing has left the device yet. */
    val UNSENT = setOf("PENDING_SETUP", "BUILT", "SIGNED")
    fun minutes(settings: SettingsRepo) = (settings.get(KEY)?.toIntOrNull() ?: DEFAULT).coerceIn(0, MAX)
    /** Whole minutes left (rounded up), or null when not holding. */
    fun minutesLeft(holdUntil: String?, nowMs: Long): Long? = holdUntil?.let { java.time.Instant.parse(it).toEpochMilli() - nowMs }?.takeIf { it > 0 }?.let { (it + 59_999) / 60_000 }
}

class SalesRepo(private val db: Db, private val fiscal: FiscalRepo, private val cash: CashRepo, private val settings: SettingsRepo) {

    /** Atomic checkout. Idempotent: same key returns the existing sale id. */
    fun checkout(req: CheckoutRequest): String = db.tx {
        db.one("SELECT id FROM sales WHERE idempotency_key=?", req.idempotencyKey)?.let { return@tx it.str("id")!! }
        val t = req.totals
        val paid = req.payments.sumOf { it.amountMinor }
        require(paid == t.totalMinor) { "payments ($paid) must equal total (${t.totalMinor})" }
        val saleId = UuidV7.new(); val now = Clock.iso()
        val type = EcfTypeRules.forSale(req.buyerRnc)
        val hasCash = req.payments.any { it.method == "CASH" }
        val session = if (hasCash) cash.currentOrOpen() else cash.current()
        val cogs = t.lines.mapNotNull { lt -> lt.line.unitCostMinor?.let { com.listo.pos.core.Money.extend(lt.line.qtyMilli, it) } }.takeIf { it.size == t.lines.size }?.sum()
        db.exec("""INSERT INTO sales(id,idempotency_key,kind,customer_id,buyer_rnc,buyer_name,ecf_type,subtotal_minor,discount_minor,taxable_minor,exempt_minor,
                   itbis_minor,total_minor,tip_minor,cogs_minor,cash_session_id,created_at,note) VALUES(?,?,'SALE',NULL,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            saleId, req.idempotencyKey, req.buyerRnc?.takeIf { it.isNotBlank() }, req.buyerName, type, t.subtotalMinor, t.discountMinor,
            t.taxableMinor, t.exemptMinor, t.itbisMinor, t.goodsTotalMinor, t.tipMinor, cogs, session, now, req.note)
        insertLines(saleId, t, sign = 1)
        for (p in req.payments) {
            val change = if (p.method == "CASH" && p.tenderedMinor != null) p.tenderedMinor - p.amountMinor else null
            db.exec("INSERT INTO payments(id,sale_id,method,amount_minor,tendered_minor,change_minor,reference,card_last4,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                UuidV7.new(), saleId, p.method, p.amountMinor, p.tenderedMinor, change, p.reference, p.last4, now)
            if (p.method == "CASH" && session != null) cash.ledger(session, "SALE_CASH", p.amountMinor, saleId, null)
        }
        enqueue(saleId, type, t.totalMinor)   // MontoTotal of the e-CF includes the propina
        saleId
    }

    private fun insertLines(saleId: String, t: CartTotals, sign: Int) {
        t.lines.forEachIndexed { i, lt ->
            val l = lt.line; val lineId = UuidV7.new()
            db.exec("""INSERT INTO sale_lines(id,sale_id,line_no,item_id,is_open_amount,description,unit,qty_milli,unit_price_minor,gross_minor,discount_minor,
                       tax_class,tax_rate_bp,itbis_minor,net_minor,unit_cost_minor) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                lineId, saleId, i + 1, l.itemId, l.isOpenAmount, l.description, l.unit, sign * l.qtyMilli, if (l.priceIncludesTax) Money.removeTax(l.unitPriceMinor, if (l.taxClass == TaxClass.ITBIS_EXEMPT) 0 else l.taxBp) else l.unitPriceMinor, sign * lt.grossMinor,
                sign * lt.discountMinor, l.taxClass.name, l.taxBp, sign * lt.itbisMinor, sign * lt.netMinor, l.unitCostMinor)
            l.options.forEach { o -> db.exec("INSERT INTO sale_line_options(id,sale_line_id,option_id,name,price_delta_minor) VALUES(?,?,?,?,?)", UuidV7.new(), lineId, o.optionId, o.name, o.deltaMinor) }
            if (l.itemId != null && db.scalarLong("SELECT track_stock FROM items WHERE id=?", l.itemId) == 1L)
                db.exec("INSERT INTO stock_movements(id,item_id,qty_milli,reason,unit_cost_minor,sale_line_id,created_at) VALUES(?,?,?,?,?,?,?)",
                    UuidV7.new(), l.itemId, -sign * l.qtyMilli, if (sign > 0) "SALE" else "REFUND", l.unitCostMinor, lineId, Clock.iso())
        }
    }

    private fun enqueue(saleId: String, type: Int, totalMinor: Long) {
        val env = settings.business()?.env ?: "TESTECF"
        val kind = EcfTypeRules.submissionKind(type, totalMinor, fiscal.fcThresholdMinor())
        val key = db.one("SELECT idempotency_key FROM sales WHERE id=?", saleId)!!.str("idempotency_key")
        // Only sales get the correction window; credit notes go out with (right after) the invoice they modify.
        val hold = if (type == 34) null else SendHold.minutes(settings).takeIf { it > 0 }?.let { java.time.Instant.ofEpochMilli(Clock.nowMs() + it * 60_000L).toString() }
        db.exec("""INSERT INTO e_cf_queue(id,sale_id,idempotency_key,environment,ecf_type,encf,submission_kind,state,created_at,updated_at,hold_until)
                   VALUES(?,?,?,?,?,NULL,?,'PENDING_SETUP',?,?,?)""", UuidV7.new(), saleId, key, env, type, kind, Clock.iso(), Clock.iso(), hold)
    }

    /** Can this sale still be edited or deleted? Only while nothing has gone to the DGII (Reglamento 587-24, art. 11). */
    fun correctable(saleId: String): Boolean {
        val q = db.one("""SELECT q.state, q.attempts, q.voided_at, s.kind FROM sales s JOIN e_cf_queue q ON q.sale_id=s.id WHERE s.id=?""", saleId) ?: return false
        return q.str("kind") == "SALE" && q.str("voided_at") == null && q.int("attempts") == 0 && q.str("state") in SendHold.UNSENT &&
            db.scalarLong("SELECT COUNT(*) FROM sales WHERE original_sale_id=?", saleId) == 0L
    }

    /**
     * "Borrar/Anular" inside the window. Picks the path the rules allow:
     *  - NO_ENCF: no e-NCF was taken yet → nothing fiscal exists; an internal VOID row reverses money/stock.
     *  - ANECF:   e-NCF signed but never sent to the DGII nor given to the customer → VOID row + the number is marked
     *             VOID_PENDING_ANECF (to report with the Formato de Anulación de e-NCF; never reused).
     *  - NC34:    the printed/shared RI already reached the customer → the invoice is released to the DGII and an
     *             automatic Nota de Crédito (34, CodigoModificacion 1 = anula) is queued right behind it.
     */
    fun voidInWindow(saleId: String, idempotencyKey: String): VoidResult = db.tx {
        db.one("SELECT id FROM sales WHERE idempotency_key=?", idempotencyKey)?.let { return@tx VoidResult.Done }
        if (!correctable(saleId)) return@tx VoidResult.AlreadySent
        val q = db.one("SELECT * FROM e_cf_queue WHERE sale_id=?", saleId)!!
        val now = Clock.iso()
        if (q.str("encf") != null && q.str("delivered_at") != null) {
            db.exec("UPDATE e_cf_queue SET hold_until=NULL, void_mode='NC34', updated_at=? WHERE id=?", now, q.str("id"))
            val method = db.one("SELECT method FROM payments WHERE sale_id=? ORDER BY amount_minor DESC LIMIT 1", saleId)?.str("method") ?: "CASH"
            refund(saleId, method, idempotencyKey)
            return@tx VoidResult.CreditNote
        }
        val mode = if (q.str("encf") == null) "NO_ENCF" else "ANECF"
        db.exec("UPDATE e_cf_queue SET state='DEAD', voided_at=?, void_mode=?, hold_until=NULL, last_error=NULL, updated_at=? WHERE id=?", now, mode, now, q.str("id"))
        q.str("encf")?.let { db.exec("UPDATE encf_allocations SET state='VOID_PENDING_ANECF' WHERE encf=?", it) }
        reverse(saleId, "VOID", idempotencyKey, null)
        if (mode == "NO_ENCF") VoidResult.Deleted else VoidResult.NumberVoided
    }

    /** Append-only mirror of [originalId] with negative amounts (money back to the drawer, stock back to the shelf). */
    private fun reverse(originalId: String, kind: String, idempotencyKey: String, method: String?): String {
        val o = db.one("SELECT * FROM sales WHERE id=? AND kind='SALE'", originalId) ?: error("sale not found")
        val id = UuidV7.new(); val now = Clock.iso()
        val pays = db.query("SELECT * FROM payments WHERE sale_id=?", originalId)
        val anyCash = (method ?: "") == "CASH" || (method == null && pays.any { it.str("method") == "CASH" })
        val session = if (anyCash) cash.currentOrOpen() else cash.current()
        db.exec("""INSERT INTO sales(id,idempotency_key,kind,original_sale_id,buyer_rnc,buyer_name,ecf_type,subtotal_minor,discount_minor,taxable_minor,exempt_minor,
                   itbis_minor,total_minor,tip_minor,cogs_minor,cash_session_id,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            id, idempotencyKey, kind, originalId, o.str("buyer_rnc"), o.str("buyer_name"), if (kind == "VOID") o.int("ecf_type") else 34, -o.long("subtotal_minor")!!, -o.long("discount_minor")!!,
            -o.long("taxable_minor")!!, -o.long("exempt_minor")!!, -o.long("itbis_minor")!!, -o.long("total_minor")!!, -(o.long("tip_minor") ?: 0), o.long("cogs_minor")?.let { -it }, session, now)
        for (l in db.query("SELECT * FROM sale_lines WHERE sale_id=? ORDER BY line_no", originalId)) {
            val lid = UuidV7.new()
            db.exec("""INSERT INTO sale_lines(id,sale_id,line_no,item_id,is_open_amount,description,unit,qty_milli,unit_price_minor,gross_minor,discount_minor,
                       tax_class,tax_rate_bp,itbis_minor,net_minor,unit_cost_minor) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                lid, id, l.long("line_no"), l.str("item_id"), l.long("is_open_amount"), l.str("description"), l.str("unit"), -l.long("qty_milli")!!,
                l.long("unit_price_minor"), -l.long("gross_minor")!!, -l.long("discount_minor")!!, l.str("tax_class"), l.long("tax_rate_bp"),
                -l.long("itbis_minor")!!, -l.long("net_minor")!!, l.long("unit_cost_minor"))
            val itemId = l.str("item_id")
            if (itemId != null && db.scalarLong("SELECT track_stock FROM items WHERE id=?", itemId) == 1L)
                db.exec("INSERT INTO stock_movements(id,item_id,qty_milli,reason,sale_line_id,created_at) VALUES(?,?,?,'REFUND',?,?)", UuidV7.new(), itemId, l.long("qty_milli"), lid, now)
        }
        if (method != null) {
            val amt = -(o.long("total_minor")!! + (o.long("tip_minor") ?: 0))   // the propina goes back with the return
            db.exec("INSERT INTO payments(id,sale_id,method,amount_minor,created_at) VALUES(?,?,?,?,?)", UuidV7.new(), id, method, amt, now)
            if (method == "CASH" && session != null) cash.ledger(session, "REFUND_CASH", amt, id, null)
        } else for (p in pays) {   // VOID: give back exactly what was taken, per method
            val amt = -p.long("amount_minor")!!
            db.exec("INSERT INTO payments(id,sale_id,method,amount_minor,reference,card_last4,created_at) VALUES(?,?,?,?,?,?,?)", UuidV7.new(), id, p.str("method"), amt, p.str("reference"), p.str("card_last4"), now)
            if (p.str("method") == "CASH" && session != null) cash.ledger(session, "REFUND_CASH", amt, id, "anulada")
        }
        return id
    }

    /** Full refund as a new REFUND sale (append-only) → e-CF 34 referencing the original. */
    fun refund(originalId: String, method: String, idempotencyKey: String): String = db.tx {
        db.one("SELECT id FROM sales WHERE idempotency_key=?", idempotencyKey)?.let { return@tx it.str("id")!! }
        db.one("SELECT id FROM sales WHERE id=? AND kind='SALE'", originalId) ?: error("sale not found")
        require(db.scalarLong("SELECT COUNT(*) FROM sales WHERE original_sale_id=?", originalId) == 0L) { "already refunded" }
        require(db.one("SELECT voided_at FROM e_cf_queue WHERE sale_id=?", originalId)?.str("voided_at") == null) { "sale was voided" }
        // A credit note must never reach the DGII before the invoice it modifies: release the invoice's correction window.
        db.exec("UPDATE e_cf_queue SET hold_until=NULL, updated_at=? WHERE sale_id=? AND hold_until IS NOT NULL", Clock.iso(), originalId)
        val id = reverse(originalId, "REFUND", idempotencyKey, method)
        enqueue(id, 34, db.one("SELECT total_minor + tip_minor t FROM sales WHERE id=?", id)!!.long("t")!!)
        id
    }

    fun recent(limit: Int = 100) = db.query("""SELECT s.*, q.encf, q.state AS ecf_state FROM sales s LEFT JOIN e_cf_queue q ON q.sale_id=s.id
                                              ORDER BY s.created_at DESC LIMIT ?""", limit)
    fun sale(id: String) = db.one("SELECT * FROM sales WHERE id=?", id)
    fun lines(id: String) = db.query("SELECT * FROM sale_lines WHERE sale_id=? ORDER BY line_no", id)
    fun payments(id: String) = db.query("SELECT * FROM payments WHERE sale_id=?", id)
}

// ---------------- Cash drawer ----------------
class CashRepo(private val db: Db) {
    fun current(): String? = db.one("SELECT id FROM cash_sessions WHERE closed_at IS NULL")?.str("id")
    fun currentOrOpen(): String = current() ?: open(0)
    fun open(floatMinor: Long): String = db.tx {
        require(current() == null) { "session already open" }
        val id = UuidV7.new()
        db.exec("INSERT INTO cash_sessions(id,opened_at,opening_float_minor) VALUES(?,?,?)", id, Clock.iso(), floatMinor)
        ledger(id, "OPENING_FLOAT", floatMinor, null, null); id
    }
    fun ledger(session: String, type: String, amount: Long, saleId: String?, reason: String?) =
        db.exec("INSERT INTO cash_ledger(id,session_id,entry_type,amount_minor,sale_id,reason,created_at) VALUES(?,?,?,?,?,?,?)", UuidV7.new(), session, type, amount, saleId, reason, Clock.iso())
    /** PAY_IN / PAY_OUT / SAFE_DROP: internal, never produce e-CF. */
    fun movement(type: String, amountMinor: Long, reason: String?) {
        require(type in setOf("PAY_IN", "PAY_OUT", "SAFE_DROP")); require(amountMinor > 0)
        ledger(currentOrOpen(), type, if (type == "PAY_IN") amountMinor else -amountMinor, null, reason)
    }
    fun expected(session: String) = db.scalarLong("SELECT COALESCE(SUM(amount_minor),0) FROM cash_ledger WHERE session_id=?", session)
    data class CloseResult(val expected: Long, val counted: Long, val discrepancy: Long)
    fun close(countedMinor: Long, note: String?): CloseResult = db.tx {
        val s = currentOrOpen()
        val exp = expected(s); val d = countedMinor - exp
        if (d != 0L) ledger(s, "CLOSING_ADJUSTMENT", d, null, "discrepancy")
        db.exec("UPDATE cash_sessions SET closed_at=?, counted_minor=?, expected_minor=?, discrepancy_minor=?, note=? WHERE id=?", Clock.iso(), countedMinor, exp, d, note, s)
        CloseResult(exp, countedMinor, d)
    }
    fun sessions() = db.query("SELECT * FROM cash_sessions ORDER BY opened_at DESC LIMIT 60")

    /**
     * Step 1 of the cuadre: "Abrir caja con X". Never required to sell. Sets (or corrects) the opening cash of the current
     * session with an append-only OPENING_FLOAT delta. A session that opened by itself on an earlier day and was never
     * opened/closed by the owner is closed quietly (no count, note 'auto') so today starts clean.
     */
    fun openWith(amountMinor: Long, zone: ZoneId = ZoneId.systemDefault()): String = db.tx {
        require(amountMinor >= 0)
        var s = db.one("SELECT * FROM cash_sessions WHERE closed_at IS NULL")
        if (s != null && s.str("opened_by_user_at") == null && Cuadre.localDate(s.str("opened_at")!!, zone) < Cuadre.today(zone)) {
            val id = s.str("id")!!
            db.exec("UPDATE cash_sessions SET closed_at=?, expected_minor=?, note='auto' WHERE id=?", Clock.iso(), expected(id), id); s = null
        }
        val now = Clock.iso()
        if (s == null) { val id = open(amountMinor); db.exec("UPDATE cash_sessions SET opened_by_user_at=? WHERE id=?", now, id); return@tx id }
        val id = s.str("id")!!; val delta = amountMinor - Cuadre.sumType(entries(id), "OPENING_FLOAT")
        if (delta != 0L) ledger(id, "OPENING_FLOAT", delta, null, "apertura")
        db.exec("UPDATE cash_sessions SET opening_float_minor=?, opened_by_user_at=COALESCE(opened_by_user_at, ?) WHERE id=?", amountMinor, now, id)
        id
    }

    /** Devoluciones (kind REFUND → nota de crédito E34) created in [fromUtc, toUtc), newest first, with the original sale. */
    fun refunds(fromUtc: String, toUtc: String): List<Cuadre.Refund> =
        db.query("""SELECT r.id, r.created_at, rq.encf, o.id oid, o.created_at oat, o.total_minor + o.tip_minor ototal, oq.encf oencf
                    FROM sales r JOIN sales o ON o.id = r.original_sale_id
                    LEFT JOIN e_cf_queue rq ON rq.sale_id = r.id LEFT JOIN e_cf_queue oq ON oq.sale_id = o.id
                    WHERE r.kind='REFUND' AND r.created_at >= ? AND r.created_at < ? AND rq.voided_at IS NULL
                    ORDER BY r.created_at DESC, r.id DESC""", fromUtc, toUtc).map { r ->
            val id = r.str("id")!!
            Cuadre.Refund(id, r.str("created_at")!!, r.str("encf"), r.str("oid")!!, r.str("oat")!!, r.str("oencf"), r.long("ototal") ?: 0,
                db.query("SELECT description, qty_milli, unit, net_minor, itbis_minor FROM sale_lines WHERE sale_id=? ORDER BY line_no", id).map { l ->
                    Cuadre.RefundLine(l.str("description") ?: "", -(l.long("qty_milli") ?: 0), l.str("unit"), -((l.long("net_minor") ?: 0) + (l.long("itbis_minor") ?: 0))) },
                db.query("SELECT method, SUM(amount_minor) a FROM payments WHERE sale_id=? GROUP BY method", id).associate { it.str("method")!! to -(it.long("a") ?: 0) })
        }

    /** Everything the Cuadre de caja screen shows. Call on the DB dispatcher. */
    fun cuadre(zone: ZoneId = ZoneId.systemDefault()): Cuadre.View {
        val today = Cuadre.today(zone)
        val from = today.atStartOfDay(zone).toInstant().toString(); val to = today.plusDays(1).atStartOfDay(zone).toInstant().toString()
        val live = "NOT IN (SELECT id FROM sales WHERE kind='VOID' UNION SELECT original_sale_id FROM sales WHERE kind='VOID' AND original_sale_id IS NOT NULL)"
        val mix = db.query("""SELECT p.method, SUM(p.amount_minor) a FROM payments p JOIN sales s ON s.id=p.sale_id
                              WHERE s.kind='SALE' AND s.created_at >= ? AND s.created_at < ? AND s.id $live GROUP BY p.method""", from, to)
            .associate { it.str("method")!! to it.long("a")!! }
        val tickets = db.scalarLong("SELECT COUNT(*) FROM sales s WHERE kind='SALE' AND s.created_at >= ? AND s.created_at < ? AND s.id $live", from, to)
        val cur = db.one("SELECT * FROM cash_sessions WHERE closed_at IS NULL")
        val lastClosed = db.one("SELECT * FROM cash_sessions WHERE closed_at IS NOT NULL AND counted_minor IS NOT NULL ORDER BY closed_at DESC LIMIT 1")
            ?.takeIf { Cuadre.localDate(it.str("closed_at")!!, zone) == today }
        val closedToday = lastClosed != null && (cur == null || cur.str("opened_by_user_at") == null)
        val s = if (closedToday) lastClosed!! else cur
        val drawer = s?.let { Cuadre.drawer(entries(it.str("id")!!)) } ?: Cuadre.Drawer(0, 0, 0, 0)
        val tipRows = db.query("""SELECT s.tip_minor t, s.total_minor + s.tip_minor g, (SELECT COALESCE(SUM(p.amount_minor),0) FROM payments p WHERE p.sale_id=s.id AND p.method='CASH') c
                                 FROM sales s LEFT JOIN e_cf_queue q ON q.sale_id=s.id WHERE s.kind IN ('SALE','REFUND') AND s.tip_minor <> 0
                                 AND s.created_at >= ? AND s.created_at < ? AND s.id $live AND (s.kind='SALE' OR q.voided_at IS NULL)""", from, to)
        val tip = tipRows.sumOf { it.long("t") ?: 0 }
        val salesTip = db.scalarLong("SELECT COALESCE(SUM(s.tip_minor),0) FROM sales s WHERE s.kind='SALE' AND s.created_at >= ? AND s.created_at < ? AND s.id $live", from, to)
        val tipCash = tipRows.sumOf { Cuadre.tipCash(it.long("t") ?: 0, it.long("g") ?: 0, it.long("c") ?: 0) }
        return Cuadre.View(
            salesTotal = mix.values.sum(), byMethod = mix, tickets = tickets, refunds = refunds(from, to),
            openedByUser = s?.str("opened_by_user_at") != null,
            openedAt = s?.let { it.str("opened_by_user_at") ?: it.str("opened_at") },
            sessionStartedBeforeToday = s?.str("opened_at")?.let { Cuadre.localDate(it, zone) < today } == true,
            drawer = drawer,
            closed = if (closedToday) Cuadre.Closed(s!!.str("closed_at")!!, s.long("expected_minor")!!, s.long("counted_minor")!!) else null,
            tip = tip, tipCash = tipCash, salesTip = salesTip)
    }
    fun entries(session: String) = db.query("SELECT * FROM cash_ledger WHERE session_id=? ORDER BY created_at", session)
}

// ---------------- Stock ----------------
class StockRepo(private val db: Db) {
    fun move(itemId: String, qtyMilli: Long, reason: String, unitCost: Long?, note: String?) {
        require(reason in setOf("PURCHASE", "ADJUSTMENT", "WASTE", "INITIAL")); require(qtyMilli != 0L)
        db.exec("INSERT INTO stock_movements(id,item_id,qty_milli,reason,unit_cost_minor,note,created_at) VALUES(?,?,?,?,?,?,?)", UuidV7.new(), itemId, qtyMilli, reason, unitCost, note, Clock.iso())
    }
    fun onHand(itemId: String) = db.scalarLong("SELECT COALESCE(SUM(qty_milli),0) FROM stock_movements WHERE item_id=?", itemId)
    fun levels() = db.query("SELECT i.id, i.name, i.unit, COALESCE(SUM(m.qty_milli),0) AS qty FROM items i LEFT JOIN stock_movements m ON m.item_id=i.id WHERE i.track_stock=1 AND i.is_active=1 GROUP BY i.id ORDER BY i.name")
    fun history(itemId: String) = db.query("SELECT * FROM stock_movements WHERE item_id=? ORDER BY created_at DESC LIMIT 200", itemId)
}

// ---------------- Analytics ----------------
data class MonthStats(val month: String, val grossMinor: Long, val discountMinor: Long, val refundsMinor: Long, val netMinor: Long, val itbisMinor: Long,
                      val tickets: Long, val avgTicketMinor: Long, val cogsMinor: Long?, val paymentMix: Map<String, Long>, val topItems: List<Triple<String, Long, Long>>)

class AnalyticsRepo(private val db: Db) {
    private val m = "substr(datetime(created_at,'localtime'),1,7)"
    /** Sales deleted inside the correction window (and their VOID mirrors) never count. */
    private val live = "NOT IN (SELECT id FROM sales WHERE kind='VOID' UNION SELECT original_sale_id FROM sales WHERE kind='VOID')"
    fun months(): List<String> = db.query("SELECT DISTINCT $m AS m FROM sales ORDER BY m DESC").map { it.str("m")!! }
    /** Gross = pre-discount sales; Net = gross − discounts − refunds (all pre-ITBIS). */
    fun month(month: String): MonthStats {
        val s = db.one("""SELECT COALESCE(SUM(CASE WHEN kind='SALE' THEN subtotal_minor END),0) g, COALESCE(SUM(CASE WHEN kind='SALE' THEN discount_minor END),0) d,
                 COALESCE(SUM(CASE WHEN kind='REFUND' THEN taxable_minor+exempt_minor END),0) r, COALESCE(SUM(taxable_minor+exempt_minor),0) n,
                 COALESCE(SUM(itbis_minor),0) i, COALESCE(SUM(CASE WHEN kind='SALE' THEN 1 END),0) c, COALESCE(SUM(CASE WHEN kind='SALE' THEN total_minor END),0) tot,
                 SUM(cogs_minor) cogs FROM sales WHERE $m=? AND id $live""", month)!!
        val tickets = s.long("c")!!
        val mix = db.query("SELECT p.method, SUM(p.amount_minor) a FROM payments p JOIN sales s ON s.id=p.sale_id WHERE substr(datetime(s.created_at,'localtime'),1,7)=? AND s.id $live GROUP BY p.method", month)
            .associate { it.str("method")!! to it.long("a")!! }
        val top = db.query("""SELECT l.description d, SUM(l.qty_milli) q, SUM(l.net_minor) n FROM sale_lines l JOIN sales s ON s.id=l.sale_id
                              WHERE substr(datetime(s.created_at,'localtime'),1,7)=? AND s.id $live GROUP BY COALESCE(l.item_id,l.description) ORDER BY n DESC LIMIT 10""", month)
            .map { Triple(it.str("d")!!, it.long("q")!!, it.long("n")!!) }
        return MonthStats(month, s.long("g")!!, s.long("d")!!, s.long("r")!!, s.long("n")!!, s.long("i")!!, tickets,
            if (tickets == 0L) 0 else com.listo.pos.core.Money.divRound(s.long("tot")!!, tickets), s.long("cogs"), mix, top)
    }
    fun salesRows(month: String) = db.query("""SELECT s.created_at, s.kind, q.encf, s.ecf_type, s.buyer_rnc, s.subtotal_minor, s.discount_minor, s.taxable_minor,
          s.exempt_minor, s.itbis_minor, s.total_minor, q.state FROM sales s LEFT JOIN e_cf_queue q ON q.sale_id=s.id WHERE substr(datetime(s.created_at,'localtime'),1,7)=? AND s.id $live ORDER BY s.created_at""", month)
}
