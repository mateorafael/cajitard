package com.listo.pos

import com.listo.pos.update.UpdateCore
import com.listo.pos.update.UpdateManifest
import com.listo.pos.update.UpdateRejected
import org.junit.Assert.*
import org.junit.Test

/** Pure JVM tests for the self-updater rules. */
class UpdateCoreTest {
    private val sha = "a".repeat(64)
    private fun json(code: Any = 9, url: String = "https://cajitard-relay.cajitard.workers.dev/app/CajitaRD-0.7.0.apk", h: String = sha, extra: String = "") =
        """{"versionCode":$code,"versionName":"0.7.0","apkUrl":"$url","sha256":"$h","minSupported":8,"notes":["Actualizaciones automáticas","Respaldo"]$extra}"""

    @Test fun parses_valid_manifest() {
        val m = UpdateCore.parse(json(extra = ""","sizeBytes":9630571"""))!!
        assertEquals(9, m.versionCode); assertEquals("0.7.0", m.versionName); assertEquals(8, m.minSupported)
        assertEquals(listOf("Actualizaciones automáticas", "Respaldo"), m.notes); assertEquals(9630571L, m.sizeBytes)
        assertEquals("abc", UpdateCore.parse(json(h = "ABCDEF".repeat(10) + "ABCD"))!!.sha256.take(3))   // normalised to lowercase
    }

    @Test fun rejects_malformed_manifests() {
        assertNull(UpdateCore.parse("not json")); assertNull(UpdateCore.parse("{}")); assertNull(UpdateCore.parse(""))
        assertNull(UpdateCore.parse(json(url = "http://insecure.example/a.apk")))          // https only
        assertNull(UpdateCore.parse(json(h = "1234")))                                     // not a sha256
        assertNull(UpdateCore.parse(json(code = 0))); assertNull(UpdateCore.parse(json(code = "\"9\"")))
        assertEquals(listOf("Una sola nota"), UpdateCore.parse(json().replace("""["Actualizaciones automáticas","Respaldo"]""", "\"Una sola nota\""))!!.notes)
    }

    @Test fun version_comparison() {
        val m = UpdateManifest(9, "0.7.0", "https://x/a.apk", sha, minSupported = 8, notes = emptyList())
        assertTrue(UpdateCore.isNewer(m, 8)); assertFalse(UpdateCore.isNewer(m, 9)); assertFalse(UpdateCore.isNewer(m, 10))
        assertFalse(UpdateCore.isRequired(m, 8)); assertTrue(UpdateCore.isRequired(m, 7)); assertFalse(UpdateCore.isRequired(m.copy(minSupported = 99), 9))
    }

    @Test fun throttles_to_six_hours() {
        val h = 3_600_000L; val t0 = 1_000_000_000_000L
        assertTrue(UpdateCore.shouldCheck(t0, null))
        assertFalse(UpdateCore.shouldCheck(t0 + 1, t0)); assertFalse(UpdateCore.shouldCheck(t0 + 6 * h - 1, t0))
        assertTrue(UpdateCore.shouldCheck(t0 + 6 * h, t0)); assertTrue(UpdateCore.shouldCheck(t0 + 1, t0, force = true))
        assertTrue(UpdateCore.shouldCheck(t0 - h, t0))   // clock moved backwards
    }

    @Test fun hash_mismatch_is_rejected() {
        val data = "apk bytes".toByteArray(); val good = UpdateCore.sha256Hex(data)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", UpdateCore.sha256Hex(ByteArray(0)))
        UpdateCore.requireHash(good, good.uppercase())
        val e = assertThrows(UpdateRejected::class.java) { UpdateCore.requireHash(good, UpdateCore.sha256Hex("tampered".toByteArray())) }
        assertEquals(UpdateRejected.Reason.HASH_MISMATCH, e.reason)
    }

    @Test fun signer_rules() {
        val rel = "11".repeat(32); val dbg = "22".repeat(32); val evil = "33".repeat(32)
        UpdateCore.requireSameSigner(setOf(rel), setOf(rel), setOf(dbg, rel))                       // same key
        UpdateCore.requireSameSigner(setOf(dbg), setOf(rel), setOf(dbg, rel))                       // forward rotation debug -> release
        fun rejected(block: () -> Unit) = assertEquals(UpdateRejected.Reason.SIGNATURE_MISMATCH, assertThrows(UpdateRejected::class.java) { block() }.reason)
        rejected { UpdateCore.requireSameSigner(setOf(rel), setOf(evil), setOf(evil)) }               // someone else's key
        rejected { UpdateCore.requireSameSigner(setOf(rel), setOf(dbg), setOf(dbg)) }                 // older key from our own lineage
        rejected { UpdateCore.requireSameSigner(setOf(rel), emptySet()) }; rejected { UpdateCore.requireSameSigner(emptySet(), setOf(rel)) }
    }

    @Test fun downgrade_is_rejected() {
        UpdateCore.requireNewer(9, 8)
        assertEquals(UpdateRejected.Reason.NOT_NEWER, assertThrows(UpdateRejected::class.java) { UpdateCore.requireNewer(8, 8) }.reason)
    }
}
