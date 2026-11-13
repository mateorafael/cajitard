package com.listo.pos

import com.listo.pos.data.SettingsRepo
import com.listo.pos.relay.RelayClient
import com.listo.pos.sub.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.security.Signature
import java.util.Base64

private const val DAY = SubCore.DAY
private val NOW = 1_800_000_000_000L

private fun view(state: String, periodEnd: Long? = null, graceEnds: Long? = null, enforce: Boolean = true, offlineDays: Int = 7, cancel: Boolean = false) =
    SubView("131234567", "Colmado", state, periodEnd, graceEnds, cancel, null, enforce, false, false, 5, offlineDays, 149000, 1490000, "dop")

class SubGateTest {
    @Test fun never_checked_or_enforcement_off_means_open() {
        assertEquals(Gate(), SubCore.gate(null, null, 0, NOW))
        assertEquals(Gate(), SubCore.gate(view("expired", graceEnds = NOW - DAY, enforce = false), NOW - DAY, NOW, NOW))   // relay says ENFORCE=0
        assertEquals(Gate(), SubCore.gate(view("none", graceEnds = NOW - DAY), null, 0, NOW))                         // no successful check yet
    }
    @Test fun free_and_paid_are_open() {
        assertEquals(Gate(), SubCore.gate(view("free"), NOW, NOW, NOW + 400 * DAY - 1))
        assertEquals(Gate(), SubCore.gate(view("active", periodEnd = NOW + 10 * DAY, graceEnds = NOW + 15 * DAY), NOW, NOW, NOW + DAY))
    }
    @Test fun five_day_unpaid_grace_warns_with_countdown_then_blocks() {
        val end = NOW; val v = view("active", periodEnd = end, graceEnds = end + 5 * DAY)
        var g = SubCore.gate(v, end - DAY, end, end + 1)                  // just expired: red banner, 5 days
        assertTrue(g.warn); assertFalse(g.blocked); assertEquals(Gate.Reason.UNPAID, g.reason); assertEquals(5 * DAY - 1, g.remainingMs); assertEquals(5L to "d", SubCore.countdown(g.remainingMs))
        g = SubCore.gate(v, end + 2 * DAY, end + 4 * DAY, end + 4 * DAY + 3_600_000); assertTrue(g.warn); assertEquals(23L to "h", SubCore.countdown(g.remainingMs))
        g = SubCore.gate(v, end + 4 * DAY, end + 5 * DAY - 1, end + 5 * DAY - 1); assertTrue(g.warn)
        g = SubCore.gate(v, end + 4 * DAY, end + 5 * DAY, end + 5 * DAY); assertTrue(g.blocked); assertEquals(Gate.Reason.UNPAID, g.reason)
    }
    @Test fun big_red_day_countdown_runs_from_5_to_0() {
        assertEquals(listOf(5, 5, 4, 2, 1, 1, 0, 0), listOf(5 * DAY, 4 * DAY + 1, 4 * DAY, 1 * DAY + 1, DAY, 1L, 0L, -5L).map { com.listo.pos.ui.subDaysLeft(it) })
        val t = com.listo.pos.ui.I18n.ES.let { m -> { k: String -> m.getValue(k) } }
        assertEquals("5 DÍAS", com.listo.pos.ui.subDaysText(t, 5)); assertEquals("1 DÍA", com.listo.pos.ui.subDaysText(t, 1)); assertEquals("0 DÍAS", com.listo.pos.ui.subDaysText(t, 0))
        assertEquals("PAGAR SUSCRIPCIÓN", t("sub_alert_title")); assertEquals("PERDERÁS ACCESO A LA DGII", t("sub_alert_lose")); assertEquals("Pagar ahora", t("sub_pay_now"))
    }
    @Test fun countdown_units() {
        assertEquals(5L to "d", SubCore.countdown(5 * DAY)); assertEquals(1L to "d", SubCore.countdown(DAY)); assertEquals(2L to "d", SubCore.countdown(DAY + 1))
        assertEquals(7L to "h", SubCore.countdown(6 * 3_600_000L + 1)); assertEquals(1L to "h", SubCore.countdown(3_600_000)); assertEquals(0L to "lt1h", SubCore.countdown(59 * 60_000L))
    }
    @Test fun offline_tolerance_is_separate_from_the_unpaid_grace() {
        val paid = view("active", periodEnd = NOW + 60 * DAY, graceEnds = NOW + 65 * DAY)
        assertEquals(Gate(), SubCore.gate(paid, NOW, NOW, NOW + 7 * DAY))                                              // exactly 7 days offline: still fine
        val g = SubCore.gate(paid, NOW, NOW, NOW + 7 * DAY + 1)
        assertTrue(g.blocked); assertEquals(Gate.Reason.OFFLINE, g.reason)                                             // 7+ days without verifying: "connect to check"
        assertEquals(Gate(), SubCore.gate(view("free"), NOW, NOW, NOW + 30 * DAY))                                     // free never needs re-verification
        val unpaid = view("expired", periodEnd = NOW - DAY, graceEnds = NOW + 4 * DAY)
        assertTrue(SubCore.gate(unpaid, NOW, NOW, NOW).warn)                                                           // warning while offline-fresh
        assertEquals(Gate.Reason.UNPAID, SubCore.gate(unpaid, NOW, NOW, NOW + 4 * DAY).reason)                         // after grace: unpaid, not offline
        val stale = SubCore.gate(unpaid, NOW - 8 * DAY, NOW, NOW); assertTrue(stale.blocked); assertEquals(Gate.Reason.OFFLINE, stale.reason)   // unpaid AND not verified for 8 days
    }
    @Test fun setting_the_clock_back_does_not_extend_any_grace() {
        val v = view("active", periodEnd = NOW, graceEnds = NOW + 5 * DAY)
        assertTrue(SubCore.gate(v, NOW, NOW + 6 * DAY, NOW - 30 * DAY).blocked)                                       // device clock moved back, maxSeen remembers
        assertTrue(SubCore.gate(view("active", periodEnd = NOW + 100 * DAY, graceEnds = NOW + 105 * DAY), NOW, NOW + 20 * DAY, NOW).blocked)   // 20 days seen since last check -> offline rule
    }
    @Test fun access_mirrors_the_relay_rules() {
        assertEquals("ok", SubCore.access(view("free"), NOW)); assertEquals("ok", SubCore.access(view("active", periodEnd = NOW + 1, graceEnds = NOW + 9), NOW))
        assertEquals("warn", SubCore.access(view("active", periodEnd = NOW, graceEnds = NOW + 9), NOW)); assertEquals("blocked", SubCore.access(view("past_due", graceEnds = NOW), NOW))
    }
    @Test fun view_parses_the_relay_json() {
        val v = SubView.parse("""{"rnc":"131234567","name":"Colmado A","state":"expired","access":"warn","period_end":1800000000000,"grace_ends":1800432000000,"cancel_at_period_end":false,"can_manage":true,
          "enforce":true,"payments_available":true,"grace_days":5,"offline_days":7,"prices":{"currency":"dop","monthly":{"amount_cents":149000},"annual":{"amount_cents":1490000}}}""")!!
        assertEquals(1_800_000_000_000L, v.periodEnd); assertEquals(1_800_432_000_000L, v.graceEnds); assertEquals(149000L, v.monthlyCents); assertTrue(v.canManage && v.paymentsAvailable && v.enforce)
        assertNull(SubView.parse("nope"))
    }
}

