package com.listo.pos

import com.listo.pos.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MigrationTest {
    private fun tables(db: JdbcDb) = db.query("SELECT name FROM sqlite_master WHERE type='table'").map { it.str("name")!! }.toSet()

    @Test fun emulator_is_faithful_execSql_runs_only_first_statement() {
        val db = JdbcDb(); db.execSqlAndroidStyle("CREATE TABLE a(x); CREATE TABLE b(y)")
        assertEquals(setOf("a"), tables(db))
    }
    @Test fun fresh_install_creates_full_schema_and_stamps_latest_version() {
        val db = JdbcDb.migrated(); val n = Migrations.plan(JdbcDb.assetFiles()).size
        assertEquals(n, db.userVersion)
        assertTrue(tables(db).containsAll(setOf("sales", "sale_lines", "payments", "e_cf_queue", "e_cf_attempts", "encf_sequence_ranges", "cash_ledger", "stock_movements")))
        val cols = db.query("PRAGMA table_info(e_cf_queue)").map { it.str("name") }
        assertTrue(cols.containsAll(listOf("rfce_signed", "provider_ref")))
        val declared = JdbcDb.assetFiles().sumOf { Regex("(?i)CREATE\\s+TRIGGER").findAll(it.second).count() }.toLong()
        assertEquals(declared, db.scalarLong("SELECT COUNT(*) FROM sqlite_master WHERE type='trigger'"))
    }
    @Test fun every_statement_of_every_script_is_executed() {
        // Count executed statements vs. a naive count of CREATE/ALTER/INSERT keywords at statement starts.
        val scripts = Migrations.plan(JdbcDb.assetFiles()); var n = 0
        Migrations.apply(0, scripts) { n++; assertFalse("multi-statement chunk: $it", it.trimEnd().removeSuffix(";").let { s -> !s.contains("BEGIN", true) && s.contains(";") }) }
        val expected = scripts.sumOf { (_, s) -> Regex("(?im)^\\s*(CREATE|ALTER|INSERT|DROP|UPDATE)\\b").findAll(s).count() }
        assertEquals(expected, n)
    }
    @Test fun upgrade_from_v1_applies_only_later_scripts() {
        val db = JdbcDb(); val scripts = Migrations.plan(JdbcDb.assetFiles())
        db.openHelperStyle(1, { Migrations.apply(0, scripts.take(1), db::execSqlAndroidStyle) }, { fail() })
        assertFalse(db.query("PRAGMA table_info(e_cf_queue)").any { it.str("name") == "rfce_signed" })
        JdbcDb.migrated(db)
        assertTrue(db.query("PRAGMA table_info(e_cf_queue)").any { it.str("name") == "rfce_signed" }); assertEquals(scripts.size, db.userVersion)
        JdbcDb.migrated(db) // reopen is a no-op
    }
    @Test fun regression_helper_stamping_version_before_migrate_reproduces_device_crash() {
        // Old design: helper(version=1, empty onCreate) stamped user_version=1, then a separate pass skipped 001.
        val db = JdbcDb(); db.openHelperStyle(1, {}, {})
        val e = assertThrows(Exception::class.java) { Migrator(db, { db.userVersion }, { db.userVersion = it }).migrate(Migrations.plan(JdbcDb.assetFiles())) }
        assertTrue(e.message!!.contains("no such table"))
    }
    @Test fun device_left_broken_by_old_bug_recovers() {
        val db = JdbcDb(); db.openHelperStyle(1, {}, {}) // empty schema stamped v1
        val scripts = Migrations.plan(JdbcDb.assetFiles())
        db.openHelperStyle(scripts.size, { fail() }) { o ->
            val empty = db.scalarLong("SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='sales'") == 0L
            Migrations.apply(if (empty) 0 else o, scripts, db::execSqlAndroidStyle)
        }
        assertTrue(tables(db).contains("e_cf_queue"))
    }
    @Test fun plan_sorts_numerically_and_rejects_gaps() {
        val p = Migrations.plan(listOf("10_x.sql" to "", "2_b.sql" to "", "1_a.sql" to "", "README" to "") + (3..9).map { "${it}_n.sql" to "" })
        assertEquals((1..10).toList(), p.map { it.first })
        assertThrows(IllegalArgumentException::class.java) { Migrations.plan(listOf("002_b.sql" to "")) }
        assertThrows(IllegalArgumentException::class.java) { Migrations.plan(listOf("001_a.sql" to "", "003_c.sql" to "")) }
    }
    @Test fun release_apk_contains_all_migration_assets() {
        val apk = listOf("build/outputs/apk/release/app-release.apk", "app/build/outputs/apk/release/app-release.apk").map(::File).firstOrNull { it.isFile } ?: return
        val names = java.util.zip.ZipFile(apk).use { z -> z.entries().toList().map { it.name } }
        JdbcDb.migrationDir.listFiles()!!.forEach { assertTrue("${it.name} missing from release APK", "assets/migrations/${it.name}" in names) }
    }
}
