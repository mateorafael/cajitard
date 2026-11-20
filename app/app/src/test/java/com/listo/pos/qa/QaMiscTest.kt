package com.listo.pos.qa

import com.listo.pos.loadDemo
import com.listo.pos.JdbcDb
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.update.UpdateCore
import com.listo.pos.update.UpdateManifest
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** QA: inventario × ventas/devoluciones/anulaciones, entradas/salidas de caja, datos de ejemplo, carpetas, actualizaciones, avisos de secuencias. */
class QaMiscTest {
    private val db = JdbcDb.migrated(); private val settings = SettingsRepo(db); private val cash = CashRepo(db)
    private val sales = SalesRepo(db, FiscalRepo(db), cash, settings); private val catalog = CatalogRepo(db); private val stock = StockRepo(db)
    private fun tracked(id: String, price: Long = 5000) = catalog.upsertItem(Item(id, null, id, null, "PRODUCT", "UND", price, false, 2000, TaxClass.ITBIS_STANDARD, true, 0))
    private fun sell(key: String, id: String, qty: Long): String {
        val t = CartMath.totals(CartMath.withToggles(listOf(CartLine(key, id, id, qtyMilli = qty, unitPriceMinor = 5000, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, unitCostMinor = 2000)), true, 1800))
        return sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), null, null))
    }

    @Test fun m1_stock_goes_down_on_sale_and_back_on_refund_and_void() {
        tracked("ron"); stock.move("ron", 10_000, "PURCHASE", 2000, null)
        val a = sell("a", "ron", 3000); assertEquals(7000L, stock.onHand("ron"))
        sales.refund(a, "CASH", "ra"); assertEquals(10_000L, stock.onHand("ron"))
        settings.set(SendHold.KEY, "30"); val b = sell("b", "ron", 2000); assertEquals(8000L, stock.onHand("ron"))
        assertEquals(VoidResult.Deleted, sales.voidInWindow(b, "vb")); assertEquals(10_000L, stock.onHand("ron"))
        assertEquals(1, stock.levels().size)
    }
    @Test fun m2_cogs_recorded_when_cost_known() { tracked("ron"); val a = sell("a", "ron", 2000); assertEquals(4000L, sales.sale(a)!!.long("cogs_minor")) }
    @Test fun m3_stock_rejects_bad_moves() {
        tracked("ron")
        assertThrows(IllegalArgumentException::class.java) { stock.move("ron", 0, "PURCHASE", null, null) }
        assertThrows(IllegalArgumentException::class.java) { stock.move("ron", 5, "SALE", null, null) }
    }
    @Test fun m4_cash_in_out_change_the_expected_drawer_only() {
        cash.movement("PAY_IN", 50_000, "cambio"); cash.movement("PAY_OUT", 20_000, "hielo")
        assertEquals(30_000L, cash.expected(cash.current()!!))
        assertThrows(IllegalArgumentException::class.java) { cash.movement("PAY_OUT", -1, null) }
        assertEquals(0L, db.scalarLong("SELECT COUNT(*) FROM sales"))
    }
    @Test fun m5_open_with_twice_corrects_the_float() {
        cash.openWith(100_000); cash.openWith(150_000)
        assertEquals(150_000L, cash.expected(cash.current()!!)); assertEquals(150_000L, db.one("SELECT opening_float_minor f FROM cash_sessions")!!.long("f"))
    }
    @Test fun m6_demo_data_loads_once_and_has_folders() {
        assertEquals(6, catalog.loadDemo()); assertEquals(0, catalog.loadDemo())
        assertEquals(3, catalog.categories().size); assertEquals(6, catalog.items().size)
    }
    @Test fun m7_deleting_a_folder_moves_products_to_top_level() {
        catalog.loadDemo(); val c = catalog.categories().first(); val n = catalog.items(c.id).size
        catalog.removeCategory(c.id)
        assertEquals(2, catalog.categories().size); assertEquals(6, catalog.items().size); assertEquals(n, catalog.items().count { it.categoryId == null })
    }
    @Test fun m8_options_add_to_the_price() {
        catalog.loadDemo(); val item = catalog.items().first()
        val g = catalog.createOptionGroup("Tamaño", 1, 1, listOf("Grande" to 2500L, "Normal" to 0L)); catalog.setItemGroups(item.id, listOf(g))
        assertEquals(listOf(2500L, 0L), catalog.optionGroupsFor(item.id).single().options.map { it.deltaMinor })
    }
    @Test fun m9_update_decisions() {
        val m = UpdateManifest(32, "0.9.20", "https://x/a.apk", "ab", 1, emptyList())
        assertTrue(UpdateCore.isNewer(m, 31)); assertFalse(UpdateCore.isNewer(m, 32)); assertFalse(UpdateCore.isRequired(m, 31))
        assertTrue(UpdateCore.isRequired(m.copy(minSupported = 32), 31))
        assertThrows(Exception::class.java) { UpdateCore.requireHash("aa", "bb") }
        assertThrows(Exception::class.java) { UpdateCore.requireNewer(31, 31) }
    }
    @Test fun m10_sequence_warnings_near_end_and_expiry() {
        val seq = SequenceRepo(db)
        seq.add("TESTECF", 32, 1, 10, LocalDate.now().plusDays(10).toString(), null)
        repeat(9) { seq.allocate("TESTECF", 32, null) }
        assertTrue(seq.warnings("TESTECF").isNotEmpty())
    }
    @Test fun m11_expired_range_is_not_used() {
        val seq = SequenceRepo(db); seq.add("TESTECF", 32, 1, 10, "2020-01-01", null)
        assertFalse(seq.hasUsable("TESTECF", 32)); assertNull(seq.allocate("TESTECF", 32, null))
    }
    @Test fun m12_tax_rate_change_is_effective_dated() {
        val f = FiscalRepo(db); assertEquals(1800, f.rateBp(TaxClass.ITBIS_STANDARD))
        f.changeRate(TaxClass.ITBIS_STANDARD, 1600, "2099-01-01")
        assertEquals(1800, f.rateBp(TaxClass.ITBIS_STANDARD)); assertEquals(1600, f.rateBp(TaxClass.ITBIS_STANDARD, "2099-06-01"))
    }
}
