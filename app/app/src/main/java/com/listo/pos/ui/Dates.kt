package com.listo.pos.ui

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Dominican Republic time (UTC-4, no DST). Every sale date shown on screen uses this, not the raw UTC ISO string. */
object DrTime {
    val zone: ZoneId = ZoneId.of("America/Santo_Domingo")
    private val listFmt = DateTimeFormatter.ofPattern("dd/MM/yy HH:mm")
    private val receiptFmt = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm")
    fun local(iso: String): String = runCatching { listFmt.format(Instant.parse(iso).atZone(zone)) }.getOrDefault(iso)
    fun receipt(iso: String): String = runCatching { receiptFmt.format(Instant.parse(iso).atZone(zone)) }.getOrDefault(iso)
}

fun localTime(iso: String): String = DrTime.local(iso)
