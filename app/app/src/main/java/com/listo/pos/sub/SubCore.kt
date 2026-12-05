package com.listo.pos.sub

import com.listo.pos.relay.MiniJson

/** Subscription view as the relay returns it (POST /sub/v1/status). All times are epoch ms. */
data class SubView(
    val rnc: String?, val name: String?,
    val state: String,                 // free | active | none | past_due | expired
    val periodEnd: Long?, val graceEnds: Long?, val cancelAtPeriodEnd: Boolean, val interval: String?,
    val enforce: Boolean, val paymentsAvailable: Boolean, val canManage: Boolean,
    val graceDays: Int, val offlineDays: Int,
    val monthlyCents: Long, val annualCents: Long, val currency: String,
    /** "RNC para crédito fiscal" saved at the relay (null = factura de consumo). */
    val buyerRnc: String? = null,
    /** The relay issues an e-CF (Factura e-CF) for each charge. */
    val ecfAvailable: Boolean = false,
) {
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun parse(json: String): SubView? = runCatching {
            val m = MiniJson.parse(json) as Map<String, Any?>
            val prices = m["prices"] as? Map<String, Any?> ?: emptyMap()
            fun cents(k: String) = ((prices[k] as? Map<String, Any?>)?.get("amount_cents") as? Number)?.toLong() ?: 0L
            SubView(m["rnc"] as? String, m["name"] as? String, m["state"] as String,
                (m["period_end"] as? Number)?.toLong(), (m["grace_ends"] as? Number)?.toLong(), m["cancel_at_period_end"] == true, m["interval"] as? String,
                m["enforce"] == true, m["payments_available"] == true, m["can_manage"] == true,
                (m["grace_days"] as? Number)?.toInt() ?: 5, (m["offline_days"] as? Number)?.toInt() ?: 7,
                cents("monthly"), cents("annual"), (prices["currency"] as? String) ?: "dop", m["buyer_rnc"] as? String, m["ecf_available"] == true)
        }.getOrNull()
    }
}

/** What the sales screen must do right now. */
data class Gate(
    val blocked: Boolean = false,
    /** Red banner with a countdown (the 5-day unpaid grace). */
    val warn: Boolean = false,
    /** Unpaid vs "could not verify" (the 7-day offline tolerance): two separate rules, two separate messages. */
    val reason: Reason = Reason.NONE,
    val remainingMs: Long = 0,
) { enum class Reason { NONE, UNPAID, OFFLINE } }

/**
 * The only rules for locking. Pure, so it is unit-tested without Android.
 *  - never checked, or enforcement OFF at the relay            -> open, no banner
 *  - free forever                                              -> open
 *  - unpaid: [SubView.state] != active/free or period over     -> red warning until graceEnds (relay config, default 5 days), then NEW sales blocked
 *  - offline: last successful check older than offlineDays     -> NEW sales blocked with a "connect to verify" message (separate from unpaid)
 * Only new sales are ever gated. Data, reports, cuadre, devoluciones and supplier e-CF reception never call this.
 * [maxSeenMs] is the latest clock reading ever stored, so setting the phone clock back does not extend any grace.
 */
object SubCore {
    const val DAY = 86_400_000L
    const val HOUR = 3_600_000L

    fun access(v: SubView, now: Long): String = when {
        v.state == "free" -> "ok"
        v.state == "active" && v.periodEnd != null && now < v.periodEnd -> "ok"
        v.graceEnds != null && now < v.graceEnds -> "warn"
        else -> "blocked"
    }

    fun gate(v: SubView?, lastOkMs: Long?, maxSeenMs: Long, nowRaw: Long): Gate {
        if (v == null || lastOkMs == null || !v.enforce) return Gate()
        val now = maxOf(nowRaw, maxSeenMs)
        val a = access(v, now)
        if (a == "blocked") return Gate(blocked = true, reason = Gate.Reason.UNPAID)
        if (v.state != "free" && now - lastOkMs > v.offlineDays * DAY) return Gate(blocked = true, reason = Gate.Reason.OFFLINE)
        if (a == "warn") return Gate(warn = true, reason = Gate.Reason.UNPAID, remainingMs = (v.graceEnds!! - now).coerceAtLeast(0))
        return Gate()
    }

    /** "5 días", "1 día", "7 horas", "menos de 1 hora" from the remaining ms (the banner countdown). */
    fun countdown(ms: Long): Pair<Long, String> {
        val days = (ms + DAY - 1) / DAY
        return when {
            ms >= DAY -> days to "d"
            ms >= HOUR -> ((ms + HOUR - 1) / HOUR) to "h"
            else -> 0L to "lt1h"
        }
    }
}
