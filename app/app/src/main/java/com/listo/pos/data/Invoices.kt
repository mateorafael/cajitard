package com.listo.pos.data

import com.listo.pos.core.Money
import java.time.*

/** Status buckets shown to the owner (plain words), mapped from e_cf_queue.state. */
enum class InvStatus(val states: List<String?>) {
    ACCEPTED(listOf("ACCEPTED", "ACCEPTED_CONDITIONAL")),
    PENDING(listOf("BUILT", "SIGNED", "SUBMITTING", "SUBMITTED", "FAILED_RETRYABLE")),
    REJECTED(listOf("REJECTED", "DEAD")),
    NOT_SETUP(listOf("PENDING_SETUP", null)),
    VOIDED(listOf("VOIDED"));   // deleted inside the correction window (never reached the DGII)
    companion object { fun of(state: String?) = entries.first { state in it.states } }
}

data class InvFilter(
    val fromUtc: String, val toUtc: String,           // [from, to) ISO-8601 UTC, same format family as created_at
    val status: InvStatus? = null, val types: Set<Int> = emptySet(), val search: String = "",
)

data class InvRow(val saleId: String, val encf: String?, val createdAt: String, val type: Int, val kind: String, val buyerRnc: String?, val buyerName: String?,
                  val totalMinor: Long, val itbisMinor: Long, val state: String?, val holdUntil: String? = null) { val status get() = InvStatus.of(state) }

/** All amounts are sums of sale_lines (net + itbis), so they reconcile exactly with the invoices. Credit notes are reported apart, as positive amounts. */
data class InvSummary(val count: Long, val soldMinor: Long, val itbis18Minor: Long, val itbis16Minor: Long, val exemptMinor: Long,
                      val taxed18Minor: Long, val taxed16Minor: Long, val creditNotesMinor: Long, val creditNotesCount: Long) {
    val itbisMinor get() = itbis18Minor + itbis16Minor
}

object InvRange {
    private fun iso(z: ZonedDateTime) = z.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().toString().let { s ->
        val base = if (s.length == 16) "$s:00" else s.take(19); "$base.000Z" }
    fun days(from: LocalDate, toInclusive: LocalDate, zone: ZoneId = ZoneId.systemDefault()) = iso(from.atStartOfDay(zone)) to iso(toInclusive.plusDays(1).atStartOfDay(zone))
    fun today(now: LocalDate) = days(now, now)
    fun thisWeek(now: LocalDate) = days(now.with(DayOfWeek.MONDAY), now)
    fun thisMonth(now: LocalDate) = days(now.withDayOfMonth(1), now)
    fun lastMonth(now: LocalDate) = now.minusMonths(1).let { days(it.withDayOfMonth(1), it.withDayOfMonth(it.lengthOfMonth())) }
}

class InvoiceRepo(private val db: Db) {
    /** WHERE clause on s (sales) + q (queue); [withStatus]=false lets status-chip counts ignore the status filter. */
    private fun where(f: InvFilter, withStatus: Boolean = true): Pair<String, List<Any?>> {
        val w = mutableListOf("s.kind <> 'VOID'", "s.created_at >= ?", "s.created_at < ?"); val a = mutableListOf<Any?>(f.fromUtc, f.toUtc)
        if (f.types.isNotEmpty()) { w += "s.ecf_type IN (${f.types.joinToString(",") { "?" }})"; a.addAll(f.types) }
        if (withStatus && f.status != null) {
            val st = f.status.states.filterNotNull()
            val parts = mutableListOf<String>()
            if (st.isNotEmpty()) { parts += "$stExpr IN (${st.joinToString(",") { "?" }})"; a.addAll(st) }
            if (null in f.status.states) parts += "$stExpr IS NULL"
            w += "(" + parts.joinToString(" OR ") + ")"
        }
        val qs = f.search.trim()
        if (qs.isNotEmpty()) {
            val amt = Money.parseMinor(qs)
            val p = mutableListOf("q.encf LIKE ?", "s.buyer_rnc LIKE ?", "s.buyer_name LIKE ?"); a.addAll(listOf("%${qs.uppercase()}%", "%${qs.filter { it.isDigit() }.ifEmpty { qs }}%", "%$qs%"))
            if (amt != null && qs.any { it.isDigit() }) { p += "ABS(s.total_minor + s.tip_minor) = ?"; a += amt }
            w += "(" + p.joinToString(" OR ") + ")"
        }
        return w.joinToString(" AND ") to a
    }
    private val from = "FROM sales s LEFT JOIN e_cf_queue q ON q.sale_id = s.id"
    /** Queue state as the owner sees it: a sale deleted in its window shows as VOIDED. */
    private val stExpr = "(CASE WHEN q.voided_at IS NOT NULL THEN 'VOIDED' ELSE q.state END)"

