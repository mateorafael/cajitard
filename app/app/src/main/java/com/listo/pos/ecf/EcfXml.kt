package com.listo.pos.ecf

import com.listo.pos.core.Money

/*
 * e-CF XML builder — checked against the OFFICIAL DGII XSDs (e-CF 31/32/33/34 v1.0, RFCE 32 v1.0, downloaded from
 * dgii.gov.do → Documentación sobre e-CF) by XsdValidationTest, and against "Formato Comprobante Fiscal Electrónico (e-CF) V1.0".
 * Element order follows the XSD <xs:sequence>. FechaHoraFirma (dd-MM-yyyy HH:mm:ss, GMT-4) is the last element before <Signature>.
 * Amounts: our line prices/amounts are tax-EXCLUSIVE, so IndicadorMontoGravado is omitted (= 0, montos sin ITBIS).
 */
data class EcfParty(val rnc: String?, val name: String?, val address: String? = null)
data class EcfLine(val no: Int, val name: String, val isService: Boolean, val qtyMilli: Long, val unit: String, val unitPriceMinor: Long,
                   val discountMinor: Long, val amountMinor: Long, val billingIndicator: Int,
                   /** Line pays propina legal → TablaImpuestoAdicional/ImpuestoAdicional/TipoImpuesto 001. */
                   val propina: Boolean = false)
data class EcfRef(val encfModified: String, val dateModified: String, val modificationCode: Int)
data class EcfDoc(
    val type: Int, val encf: String, val seqExpiry: String?, val issueDate: String /* dd-MM-yyyy */,
    val emisor: EcfParty, val comprador: EcfParty?, val lines: List<EcfLine>,
    val taxedStdMinor: Long, val taxedRedMinor: Long, val exemptMinor: Long, val itbisStdMinor: Long, val itbisRedMinor: Long, val totalMinor: Long,
    val paymentType: Int /* TipoPago: 1 contado, 2 crédito, 3 gratuito (VERIFIED Formato e-CF) */, val ref: EcfRef? = null,
    /** Propina legal (10%). [totalMinor] already includes it: MontoTotal = MontoGravadoTotal + MontoExento + TotalITBIS + MontoImpuestoAdicional. */
    val tipMinor: Long = 0,
)

/**
 * Propina legal in the e-CF — VERIFIED against the DGII XSDs (CodificacionTipoImpuestosType / ImpuestosAdicionalesType: 001 = Propina Legal)
 * and the Formato e-CF: each item that pays it carries TablaImpuestoAdicional/TipoImpuesto 001, and Totales carries MontoImpuestoAdicional plus
 * ImpuestosAdicionales/ImpuestoAdicional {TipoImpuesto 001, TasaImpuestoAdicional 10, OtrosImpuestosAdicionales = monto}. The DGII checks that
 * OtrosImpuestosAdicionales matches 10% of the MontoItem of those items, so the propina is computed on the same pre-ITBIS net amounts.
 */
object Propina { const val CODE = "001"; const val RATE = "10.00" }

/** IndicadorFacturacion — VERIFIED (Formato e-CF, campo B.2; XSD enum 0..4): 0 no facturable, 1 ITBIS1 18%, 2 ITBIS2 16%, 3 ITBIS3 0%, 4 exento. */
object BillingIndicator {
    const val NOT_BILLABLE = 0; const val ITBIS1_18 = 1; const val ITBIS2_16 = 2; const val ITBIS3_0 = 3; const val EXEMPT = 4
}

/** UnidadMedida codes — VERIFIED from Formato e-CF Tabla IV (XSD type UnidadMedidaType is an integer code). */
object UnitCode {
    private val map = mapOf("UND" to 43, "U" to 43, "LB" to 23, "KG" to 21, "GR" to 17, "G" to 17, "L" to 24, "LITRO" to 24, "GAL" to 15, "GL" to 15,
        "OZ" to 61, "ML" to 59, "M" to 26, "CAJ" to 6, "PAQ" to 31, "DOC" to 13, "HOR" to 19, "DIA" to 12, "PAR" to 32, "BOT" to 3, "BOTELLA" to 5)
    fun of(unit: String?): Int? = unit?.trim()?.uppercase()?.let { map[it] }
}

