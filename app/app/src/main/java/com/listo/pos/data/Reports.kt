package com.listo.pos.data

import com.listo.pos.core.Money
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A sold product in the report, with what's needed to draw its picture. */
data class TopProduct(val itemId: String?, val name: String, val qtyMilli: Long, val netMinor: Long, val image: String?, val art: String?)

/** One bar of the "ventas en el tiempo" chart. key = local hour ("08"), day ("2026-10-31") or month ("2026-10"). */
data class Bucket(val key: String, val totalMinor: Long, val tickets: Long)

enum class Grain { HOUR, DAY, MONTH }

/**
 * Everything the Reportes screen shows for a period. All money in minor units.
 * totalMinor = what customers paid (ITBIS included, refunds subtracted) — the "Total vendido" hero number.
 */
data class ReportStats(
    val label: String, val fromUtc: String, val toUtc: String,
    val base: MonthStats,                 // same figures as the old monthly report (and its PDF/Excel)
    val totalMinor: Long, val prevTotalMinor: Long, val prevTickets: Long,
    val grain: Grain, val series: List<Bucket>, val hours: List<Long>,  // hours: 24 local-hour totals
    val byCategory: List<Pair<String, Long>>, val top: List<TopProduct>,
    /** Propina legal collected (after returns). Not part of totalMinor: it belongs to the staff, not to sales. */
    val tipMinor: Long = 0,
) {
    val isEmpty get() = base.tickets == 0L && totalMinor == 0L && base.refundsMinor == 0L
    /** % change vs previous period; null when there's nothing to compare with. */
    val changePct: Double? get() = if (prevTotalMinor <= 0L) null else (totalMinor - prevTotalMinor) * 100.0 / prevTotalMinor
}

/** Local-day period helpers: [from, to) as UTC ISO strings, comparable with sales.created_at. */
object Periods {
    fun utc(d: LocalDate, z: ZoneId = ZoneId.systemDefault()): String = d.atStartOfDay(z).toInstant().toString()
    /** Same-length window right before [from, to). If [to] is in the future, both windows are cut at "now" so a half day compares with half a day. */
    fun previous(from: LocalDate, toExcl: LocalDate, now: Instant, z: ZoneId = ZoneId.systemDefault(), byMonth: Boolean = false): Pair<String, String> {
        val f = from.atStartOfDay(z).toInstant(); val t = minOf(toExcl.atStartOfDay(z).toInstant(), now)
        val pf = (if (byMonth) from.minusMonths(1) else from.minusDays(Duration.between(from.atStartOfDay(z), toExcl.atStartOfDay(z)).toDays())).atStartOfDay(z).toInstant()
        val pt = pf.plus(Duration.between(f, maxOf(t, f)))
        return pf.toString() to pt.toString()
    }
}

class ReportRepo(private val db: Db) {
    private val live = "NOT IN (SELECT id FROM sales WHERE kind='VOID' UNION SELECT original_sale_id FROM sales WHERE kind='VOID' AND original_sale_id IS NOT NULL)"
    private val inRange = "s.created_at >= ? AND s.created_at < ? AND s.id $live"

    /** All aggregation happens in SQLite; call from a background dispatcher. */
    fun stats(label: String, fromUtc: String, toUtc: String, prevFromUtc: String, prevToUtc: String, grain: Grain): ReportStats {
        val s = db.one("""SELECT COALESCE(SUM(CASE WHEN kind='SALE' THEN subtotal_minor END),0) g, COALESCE(SUM(CASE WHEN kind='SALE' THEN discount_minor END),0) d,
                 COALESCE(SUM(CASE WHEN kind='REFUND' THEN taxable_minor+exempt_minor END),0) r, COALESCE(SUM(taxable_minor+exempt_minor),0) n,
                 COALESCE(SUM(itbis_minor),0) i, COALESCE(SUM(CASE WHEN kind='SALE' THEN 1 END),0) c, COALESCE(SUM(CASE WHEN kind='SALE' THEN total_minor END),0) tot,
                 COALESCE(SUM(total_minor),0) paid, SUM(cogs_minor) cogs, COALESCE(SUM(tip_minor),0) tip FROM sales s WHERE $inRange""", fromUtc, toUtc)!!
        val prev = db.one("SELECT COALESCE(SUM(total_minor),0) paid, COALESCE(SUM(CASE WHEN kind='SALE' THEN 1 END),0) c FROM sales s WHERE $inRange", prevFromUtc, prevToUtc)!!
        val tickets = s.long("c")!!
        val mix = db.query("SELECT p.method, SUM(p.amount_minor) a FROM payments p JOIN sales s ON s.id=p.sale_id WHERE $inRange GROUP BY p.method ORDER BY a DESC", fromUtc, toUtc)
            .associate { it.str("method")!! to it.long("a")!! }
        val top = topProducts(fromUtc, toUtc, 10)
        val base = MonthStats(label, s.long("g")!!, s.long("d")!!, s.long("r")!!, s.long("n")!!, s.long("i")!!, tickets,
            if (tickets == 0L) 0 else Money.divRound(s.long("tot")!!, tickets), s.long("cogs"), mix, top.map { Triple(it.name, it.qtyMilli, it.netMinor) })
        return ReportStats(label, fromUtc, toUtc, base, s.long("paid")!!, prev.long("paid")!!, prev.long("c")!!, grain,
            series(fromUtc, toUtc, grain), hours(fromUtc, toUtc), byCategory(fromUtc, toUtc), top, s.long("tip")!!)
    }

