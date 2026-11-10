package com.listo.pos.data

import com.listo.pos.core.Clock
import com.listo.pos.core.TaxClass
import com.listo.pos.core.UuidV7
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * "Importar productos": a CajitaRD catalog bundle is a .zip with catalog.json plus the photos it names.
 * Safe to run more than once: products match by código (SKU) and tipos de producto by name, so nothing is duplicated.
 * Sales history is never touched.
 *
 * catalog.json: {"format":"cajitard-catalog","folders":[{"key","name","nameEn","art"}],
 *   "products":[{"sku","name","nameEn","folder","priceMinor","priceIncludesTax","taxClass","photo","description"}]}
 */
object CatalogImport {
    data class Result(val foldersNew: Int, val foldersTotal: Int, val added: Int, val updated: Int, val photos: Int)
    class BadBundle(msg: String) : Exception(msg)

    fun readZip(input: InputStream): Map<String, ByteArray> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = e.name.replace('\\', '/').trimStart('/')
                if (!e.isDirectory && !name.contains("..") && !name.startsWith("__MACOSX")) files[name] = z.readBytes()
            }
        }
        return files
    }

    fun importZip(input: InputStream, db: Db, catalog: CatalogRepo, imgDir: File): Result = importFiles(readZip(input), db, catalog, imgDir)

    fun importFiles(files: Map<String, ByteArray>, db: Db, catalog: CatalogRepo, imgDir: File): Result {
        val jsonBytes = files["catalog.json"] ?: files.entries.firstOrNull { it.key.endsWith("/catalog.json") }?.value
            ?: throw BadBundle("no catalog.json")
        val root = JSONObject(String(jsonBytes, Charsets.UTF_8))
        if (root.optString("format") != "cajitard-catalog") throw BadBundle("format")
        val base = files.keys.firstOrNull { it.endsWith("catalog.json") }?.removeSuffix("catalog.json").orEmpty()
        imgDir.mkdirs()
        return db.tx {
            // ---- tipos de producto (folders): reuse one with the same name, else create it at the end
            val existing = catalog.categories()
            var nextSort = (existing.maxOfOrNull { it.sort } ?: -1) + 1
            val folderIds = HashMap<String, String>(); var foldersNew = 0
            val fa = root.optJSONArray("folders")
            for (k in 0 until (fa?.length() ?: 0)) {
                val f = fa!!.getJSONObject(k)
                val name = f.getString("name").trim()
                val hit = existing.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }
                folderIds[f.optString("key", name)] = hit?.id ?: UuidV7.new().also { id ->
                    catalog.upsertCategory(Category(id, name, f.optString("nameEn").ifBlank { null }, null, nextSort++, f.optString("art").ifBlank { null }))
                    foldersNew++
                }
            }
            // ---- products
            var added = 0; var updated = 0; var photos = 0
            val pa = root.getJSONArray("products")
            val perFolder = HashMap<String?, Int>()
            for (k in 0 until pa.length()) {
                val p = pa.getJSONObject(k)
                val sku = p.getString("sku").trim()
                val name = p.getString("name").trim()
                val folder = p.optString("folder").ifBlank { null }?.let { folderIds[it] ?: throw BadBundle("folder $it") }
                val price = p.getLong("priceMinor"); if (price < 0) throw BadBundle("price $sku")
                val prev = db.one("SELECT id, image_path FROM items WHERE sku=?", sku)
                val id = prev?.str("id") ?: UuidV7.new()
                var image = prev?.str("image_path")
                p.optString("photo").ifBlank { null }?.let { ph ->
                    val bytes = files[base + ph] ?: files[ph] ?: throw BadBundle("photo $ph")
                    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).take(6).joinToString("") { "%02x".format(it) }
                    val out = File(imgDir, "$id-$hash.jpg")
                    if (!out.exists()) { val tmp = File(imgDir, out.name + ".tmp"); tmp.writeBytes(bytes); tmp.renameTo(out) }
                    image = out.path; photos++
                }
                val sort = perFolder.merge(folder, 1, Int::plus)!! - 1
                catalog.upsertItem(Item(id, folder, name, p.optString("nameEn").ifBlank { null }, p.optString("kind", "PRODUCT"), p.optString("unit", "UND"),
                    price, p.optBoolean("priceIncludesTax", true), null, TaxClass.valueOf(p.optString("taxClass", "ITBIS_STANDARD")), false, sort,
                    image, null, p.optString("description").ifBlank { null }))
                db.exec("UPDATE items SET sku=?, is_active=1, updated_at=? WHERE id=?", sku, Clock.iso(), id)
                if (prev == null) added++ else updated++
            }
            Result(foldersNew, folderIds.values.toSet().size, added, updated, photos)
        }
    }
}
