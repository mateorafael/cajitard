package com.listo.pos.sub

import com.listo.pos.relay.MiniJson

/** One paid charge as listed by the relay ("Mis facturas"). Times are epoch ms, money in cents (ITBIS 18% included). */
data class InvRow(val id: String, val number: String, val paidAt: Long, val periodStart: Long, val periodEnd: Long, val amountCents: Long, val itbisCents: Long,
                  /** Rafael's e-CF for this charge (rafael-ecf, via the relay); null = none yet. */
                  val ecf: EcfInfo? = null)

/** The e-CF of one charge. [status]: ACCEPTED | ACCEPTED_CONDITIONAL | REJECTED | SENT | SIGNED | ERROR | NO_CERT | PENDING. [test] = DGII test environment (no fiscal value). */
data class EcfInfo(val encf: String?, val type: Int?, val typeName: String?, val status: String, val statusLabel: String, val qrUrl: String?, val securityCode: String?,
                   val issueDate: String?, val buyerRnc: String?, val test: Boolean) {
    val accepted get() = status == "ACCEPTED" || status == "ACCEPTED_CONDITIONAL"
    val rejected get() = status == "REJECTED"
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun of(o: Any?): EcfInfo? { val m = o as? Map<String, Any?> ?: return null; val st = m["status"] as? String ?: return null
            val qr = (m["qr_url"] as? String)?.takeIf { it.startsWith("https://ecf.dgii.gov.do/") || it.startsWith("https://fc.dgii.gov.do/") }   // only DGII links become a QR
            return EcfInfo(m["encf"] as? String, (m["type"] as? Number)?.toInt(), m["type_name"] as? String, st, m["status_label"] as? String ?: st, qr,
                m["security_code"] as? String, m["issue_date"] as? String, m["buyer_rnc"] as? String, m["test"] != false) }
    }
}

object SubInvoices {
    /** Newest first; rows without an id or without a positive amount are dropped. null = not the relay's JSON. */
    @Suppress("UNCHECKED_CAST")
    fun parse(json: String): List<InvRow>? = runCatching {
        val m = MiniJson.parse(json) as Map<String, Any?>
        (m["invoices"] as List<Any?>).mapNotNull { o ->
            val r = o as? Map<String, Any?> ?: return@mapNotNull null
            fun n(k: String) = (r[k] as? Number)?.toLong() ?: 0L
            val id = r["id"] as? String ?: return@mapNotNull null; val amount = n("amount_cents")
            if (id.isEmpty() || amount <= 0) null else InvRow(id, r["number"] as? String ?: "", n("paid_at"), n("period_start"), n("period_end"), amount, n("itbis_cents"), EcfInfo.of(r["ecf"]))
        }.sortedByDescending { it.paidAt }
    }.getOrNull()

    /** A file name that is safe for the cache folder / share sheet: letters, digits, dash and dot only, always .pdf. */
    fun saneFilename(n: String?): String {
        val s = (n ?: "").map { if (it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '.') it else '_' }.joinToString("").trim('.')
        return if (s.isEmpty()) "comprobante.pdf" else if (s.endsWith(".pdf")) s else "$s.pdf"
    }
}