/** Tiny deterministic writer that emits C14N-compatible XML (no self-closing tags, escaped text, no extra whitespace). */
class XmlW {
    private val sb = StringBuilder()
    fun open(tag: String) = apply { sb.append('<').append(tag).append('>') }
    fun close(tag: String) = apply { sb.append("</").append(tag).append('>') }
    fun el(tag: String, v: String?) = apply { if (!v.isNullOrEmpty()) { open(tag); sb.append(esc(v)); close(tag) } }
    fun raw(s: String) = apply { sb.append(s) }
    override fun toString() = sb.toString()
    companion object {
        fun esc(s: String) = buildString { for (c in s) when (c) { '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '\r' -> append("&#xD;"); else -> append(c) } }
    }
}

object EcfXmlBuilder {
    const val DECL = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
    private val dmy = java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy")
    private val fhfRx = Regex("""(3[01]|[12][0-9]|0[1-9])-(1[0-2]|0[1-9])-(19|20)\d{2} ([01][0-9]|2[0-3]):[0-5][0-9]:[0-5][0-9]""")

    /** IndicadorNotaCredito (VERIFIED Formato e-CF A.5): 1 if the modified e-CF was issued more than 30 calendar days before. */
    fun creditNoteIndicator(issueDate: String, modifiedDate: String): Int = runCatching {
        val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(modifiedDate, dmy), java.time.LocalDate.parse(issueDate, dmy))
        if (days > 30) 1 else 0 }.getOrDefault(0)

    private fun trunc(s: String?, n: Int) = s?.trim()?.take(n)?.takeIf { it.isNotEmpty() }

    /**
     * Returns the unsigned document WITHOUT XML declaration (canonical form used for signing).
     * [fechaHoraFirma] = "dd-MM-yyyy HH:mm:ss" in GMT-4; the XSD requires it right before <Signature>.
     */
    fun build(d: EcfDoc, fechaHoraFirma: String): String {
        require(d.type in setOf(31, 32, 33, 34)) { "unsupported type ${d.type}" }
        require(fhfRx.matches(fechaHoraFirma)) { "FechaHoraFirma must be dd-MM-yyyy HH:mm:ss" }
        require(!d.emisor.address.isNullOrBlank()) { "DireccionEmisor is required by the DGII XSD (fill in the business address)" }
        if (d.type == 31) { require(!d.comprador?.rnc.isNullOrBlank()) { "type 31 requires buyer RNC" }; require(!d.comprador?.name.isNullOrBlank()) { "type 31 requires buyer name" } }
        if (d.type == 34 || d.type == 33) requireNotNull(d.ref) { "credit/debit note requires reference" }
        if (d.type == 31 || d.type == 33) require(!d.seqExpiry.isNullOrBlank()) { "type ${d.type} requires FechaVencimientoSecuencia" }
        val w = XmlW().open("ECF").open("Encabezado").el("Version", "1.0")
        w.open("IdDoc").el("TipoeCF", d.type.toString()).el("eNCF", d.encf)
        if (d.type == 31 || d.type == 33) w.el("FechaVencimientoSecuencia", d.seqExpiry)
        if (d.type == 34) w.el("IndicadorNotaCredito", creditNoteIndicator(d.issueDate, d.ref!!.dateModified).toString())
        if (d.type != 34) w.el("TipoIngresos", "01")                 // VERIFIED: 01 = Ingresos por operaciones (no financieros)
        w.el("TipoPago", d.paymentType.toString()).close("IdDoc")
        w.open("Emisor").el("RNCEmisor", d.emisor.rnc).el("RazonSocialEmisor", trunc(d.emisor.name, 150)).el("DireccionEmisor", trunc(d.emisor.address, 100))
            .el("FechaEmision", d.issueDate).close("Emisor")
        val buyer = d.comprador?.takeIf { !it.rnc.isNullOrBlank() || !it.name.isNullOrBlank() }
        // XSD: Comprador is mandatory for 31 and 32 (all children optional in 32), optional for 33/34.
        if (buyer != null || d.type == 31 || d.type == 32)
            w.open("Comprador").el("RNCComprador", buyer?.rnc?.trim()).el("RazonSocialComprador", trunc(buyer?.name, 150)).close("Comprador")
        val a = Money::xml
        w.open("Totales")
        if (d.taxedStdMinor + d.taxedRedMinor != 0L) w.el("MontoGravadoTotal", a(d.taxedStdMinor + d.taxedRedMinor))
        if (d.taxedStdMinor != 0L) w.el("MontoGravadoI1", a(d.taxedStdMinor))
        if (d.taxedRedMinor != 0L) w.el("MontoGravadoI2", a(d.taxedRedMinor))
        if (d.exemptMinor != 0L) w.el("MontoExento", a(d.exemptMinor))
        if (d.taxedStdMinor != 0L) w.el("ITBIS1", "18")
        if (d.taxedRedMinor != 0L) w.el("ITBIS2", "16")
        if (d.taxedStdMinor + d.taxedRedMinor != 0L) w.el("TotalITBIS", a(d.itbisStdMinor + d.itbisRedMinor))
        if (d.taxedStdMinor != 0L) w.el("TotalITBIS1", a(d.itbisStdMinor))
        if (d.taxedRedMinor != 0L) w.el("TotalITBIS2", a(d.itbisRedMinor))
        if (d.tipMinor > 0) w.el("MontoImpuestoAdicional", a(d.tipMinor)).open("ImpuestosAdicionales").open("ImpuestoAdicional")
            .el("TipoImpuesto", Propina.CODE).el("TasaImpuestoAdicional", Propina.RATE).el("OtrosImpuestosAdicionales", a(d.tipMinor))
            .close("ImpuestoAdicional").close("ImpuestosAdicionales")
        w.el("MontoTotal", a(d.totalMinor)).close("Totales").close("Encabezado")
        w.open("DetallesItems")
        for (l in d.lines) {
            w.open("Item").el("NumeroLinea", l.no.toString()).el("IndicadorFacturacion", l.billingIndicator.toString())
                .el("NombreItem", trunc(l.name, 80) ?: "-").el("IndicadorBienoServicio", if (l.isService) "2" else "1")
                .el("CantidadItem", Money.xmlQty(l.qtyMilli)).el("UnidadMedida", UnitCode.of(l.unit)?.toString())
                .el("PrecioUnitarioItem", a(l.unitPriceMinor))
            if (l.discountMinor != 0L) w.el("DescuentoMonto", a(l.discountMinor))
            if (l.propina && d.tipMinor > 0) w.open("TablaImpuestoAdicional").open("ImpuestoAdicional").el("TipoImpuesto", Propina.CODE).close("ImpuestoAdicional").close("TablaImpuestoAdicional")
            w.el("MontoItem", a(l.amountMinor)).close("Item")
        }
        w.close("DetallesItems")
        d.ref?.let { w.open("InformacionReferencia").el("NCFModificado", it.encfModified).el("FechaNCFModificado", it.dateModified)
            .el("CodigoModificacion", it.modificationCode.toString()).close("InformacionReferencia") }
        w.el("FechaHoraFirma", fechaHoraFirma)
        return w.close("ECF").toString()
    }

    /** RFCE (resumen factura de consumo < RD$250,000). Structure VERIFIED against "RFCE 32 v.1.0.xsd". */
    fun buildRfce(d: EcfDoc, securityCode: String): String {
        require(d.type == 32)
        require(securityCode.length == 6) { "CodigoSeguridadeCF must be 6 characters" }
        val a = Money::xml
        val buyer = d.comprador?.takeIf { !it.rnc.isNullOrBlank() || !it.name.isNullOrBlank() }
        val w = XmlW().open("RFCE").open("Encabezado").el("Version", "1.0")
            .open("IdDoc").el("TipoeCF", "32").el("eNCF", d.encf).el("TipoIngresos", "01").el("TipoPago", d.paymentType.toString()).close("IdDoc")
            .open("Emisor").el("RNCEmisor", d.emisor.rnc).el("RazonSocialEmisor", trunc(d.emisor.name, 150)).el("FechaEmision", d.issueDate).close("Emisor")
            .open("Comprador").el("RNCComprador", buyer?.rnc?.trim()).el("RazonSocialComprador", trunc(buyer?.name, 150)).close("Comprador")
            .open("Totales")
        if (d.taxedStdMinor + d.taxedRedMinor != 0L) w.el("MontoGravadoTotal", a(d.taxedStdMinor + d.taxedRedMinor))
        if (d.taxedStdMinor != 0L) w.el("MontoGravadoI1", a(d.taxedStdMinor))
        if (d.taxedRedMinor != 0L) w.el("MontoGravadoI2", a(d.taxedRedMinor))
        if (d.exemptMinor != 0L) w.el("MontoExento", a(d.exemptMinor))
        if (d.taxedStdMinor + d.taxedRedMinor != 0L) w.el("TotalITBIS", a(d.itbisStdMinor + d.itbisRedMinor))
        if (d.taxedStdMinor != 0L) w.el("TotalITBIS1", a(d.itbisStdMinor))
        if (d.taxedRedMinor != 0L) w.el("TotalITBIS2", a(d.itbisRedMinor))
        if (d.tipMinor > 0) w.el("MontoImpuestoAdicional", a(d.tipMinor)).open("ImpuestosAdicionales").open("ImpuestoAdicional")
            .el("TipoImpuesto", Propina.CODE).el("OtrosImpuestosAdicionales", a(d.tipMinor)).close("ImpuestoAdicional").close("ImpuestosAdicionales")
        w.el("MontoTotal", a(d.totalMinor)).close("Totales").el("CodigoSeguridadeCF", securityCode).close("Encabezado")
        return w.close("RFCE").toString()
    }

    fun fileName(rncEmisor: String, encf: String) = "$rncEmisor$encf.xml"
}

/**
 * QR "timbre" URLs — VERIFIED against "Descripción Técnica Servicios DGII" (Consulta Timbre / Consulta Timbre FC), including the
 * lowercase parameter names of DGII's own examples and %20 for the space in FechaFirma.
 */
object QrUrl {
    private fun env(e: String) = when (e) { "TESTECF" -> "testecf"; "CERTECF" -> "certecf"; else -> "ecf" }
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    fun standard(env: String, rncEmisor: String, rncComprador: String?, encf: String, fechaEmision: String, totalMinor: Long, fechaFirma: String, code: String) =
        "https://ecf.dgii.gov.do/${env(env)}/consultatimbre?rncemisor=$rncEmisor&rnccomprador=${rncComprador.orEmpty()}&encf=$encf&fechaemision=$fechaEmision" +
            "&montototal=${Money.xml(totalMinor)}&fechafirma=${enc(fechaFirma)}&codigoseguridad=${enc(code)}"
    fun consumo(env: String, rncEmisor: String, encf: String, totalMinor: Long, code: String) =
        "https://fc.dgii.gov.do/${env(env)}/consultatimbrefc?rncemisor=$rncEmisor&encf=$encf&montototal=${Money.xml(totalMinor)}&codigoseguridad=${enc(code)}"
}
