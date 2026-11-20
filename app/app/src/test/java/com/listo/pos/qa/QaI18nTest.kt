package com.listo.pos.qa

import com.listo.pos.ui.I18n
import org.junit.Assert.*
import org.junit.Test

/** F17 Idioma: every text exists in both languages, placeholders match, and Spanish speaks "tú" (Rafael's rule). */
class QaI18nTest {
    @Test fun i1_same_keys_in_spanish_and_english() {
        assertEquals("missing in EN", emptySet<String>(), I18n.ES.keys - I18n.EN.keys)
        assertEquals("missing in ES", emptySet<String>(), I18n.EN.keys - I18n.ES.keys)
    }
    @Test fun i2_no_empty_texts() { assertEquals(emptyList<String>(), (I18n.ES + I18n.EN.mapKeys { "en:" + it.key }).filter { it.value.isBlank() && it.key.removePrefix("en:") !in intentionallyEmpty }.keys.toList()) }
    @Test fun i3_placeholders_match() {
        val re = Regex("%[sd]|%\\d\\$[sd]|\\{x\\}")
        val bad = I18n.ES.keys.filter { k -> re.findAll(I18n.ES[k]!!).map { it.value }.sorted().toList() != re.findAll(I18n.EN[k] ?: "").map { it.value }.sorted().toList() }
        assertEquals(emptyList<String>(), bad)
    }
    /** Official DGII wording is quoted as-is. */
    private val legal = setOf("ecf_contingency_legend")
    private val intentionallyEmpty = setOf("rcv_motivo_0")
    @Test fun i4_spanish_uses_tu_not_usted() {
        val usted = Regex("\\b(usted|Usted|su terminal|Verifique|Escriba|Elija|Revise|Siga|Seleccione|Ingrese|Presione|Toque|Necesita|Guárdelos|Verifíquelos|recibirá|Confírmelos|Permita|Cuente|le dieron|le autorizó|sus comprobantes|su certificado|su negocio|su internet|su proveedor|su RNC|Puede vender)\\b")
        val bad = I18n.ES.filter { (k, v) -> k !in legal && usted.containsMatchIn(v) }.map { "${it.key}: ${it.value}" }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
    @Test fun i5_required_labels() {
        assertEquals("Opciones", I18n.t("es", "menu")); assertEquals("18% ITBIS", I18n.t("es", "toggle_itbis")); assertEquals("10% Propina legal", I18n.t("es", "toggle_tip"))
        assertEquals("Suscribirse", I18n.t("es", "sub_start")); assertEquals("Suscribirse", I18n.t("es", "sub_btn_subscribe"))
        assertEquals("PAGAR SUSCRIPCIÓN", I18n.t("es", "sub_alert_title")); assertEquals("PERDERÁS ACCESO A LA DGII", I18n.t("es", "sub_alert_lose")); assertEquals("Pagar ahora", I18n.t("es", "sub_pay_now"))
        assertEquals("Pagar con HandyPay", I18n.t("es", "sub_wz_pay")); assertTrue(I18n.t("es", "sub_price_month").contains("ITBIS incluido"))
        assertEquals("unknown key falls back to itself", "zz_none", I18n.t("en", "zz_none"))
    }
}
