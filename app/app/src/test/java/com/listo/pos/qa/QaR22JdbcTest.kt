package com.listo.pos.qa

import com.listo.pos.*
import com.listo.pos.core.*
import com.listo.pos.data.*
import com.listo.pos.ecf.*
import org.junit.Assert.*
import org.junit.Test

/** 0.9.22 (plain JDBC): an old demo setting goes back to the real setup and the app's processor never simulates. */
class QaR22JdbcTest {
    private fun repo(): Triple<JdbcDb, SettingsRepo, SequenceRepo> { val db = JdbcDb.migrated(); return Triple(db, SettingsRepo(db), SequenceRepo(db)) }

    @Test fun d01_old_demo_setting_goes_back_to_the_real_setup() {
        val (_, s, _) = repo()
        s.set("dgii.mode", "DEMO"); assertEquals("NONE", DemoOff.apply(s, hasCertificate = false)); assertEquals("NONE", s.get("dgii.mode"))
        s.set("dgii.mode", "DEMO"); assertEquals("DIRECT", DemoOff.apply(s, hasCertificate = true)); assertEquals("DIRECT", s.get("dgii.mode"))
        s.set("dgii.mode", "DEMO"); s.set("dgii.provider.url", "https://prov.example"); assertEquals("PROVIDER", DemoOff.apply(s, hasCertificate = true))
        s.set("dgii.mode", "DIRECT"); assertNull("a real setup is left alone", DemoOff.apply(s, true)); assertEquals("DIRECT", s.get("dgii.mode"))
    }
    @Test fun d02_the_app_ignores_demo_mode_even_if_it_is_still_saved() {
        val (db, s, seq) = repo()
        s.saveBusiness(SettingsRepo.Business("Colmado SRL", null, "101000001", "Calle 1", null, "TESTECF")); s.set("dgii.mode", "DEMO")
        seq.add("TESTECF", 32, 1, 100, null, null)
        val sales = SalesRepo(db, FiscalRepo(db), CashRepo(db), s)
        val t = CartMath.totals(listOf(CartLine("a", null, "x", qtyMilli = 1000, unitPriceMinor = 10000, taxClass = TaxClass.ITBIS_STANDARD, taxBp = 1800)))
        sales.checkout(CheckoutRequest("k1", t, listOf(PaymentIn("CASH", t.totalMinor)), null, null))
        val app = EcfProcessor(db, s, seq, { true }, { NoSigner })      // how the app builds it (no simulator)
        assertNull("no simulated transport", app.transport()); assertFalse("setup is not 'complete' in demo", app.setupStatus().complete)
        assertEquals("nothing is prepared or 'sent' by a simulator", 0, app.prepareAll())
        assertEquals("the sale waits for a real setup", "PENDING_SETUP", db.one("SELECT state FROM e_cf_queue")!!.str("state"))
    }
}
