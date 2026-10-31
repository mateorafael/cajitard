package com.listo.pos.update

import com.listo.pos.relay.MiniJson
import java.io.InputStream
import java.security.MessageDigest

/** Version manifest published at [UpdateCore.MANIFEST_URL] by scripts/publish-app.sh. */
data class UpdateManifest(
    val versionCode: Int, val versionName: String, val apkUrl: String, val sha256: String,
    val minSupported: Int, val notes: List<String>, val sizeBytes: Long? = null,
)

/** Why a downloaded APK was refused. Never installed in any of these cases. */
class UpdateRejected(val reason: Reason, msg: String) : Exception(msg) {
    enum class Reason { HASH_MISMATCH, SIGNATURE_MISMATCH, NOT_NEWER, BAD_FILE }
}

/** Pure logic for the self-updater (no Android types: unit-tested on the JVM). */
object UpdateCore {
    const val MANIFEST_URL = "https://cajitard-relay.cajitard.workers.dev/app/latest.json"
    const val INTERVAL_MS = 6L * 60 * 60 * 1000
    private val HEX64 = Regex("^[0-9a-f]{64}$")

    /** Strict parse: https URL, 64-hex sha256, positive versionCode. Returns null for anything malformed. */
    fun parse(json: String): UpdateManifest? = runCatching {
        val m = MiniJson.parse(json) as Map<*, *>
        val code = (m["versionCode"] as Number).toInt()
        val name = m["versionName"] as String
        val url = m["apkUrl"] as String
        val sha = (m["sha256"] as String).lowercase()
        val min = (m["minSupported"] as? Number)?.toInt() ?: 0
        val notes = when (val n = m["notes"]) { is List<*> -> n.filterIsInstance<String>(); is String -> listOf(n); else -> emptyList() }
        require(code > 0 && name.isNotBlank() && url.startsWith("https://") && HEX64.matches(sha))
        UpdateManifest(code, name, url, sha, min, notes.map { it.trim() }.filter { it.isNotEmpty() }, (m["sizeBytes"] as? Number)?.toLong())
    }.getOrNull()

    fun isNewer(m: UpdateManifest, currentCode: Int): Boolean = m.versionCode > currentCode
    /** The installed version is below the oldest supported one (the banner can't be dismissed). */
    fun isRequired(m: UpdateManifest, currentCode: Int): Boolean = isNewer(m, currentCode) && currentCode < m.minSupported

    /** At most one automatic check per [INTERVAL_MS]; a clock that went backwards also allows a check. */
    fun shouldCheck(now: Long, lastCheck: Long?, force: Boolean = false): Boolean =
        force || lastCheck == null || now < lastCheck || now - lastCheck >= INTERVAL_MS

    fun sha256Hex(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256"); val buf = ByteArray(64 * 1024)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
    fun sha256Hex(bytes: ByteArray): String = sha256Hex(bytes.inputStream())

    fun requireHash(actual: String, expected: String) {
        if (!actual.equals(expected, ignoreCase = true)) throw UpdateRejected(UpdateRejected.Reason.HASH_MISMATCH, "sha256 $actual != $expected")
    }

    /**
     * Signer rule (SHA-256 hex of DER certs): the APK's current signer must be the installed app's current signer,
     * or the APK must carry a rotation lineage that contains the installed signer (forward rotation only).
     * An APK signed with an OLDER key from our own lineage (e.g. the v8 debug key) is refused. Empty sets never match.
     */
    fun requireSameSigner(installedCurrent: Set<String>, apkCurrent: Set<String>, apkLineage: Set<String> = emptySet()) {
        val ic = installedCurrent.map { it.lowercase() }.toSet(); val ac = apkCurrent.map { it.lowercase() }.toSet()
        val al = apkLineage.map { it.lowercase() }.toSet()
        val ok = ic.isNotEmpty() && ac.isNotEmpty() && (ac == ic || (ac.size == 1 && ic.all { it in al }))
        if (!ok) throw UpdateRejected(UpdateRejected.Reason.SIGNATURE_MISMATCH, "signer mismatch")
    }

    fun requireNewer(apkVersionCode: Long, currentCode: Int) {
        if (apkVersionCode <= currentCode) throw UpdateRejected(UpdateRejected.Reason.NOT_NEWER, "apk $apkVersionCode <= $currentCode")
    }
}
