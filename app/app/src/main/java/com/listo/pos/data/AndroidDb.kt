package com.listo.pos.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Looper
import android.util.Log

/**
 * Schema is created/upgraded INSIDE SQLiteOpenHelper.onCreate/onUpgrade, with the helper version = latest migration.
 * (Previous bug: helper version was hard-coded to 1 with an empty onCreate; the helper stamped user_version=1 on first open,
 * so a separate migrate() pass saw version 1, skipped 001_init and ran 002 against an empty DB → "no such table: e_cf_queue".)
 * Must be opened off the main thread (Graph is built on Dispatchers.IO).
 */
class AndroidDb(private val ctx: Context) : Db {
    private val scripts: List<Pair<Int, String>> by lazy {
        Migrations.plan(ctx.assets.list("migrations").orEmpty().map { f -> f to ctx.assets.open("migrations/$f").bufferedReader().use { it.readText() } })
    }
    private val helper by lazy {
        object : SQLiteOpenHelper(ctx, "listo.db", null, scripts.size) {
            override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true); db.enableWriteAheadLogging() }
            override fun onCreate(db: SQLiteDatabase) = Migrations.apply(0, scripts) { db.execSQL(it) }
            override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
                // Devices that hit the old bug have user_version=1 but an EMPTY schema: rebuild from scratch in that case.
                val empty = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='sales'", null).use { it.count == 0 }
                Migrations.apply(if (empty) 0 else o, scripts) { db.execSQL(it) }
            }
        }
    }
    val sql: SQLiteDatabase by lazy {
        if (Looper.myLooper() == Looper.getMainLooper()) Log.w("ListoDb", "database opened on the main thread")
        helper.writableDatabase
    }

    /** Opens the DB, which runs onCreate/onUpgrade (transactional, handled by SQLiteOpenHelper). */
    fun migrate() { sql }
    /** Number of migration scripts = newest schema version this build understands. */
    val schemaVersion: Int get() = scripts.size
    fun close() = helper.close()

    private fun bind(args: Array<out Any?>): Array<Any?> = args.map { if (it is Boolean) (if (it) 1L else 0L) else it }.toTypedArray()

    override fun exec(sql: String, vararg args: Any?) {
        val st = this.sql.compileStatement(sql)
        bind(args).forEachIndexed { i, a ->
            when (a) {
                null -> st.bindNull(i + 1); is Long -> st.bindLong(i + 1, a); is Int -> st.bindLong(i + 1, a.toLong())
                is Double -> st.bindDouble(i + 1, a); is ByteArray -> st.bindBlob(i + 1, a); else -> st.bindString(i + 1, a.toString())
            }
        }
        st.use { it.execute() }
    }

    override fun query(sql: String, vararg args: Any?): List<Row> {
        val c = this.sql.rawQuery(sql, bind(args).map { it?.toString() }.toTypedArray())
        return c.use { cur ->
            val out = ArrayList<Row>(cur.count)
            while (cur.moveToNext()) {
                val m = HashMap<String, Any?>(cur.columnCount)
                for (i in 0 until cur.columnCount) m[cur.getColumnName(i)] = when (cur.getType(i)) {
                    Cursor.FIELD_TYPE_NULL -> null; Cursor.FIELD_TYPE_INTEGER -> cur.getLong(i)
                    Cursor.FIELD_TYPE_FLOAT -> cur.getDouble(i); Cursor.FIELD_TYPE_BLOB -> cur.getBlob(i); else -> cur.getString(i)
                }
                out += m
            }
            out
        }
    }

    override fun <T> tx(block: () -> T): T {
        if (sql.inTransaction()) return block()
        sql.beginTransaction()
        try { val r = block(); sql.setTransactionSuccessful(); return r } finally { sql.endTransaction() }
    }

    override fun execScript(script: String) { SqlScript.split(script).forEach { sql.execSQL(it) } }
}
