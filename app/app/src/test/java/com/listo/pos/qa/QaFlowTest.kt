package com.listo.pos.qa

import com.listo.pos.JdbcDb
import com.listo.pos.TestCert
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import com.listo.pos.print.ReceiptData
import com.listo.pos.print.ReceiptRenderer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** QA integration tests on real SQLite: venta → comprobante → e-CF → reportes → cuadre → devoluciones → Editar venta. */
class QaFlowTest {
    private val db = JdbcDb.migrated(); private val settings = SettingsRepo(db); private val seq = SequenceRepo(db); private val cash = CashRepo(db)
    private val sales = SalesRepo(db, FiscalRepo(db), cash, settings); private val reports = ReportRepo(db); private val analytics = AnalyticsRepo(db)
    private val inv = InvoiceRepo(db)
    private val signer = RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second })
    private val proc = EcfProcessor(db, settings, seq, { true }, { signer }, allowSimulated = true)
    private val z = ZoneId.systemDefault()
    private val saved = Clock.nowMs
    @After fun reset() { Clock.nowMs = saved }

    private val catalog = CatalogRepo(db)
    private fun l(k: String, price: Long, qty: Long = 1000, d: Discount? = null, item: String? = "it-$k") = item.also { id ->
        if (id != null && catalog.item(id) == null) catalog.upsertItem(Item(id, null, k, null, "PRODUCT", "UND", price, false, null, TaxClass.ITBIS_STANDARD, false, 0)) }.let {
        CartLine(k, item, k, qtyMilli = qty, unitPriceMinor = price, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800, discount = d, isOpenAmount = item == null) }
    private fun t(lines: List<CartLine>, itbis: Boolean = true, tip: Boolean = false, g: Discount? = null) = CartMath.totals(CartMath.withToggles(lines, itbis, 1800), g, if (tip) 1000 else 0)
    private var n = 0
    private fun sell(tt: CartTotals, method: String = "CASH", rnc: String? = null, pays: List<PaymentIn>? = null) =
        sales.checkout(CheckoutRequest("k${n++}", tt, pays ?: listOf(PaymentIn(method, tt.totalMinor, tenderedMinor = if (method == "CASH") tt.totalMinor else null)), rnc, rnc?.let { "ACME SRL" }))
    private fun setupDgii(env: String = "TESTECF") {
        settings.saveBusiness(SettingsRepo.Business("Colmado Prueba SRL", "Colmado Prueba", "101000001", "Calle 1", "8095550000", env))
        settings.set("dgii.mode", "DEMO"); settings.set(SendHold.KEY, "0")
        listOf(31, 32, 33, 34).forEach { seq.add(env, it, 1, 1000, "2099-12-31", null) }
    }
    private fun receipt(id: String, es: Boolean = true): String {
        val s = sales.sale(id)!!
        val d = ReceiptData("Colmado", null, null, null, s.str("kind")!!, s.int("ecf_type")!!, null, "20-11-2026 10:00", null, null,
            sales.lines(id).map { ReceiptData.Line(Money.formatQty(it.long("qty_milli")!!), it.str("description")!!, it.long("gross_minor")!!) },
            s.long("subtotal_minor")!!, s.long("discount_minor")!!, s.long("itbis_minor")!!, s.long("total_minor")!! + s.long("tip_minor")!!,
            emptyList(), 0, null, null, null, null, false, null, s.long("tip_minor")!!)
        return ReceiptRenderer.preview(ReceiptRenderer.blocks(d, 48, es), 48)
    }
    private fun day(): Pair<String, String> { val d = LocalDate.now(z); return Periods.utc(d, z) to Periods.utc(d.plusDays(1), z) }
    private fun stats(): ReportStats { val (f, to) = day(); return reports.stats("hoy", f, to, f, f, Grain.HOUR) }

    // ---- F08 Venta guardada
    @Test fun f08_1_sale_rows_store_toggles_exactly() {
        val id = sell(t(listOf(l("a", 15000)), tip = true))
        val s = sales.sale(id)!!
        assertEquals(15000L, s.long("subtotal_minor")); assertEquals(2700L, s.long("itbis_minor")); assertEquals(17700L, s.long("total_minor")); assertEquals(1500L, s.long("tip_minor"))
        assertEquals(19200L, sales.payments(id).sumOf { it.long("amount_minor")!! })
        assertEquals(15000L, sales.lines(id).single().long("unit_price_minor"))
    }
    @Test fun f08_2_payments_must_equal_total_and_checkout_is_idempotent() {
        val tt = t(listOf(l("a", 10000)))
        assertThrows(IllegalArgumentException::class.java) { sales.checkout(CheckoutRequest("x", tt, listOf(PaymentIn("CASH", 100)), null, null)) }
        val a = sales.checkout(CheckoutRequest("same", tt, listOf(PaymentIn("CASH", tt.totalMinor)), null, null))
        val b = sales.checkout(CheckoutRequest("same", tt, listOf(PaymentIn("CASH", tt.totalMinor)), null, null))
        assertEquals(a, b); assertEquals(1L, db.scalarLong("SELECT COUNT(*) FROM sales"))
    }
    @Test fun f08_3_split_payment_cash_and_card_and_change() {
        val tt = t(listOf(l("a", 10000)))   // 118.00
        val id = sell(tt, pays = listOf(PaymentIn("CASH", 5000, tenderedMinor = 5000), PaymentIn("CARD", 6800, reference = "1234")))
        assertEquals(mapOf("CASH" to 5000L, "CARD" to 6800L), sales.payments(id).associate { it.str("method")!! to it.long("amount_minor")!! })
        val id2 = sell(tt, pays = listOf(PaymentIn("CASH", 11800, tenderedMinor = 20000)))
        assertEquals(8200L, sales.payments(id2).single().long("change_minor"))
        assertEquals("only cash applied goes to the drawer", 5000L + 11800, cash.expected(cash.current()!!))
    }
    @Test fun f08_4_rnc_makes_credito_fiscal_31_else_consumo_32() {
        assertEquals(31, sales.sale(sell(t(listOf(l("a", 100))), rnc = "131000002"))!!.int("ecf_type"))
        assertEquals(32, sales.sale(sell(t(listOf(l("a", 100)))))!!.int("ecf_type"))
    }

    // ---- F09 Comprobante (orden y sumas)
    @Test fun f09_1_receipt_order_lines_subtotal_itbis_propina_total() {
        val txt = receipt(sell(t(listOf(l("Pizza", 50000, 2000), l("Agua", 10000)), tip = true)))
        val idx = listOf("Pizza", "Agua", "Subtotal sin ITBIS", "ITBIS", "Propina legal 10%", "TOTAL").map { txt.indexOf(it) }
        assertTrue(txt, idx.all { it >= 0 } && idx == idx.sorted())
        assertTrue(txt.contains("1,000.00")); assertTrue(txt.contains("1,100.00")); assertTrue(txt.contains("198.00")); assertTrue(txt.contains("110.00")); assertTrue(txt.contains("RD$1,408.00"))
    }
    @Test fun f09_2_receipt_lines_add_up_to_subtotal_with_discount() {
        // Bug found: lines printed AFTER discount but "Subtotal" BEFORE discount → the lines did not add up to the subtotal.
        val txt = receipt(sell(t(listOf(l("Pizza", 10000)), tip = true, g = Discount.Percent(1000))))
        assertTrue(txt, Regex("1 Pizza +100\\.00").containsMatchIn(txt))
        assertTrue(txt, Regex("Descuento +-10\\.00").containsMatchIn(txt)); assertTrue(txt, Regex("Subtotal sin ITBIS +90\\.00").containsMatchIn(txt))
        assertTrue(txt, Regex("ITBIS +16\\.20").containsMatchIn(txt)); assertTrue(txt, Regex("Propina legal 10% +9\\.00").containsMatchIn(txt)); assertTrue(txt, txt.contains("RD$115.20"))
        assertTrue(txt.indexOf("Descuento") < txt.indexOf("Subtotal sin ITBIS"))
    }
    @Test fun f09_3_receipt_itbis_off_shows_zero_itbis_and_no_tip_line_when_off() {
        val txt = receipt(sell(t(listOf(l("Pan", 1000)), itbis = false)))
        assertTrue(txt, Regex("ITBIS +0\\.00").containsMatchIn(txt)); assertFalse(txt.contains("Propina")); assertTrue(txt.contains("RD$10.00"))
    }
    @Test fun f09_4_receipt_in_english_has_no_spanish_labels() {
        val txt = receipt(sell(t(listOf(l("Bread", 1000)), tip = true, g = Discount.Amount(100))), es = false)
        assertTrue(txt, txt.contains("Subtotal before ITBIS")); assertTrue(txt.contains("Service charge 10%")); assertTrue(txt.contains("Discount"))
        assertFalse(txt, txt.contains("sin ITBIS")); assertFalse(txt.contains("Propina")); assertFalse(txt.contains("Gracias"))
    }
    @Test fun f09_5_refund_receipt_is_negative_and_adds_up() {
        val id = sell(t(listOf(l("Pizza", 10000)), tip = true)); val r = sales.refund(id, "CASH", "r1")
        val txt = receipt(r)
        assertTrue(txt, Regex("Subtotal sin ITBIS +-100\\.00").containsMatchIn(txt)); assertTrue(txt.contains("RD$-128.00"))
    }

    // ---- F10 e-CF: toggles × ambiente × XSD
    @Test fun f10_1_ecf_per_environment_and_qr_points_to_the_same_environment() {
        for (env in listOf("TESTECF", "CERTECF", "ECF")) {
            val d = JdbcDb.migrated(); val st = SettingsRepo(d); val sq = SequenceRepo(d); val sr = SalesRepo(d, FiscalRepo(d), CashRepo(d), st)
            st.saveBusiness(SettingsRepo.Business("Colmado SRL", null, "101000001", "Calle 1", null, env)); st.set("dgii.mode", "DEMO"); st.set(SendHold.KEY, "0")
            listOf(31, 32, 34).forEach { sq.add(env, it, 1, 100, "2099-12-31", null) }
            val tt = t(listOf(l("a", 30_000_000, item = null)))   // over the RFCE threshold → full e-CF
            val id = sr.checkout(CheckoutRequest("e$env", tt, listOf(PaymentIn("CARD", tt.totalMinor)), "131000002", "ACME SRL"))
            EcfProcessor(d, st, sq, { true }, { signer }, allowSimulated = true).prepareAll()
            val q = d.one("SELECT * FROM e_cf_queue WHERE sale_id=?", id)!!
            assertEquals(q.str("last_error"), "SIGNED", q.str("state")); assertEquals(env, q.str("environment"))
            assertTrue(q.str("qr_url"), q.str("qr_url")!!.contains("/" + DgiiEndpoints.envPath(env) + "/"))
            assertTrue(DgiiEndpoints.defaults(env).recepcion.contains("/" + DgiiEndpoints.envPath(env) + "/"))
        }
    }
    @Test fun f10_2_small_consumo_goes_as_rfce_big_as_full_ecf() {
        setupDgii()
        val small = sell(t(listOf(l("a", 10000)))); val big = sell(t(listOf(l("b", 30_000_000))))
        assertEquals("RFCE", db.one("SELECT submission_kind k FROM e_cf_queue WHERE sale_id=?", small)!!.str("k"))
        assertEquals("ECF", db.one("SELECT submission_kind k FROM e_cf_queue WHERE sale_id=?", big)!!.str("k"))
    }
    @Test fun f10_3_open_amount_and_discount_xml_totals_match_the_sale() {
        setupDgii()
        val tt = t(listOf(l("Café", 5000, 2000), l("Otro", 2550, item = null)), tip = true, g = Discount.Amount(550))
        val id = sell(tt, rnc = "131000002"); proc.prepareAll()
        val x = db.one("SELECT xml_signed FROM e_cf_queue WHERE sale_id=?", id)!!.str("xml_signed")!!
        assertTrue(x.contains("<MontoTotal>" + Money.xml(tt.totalMinor) + "</MontoTotal>"))
        assertTrue(x.contains("<TotalITBIS>" + Money.xml(tt.itbisMinor) + "</TotalITBIS>"))
    }
    @Test fun f10_4_credit_note_references_the_invoice_and_includes_tip() {
        setupDgii()
        val id = sell(t(listOf(l("a", 10000)), tip = true), rnc = "131000002"); proc.prepareAll()
        val r = sales.refund(id, "CASH", "nc"); proc.prepareAll()
        val q = db.one("SELECT * FROM e_cf_queue WHERE sale_id=?", r)!!
        assertEquals(34, q.int("ecf_type")); assertEquals("SIGNED", q.str("state"))
        val x = q.str("xml_signed")!!; val orig = db.one("SELECT encf FROM e_cf_queue WHERE sale_id=?", id)!!.str("encf")!!
        assertTrue(x.contains("<NCFModificado>$orig</NCFModificado>")); assertTrue(x.contains("<CodigoModificacion>1</CodigoModificacion>")); assertTrue(x.contains("<MontoTotal>128.00</MontoTotal>"))
    }
    @Test fun f10_5_without_setup_sales_wait_in_pending_setup() {
        val id = sell(t(listOf(l("a", 100)))); proc.prepareAll()
        assertEquals("PENDING_SETUP", db.one("SELECT state FROM e_cf_queue WHERE sale_id=?", id)!!.str("state"))
    }

    // ---- F11 Secuencias e-NCF
    @Test fun f11_1_sequence_validation_and_gapless_allocation() {
        assertTrue(seq.add("TESTECF", 99, 1, 10, null, null) is SequenceRepo.AddResult.Invalid)
        assertTrue(seq.add("TESTECF", 31, 1, 10, null, null) is SequenceRepo.AddResult.Invalid)       // E31 needs vencimiento
        assertTrue(seq.add("TESTECF", 32, 10, 1, null, null) is SequenceRepo.AddResult.Invalid)
        assertEquals(SequenceRepo.AddResult.Ok, seq.add("TESTECF", 32, 1, 2, "31-12-2099", null))
        assertTrue(seq.add("TESTECF", 32, 2, 5, null, null) is SequenceRepo.AddResult.Invalid)       // overlap
        assertEquals("E320000000001", seq.allocate("TESTECF", 32, null)); assertEquals("E320000000002", seq.allocate("TESTECF", 32, null)); assertNull(seq.allocate("TESTECF", 32, null))
        assertEquals("2099-12-31", seq.list("TESTECF").single().str("expires_on"))
    }
    @Test fun f11_2_environments_have_separate_sequences() {
        seq.add("TESTECF", 32, 1, 5, null, null); assertFalse(seq.hasUsable("ECF", 32)); assertTrue(seq.hasUsable("TESTECF", 32))
    }

    // ---- F12 Devoluciones × toggles × cuadre × reportes
    @Test fun f12_1_refund_returns_tip_and_itbis_and_cash() {
        val id = sell(t(listOf(l("a", 10000)), tip = true)); val r = sales.refund(id, "CASH", "r")
        val s = sales.sale(r)!!
        assertEquals(-11800L, s.long("total_minor")); assertEquals(-1000L, s.long("tip_minor")); assertEquals(-1800L, s.long("itbis_minor"))
        assertEquals(0L, cash.expected(cash.current()!!))
        assertThrows(IllegalArgumentException::class.java) { sales.refund(id, "CASH", "r2") }   // only once
    }
    @Test fun f12_2_refund_shows_in_cuadre_and_subtracts_in_reports() {
        val id = sell(t(listOf(l("a", 10000)), tip = true)); sell(t(listOf(l("b", 5000))))
        sales.refund(id, "CASH", "r")
        val v = cash.cuadre(z)
        assertEquals(12800L + 5900, v.salesTotal); assertEquals(12800L, v.refundsTotal); assertEquals(5900L, v.netTotal); assertEquals(5900L, v.drawer.expected)
        assertEquals(0L, v.tip)
        val s = stats(); assertEquals(5900L, s.totalMinor); assertEquals(0L, s.tipMinor); assertEquals(1, s.top.size)
    }
    @Test fun f12_3_refund_by_card_does_not_touch_the_drawer() {
        val id = sell(t(listOf(l("a", 10000))), method = "CARD"); sales.refund(id, "CARD", "r")
        assertEquals(0L, cash.cuadre(z).drawer.expected)
    }

    // ---- F13 Corrección (Borrar / Editar) × cuadre × reportes × e-CF
    @Test fun f13_1_void_in_window_vanishes_from_reports_cuadre_and_top() {
        setupDgii(); settings.set(SendHold.KEY, "30")
        val id = sell(t(listOf(l("a", 10000)), tip = true))
        assertEquals(VoidResult.Deleted, sales.voidInWindow(id, "v1"))
        val v = cash.cuadre(z); assertEquals(0L, v.salesTotal); assertEquals(0L, v.drawer.expected); assertEquals(0L, v.tip); assertTrue(v.refunds.isEmpty())
        val s = stats(); assertEquals(0L, s.totalMinor); assertTrue(s.top.isEmpty()); assertEquals(0L, s.base.tickets)
    }
    @Test fun f13_2_edit_rebuild_is_exact_to_the_centavo() {
        // Bug found: Editar venta folded the discount into the unit price and could change the total by a centavo.
        val tt = t(listOf(l("a", 3333, 3000), l("b", 1001, 7000), l("c", 4500, 1234)), tip = true, g = Discount.Percent(1000))
        val id = sell(tt)
        val again = CartMath.totals(CartMath.withToggles(EditCart.fromLines(sales.lines(id)), true, 1800), null, 1000)
        assertEquals(tt.taxableMinor, again.taxableMinor); assertEquals(tt.itbisMinor, again.itbisMinor); assertEquals(tt.tipMinor, again.tipMinor); assertEquals(tt.totalMinor, again.totalMinor)
        assertEquals(tt.lines.map { it.netMinor }, again.lines.map { it.netMinor })
    }
    @Test fun f13_3_edit_rebuild_without_discount_keeps_unit_price() {
        val id = sell(t(listOf(l("a", 3333, 3000))))
        assertEquals(3333L, EditCart.fromLines(sales.lines(id)).single().unitPriceMinor)
    }
    @Test fun f13_4_not_correctable_after_send_or_refund() {
        setupDgii(); settings.set(SendHold.KEY, "30")
        val id = sell(t(listOf(l("a", 10000))))
        assertTrue(sales.correctable(id)); sales.refund(id, "CASH", "r"); assertFalse(sales.correctable(id))
        assertEquals(VoidResult.AlreadySent, sales.voidInWindow(id, "v"))
    }

    // ---- F14 Reportes y Más vendidos
    @Test fun f14_1_report_total_excludes_tip_and_shows_it_apart() {
        sell(t(listOf(l("a", 10000)), tip = true)); sell(t(listOf(l("b", 10000)), itbis = false))
        val s = stats()
        assertEquals(11800L + 10000, s.totalMinor); assertEquals(1000L, s.tipMinor); assertEquals(1800L, s.base.itbisMinor); assertEquals(2L, s.base.tickets)
        assertEquals("payment mix includes the propina (money received)", 11800L + 1000 + 10000, s.base.paymentMix.values.sum())
    }
    @Test fun f14_2_top_sellers_for_every_period_grain() {
        val today = LocalDate.now(z)
        for (d in 0..40L step 5) { Clock.nowMs = { today.minusDays(d).atTime(12, 0).atZone(z).toInstant().toEpochMilli() }; sell(t(listOf(l("Café", 5000, 1000 + d * 1000)))) }
        Clock.nowMs = saved
        for ((from, grain) in listOf(today to Grain.HOUR, today.minusDays(6) to Grain.DAY, today.withDayOfMonth(1) to Grain.DAY, today.minusMonths(11).withDayOfMonth(1) to Grain.MONTH)) {
            val f = Periods.utc(from, z); val to = Periods.utc(today.plusDays(1), z)
            val s = reports.stats("p", f, to, f, f, grain)
            assertEquals(1, s.top.size); assertEquals(s.top.single().netMinor, s.base.netMinor)
            s.series.forEach { b -> when (grain) { Grain.HOUR -> assertTrue(b.key.length == 2); Grain.DAY -> LocalDate.parse(b.key); Grain.MONTH -> assertTrue(b.key.matches(Regex("\\d{4}-\\d{2}"))) } }
            assertEquals(s.totalMinor, s.series.sumOf { it.totalMinor })
        }
    }
    @Test fun f14_3_top_sellers_merge_same_product_and_order_by_amount() {
        sell(t(listOf(l("Café", 5000, 3000)))); sell(t(listOf(l("Pan", 1000, 10000), l("Café", 5000))))
        val top = stats().top
        assertEquals(listOf("Café", "Pan"), top.map { it.name }); assertEquals(4000L, top[0].qtyMilli); assertEquals(20000L, top[0].netMinor)
    }
    @Test fun f14_4_previous_period_comparison() {
        val (p1, p2) = Periods.previous(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 12, 1), java.time.Instant.parse("2026-11-10T12:00:00Z"), ZoneId.of("America/Santo_Domingo"), byMonth = true)
        assertTrue(p1.startsWith("2026-10-01")); assertTrue(p2 < "2026-10-11")
    }
    @Test fun f14_5_monthly_analytics_matches_report() {
        sell(t(listOf(l("a", 10000)), tip = true)); val m = analytics.months().first(); val ms = analytics.month(m)
        assertEquals(1L, ms.tickets); assertEquals(10000L, ms.netMinor); assertEquals(1800L, ms.itbisMinor)
    }

    // ---- F15 Cuadre de caja
    @Test fun f15_1_open_with_float_sell_cash_and_close_exact() {
        cash.openWith(100_000, z); sell(t(listOf(l("a", 10000)), tip = true))
        val v = cash.cuadre(z); assertEquals(1, v.activeStep.let { if (it == 3) 1 else 0 })
        assertEquals(100_000L + 12800, v.drawer.expected); assertEquals(1000L, v.tip); assertEquals(1000L, v.tipCash)
        val r = cash.close(112_800, null); assertEquals(0L, r.discrepancy)
        assertTrue(cash.cuadre(z).isClosed)
    }
    @Test fun f15_2_short_and_over() {
        sell(t(listOf(l("a", 10000))))
        assertEquals(Cuadre.Result.SHORT, Cuadre.result(cash.close(11000, null).discrepancy))
        assertEquals(Cuadre.Result.OVER, Cuadre.result(Cuadre.difference(500, 0)))
    }
    @Test fun f15_3_tip_cash_share_for_split_payment() {
        val tt = t(listOf(l("a", 10000)), tip = true)   // 128.00, tip 10
        sell(tt, pays = listOf(PaymentIn("CASH", 6400, tenderedMinor = 6400), PaymentIn("CARD", 6400)))
        val v = cash.cuadre(z); assertEquals(1000L, v.tip); assertEquals(500L, v.tipCash); assertEquals(6400L, v.drawer.expected)
    }

    // ---- F16 Facturas (lista, resumen, búsqueda)
    @Test fun f16_1_invoice_list_summary_and_search() {
        val id = sell(t(listOf(l("a", 10000)), tip = true), rnc = "131000002"); sell(t(listOf(l("b", 5000)), itbis = false))
        val (f, to) = InvRange.today(LocalDate.now(z))
        val all = inv.page(InvFilter(f, to)); assertEquals(2, all.size)
        assertEquals(12800L, all.first { it.saleId == id }.totalMinor)
        val sum = inv.summary(InvFilter(f, to)); assertEquals(11800L + 5000, sum.soldMinor); assertEquals(1800L, sum.itbis18Minor); assertEquals(5000L, sum.exemptMinor)
        assertEquals(1, inv.page(InvFilter(f, to, search = "131000002")).size); assertEquals(1, inv.page(InvFilter(f, to, search = "128.00")).size)
        assertEquals(1, inv.page(InvFilter(f, to, types = setOf(31))).size)
    }
}