    fun page(f: InvFilter, limit: Int = 60, offset: Int = 0): List<InvRow> {
        val (w, a) = where(f)
        return db.query("""SELECT s.id, q.encf, s.created_at, s.ecf_type, s.kind, s.buyer_rnc, s.buyer_name, s.total_minor + s.tip_minor total_minor, s.itbis_minor, $stExpr state, q.hold_until
                           $from WHERE $w ORDER BY s.created_at DESC, s.id DESC LIMIT ? OFFSET ?""", *(a + limit + offset).toTypedArray())
            .map { InvRow(it.str("id")!!, it.str("encf"), it.str("created_at")!!, it.int("ecf_type")!!, it.str("kind")!!, it.str("buyer_rnc"), it.str("buyer_name"),
                it.long("total_minor")!!, it.long("itbis_minor")!!, it.str("state"), it.str("hold_until")) }
    }

    fun summary(f: InvFilter): InvSummary {
        val (w, a) = where(f)
        val r = db.one("""SELECT COUNT(DISTINCT s.id) n,
              COALESCE(SUM(CASE WHEN s.kind='SALE' THEN l.net_minor + l.itbis_minor END),0) sold,
              COALESCE(SUM(CASE WHEN s.kind='SALE' AND l.tax_class='ITBIS_STANDARD' THEN l.itbis_minor END),0) i18,
              COALESCE(SUM(CASE WHEN s.kind='SALE' AND l.tax_class='ITBIS_REDUCED' THEN l.itbis_minor END),0) i16,
              COALESCE(SUM(CASE WHEN s.kind='SALE' AND l.tax_class='ITBIS_STANDARD' THEN l.net_minor END),0) t18,
              COALESCE(SUM(CASE WHEN s.kind='SALE' AND l.tax_class='ITBIS_REDUCED' THEN l.net_minor END),0) t16,
              COALESCE(SUM(CASE WHEN s.kind='SALE' AND l.tax_class='ITBIS_EXEMPT' THEN l.net_minor END),0) ex,
              COALESCE(-SUM(CASE WHEN s.kind<>'SALE' THEN l.net_minor + l.itbis_minor END),0) cn,
              COUNT(DISTINCT CASE WHEN s.kind<>'SALE' THEN s.id END) cnn
            $from JOIN sale_lines l ON l.sale_id = s.id WHERE $w AND q.voided_at IS NULL""", *a.toTypedArray())!!
        return InvSummary(r.long("n")!!, r.long("sold")!!, r.long("i18")!!, r.long("i16")!!, r.long("ex")!!, r.long("t18")!!, r.long("t16")!!, r.long("cn")!!, r.long("cnn")!!)
    }

    /** Counts per status chip, honoring every other filter. */
    fun statusCounts(f: InvFilter): Map<InvStatus?, Long> {
        val (w, a) = where(f, withStatus = false)
        val by = db.query("SELECT $stExpr st, COUNT(*) n $from WHERE $w GROUP BY 1", *a.toTypedArray())
            .groupBy({ InvStatus.of(it.str("st")) }, { it.long("n")!! }).mapValues { it.value.sum() }
        return InvStatus.entries.associateWith { by[it] ?: 0L } + (null to by.values.sum())
    }

