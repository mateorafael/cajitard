package com.listo.pos.sub

import com.listo.pos.data.SettingsRepo

/** Persisted subscription state (app_settings). Never blocks anything by itself: [SubCore.gate] decides. */
class SubStore(private val s: SettingsRepo) {
    data class Snap(val view: SubView?, val lastOkMs: Long?, val maxSeenMs: Long, val lastTryMs: Long?)
    fun load(): Snap = Snap(s.get("sub.view")?.let(SubView::parse), s.get("sub.lastOk")?.toLongOrNull(), s.get("sub.maxSeen")?.toLongOrNull() ?: 0L, s.get("sub.lastTry")?.toLongOrNull())
    /** Success: remember the answer and when we got it. */
    fun saveOk(json: String, now: Long) { s.set("sub.view", json); s.set("sub.lastOk", now.toString()); s.set("sub.lastTry", now.toString()); touch(now) }
    fun saveTry(now: Long) { s.set("sub.lastTry", now.toString()); touch(now) }
    /** Highest clock reading ever seen: a clock set back cannot stretch the grace periods. */
    fun touch(now: Long) { val m = s.get("sub.maxSeen")?.toLongOrNull() ?: 0L; if (now > m) s.set("sub.maxSeen", now.toString()) }
    /** RNC/name typed by the owner when the DGII setup has none yet. */
    fun manualRnc(): Pair<String?, String?> = s.get("sub.rnc") to s.get("sub.name")
    fun saveManual(rnc: String, name: String) { s.set("sub.rnc", rnc); s.set("sub.name", name) }
    fun needsCheck(now: Long, snap: Snap, force: Boolean): Boolean =
        force || snap.lastTryMs == null || snap.lastOkMs == null ||
            (now - snap.lastOkMs > DAY_MS && now - snap.lastTryMs > RETRY_MS) || now < snap.lastOkMs   // daily; after a failure retry every 30 min; clock moved back
    companion object { const val DAY_MS = 86_400_000L; const val RETRY_MS = 30 * 60_000L }
}