    fun topProducts(fromUtc: String, toUtc: String, limit: Int): List<TopProduct> =
        db.query("""SELECT l.item_id, MAX(l.description) d, SUM(l.qty_milli) q, SUM(l.net_minor) n, i.image_path, i.art FROM sale_lines l JOIN sales s ON s.id=l.sale_id
                    LEFT JOIN items i ON i.id=l.item_id WHERE $inRange GROUP BY COALESCE(l.item_id,l.description) HAVING SUM(l.net_minor) > 0 ORDER BY n DESC LIMIT $limit""", fromUtc, toUtc)
            .map { TopProduct(it.str("item_id"), it.str("d")!!, it.long("q")!!, it.long("n")!!, it.str("image_path"), it.str("art")) }

    /** Sales per local hour/day/month (only buckets that have sales; the UI fills the gaps). */
    fun series(fromUtc: String, toUtc: String, grain: Grain): List<Bucket> {
        val k = when (grain) { Grain.HOUR -> "strftime('%H',s.created_at,'localtime')"; Grain.DAY -> "date(s.created_at,'localtime')"; Grain.MONTH -> "strftime('%Y-%m',s.created_at,'localtime')" }
        return db.query("SELECT $k k, SUM(s.total_minor) t, SUM(CASE WHEN s.kind='SALE' THEN 1 ELSE 0 END) c FROM sales s WHERE $inRange GROUP BY k ORDER BY k", fromUtc, toUtc)
            .map { Bucket(it.str("k")!!, it.long("t")!!, it.long("c")!!) }
    }

    /** 24 values: what was sold at each local hour of the day (horas pico). */
    fun hours(fromUtc: String, toUtc: String): List<Long> {
        val out = LongArray(24)
        db.query("SELECT CAST(strftime('%H',s.created_at,'localtime') AS INTEGER) h, SUM(s.total_minor) t FROM sales s WHERE $inRange AND s.kind='SALE' GROUP BY h", fromUtc, toUtc)
            .forEach { r -> r.long("h")?.toInt()?.takeIf { it in 0..23 }?.let { out[it] = r.long("t")!! } }
        return out.toList()
    }

    /** Net sales (pre-ITBIS) per folder/category; lines without a category come back with an empty name. */
    fun byCategory(fromUtc: String, toUtc: String): List<Pair<String, Long>> =
        db.query("""SELECT COALESCE(c.name,'') name, SUM(l.net_minor) n FROM sale_lines l JOIN sales s ON s.id=l.sale_id LEFT JOIN items i ON i.id=l.item_id
                    LEFT JOIN categories c ON c.id=i.category_id WHERE $inRange GROUP BY COALESCE(c.id,'') HAVING SUM(l.net_minor) > 0 ORDER BY n DESC""", fromUtc, toUtc)
            .map { it.str("name")!! to it.long("n")!! }

    fun salesRows(fromUtc: String, toUtc: String) = db.query("""SELECT s.created_at, s.kind, q.encf, s.ecf_type, s.buyer_rnc, s.subtotal_minor, s.discount_minor, s.taxable_minor,
          s.exempt_minor, s.itbis_minor, s.total_minor, q.state FROM sales s LEFT JOIN e_cf_queue q ON q.sale_id=s.id WHERE $inRange ORDER BY s.created_at""", fromUtc, toUtc)
}
