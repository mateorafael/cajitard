package com.listo.pos.qa

import com.listo.pos.ui.DrTime
import com.listo.pos.ui.I18n
import com.listo.pos.ui.localTime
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
        val usted = Regex("\\b(usted|Usted|su terminal|Verifique|Escriba|escriba|Elija|elija|Revise|Siga|Seleccione|Ingrese|Presione|Toque|Necesita un|Guárdelos|Verifíquelos|recibirá|Confírmelos|Permita|Cuente|Consulte|llénelo|Emparéjela|impórtelo|Empareje|Cierre RLabel|Si lo deja|Cuando escribe |Active \"|le dieron|le autorizó|sus comprobantes|su certificado|su negocio|su internet|su proveedor|su RNC|Puede vender)\\b")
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

    @Test fun i6_sale_dates_use_dominican_time_not_raw_utc() {
        // 16:30 UTC is 12:30 in America/Santo_Domingo (UTC-4, no DST)
        assertEquals("20/11/26 12:30", localTime("2026-11-20T16:30:00Z"))
        assertEquals("20-11-2026 12:30", DrTime.receipt("2026-11-20T16:30:00Z"))
        assertEquals("01/01/26 00:00", localTime("2026-01-01T04:00:00Z"))
        assertFalse(localTime("2026-11-20T16:30:00Z").contains("T16:30"))
    }
}
