package com.listo.pos.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest

/** Android glue for the self-updater: HTTPS fetch, download to app cache, SHA-256 + signer checks, system installer. */
object Updater {
    private fun open(url: String, timeoutMs: Int): HttpURLConnection {
        require(url.startsWith("https://")) { "https only" }
        return (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs; readTimeout = timeoutMs; instanceFollowRedirects = true
            setRequestProperty("Cache-Control", "no-cache"); setRequestProperty("User-Agent", "CajitaRD-Updater")
        }
    }

    /** Fetches the manifest text; null on ANY problem (offline, timeout, HTTP error): the caller stays silent. */
    fun fetchText(url: String = UpdateCore.MANIFEST_URL): String? = runCatching {
        val c = open("$url?t=${System.currentTimeMillis() / 60000}", 8000)
        try { if (c.responseCode != 200) null else c.inputStream.bufferedReader().use { it.readText().take(64 * 1024) } } finally { c.disconnect() }
    }.getOrNull()

    fun dir(ctx: Context) = File(ctx.cacheDir, "updates").apply { mkdirs() }

    /** Downloads, then verifies hash, signer and version. Rejected files are deleted, never installed. */
    fun download(ctx: Context, m: UpdateManifest, onProgress: (Int) -> Unit): File {
        val d = dir(ctx); d.listFiles()?.forEach { it.delete() }   // keep only one update file around
        val out = File(d, "CajitaRD-${m.versionName.replace(Regex("[^0-9A-Za-z._-]"), "")}.apk"); val part = File(d, out.name + ".part")
        val c = open(m.apkUrl, 20000)
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: m.sizeBytes ?: -1L
            val md = MessageDigest.getInstance("SHA-256")
            DigestInputStream(c.inputStream, md).use { inp -> part.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var got = 0L; var last = -1
                while (true) { val n = inp.read(buf); if (n < 0) break; o.write(buf, 0, n); got += n
                    if (total > 0) { val p = (got * 100 / total).toInt().coerceIn(0, 100); if (p != last) { last = p; onProgress(p) } } }
            } }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            try {
                UpdateCore.requireHash(hex, m.sha256)
                val info = archiveInfo(ctx, part) ?: throw UpdateRejected(UpdateRejected.Reason.BAD_FILE, "not an apk")
                if (info.packageName != ctx.packageName) throw UpdateRejected(UpdateRejected.Reason.BAD_FILE, "other package")
                @Suppress("DEPRECATION") val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
                UpdateCore.requireNewer(code, installedCode(ctx))
                val mine = certs(installedInfo(ctx)); val theirs = certs(info)
                UpdateCore.requireSameSigner(mine.first, theirs.first, theirs.second)
            } catch (e: Exception) { part.delete(); throw e }
            if (!part.renameTo(out)) throw java.io.IOException("rename")
            return out
        } finally { c.disconnect() }
    }

    private val sigFlags: Int get() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    fun installedCode(ctx: Context): Int = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    private fun installedInfo(ctx: Context): PackageInfo = ctx.packageManager.getPackageInfo(ctx.packageName, sigFlags)
    private fun archiveInfo(ctx: Context, f: File): PackageInfo? = ctx.packageManager.getPackageArchiveInfo(f.absolutePath, sigFlags)

    /** (current signers, full rotation lineage) as SHA-256 hex of the DER certificates. */
    @Suppress("DEPRECATION")
    private fun certs(p: PackageInfo): Pair<Set<String>, Set<String>> {
        fun h(b: ByteArray) = UpdateCore.sha256Hex(b)
        if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.let { si ->
            return if (si.hasMultipleSigners()) si.apkContentsSigners.map { h(it.toByteArray()) }.toSet().let { it to it }
            else si.signingCertificateHistory.map { h(it.toByteArray()) }.let { setOf(it.last()) to it.toSet() }
        }
        val s = p.signatures.orEmpty().map { h(it.toByteArray()) }.toSet(); return s to s
    }

    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    /** Opens Android's "Instalar apps desconocidas" page for CajitaRD. */
    fun permissionIntent(ctx: Context) = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Hands the verified APK to the system installer (the user confirms; Android re-checks the signature). */
    fun installIntent(ctx: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
