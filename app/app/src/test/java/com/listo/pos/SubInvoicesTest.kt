package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.listo.pos.data.*
import com.listo.pos.relay.RelayClient
import com.listo.pos.sub.*
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Base64

/** "Mis facturas": list of paid charges + PDF "Comprobante de pago" download/share. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubInvoicesTest {
    private fun idle() { repeat(15) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) } }
    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.catalog.items.size == 6) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private val J = """{"invoices":[{"id":"hp:1","number":"CP-000001","paid_at":1700000000000,"period_start":1700000000000,"period_end":1702592000000,"amount_cents":100000,"itbis_cents":15254},
        {"id":"hp:2","number":"CP-000002","paid_at":1702600000000,"period_start":1702600000000,"period_end":1705192000000,"amount_cents":100000,"itbis_cents":15254},{"id":"","amount_cents":5},{"id":"hp:z","amount_cents":0}]}"""
    private val PDF = "%PDF-1.4\n%%EOF".toByteArray()
    private val proof = object : SubProof { override fun token(rnc: String) = "$rnc.x"; override fun certDerB64(): String? = null; override fun sign(msg: ByteArray): ByteArray? = null }
    private fun relay(vm: AppVm, calls: MutableList<String>, offline: Boolean = false, pdfJson: String? = null) {
        vm.subClientFactory = { SubClient("https://relay.test", proof, { _, u, b, _ ->
            calls += u.substringAfter("/sub/v1/") + " " + b
            if (offline) throw java.io.IOException("offline")
            if (u.endsWith("/invoices")) J else pdfJson ?: """{"filename":"../x/comprobante CP-000002.pdf","content_type":"application/pdf","pdf_base64":"${Base64.getEncoder().encodeToString(PDF)}"}"""
        }) }
    }
    private fun withRnc(vm: AppVm) = SubStore(vm.g!!.settings).saveManual("131234567", "Colmado La Esquina")

    @Test fun parse_sorts_newest_first_and_drops_bad_rows() {
        assertEquals(listOf("hp:2", "hp:1"), SubInvoices.parse(J)!!.map { it.id })
        assertEquals(15254L, SubInvoices.parse(J)!![0].itbisCents)
        assertNull(SubInvoices.parse("nope")); assertNull(SubInvoices.parse("{}")); assertTrue(SubInvoices.parse("""{"invoices":[]}""")!!.isEmpty())
        assertEquals("a_b_c.pdf", SubInvoices.saneFilename("a b/c.pdf")); assertEquals("comprobante.pdf", SubInvoices.saneFilename(null)); assertEquals("x.pdf", SubInvoices.saneFilename("x"))
    }
    @Test fun client_sends_id_and_base64_and_never_returns_a_non_pdf() = kotlinx.coroutines.runBlocking {
        val seen = mutableListOf<String>()
        val ok = SubClient("https://r.test", proof, { _, u, b, _ -> seen += "$u $b"; """{"filename":"../../etc/p CP-1.pdf","pdf_base64":"${Base64.getEncoder().encodeToString(PDF)}"}""" })
        val (name, bytes) = ok.invoicePdf("131234567", "Colmado", "hp:2")
        assertTrue(bytes.decodeToString().startsWith("%PDF")); assertFalse(name.contains('/')); assertTrue(name.endsWith(".pdf"))
        assertTrue(seen[0].contains("/sub/v1/invoice-pdf") && seen[0].contains("\"id\":\"hp:2\"") && seen[0].contains("\"encoding\":\"base64\""))
        val bad = SubClient("https://r.test", proof, { _, _, _, _ -> """{"filename":"x.pdf","pdf_base64":"${Base64.getEncoder().encodeToString("<html>nope".toByteArray())}"}""" })
        assertEquals("respuesta", runCatching { bad.invoicePdf("131234567", null, "hp:2") }.exceptionOrNull().let { (it as SubError).code })
        val junk = SubClient("https://r.test", proof, { _, _, _, _ -> """{"pdf_base64":"%%%not base64"}""" })
        assertEquals("respuesta", runCatching { junk.invoicePdf("131234567", null, "hp:2") }.exceptionOrNull().let { (it as SubError).code })
    }
    @Test fun opening_mis_facturas_loads_caches_and_shows_the_list_offline_later() {
        val vm = vm(); withRnc(vm); val calls = mutableListOf<String>(); relay(vm, calls)
        vm.subOpenInvoices(); idle()
        assertEquals(Screen.SubInvoices, vm.screen); assertEquals(listOf("hp:2", "hp:1"), vm.subInvoices.map { it.id }); assertNull(vm.subMsg)
        assertTrue(calls.single().startsWith("invoices ") && calls.single().contains("\"rnc\":\"131234567\""))
        vm.back(); assertNotEquals(Screen.SubInvoices, vm.screen)
        // a new session with no network: the cached list is still there, with the friendly offline message
        val vm2 = vm(); relay(vm2, mutableListOf(), offline = true); vm2.subOpenInvoices(); idle()
        assertEquals(listOf("hp:2", "hp:1"), vm2.subInvoices.map { it.id }); assertEquals("sub_err_offline", vm2.subMsg)
    }
    @Test fun tapping_a_row_downloads_the_pdf_and_shares_it_and_unknown_ids_never_hit_the_network() {
        val vm = vm(); withRnc(vm); val calls = mutableListOf<String>(); relay(vm, calls); vm.subOpenInvoices(); idle(); calls.clear()
        val shared = mutableListOf<java.io.File>(); vm.subShareFile = { _, f -> shared += f }
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        vm.subOpenInvoice(ctx, "hp:nope"); idle(); assertTrue(calls.isEmpty() && shared.isEmpty())
        vm.subOpenInvoice(ctx, "hp:2"); idle()
        assertEquals(1, shared.size); assertTrue(shared[0].name.endsWith(".pdf") && shared[0].parentFile!!.name == "export"); assertTrue(shared[0].readBytes().decodeToString().startsWith("%PDF"))
        assertTrue(calls.single().startsWith("invoice-pdf ")); assertNull(vm.subMsg)
        // relay says it does not exist: friendly message, nothing shared
        vm.subClientFactory = { SubClient("https://r.test", proof, { _, _, _, _ -> throw RelayClient.HttpError(404, """{"error":"no_encontrada"}""") }) }
        vm.subOpenInvoice(ctx, "hp:1"); idle(); assertEquals("sub_inv_err_missing", vm.subMsg); assertEquals(1, shared.size)
    }
}