    /** One row per invoice with the per-rate split a contador needs (606/607-style columns). Lines are summed, so columns add up exactly. */
    fun exportRows(f: InvFilter): List<Row> {
        val (w, a) = where(f)
        return db.query("""SELECT q.encf, s.ecf_type, s.kind, s.created_at, s.buyer_rnc, s.buyer_name, $stExpr state, oq.encf ref_encf,
              SUM(CASE WHEN l.tax_class='ITBIS_STANDARD' THEN l.net_minor ELSE 0 END) t18, SUM(CASE WHEN l.tax_class='ITBIS_STANDARD' THEN l.itbis_minor ELSE 0 END) i18,
              SUM(CASE WHEN l.tax_class='ITBIS_REDUCED' THEN l.net_minor ELSE 0 END) t16, SUM(CASE WHEN l.tax_class='ITBIS_REDUCED' THEN l.itbis_minor ELSE 0 END) i16,
              SUM(CASE WHEN l.tax_class='ITBIS_EXEMPT' THEN l.net_minor ELSE 0 END) ex, SUM(l.itbis_minor) itbis, SUM(l.net_minor + l.itbis_minor) total
            $from JOIN sale_lines l ON l.sale_id = s.id LEFT JOIN e_cf_queue oq ON oq.sale_id = s.original_sale_id
            WHERE $w AND q.voided_at IS NULL GROUP BY s.id ORDER BY s.created_at, s.id""", *a.toTypedArray())
    }

    fun detail(saleId: String): InvDetail? {
        val s = db.one("SELECT s.*, q.id qid, q.encf, $stExpr state, q.hold_until, q.delivered_at, q.void_mode, q.qr_url, q.security_code, q.last_error, q.attempts, q.signed_at, q.created_at q_created, q.updated_at q_updated, q.track_id $from WHERE s.id=?", saleId) ?: return null
        val lines = db.query("SELECT * FROM sale_lines WHERE sale_id=? ORDER BY line_no", saleId)
        val hist = mutableListOf<Pair<String, String>>()
        hist += s.str("created_at")!! to "created"
        s.str("signed_at")?.let { hist += it to "signed" }
        s.str("qid")?.let { q -> db.query("SELECT operation, http_status, error, started_at FROM e_cf_attempts WHERE queue_id=? ORDER BY started_at", q).forEach {
            hist += it.str("started_at")!! to ("att_" + it.str("operation") + "|" + (it.str("error") ?: it.str("http_status") ?: "")) } }
        s.str("q_updated")?.let { hist += it to ("state_" + s.str("state")) }
        return InvDetail(s, lines, hist.sortedBy { it.first })
    }
}

data class InvDetail(val sale: Row, val lines: List<Row>, val history: List<Pair<String, String>>) {
    val state get() = sale.str("state")
    val canRetry get() = state == "FAILED_RETRYABLE" || state in setOf("PENDING_SETUP", "BUILT", "SIGNED")
    val holdUntil get() = sale.str("hold_until")
    /** Edit / delete allowed: an unsent sale (see SalesRepo.correctable for the authoritative check). */
    val canCorrect get() = sale.str("kind") == "SALE" && (sale.int("attempts") ?: 0) == 0 && state in SendHold.UNSENT
    val delivered get() = sale.str("delivered_at") != null && sale.str("encf") != null
}

/** "Editar": rebuilds a cart from a saved sale so the corrected sale charges the same per line (discounts are folded into the price).
 *  The price is the pre-ITBIS net: the sale-level ITBIS toggle adds the tax back on top. */
object EditCart {
    fun fromLines(lines: List<Row>): List<com.listo.pos.core.CartLine> = lines.map { l ->
        val qty = l.long("qty_milli")!!; val net = l.long("net_minor")!!
        // Folding the discount into the unit price can be a cent off (e.g. 3 × 33.33 − 10%): then keep the price and carry the exact discount.
        val folded = Money.divRound(net * 1000, qty); val unit = l.long("unit_price_minor") ?: folded; val gross = l.long("gross_minor") ?: net
        val foldOk = Money.extend(qty, folded) == net || Money.extend(qty, unit) != gross || gross < net
        com.listo.pos.core.CartLine(com.listo.pos.core.UuidV7.new(), l.str("item_id"), l.str("description") ?: "", l.str("unit") ?: "UND", qty,
            if (foldOk) folded else unit, com.listo.pos.core.TaxClass.valueOf(l.str("tax_class")!!), l.int("tax_rate_bp") ?: 0,
            discount = if (foldOk) null else com.listo.pos.core.Discount.Amount(gross - net),
            unitCostMinor = l.long("unit_cost_minor"), isOpenAmount = l.long("is_open_amount") == 1L, priceIncludesTax = false)
    }
}
