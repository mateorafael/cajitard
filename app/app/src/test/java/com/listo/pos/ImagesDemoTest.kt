package com.listo.pos

import com.listo.pos.core.TaxClass
import com.listo.pos.data.*
import org.junit.Assert.*
import org.junit.Test

class ImagesDemoTest {
    @Test fun upgrade_from_installed_v2_adds_image_columns_and_keeps_items() {
        val db = JdbcDb(); val scripts = Migrations.plan(JdbcDb.assetFiles())
        assertTrue(scripts.size >= 3)
        db.openHelperStyle(2, { Migrations.apply(0, scripts.take(2), db::execSqlAndroidStyle) }, { fail() })
        db.exec("INSERT INTO items(id,name,kind,unit,price_minor,price_includes_tax,tax_class,track_stock,sort_order,created_at,updated_at) VALUES('x','Pan','PRODUCT','UND',1000,1,'ITBIS_STANDARD',0,0,'t','t')")
        JdbcDb.migrated(db)
        assertEquals(scripts.size, db.userVersion)
        val it = CatalogRepo(db).item("x")!!
        assertEquals("Pan", it.name); assertNull(it.image); assertNull(it.art)
    }
    @Test fun image_and_art_round_trip() {
        val db = JdbcDb.migrated(); val cat = CatalogRepo(db)
        cat.upsertItem(Item("a", null, "Café", null, "PRODUCT", "UND", 5000, true, null, TaxClass.ITBIS_STANDARD, false, 0, "/data/img/a.jpg", "coffee"))
        val r = cat.item("a")!!; assertEquals("/data/img/a.jpg", r.image); assertEquals("coffee", r.art)
    }
    @Test fun demo_loads_six_illustrated_items_once() {
        val db = JdbcDb.migrated(); val cat = CatalogRepo(db)
        assertEquals(6, cat.loadDemo()); assertEquals(0, cat.loadDemo())
        val items = db.query("SELECT art, price_includes_tax FROM items")
        assertEquals(6, items.size); assertTrue(items.all { it.str("art") != null && it.int("price_includes_tax") == 1 })
        assertEquals(3L, db.scalarLong("SELECT COUNT(*) FROM categories WHERE art IS NOT NULL"))
    }
}
