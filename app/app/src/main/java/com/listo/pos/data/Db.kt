package com.listo.pos.data

/** Minimal SQL abstraction so repository logic runs on Android SQLite and on JDBC (unit tests). */
typealias Row = Map<String, Any?>

interface Db {
    fun exec(sql: String, vararg args: Any?)
    fun query(sql: String, vararg args: Any?): List<Row>
    fun <T> tx(block: () -> T): T
    fun execScript(script: String)
}

fun Row.str(k: String) = this[k]?.toString()
fun Row.long(k: String): Long? = when (val v = this[k]) { null -> null; is Number -> v.toLong(); else -> v.toString().toLongOrNull() }
fun Row.int(k: String) = long(k)?.toInt()
fun Db.one(sql: String, vararg a: Any?) = query(sql, *a).firstOrNull()
fun Db.scalarLong(sql: String, vararg a: Any?): Long = one(sql, *a)?.values?.firstOrNull()?.let { (it as? Number)?.toLong() ?: it.toString().toLong() } ?: 0L

/** Splits a migration script into statements, keeping CREATE TRIGGER ... END; blocks intact. */
object SqlScript {
    fun split(script: String): List<String> {
        val noComments = script.lines().joinToString("\n") { l ->
            val i = l.indexOf("--"); if (i >= 0 && !inQuote(l, i)) l.substring(0, i) else l
        }
        val out = mutableListOf<String>(); val cur = StringBuilder(); var inTrigger = false
        for (part in noComments.split(";")) {
            cur.append(part)
            val t = cur.toString().trim()
            if (t.isEmpty()) { cur.clear(); continue }
            if (Regex("^CREATE\\s+TRIGGER", RegexOption.IGNORE_CASE).containsMatchIn(t)) inTrigger = true
            if (inTrigger && !Regex("\\bEND\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(t)) { cur.append(";"); continue }
            out += t; cur.clear(); inTrigger = false
        }
        return out
    }
    private fun inQuote(l: String, idx: Int) = l.substring(0, idx).count { it == '\'' } % 2 == 1
}

/**
 * Migration plan from asset file names (NNN_name.sql). Sorted numerically (never by listing order), and validated to be
 * exactly 1..N with no gaps/duplicates, so a missing or misnamed asset fails loudly instead of skipping a schema step.
 */
object Migrations {
    fun plan(files: List<Pair<String, String>>): List<Pair<Int, String>> {
        val scripts = files.filter { it.first.endsWith(".sql") }
            .map { (n, sql) -> (n.substringBefore('_').toIntOrNull() ?: error("bad migration name: $n")) to sql }.sortedBy { it.first }
        require(scripts.map { it.first } == (1..scripts.size).toList()) { "migrations must be 1..N without gaps: ${scripts.map { it.first }}" }
        return scripts
    }
    /** Runs every script with version > from, one statement per call (Android's execSQL runs only ONE statement). */
    fun apply(from: Int, scripts: List<Pair<Int, String>>, execOne: (String) -> Unit) {
        for ((v, sql) in scripts) if (v > from) SqlScript.split(sql).forEach(execOne)
    }
}

/** Generic runner for non-Android Db implementations; version tracked by the caller (PRAGMA user_version). */
class Migrator(private val db: Db, private val currentVersion: () -> Int, private val setVersion: (Int) -> Unit) {
    fun migrate(scripts: List<Pair<Int, String>>) {
        for ((v, sql) in scripts.sortedBy { it.first }) {
            if (v <= currentVersion()) continue
            db.tx { Migrations.apply(v - 1, listOf(v to sql)) { db.exec(it) }; setVersion(v) }
        }
    }
}
