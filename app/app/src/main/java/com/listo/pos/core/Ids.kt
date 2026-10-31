package com.listo.pos.core

import java.security.SecureRandom
import java.time.Instant

/** RFC 9562 UUIDv7: 48-bit unix ms + version + random. Time-ordered, safe as idempotency key. */
object UuidV7 {
    private val rnd = SecureRandom()
    fun new(nowMs: Long = System.currentTimeMillis()): String {
        val b = ByteArray(16); rnd.nextBytes(b)
        for (i in 0 until 6) b[i] = (nowMs ushr (40 - 8 * i)).toByte()
        b[6] = ((b[6].toInt() and 0x0F) or 0x70).toByte()
        b[8] = ((b[8].toInt() and 0x3F) or 0x80).toByte()
        val h = b.joinToString("") { "%02x".format(it) }
        return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20)}"
    }
}

object Clock {
    @Volatile var nowMs: () -> Long = { System.currentTimeMillis() }
    fun iso(): String = Instant.ofEpochMilli(nowMs()).toString()
}
