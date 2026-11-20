package com.listo.pos

import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import org.junit.Assert.*
import org.junit.Test

/** v10: correction window before sending to the DGII (edit / delete / automatic NC 34). */
class HoldTest {
    val db = JdbcDb.migrated()
    val settings = SettingsRepo(db); val seq = SequenceRepo(db)
    val sales = SalesRepo(db, FiscalRepo(db), CashRepo(db), settings)
    val inv = InvoiceRepo(db)
    val signer = RsaXmlDsigSigner({ TestCert.pair.first }, { TestCert.pair.second })
    val proc = EcfProcessor(db, settings, seq, { true }, { signer }, allowSimulated = true)
    val min = 60_000L

    private fun sell(key: String, price: Long = 7500): String {
        val t = CartMath.totals(listOf(CartLine("a", null, "Pan", qtyMilli = 2000, unitPriceMinor = price, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800)))
        return sales.checkout(CheckoutRequest(key, t, listOf(PaymentIn("CASH", t.totalMinor)), null, null, null))
    }
    private fun setup() {
        settings.saveBusiness(SettingsRepo.Business("Colmado Prueba SRL", null, "101000001", "Calle 1", null, "TESTECF"))
        settings.set("dgii.mode", "DEMO"); seq.add("TESTECF", 32, 1, 100, null, null); seq.add("TESTECF", 34, 1, 100, null, null)
    }
    private fun q(sale: String) = db.one("SELECT * FROM e_cf_queue WHERE sale_id=?", sale)!!
    private fun cash() = db.scalarLong("SELECT COALESCE(SUM(amount_minor),0) FROM cash_ledger")
    private val now get() = System.currentTimeMillis()

    @Test fun default_30_min_hold_and_settings() {
        assertEquals(30, SendHold.minutes(settings))
        settings.set(SendHold.KEY, "999"); assertEquals(60, SendHold.minutes(settings))
        settings.set(SendHold.KEY, "0"); val s = sell("a"); assertNull(q(s).str("hold_until"))
        assertEquals(23L, SendHold.minutesLeft(java.time.Instant.ofEpochMilli(1_000_000 + 22 * min + 5_000).toString(), 1_000_000))
        assertNull(SendHold.minutesLeft(java.time.Instant.ofEpochMilli(1_000).toString(), 2_000))
    }

    @Test fun worker_respects_hold_then_sends() {
        setup(); val s = sell("a"); assertEquals(1, proc.prepareAll())
        assertEquals("SIGNED", q(s).str("state")); assertNotNull(q(s).str("qr_url"))   // RI printable with QR right away
        assertEquals(0, proc.submitDue(SimulatedTransport(), now + 29 * min))
        assertEquals(0, q(s).int("attempts"))
        assertEquals(1, proc.submitDue(SimulatedTransport(), now + 31 * min))
    }

    @Test fun send_now_releases_hold() {
        setup(); val s = sell("a"); proc.prepareAll()
        proc.sendNow(s); assertEquals(1, proc.submitDue(SimulatedTransport(), now + 1_000))
        assertFalse(sales.correctable(s))
    }

    @Test fun delete_before_numbering_consumes_nothing() {
        val s = sell("a")          // DGII not configured: PENDING_SETUP, no e-NCF
        val c0 = cash(); assertTrue(c0 > 0)
        assertEquals(VoidResult.Deleted, sales.voidInWindow(s, "v1"))
        assertEquals(VoidResult.Done, sales.voidInWindow(s, "v1"))     // idempotent
        assertEquals(0L, cash()); assertEquals("NO_ENCF", q(s).str("void_mode"))
        setup(); assertEquals(0, proc.prepareAll())                   // voided sale never takes a number
        assertEquals(0L, db.scalarLong("SELECT COUNT(*) FROM encf_allocations"))
        val f = InvFilter("2000-01-01T00:00:00.000Z", "2100-01-01T00:00:00.000Z")
        assertEquals(InvStatus.VOIDED, inv.page(f).single().status)    // VOID mirror row is hidden
        assertEquals(0L, inv.summary(f).count); assertEquals(0L, inv.summary(f).soldMinor)
    }

    @Test fun delete_signed_not_delivered_voids_number_anecf_and_numbering_stays_consistent() {
        setup(); val a = sell("a"); proc.prepareAll(); assertEquals("E320000000001", q(a).str("encf"))
        assertEquals(VoidResult.NumberVoided, sales.voidInWindow(a, "v"))
        assertEquals("ANECF", q(a).str("void_mode")); assertEquals("DEAD", q(a).str("state"))
        assertEquals(listOf("E320000000001"), proc.pendingAnecf())
        val b = sell("b"); proc.prepareAll(); assertEquals("E320000000002", q(b).str("encf"))  // never reused, no gaps
        assertEquals(1, proc.submitDue(SimulatedTransport(), now + 61 * min))                 // only b goes out
        assertEquals(0, q(a).int("attempts"))
    }

    @Test fun delete_after_print_makes_nc34_sent_after_original() {
        setup(); val a = sell("a"); proc.prepareAll(); proc.markDelivered(a)
        assertEquals(VoidResult.CreditNote, sales.voidInWindow(a, "v")); proc.prepareAll()
        val nc = db.one("SELECT * FROM sales WHERE original_sale_id=?", a)!!
        assertEquals("REFUND", nc.str("kind")); assertEquals(34, nc.int("ecf_type"))
        assertTrue(q(nc.str("id")!!).str("xml_unsigned")!!.contains("E320000000001"))
        assertNull(q(a).str("hold_until")); assertNull(q(nc.str("id")!!).str("hold_until"))
        assertEquals(2, proc.submitDue(SimulatedTransport(), now + 1_000))
        val order = db.query("SELECT q.ecf_type FROM e_cf_attempts at JOIN e_cf_queue q ON q.id=at.queue_id ORDER BY at.started_at, q.created_at").map { it.int("ecf_type") }
        assertEquals(listOf(32, 34), order)
        assertEquals(0L, cash())
    }

    @Test fun edit_replaces_within_window() {
        setup(); val a = sell("a"); proc.prepareAll()
        val cart = EditCart.fromLines(sales.lines(a))
        assertEquals(CartMath.totals(cart).totalMinor, db.one("SELECT total_minor FROM sales WHERE id=?", a)!!.long("total_minor"))
        val t = CartMath.totals(cart.map { it.copy(qtyMilli = 3000) })
        val b = sales.checkout(CheckoutRequest("b", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null, null))
        assertEquals(VoidResult.NumberVoided, sales.voidInWindow(a, "edit-$b")); proc.prepareAll()
        assertEquals("E320000000002", q(b).str("encf"))
        assertEquals(t.totalMinor, cash())
    }

    @Test fun blocked_after_sending() {
        setup(); val a = sell("a"); proc.prepareAll()
        proc.submitDue(SimulatedTransport(), now + 31 * min)
        assertFalse(sales.correctable(a))
        assertEquals(VoidResult.AlreadySent, sales.voidInWindow(a, "v"))
        assertNull(q(a).str("void_mode"))
    }

    @Test fun refund_of_held_sale_releases_hold_so_nc_never_goes_first() {
        setup(); val a = sell("a"); sales.refund(a, "CASH", "r"); proc.prepareAll()
        assertNull(q(a).str("hold_until"))
        assertEquals(2, proc.submitDue(SimulatedTransport(), now + 1_000))
    }
}