class SubClientTest {
    private val rnc = "131234567"
    private class Fake : suspend (String, String, String?, String?) -> String {
        val calls = mutableListOf<List<String?>>(); var fail: Pair<Int, String>? = null
        override suspend fun invoke(m: String, u: String, b: String?, t: String?): String {
            calls += listOf(u.substringAfter("/sub/v1/"), b, t); fail?.let { throw RelayClient.HttpError(it.first, it.second) }
            return when (u.substringAfter("/sub/v1/")) { "challenge" -> """{"challenge":"131234567.99.abc.sig","expires_in":300}"""; "checkout" -> """{"url":"https://pay.example/c/1"}"""
                "portal" -> """{"url":"https://pay.example/p/1"}"""; else -> """{"state":"none","period_end":null,"prices":{"currency":"dop","monthly":{"amount_cents":149000},"annual":{"amount_cents":1490000}}}""" }
        }
    }
    private fun proof(token: String? = null, cert: Boolean = true) = object : SubProof {
        override fun token(rnc: String) = token?.takeIf { it.startsWith("$rnc.") }
        override fun certDerB64() = if (cert) Base64.getEncoder().encodeToString(TestCert.pair.second.encoded) else null
        override fun sign(msg: ByteArray) = if (cert) Signature.getInstance("SHA256withRSA").run { initSign(TestCert.pair.first); update(msg); sign() } else null
    }
    @Test fun certificate_proof_signs_the_challenge_with_the_action_and_the_relay_can_verify_it() = runBlocking {
        val f = Fake(); val c = SubClient("https://relay.test", proof(), f)
        c.statusJson(rnc, "Colmado A")
        assertEquals("challenge", f.calls[0][0]); val body = f.calls[1][1]!!
        assertEquals("status", f.calls[1][0]); assertNull(f.calls[1][2])
        @Suppress("UNCHECKED_CAST") val m = com.listo.pos.relay.MiniJson.parse(body) as Map<String, Any?>
        assertEquals(rnc, m["rnc"]); assertEquals("131234567.99.abc.sig", m["challenge"])
        val ok = Signature.getInstance("SHA256withRSA").run { initVerify(TestCert.pair.second.publicKey); update("cajitard-sub|131234567.99.abc.sig|status".toByteArray()); verify(Base64.getDecoder().decode(m["sig"] as String)) }
        assertTrue(ok); assertEquals(Base64.getEncoder().encodeToString(TestCert.pair.second.encoded), m["cert"])
    }
    @Test fun relay_token_is_used_when_it_belongs_to_the_rnc_and_no_challenge_is_needed() = runBlocking {
        val f = Fake(); SubClient("https://relay.test", proof(token = "131234567.secret", cert = false), f).statusJson(rnc, null)
        assertEquals(1, f.calls.size); assertEquals("131234567.secret", f.calls[0][2])
        val g = Fake(); try { SubClient("https://relay.test", proof(token = "999999999.x", cert = false), g).statusJson(rnc, null); fail() } catch (e: SubError) { assertEquals("sin_certificado", e.code) }
        assertTrue(g.calls.isEmpty())
    }
    @Test fun checkout_portal_and_errors() = runBlocking {
        val f = Fake(); val c = SubClient("https://relay.test", proof(), f)
        assertEquals("https://pay.example/c/1", c.checkoutUrl(rnc, "X", annual = true)); assertTrue(f.calls.last()[1]!!.contains("\"interval\":\"annual\""))
        assertEquals("https://pay.example/p/1", c.portalUrl(rnc, "X"))
        f.fail = 400 to """{"error":"codigo_invalido"}"""; try { c.redeemJson(rnc, "X", "NOPE"); fail() } catch (e: SubError) { assertEquals("codigo_invalido", e.code); assertEquals(400, e.http) }
        f.fail = 503 to """{"error":"pagos_no_disponibles"}"""; try { c.checkoutUrl(rnc, "X", false); fail() } catch (e: SubError) { assertEquals("pagos_no_disponibles", e.code) }
        try { SubClient("https://relay.test", proof(cert = false), Fake()).statusJson(rnc, null); fail() } catch (e: SubError) { assertEquals("sin_certificado", e.code) }
    }
}

