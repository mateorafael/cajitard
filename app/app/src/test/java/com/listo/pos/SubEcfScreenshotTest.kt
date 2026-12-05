package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.listo.pos.sub.SubInvoices
import com.listo.pos.sub.SubStore
import com.listo.pos.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Suscripción → "RNC para crédito fiscal" and "Factura e-CF" on each charge (screens in /workspace/listo-pos-subecf/screens/sub-ecf/). */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h900dp-xhdpi")
class SubEcfScreenshotTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos-subecf/screens/sub-ecf"
    private val D = 86_400_000L
    private val NOW = 1_795_800_000_000L   // 27-11-2026
    private val calls = mutableListOf<Pair<String, String?>>()
    private var buyer: String? = null

    private fun status() = """{"rnc":"131234567","name":"Colmado La Esquina SRL","state":"active","period_end":${NOW + 21 * D},"grace_ends":${NOW + 26 * D},"cancel_at_period_end":false,"can_manage":true,"enforce":false,"payments_available":true,"grace_days":5,"offline_days":7,""" +
        """"buyer_rnc":${buyer?.let { "\"$it\"" } ?: "null"},"ecf_available":true,"prices":{"currency":"dop","monthly":{"amount_cents":100000},"annual":{"amount_cents":1000000}}}"""
    private val invoices = """{"invoices":[
      {"id":"hp:in_2","number":"CP-000002","paid_at":${NOW},"period_start":${NOW},"period_end":${NOW + 30 * D},"amount_cents":100000,"base_cents":84746,"itbis_cents":15254,"currency":"dop","interval":"monthly",
       "ecf":{"encf":"E310000000001","type":31,"type_name":"Factura de Crédito Fiscal Electrónica","status":"ACCEPTED","status_label":"Aceptada por la DGII","qr_url":"https://ecf.dgii.gov.do/certecf/consultatimbre?rncemisor=40226274773&rnccomprador=101010632&encf=E310000000001&fechaemision=27-11-2026&montototal=1000.00&fechafirma=27-11-2026%2015%3A59%3A30&codigoseguridad=nJzkF5","security_code":"nJzkF5","issue_date":"27-11-2026","buyer_rnc":"101010632","test":true,"env":"certecf"}},
      {"id":"hp:in_1","number":"CP-000001","paid_at":${NOW - 30 * D},"period_start":${NOW - 30 * D},"period_end":${NOW},"amount_cents":100000,"base_cents":84746,"itbis_cents":15254,"currency":"dop","interval":"monthly",
       "ecf":{"encf":"E320000000001","type":32,"type_name":"Factura de Consumo Electrónica","status":"SENT","status_label":"Enviada, en proceso en la DGII","qr_url":"https://fc.dgii.gov.do/certecf/consultatimbrefc?rncemisor=40226274773&encf=E320000000001&montototal=1000.00&codigoseguridad=oGboQL","security_code":"oGboQL","issue_date":"28-10-2026","buyer_rnc":null,"test":true,"env":"certecf"}}]}"""

    private fun vm(): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Graph.reset(); Graph.get(app).catalog.loadDemo()
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null) { vm.clock = { NOW }
            val st = SubStore(vm.g!!.settings); st.saveOk(status(), NOW - 3_600_000); st.touch(NOW); st.saveManual("131234567", "Colmado La Esquina SRL"); vm.subSnap = st.load()
            vm.subClientFactory = { com.listo.pos.sub.SubClient("https://relay.test", object : com.listo.pos.sub.SubProof { override fun token(rnc: String) = "$rnc.x"; override fun certDerB64(): String? = null; override fun sign(msg: ByteArray): ByteArray? = null }) { _, u, b, _ ->
                calls += u to b
                when {
                    u.endsWith("/billing") -> { buyer = Regex("\"buyer_rnc\":\"(\\d*)\"").find(b!!)!!.groupValues[1].ifEmpty { null }; """{"ok":true,"buyer_rnc":${buyer?.let { "\"$it\"" } ?: "null"}}""" }
                    u.endsWith("/invoices") -> invoices
                    u.endsWith("/ecf-pdf") -> """{"filename":"E310000000001.pdf","content_type":"application/pdf","pdf_base64":"${java.util.Base64.getEncoder().encodeToString("%PDF-1.4 e-CF".toByteArray())}"}"""
                    else -> status()
                } } }
            return vm }; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun settle() { rule.waitForIdle(); repeat(10) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(40) }; rule.waitForIdle() }

    @Test fun e1_credito_fiscal_card() { RuntimeEnvironment.setQualifiers("+w1024dp-h1400dp"); val vm = vm()
        rule.setContent { ListoTheme { SubscriptionScreen(vm) } }; settle()
        rule.onNodeWithTag("sub_cf_card").assertExists(); rule.onNodeWithText("RNC para crédito fiscal", useUnmergedTree = true).assertExists()
        rule.onRoot().captureRoboImage("$out/sub-ecf-1-rnc-credito-fiscal-vacio.png")
        // a bad RNC (check digit) is refused here, before calling the relay
        rule.onNodeWithTag("sub_cf_rnc").performTextInput("101010633"); settle(); rule.onNodeWithTag("sub_cf_save").performClick(); settle()
        assertEquals("sub_cf_bad", vm.subMsg); assertTrue(calls.none { it.first.endsWith("/billing") })
        rule.onRoot().captureRoboImage("$out/sub-ecf-2-rnc-invalido.png")
        rule.onNodeWithTag("sub_cf_rnc").performTextReplacement("101010632"); settle()
        rule.onNodeWithTag("sub_cf_save").performClick(); settle(); repeat(5) { settle() }
        assertTrue("calls=$calls msg=${vm.subMsg}", calls.any { it.first.endsWith("/billing") && it.second!!.contains("\"buyer_rnc\":\"101010632\"") }); assertEquals("101010632", buyer)
        assertEquals("sub_cf_saved", vm.subMsg); assertEquals("101010632", vm.subSnap.view?.buyerRnc)
        rule.onNodeWithText("Ahora tus facturas salen a: 101010632", useUnmergedTree = true).assertExists()
        rule.onRoot().captureRoboImage("$out/sub-ecf-3-rnc-guardado.png")
        rule.onNode(hasScrollAction()).performScrollToNode(hasTestTag("sub_cf_save")); settle()
        rule.onRoot().captureRoboImage("$out/sub-ecf-3b-rnc-guardado-abajo.png") }

    @Test fun e2_mis_facturas_with_ecf() { val vm = vm(); vm.subInvoices = SubInvoices.parse(invoices)!!
        assertEquals("E310000000001", vm.subInvoices[0].ecf?.encf); assertEquals(31, vm.subInvoices[0].ecf?.type); assertTrue(vm.subInvoices[1].ecf!!.test)
        rule.setContent { ListoTheme { SubInvoicesScreen(vm) } }; settle()
        rule.onNodeWithTag("sub_ecf_hp:in_2").assertExists(); rule.onNodeWithTag("sub_ecf_hp:in_1").assertExists()
        rule.onRoot().captureRoboImage("$out/sub-ecf-4-mis-facturas.png") }

    @Test fun e3_ecf_dialog_share_and_print() { val vm = vm(); vm.subInvoices = SubInvoices.parse(invoices)!!
        var shared: String? = null; var printed: String? = null
        vm.subShareFile = { _, f -> shared = f.name }; vm.subPrintFile = { _, f -> printed = f.name }
        rule.setContent { ListoTheme { SubInvoicesScreen(vm) } }; settle()
        rule.onNodeWithTag("sub_ecf_hp:in_2").performClick(); settle()
        rule.onNodeWithTag("sub_ecf_dialog").assertExists(); rule.onNodeWithTag("sub_ecf_qr").assertExists()
        rule.onNodeWithTag("sub_ecf_status", useUnmergedTree = true).assertTextEquals("Aceptada por la DGII")
        captureScreenRoboImage("$out/sub-ecf-5-factura-e31.png")
        rule.onNodeWithTag("sub_ecf_share").performClick(); settle(); repeat(5) { settle() }
        assertEquals("E310000000001.pdf", shared); assertTrue(calls.any { it.first.endsWith("/ecf-pdf") && it.second!!.contains("\"id\":\"hp:in_2\"") })
        rule.onNodeWithTag("sub_ecf_print").performClick(); settle(); repeat(5) { settle() }
        assertEquals("E310000000001.pdf", printed) }

    @Test fun e4_ecf_dialog_consumo_en_proceso() { val vm = vm(); vm.subInvoices = SubInvoices.parse(invoices)!!
        rule.setContent { ListoTheme { SubInvoicesScreen(vm) } }; settle()
        rule.onNodeWithTag("sub_ecf_hp:in_1").performClick(); settle()
        rule.onNodeWithText("Prueba: esta factura es del ambiente de prueba de la DGII y no tiene validez fiscal.", useUnmergedTree = true).assertExists()
        captureScreenRoboImage("$out/sub-ecf-6-factura-e32-en-proceso.png") }
}
