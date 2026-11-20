package com.listo.pos

import com.listo.pos.core.UuidV7
import com.listo.pos.data.*
import java.io.File
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.sql.Connection
import java.sql.DriverManager

/** JDBC implementation of Db so repository + migration SQL are tested against real SQLite. */
class JdbcDb(url: String = "jdbc:sqlite::memory:") : Db {
    val c: Connection = DriverManager.getConnection(url).apply { createStatement().use { it.execute("PRAGMA foreign_keys=ON") } }
    private var depth = 0
    private fun bind(st: java.sql.PreparedStatement, args: Array<out Any?>) = args.forEachIndexed { i, a ->
        when (a) { null -> st.setObject(i + 1, null); is Boolean -> st.setLong(i + 1, if (a) 1 else 0); is Int -> st.setLong(i + 1, a.toLong()); else -> st.setObject(i + 1, a) } }
    override fun exec(sql: String, vararg args: Any?) { c.prepareStatement(sql).use { bind(it, args); it.execute() } }
    override fun query(sql: String, vararg args: Any?): List<Row> = c.prepareStatement(sql).use { st ->
        bind(st, args); st.executeQuery().use { rs -> val md = rs.metaData; val out = ArrayList<Row>()
            while (rs.next()) out += (1..md.columnCount).associate { md.getColumnLabel(it) to rs.getObject(it) }; out } }
    override fun <T> tx(block: () -> T): T {
        if (depth > 0) { depth++; try { return block() } finally { depth-- } }
        c.autoCommit = false; depth = 1
        try { val r = block(); c.commit(); return r } catch (e: Throwable) { c.rollback(); throw e } finally { depth = 0; c.autoCommit = true }
    }
    override fun execScript(script: String) = SqlScript.split(script).forEach { s -> c.createStatement().use { it.execute(s) } }

    /** Android-faithful single-statement exec: sqlite-jdbc's prepareStatement compiles only the FIRST statement (like SQLiteDatabase.execSQL). */
    fun execSqlAndroidStyle(sql: String) { c.prepareStatement(sql).use { it.execute() } }
    var userVersion: Int
        get() = c.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { it.next(); it.getInt(1) } }
        set(v) { c.createStatement().use { it.execute("PRAGMA user_version = $v") } }

    /** Mirrors SQLiteOpenHelper.getWritableDatabase(): one transaction, onCreate (v=0) or onUpgrade, then user_version = target. */
    fun openHelperStyle(target: Int, onCreate: () -> Unit, onUpgrade: (Int) -> Unit) {
        val v = userVersion
        if (v == target) return
        tx { if (v == 0) onCreate() else onUpgrade(v); userVersion = target }
    }

    companion object {
        val migrationDir: File get() = listOf("src/main/assets/migrations", "app/src/main/assets/migrations").map(::File).first { it.isDirectory }
        /** Assets in arbitrary listing order (reversed), like AssetManager.list() which guarantees no order. */
        fun assetFiles(): List<Pair<String, String>> = migrationDir.listFiles()!!.sortedByDescending { it.name }.map { it.name to it.readText() }

        /** Same code path as AndroidDb: Migrations.plan + open-helper semantics + single-statement exec. */
        fun migrated(db: JdbcDb = JdbcDb()): JdbcDb = db.also {
            val scripts = Migrations.plan(assetFiles())
            it.openHelperStyle(scripts.size, { Migrations.apply(0, scripts, it::execSqlAndroidStyle) }, { o -> Migrations.apply(o, scripts, it::execSqlAndroidStyle) })
        }
    }
}

/** Throwaway self-signed RSA key generated at test time with the JDK's keytool. Nothing is checked in. */
object TestCert {
    val pair: Pair<PrivateKey, X509Certificate> by lazy {
        val f = File.createTempFile("listo-test", ".p12").apply { delete(); deleteOnExit() }
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "t", "-keyalg", "RSA", "-keysize", "2048", "-sigalg", "SHA256withRSA", "-dname", "CN=Test Only",
            "-validity", "2", "-storetype", "PKCS12", "-keystore", f.path, "-storepass", "testpass", "-keypass", "testpass").redirectErrorStream(true).start()
        check(p.waitFor() == 0) { p.inputStream.bufferedReader().readText() }
        val ks = KeyStore.getInstance("PKCS12").apply { f.inputStream().use { load(it, "testpass".toCharArray()) } }
        ks.getKey("t", "testpass".toCharArray()) as PrivateKey to ks.getCertificate("t") as X509Certificate
    }
}

/**
 * Test-only sample catalog (the app no longer ships "Cargar ejemplos"): 3 folders + 6 products with built-in pictures.
 * Idempotent: does nothing if any product exists.
 */
fun CatalogRepo.loadDemo(): Int {
    if (items().isNotEmpty()) return 0
    val drinks = UuidV7.new(); val food = UuidV7.new(); val grocery = UuidV7.new()
    upsertCategory(Category(drinks, "Bebidas", "Drinks", null, 0, "drinks"))
    upsertCategory(Category(food, "Comida", "Food", null, 1, "food"))
    upsertCategory(Category(grocery, "Colmado", "Groceries", null, 2, "grocery"))
    val demo = listOf(
        Triple("Café", "Coffee", Triple(drinks, 5000L, "coffee")), Triple("Refresco", "Soda", Triple(drinks, 6000L, "soda")),
        Triple("Pan", "Bread", Triple(food, 1000L, "bread")), Triple("Empanada", "Empanada", Triple(food, 7500L, "empanada")),
        Triple("Guineo", "Banana", Triple(grocery, 1500L, "banana")), Triple("Arroz (lb)", "Rice (lb)", Triple(grocery, 4500L, "rice")))
    demo.forEachIndexed { i, (es, en, x) ->
        val bulk = x.third == "rice"
        upsertItem(Item(UuidV7.new(), x.first, es, en, if (bulk) "BULK" else "PRODUCT", if (bulk) "LB" else "UND", x.second, true, null,
            if (bulk) com.listo.pos.core.TaxClass.ITBIS_EXEMPT else com.listo.pos.core.TaxClass.ITBIS_STANDARD, false, i, null, x.third))
    }
    return demo.size
}