class SubStoreTest {
    @Test fun saves_loads_and_the_clock_high_water_mark_never_goes_down() {
        val s = SubStore(SettingsRepo(JdbcDb.migrated()))
        assertNull(s.load().view); assertNull(s.load().lastOkMs)
        s.saveOk("""{"state":"free","enforce":true,"prices":{"currency":"dop","monthly":{"amount_cents":149000},"annual":{"amount_cents":1490000}}}""", NOW)
        var l = s.load(); assertEquals("free", l.view!!.state); assertEquals(NOW, l.lastOkMs); assertEquals(NOW, l.maxSeenMs)
        s.touch(NOW - 5 * DAY); assertEquals(NOW, s.load().maxSeenMs); s.touch(NOW + DAY); assertEquals(NOW + DAY, s.load().maxSeenMs)
        s.saveManual("131234567", "Colmado"); assertEquals("131234567" to "Colmado", s.manualRnc())
    }
    @Test fun checks_on_launch_then_daily_and_retries_after_a_failure() {
        val s = SubStore(SettingsRepo(JdbcDb.migrated()))
        assertTrue(s.needsCheck(NOW, s.load(), false))                                                                 // never checked
        s.saveOk("""{"state":"none","prices":{}}""", NOW)
        assertFalse(s.needsCheck(NOW + 3_600_000, s.load(), false)); assertTrue(s.needsCheck(NOW + 3_600_000, s.load(), true))
        assertTrue(s.needsCheck(NOW + DAY + 1, s.load(), false))                                                       // daily
        s.saveTry(NOW + DAY + 1); assertFalse(s.needsCheck(NOW + DAY + 60_000, s.load(), false)); assertTrue(s.needsCheck(NOW + DAY + 31 * 60_000, s.load(), false))
        assertTrue(s.needsCheck(NOW - DAY, s.load(), false))                                                           // clock went back
    }
}
