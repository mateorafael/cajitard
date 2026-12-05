package com.listo.pos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.listo.pos.cf.CfNode
import com.listo.pos.core.UuidV7
import com.listo.pos.data.SettingsRepo
import com.listo.pos.ecf.RsaXmlDsigSigner
import com.listo.pos.ui.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Base64

/** Screens of the new "Cloudflare" section, the DGII "Recibir facturas" step and "Facturas recibidas". Example data only; Cloudflare is faked. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1024dp-h1500dp-xhdpi")
class CloudflareShotsTest {
    @get:Rule val rule = createComposeRule()
    private val out = "/workspace/listo-pos/screens/cloudflare"
    private val rnc = "131000002"
    private var fake = FakeCf(rnc)
    @Before fun freshGraph() { Graph::class.java.getDeclaredField("g").apply { isAccessible = true }.set(null, null); Graph.cfHttpForTests = fake }
    @After fun noFake() { Graph.cfHttpForTests = null }
    private fun idle() { repeat(25) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(25) }; rule.waitForIdle() }
    private fun vm(setup: (Graph) -> Unit = {}): AppVm {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val g = Graph.get(app); biz(g); setup(g)
        val vm = AppVm(app)
        repeat(200) { if (vm.g != null && vm.setup != null) return vm; shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        error("vm not ready")
    }
    private fun biz(g: Graph) = g.settings.saveBusiness(SettingsRepo.Business("Colmado Ejemplo SRL", "Colmado Ejemplo", rnc, "Calle Ejemplo 1", "8090000000", "CERTECF"))
    private fun connected(g: Graph, sub: String? = "colmado-ejemplo") { val s = g.settings
        s.set("cf.token", "x"); s.set("cf.account", "acc123"); s.set("cf.account_name", "Colmado Ejemplo"); s.set("cf.subdomain", sub); s.set("cf.pull", "PULL") }
    private fun installed(g: Graph) { connected(g); val s = g.settings
        s.set("cf.url", "https://cajitard-ecf.colmado-ejemplo.workers.dev"); s.set("cf.installed_v", CfNode.TEMPLATE_VERSION); s.set("cf.tested", "0")
        s.set("cf.cert_sha", CfNode.sha(Base64.getEncoder().encodeToString(TestCert.pair.second.encoded))) }
    private fun green(g: Graph) { installed(g); g.settings.set("cf.tested", "1"); g.settings.set("cf.health_ok", "1795795200000"); g.settings.set("cf.health_fail", "0") }
    private fun cf(name: String, step: Int, setup: (Graph) -> Unit = {}, act: () -> Unit = {}) {
        val v = vm(setup); rule.setContent { ListoTheme { CloudflareScreen(v, step) } }; idle(); act(); idle()
        rule.onRoot().captureRoboImage("$out/$name.png")
    }

    @Test fun c01_porque() = cf("01-por-que", 0)
    @Test fun c01b_ayuda() = cf("01b-necesito-ayuda", 0) { rule.onNodeWithContentDescription("cf_need_help").performClick() }
    @Test fun c01c_que_es() = cf("01c-que-es-esto", 0) { rule.onNodeWithContentDescription("cf_what").performClick() }
    @Test fun c02_cuenta() = cf("02-crear-cuenta", 1)
    @Test fun c03_token() = cf("03-crear-llave", 2)
    @Test fun c04_conectar() = cf("04-conectar", 3)
    @Test fun c04b_escoger_direccion() = cf("04b-escoger-direccion", 3, { connected(it, null) })
    @Test fun c04c_conectado() = cf("04c-conectado", 3, { connected(it) })
    @Test fun c05_instalar() = cf("05-instalar", 4, { connected(it) })
    @Test fun c05b_instalado() = cf("05b-instalado", 4, ::installed)
    @Test fun c06_prueba_ok() = cf("06-prueba-verde", 5, ::installed) {
        rule.onNodeWithText("📡 Probar mi buzón").performClick()
        rule.waitUntil(10_000) { idle(); rule.onAllNodesWithText("Tu buzón está listo y en línea").fetchSemanticsNodes().isNotEmpty() }
    }
    @Test fun c06b_prueba_falla() { fake = FakeCf(rnc, Certs.supplier); Graph.cfHttpForTests = fake   // the inbox answers, but signs with another certificate
        cf("06b-prueba-falla", 5, ::installed) { rule.onNodeWithText("📡 Probar mi buzón").performClick()
            rule.waitUntil(10_000) { idle(); rule.onAllNodesWithText("Algo no está bien todavía", substring = true).fetchSemanticsNodes().isNotEmpty() } } }
    @Test fun c07_direcciones() = cf("07-direcciones-dgii", 6, ::green) {
        rule.onNodeWithText("https://cajitard-ecf.colmado-ejemplo.workers.dev/certecf/fe/recepcion/api/ecf").assertExists() }
    @Test fun c07b_dominio_propio() = cf("07b-dominio-propio", 6, ::green) {
        rule.onNodeWithText("¿La DGII no aceptó tu dirección workers.dev?").performScrollTo().performClick(); idle()
        rule.onNodeWithText("Si la DGII no acepta tu dirección workers.dev, puedes usar tu propio dominio").performScrollTo() }
    @Test fun c07d_donde_pegar() = cf("07d-donde-pegar", 6, ::green) {
        rule.onNodeWithText("Prueba del mismo portal", substring = true).performScrollTo(); idle()
        rule.onNodeWithText("A. Si te estás certificando: Portal de Certificación (postulación)").assertExists() }
    @Test fun c07e_oficina_virtual() = cf("07e-oficina-virtual", 6, ::green) {
        rule.onNodeWithText("Guarda los cambios.", substring = true).performScrollTo(); idle()
        rule.onNodeWithText("Abre el menú Facturación Electrónica y toca Mantenimiento Directorio FE.").assertExists() }
    @Test fun c07c_caido() { fake.online = false; cf("07c-buzon-no-responde", 6, { green(it); it.settings.set("cf.health_fail", "3") }) {
        rule.onAllNodesWithText("Tu buzón de Cloudflare no responde", substring = true).onFirst().assertExists() } }

    // ---- DGII wizard: new step "Recibir facturas (Directorio FE)"
    private fun dgii(name: String, setup: (Graph) -> Unit) {
        val v = vm(setup); rule.setContent { ListoTheme { DgiiWizardScreen(v, WizStep.RECIBIR.ordinal) } }; idle()
        rule.onRoot().captureRoboImage("$out/$name.png")
    }
    @Test fun d01_dgii_pendiente() = dgii("dgii-recibir-pendiente") {}
    @Test fun d02_dgii_urls() = dgii("dgii-recibir-direcciones", ::green)

    // ---- Facturas recibidas (list + detail)
    private fun ecf(n: String, emisor: String, encf: String, tot: String, day: Int) = RsaXmlDsigSigner({ Certs.supplier.first }, { Certs.supplier.second }).sign(
        "<ECF><Encabezado><Version>1.0</Version><IdDoc><TipoeCF>31</TipoeCF><eNCF>$encf</eNCF></IdDoc><Emisor><RNCEmisor>$emisor</RNCEmisor>" +
        "<RazonSocialEmisor>$n</RazonSocialEmisor><FechaEmision>$day-11-2026</FechaEmision></Emisor><Comprador><RNCComprador>$rnc</RNCComprador></Comprador>" +
        "<Totales><MontoTotal>$tot</MontoTotal><TotalITBIS>${"%.2f".format(tot.toDouble() / 1.18 * 0.18)}</TotalITBIS></Totales></Encabezado></ECF>", "ECF").xml
    private fun seedReceived(g: Graph): String {
        listOf(Triple("Distribuidora Caribe SRL", "E310000000021", "5900.00"), Triple("Panadería La Espiga", "E310000000108", "1180.00"), Triple("Embotelladora del Norte", "E310000004410", "23600.00")).forEachIndexed { k, (n, encf, tot) ->
            g.cf.store(mapOf("id" to UuidV7.new(), "kind" to "ecf", "env" to "ecf", "xml" to ecf(n, "10100000$k", encf, tot, 25 - k), "arecf" to "<ARECF/>", "estado" to 0,
                "receivedAt" to java.time.Instant.now().minusSeconds(3600L * (k + 1)).toString()))
        }
        return g.received.list().first().id
    }
    @Test fun r01_recibidas_lista() { val v = vm { green(it); seedReceived(it) }; rule.setContent { ListoTheme { RecibidasScreen(v) } }; idle()
        rule.onNodeWithText("Distribuidora Caribe SRL", substring = true).assertExists(); rule.onRoot().captureRoboImage("$out/recibidas-lista.png") }
    @Test fun r02_recibida_detalle() { var id = ""; val v = vm { green(it); id = seedReceived(it) }; rule.setContent { ListoTheme { RecibidaDetailScreen(v, id) } }; idle()
        rule.onRoot().captureRoboImage("$out/recibidas-detalle.png") }
    @Test fun r03_recibidas_sin_configurar() { val v = vm(); rule.setContent { ListoTheme { RecibidasScreen(v) } }; idle()
        rule.onAllNodesWithText("Configurar Cloudflare", substring = true).onFirst().assertExists(); rule.onRoot().captureRoboImage("$out/recibidas-sin-configurar.png") }
    @Test fun r04_recibidas_pull() {
        fake.inbox += mapOf("id" to "n1", "kind" to "ecf", "env" to "ecf", "xml" to ecf("Ferretería Ochoa", "101000009", "E310000000555", "3540.00", 27),
            "arecf" to "<ARECF/>", "estado" to 0, "receivedAt" to java.time.Instant.now().toString())
        val v = vm(::green); rule.setContent { ListoTheme { RecibidasScreen(v) } }
        rule.waitUntil(10_000) { idle(); rule.onAllNodesWithText("Ferretería Ochoa", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("pulled then deleted on Cloudflare", fake.inbox.isEmpty())
    }

    // ---- Opciones (menu tile) + alert on the sales screen when the inbox is down
    @Test fun m01_menu() { val v = vm(); rule.setContent { ListoTheme { MenuScreen(v) } }; idle(); rule.onRoot().captureRoboImage("$out/menu-opciones.png") }
    @Test fun m02_pos_alerta() { fake.online = false
        val v = vm { green(it); it.settings.set("cf.health_fail", "2") }; rule.setContent { ListoTheme { PosScreen(v) } }; idle()
        rule.onNodeWithText("Tu buzón de facturas no responde", substring = true).assertExists(); rule.onRoot().captureRoboImage("$out/ventas-alerta-buzon.png") }
}
