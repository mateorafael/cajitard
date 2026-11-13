package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.listo.pos.relay.RelayClient
import com.listo.pos.sub.SubClient
import com.listo.pos.sub.SubProof
import com.listo.pos.sub.SubStore
import com.listo.pos.data.*
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** "Tengo un código" works before any RNC is saved: it uses the RNC typed on the screen, checks it, and saves RNC + name only when the code works. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubRedeemTest {
    private fun idle() { repeat(15) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) } }
    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private val free = """{"rnc":"131234567","name":"Colmado","state":"free","period_end":null,"grace_ends":null,"enforce":true,"payments_available":true,"can_manage":false,"grace_days":5,"offline_days":7,"prices":{"currency":"dop","monthly":{"amount_cents":100000},"annual":{"amount_cents":1000000}}}"""
    private fun client(vm: AppVm, calls: MutableList<String>, fail: Pair<Int, String>? = null) {
        vm.subClientFactory = { SubClient("https://relay.test", object : SubProof {
            override fun token(rnc: String) = "$rnc.x"; override fun certDerB64(): String? = null; override fun sign(msg: ByteArray): ByteArray? = null
        }, { _, u, b, _ -> calls += u.substringAfter("/sub/v1/") + " " + b; fail?.let { throw RelayClient.HttpError(it.first, it.second) }; free }) }
    }
    private fun manual(vm: AppVm) = SubStore(vm.g!!.settings).manualRnc()

    @Test fun invalid_typed_rnc_gets_a_clear_message_and_nothing_is_sent_or_saved() {
        val vm = vm(); val calls = mutableListOf<String>(); client(vm, calls)
        for (bad in listOf("", "1234", "13123456", "1312345678")) { vm.subRedeem("CODIGO", bad, "Colmado"); idle(); assertEquals("sub_err_rnc for '$bad'", "sub_err_rnc", vm.subMsg) }
        assertTrue(calls.isEmpty()); assertEquals(null to null, manual(vm))
    }
    @Test fun valid_typed_rnc_saves_rnc_and_name_and_redeems_in_one_step() {
        val vm = vm(); val calls = mutableListOf<String>(); client(vm, calls)
        vm.subRedeem("CODIGO", "131-234-567", " Colmado La Esquina "); idle()
        assertEquals("sub_code_ok", vm.subMsg)
        assertEquals("131234567" to "Colmado La Esquina", manual(vm))
        assertEquals("free", vm.subSnap.view?.state)
        assertEquals(1, calls.size); assertTrue(calls[0].startsWith("redeem ") && calls[0].contains("\"rnc\":\"131234567\"") && calls[0].contains("CODIGO"))
    }
    @Test fun a_wrong_code_does_not_save_the_rnc() {
        val vm = vm(); val calls = mutableListOf<String>(); client(vm, calls, 400 to """{"error":"codigo_invalido"}""")
        vm.subRedeem("NOPE", "131234567", "Colmado"); idle()
        assertEquals("sub_err_code", vm.subMsg); assertEquals(null to null, manual(vm))
    }
    @Test fun with_a_saved_rnc_the_saved_one_wins() {
        val vm = vm(); val calls = mutableListOf<String>(); client(vm, calls)
        SubStore(vm.g!!.settings).saveManual("101000001", "Saved SRL")
        vm.subRedeem("CODIGO", "131234567", "Other"); idle()
        assertTrue(calls[0].contains("\"rnc\":\"101000001\"")); assertEquals("101000001" to "Saved SRL", manual(vm))
    }
}
