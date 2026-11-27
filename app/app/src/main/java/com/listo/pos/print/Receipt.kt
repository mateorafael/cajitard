package com.listo.pos.print

import com.listo.pos.core.Money

/** Everything a receipt / Representación Impresa (RI) needs. Built from DB rows; pure so it is unit-testable. */
data class ReceiptData(
    val bizName: String, val rnc: String?, val address: String?, val phone: String?,
    val kind: String, val ecfType: Int, val encf: String?, val issuedAt: String,
    val buyerRnc: String?, val buyerName: String?,
    val lines: List<Line>, val subtotal: Long, val discount: Long, val itbis: Long, val total: Long,
    val payments: List<Pair<String, Long>>, val change: Long,
    val qrUrl: String?, val securityCode: String?, val signedAt: String?, val ecfState: String?, val contingency: Boolean,
    val footer: String?,
    /** Propina legal 10% (0 = not charged). [total] already includes it. */
    val tip: Long = 0,
    /** ITBIS rate of the sale (1800 / 1600) when all taxed lines share one rate; shown as "ITBIS 18%" / "ITBIS 16%". */
    val itbisBp: Int? = null,
    val itbisStd: Long = 0,
    val itbisRed: Long = 0,
) {     /** [amount] is the line before discounts and before ITBIS, so the lines add up to [subtotal]. */
    data class Line(val qty: String, val desc: String, val amount: Long) }

object ReceiptRenderer {
    /** Type names per DGII nomenclature (VERIFIED names of e-CF types). */
    fun typeName(t: Int, es: Boolean) = when (t) {
        31 -> if (es) "Factura de Crédito Fiscal Electrónica" else "Electronic Tax Credit Invoice"
        32 -> if (es) "Factura de Consumo Electrónica" else "Electronic Consumer Invoice"
        34 -> if (es) "Nota de Crédito Electrónica" else "Electronic Credit Note"
        else -> "e-CF $t"
    }

    fun blocks(d: ReceiptData, cols: Int, es: Boolean, logo: Block.Raster? = null): List<Block> {
        val o = mutableListOf<Block>()
        logo?.let { o += it }
        o += Block.Text(d.bizName, 1, bold = true, big = cols >= 48)
        d.rnc?.let { o += Block.Text("RNC: $it", 1) }
        d.address?.let { o += Block.Text(it, 1) }
        d.phone?.let { o += Block.Text("Tel: $it", 1) }
        o += Block.Rule
        val pending = d.encf == null
        if (pending) {
            o += Block.Text(if (es) "COMPROBANTE PROVISIONAL" else "PROVISIONAL RECEIPT", 1, bold = true)
            o += Block.Text(if (es) "Facturación electrónica pendiente. Su e-CF se emitirá luego." else "Electronic invoicing pending. Your e-CF will be issued later.", 1)
        } else {
            o += Block.Text(typeName(d.ecfType, es), 1, bold = true)
            o += Block.Text("e-NCF: ${d.encf}", 1, bold = true)
        }
        o += Block.Text((if (es) "Fecha: " else "Date: ") + d.issuedAt)
        if (!d.buyerRnc.isNullOrBlank()) o += Block.Text((if (es) "RNC Comprador: " else "Buyer RNC: ") + d.buyerRnc)
        if (!d.buyerName.isNullOrBlank()) o += Block.Text((if (es) "Razón social: " else "Buyer: ") + d.buyerName)
        o += Block.Rule
        // Order (as on the sales screen): line prices sin ITBIS, [Descuento], Subtotal sin ITBIS, ITBIS, Propina, TOTAL — each line adds up to the next.
        for (l in d.lines) o += Block.Pair2("${l.qty} ${l.desc}", Money.format(l.amount))
        o += Block.Rule
        if (d.discount != 0L) o += Block.Pair2(if (es) "Descuento" else "Discount", "-" + Money.format(d.discount))
        o += Block.Pair2(if (es) "Subtotal sin ITBIS" else "Subtotal before ITBIS", Money.format(d.subtotal - d.discount))
        when {
            d.itbisStd > 0 && d.itbisRed > 0 -> {
                o += Block.Pair2("ITBIS 18%", Money.format(d.itbisStd))
                o += Block.Pair2("ITBIS 16%", Money.format(d.itbisRed))
            }
            d.itbisStd > 0 -> o += Block.Pair2("ITBIS 18%", Money.format(d.itbisStd))
            d.itbisRed > 0 -> o += Block.Pair2("ITBIS 16%", Money.format(d.itbisRed))
            d.itbisBp != null && d.itbisBp > 0 -> o += Block.Pair2("ITBIS ${d.itbisBp / 100}%", Money.format(d.itbis))
            else -> o += Block.Pair2("ITBIS", Money.format(d.itbis))
        }
        if (d.tip != 0L) o += Block.Pair2(if (es) "Propina legal 10%" else "Service charge 10%", Money.format(d.tip))
        o += Block.Pair2("TOTAL", "RD$" + Money.format(d.total), bold = true)
        for ((m, a) in d.payments) o += Block.Pair2(m, Money.format(a))
        if (d.change > 0) o += Block.Pair2(if (es) "Cambio" else "Change", Money.format(d.change))
        if (!pending) {
            o += Block.Rule
            d.qrUrl?.let { o += Block.Qr(it, if (cols >= 48) 6 else 4) }
            d.securityCode?.let { o += Block.Text((if (es) "Código de seguridad: " else "Security code: ") + it, 1) }
            d.signedAt?.let { o += Block.Text((if (es) "Fecha de firma: " else "Signed: ") + it, 1) }
            if (d.contingency) o += Block.Text(CONTINGENCY_LEGEND, 1)  // exact legend; DGII prints it in Spanish regardless of UI language
            if (d.ecfState == "SIMULATED") o += Block.Text("*** SIMULADO - SIN VALIDEZ FISCAL ***", 1, bold = true)
        }
        d.footer?.let { o += Block.Text(it, 1) }
        o += Block.Text(if (es) "¡Gracias por su compra!" else "Thank you!", 1)
        o += Block.Cut
        return o
    }

    /** Plain-text preview for the screen / share. */
    fun preview(blocks: List<Block>, cols: Int): String = buildString {
        val e = EscPos(if (cols >= 48) 80 else 58)
        for (b in blocks) when (b) {
            is Block.Text -> e.wrap(b.text).forEach { appendLine(if (b.align == 1) it.padStart((cols + it.length) / 2) else it) }
            is Block.Pair2 -> appendLine(e.pair(b.left, b.right))
            Block.Rule -> appendLine("-".repeat(cols))
            is Block.Qr -> appendLine("[QR]".padStart((cols + 4) / 2))
            else -> {}
        }
    }
}

/** VERIFIED wording: Norma/instructivo DGII sobre contingencia (see docs/auditoria-ecf-dgii.md). */
const val CONTINGENCY_LEGEND = "e-CF emitido en modalidad de Contingencia, el cual podrá ser consultado para su validez fiscal, a partir de las setenta y dos (72) horas."
