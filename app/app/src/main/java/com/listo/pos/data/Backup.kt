package com.listo.pos.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * "Respaldo": the whole business database (products, tipos, ventas, facturas, caja, ajustes) as ONE file the owner
 * saves in Descargas and restores after reinstalling. Secrets kept in the Android Keystore (the e-CF certificate,
 * relay token) are tied to this install and are NOT in the file: they are re-entered after a restore.
 */
object Backup {
    private val MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    const val MIME = "application/octet-stream"
    fun suggestedName(stamp: String) = "CajitaRD-respaldo-$stamp.cajita"

    /** Writes a consistent copy (WAL checkpointed first). Call on the serial DB dispatcher. */
    fun export(db: AndroidDb, out: OutputStream) {
        db.sql.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        File(db.sql.path).inputStream().use { it.copyTo(out) }
        out.flush()
    }

    sealed interface Check { object Ok : Check; object NotABackup : Check; object TooNew : Check }

    /** Validates a candidate file: SQLite header, CajitaRD tables, schema not newer than this app. */
    fun check(f: File, maxVersion: Int): Check {
        val head = ByteArray(16); val n = f.inputStream().use { it.read(head) }
        if (n != 16 || !head.contentEquals(MAGIC)) return Check.NotABackup
        return runCatching {
            SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).use { d ->
                val tables = d.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
                val v = d.rawQuery("PRAGMA user_version", null).use { c -> c.moveToFirst(); c.getInt(0) }
                when { !tables.containsAll(listOf("sales", "items", "app_settings")) -> Check.NotABackup; v > maxVersion -> Check.TooNew; else -> Check.Ok }
            }
        }.getOrDefault(Check.NotABackup)
    }

    /** Copies [input] to a temp file, validates it, then swaps it in for the live DB (closed first). */
    fun restore(ctx: Context, input: InputStream, maxVersion: Int, closeLive: () -> Unit): Check {
        val tmp = File(ctx.cacheDir, "restore.tmp"); tmp.delete()
        input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        val c = check(tmp, maxVersion); if (c != Check.Ok) { tmp.delete(); return c }
        closeLive()
        val live = ctx.getDatabasePath("listo.db")
        listOf("-wal", "-shm", "-journal").forEach { File(live.path + it).delete() }
        tmp.copyTo(live, overwrite = true); tmp.delete()
        return Check.Ok
    }
}
