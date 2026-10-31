package com.listo.pos.relay

import com.listo.pos.core.Clock
import com.listo.pos.core.Money
import com.listo.pos.core.UuidV7
import com.listo.pos.data.*
import com.listo.pos.ecf.XmlSigner
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.xml.parsers.DocumentBuilderFactory

data class ReceivedEcf(val id: String, val env: String, val rncEmisor: String?, val razonSocialEmisor: String?, val encf: String?, val tipo: Int?,
                       val fechaEmision: String?, val montoTotalMinor: Long?, val itbisMinor: Long?, val estado: Int, val motivo: Int?,
                       val late: Boolean, val receivedAt: String, val xml: String)

/** Append-only store of received e-CF and ACECF (SQL triggers forbid UPDATE/DELETE). Kept 10 years. */
class ReceivedRepo(private val db: Db) {
    private fun map(r: Row) = ReceivedEcf(r.str("id")!!, r.str("env")!!, r.str("rnc_emisor"), r.str("razon_social_emisor"), r.str("encf"), r.int("tipo"),
        r.str("fecha_emision"), r.long("monto_total_minor"), r.long("itbis_minor"), r.int("estado")!!, r.int("motivo"), r.long("late") == 1L, r.str("received_at")!!, r.str("xml")!!)
    fun list(limit: Int = 500): List<ReceivedEcf> = db.query("SELECT * FROM received_ecf ORDER BY received_at DESC LIMIT ?", limit).map(::map)
    fun get(id: String) = db.one("SELECT * FROM received_ecf WHERE id=?", id)?.let(::map)
    fun latestFor(rncEmisor: String?, encf: String?) = db.one(
        "SELECT * FROM received_ecf WHERE rnc_emisor IS ? AND encf IS ? ORDER BY received_at DESC LIMIT 1", rncEmisor, encf)
    fun acceptedFor(rncEmisor: String?, encf: String?) = db.one(
        "SELECT * FROM received_ecf WHERE rnc_emisor IS ? AND encf IS ? AND estado=0 ORDER BY received_at LIMIT 1", rncEmisor, encf)
    fun insert(vals: Map<String, Any?>) {
        val cols = vals.keys.toList()
        db.exec("INSERT INTO received_ecf(${cols.joinToString(",")}) VALUES(${cols.joinToString(",") { "?" }})", *cols.map { vals[it] }.toTypedArray())
    }
    fun insertAcecf(env: String, rncComprador: String?, encf: String?, estado: String?, xml: String, sha: String, now: Instant) = db.exec(
        "INSERT INTO received_acecf(id,env,rnc_comprador,encf,estado,xml,sha256,received_at,keep_until) VALUES(?,?,?,?,?,?,?,?,?)",
        UuidV7.new(), env, rncComprador, encf, estado, xml, sha, now.toString(), keepUntil(now))
    fun countAcecf() = db.scalarLong("SELECT COUNT(*) FROM received_acecf")
    companion object {
        /** 10 years from receipt (Art. 50 Código Tributario per DGII FAQ). */
        fun keepUntil(now: Instant): String = now.atZone(ZoneId.of("UTC")).plusYears(10).toInstant().toString()
    }
}

/**
 * Handles documents the relay forwards: validates the incoming e-CF, stores it, and builds + signs the ARECF.
 * CodigoMotivoNoRecibido: 1 = especificación, 2 = firma, 3 = duplicado, 4 = RNC comprador no corresponde
 * VERIFIED: enumeration + comments in the official "ARECF v1.0.xsd" (EstadoType 0 recibido / 1 no recibido).
 */
class IncomingDocs(private val db: Db, private val repo: ReceivedRepo, private val myRnc: () -> String?, private val signer: () -> XmlSigner,
                   private val now: () -> Instant = { Instant.ofEpochMilli(Clock.nowMs()) }) {
    data class Ack(val arecf: String, val estado: Int, val motivo: Int?)

    fun onEcf(env: String, xml: String, late: Boolean = false): Ack = db.tx {
        val t = now(); val sha = sha256(xml)
        val f = fields(xml)
        val rncEmisor = f["RNCEmisor"]; val encf = f["eNCF"]
        repo.latestFor(rncEmisor, encf)?.takeIf { it.str("sha256") == sha && it.str("arecf_xml") != null }?.let {
            return@tx Ack(it.str("arecf_xml")!!, it.int("estado")!!, it.int("motivo"))   // same document again: same answer (idempotent)
        }
        val motivo = when {
            f["_root"] != "ECF" || listOf("Version", "TipoeCF", "eNCF", "RNCEmisor", "RazonSocialEmisor", "FechaEmision", "MontoTotal").any { f[it].isNullOrBlank() } -> 1
            !XmlSigVerifier.verify(xml, t.toEpochMilli()).ok -> 2
            repo.acceptedFor(rncEmisor, encf) != null -> 3
            f["RNCComprador"] != myRnc() -> 4
            else -> null
        }
        val estado = if (motivo == null) 0 else 1
        val canonical = buildString {
            append("<ARECF><DetalleAcusedeRecibo><Version>1.0</Version>")
            append("<RNCEmisor>${esc(rncEmisor)}</RNCEmisor><RNCComprador>${esc(f["RNCComprador"] ?: myRnc())}</RNCComprador><eNCF>${esc(encf)}</eNCF>")
            append("<Estado>$estado</Estado>")
            if (motivo != null) append("<CodigoMotivoNoRecibido>$motivo</CodigoMotivoNoRecibido>")
            append("<FechaHoraAcuseRecibo>${ACK_TIME.format(ZonedDateTime.ofInstant(t, DR))}</FechaHoraAcuseRecibo>")
            append("</DetalleAcusedeRecibo></ARECF>")
        }
        val arecf = signer().sign(canonical, "ARECF").xml
        repo.insert(linkedMapOf("id" to UuidV7.new(), "env" to env, "rnc_emisor" to rncEmisor, "razon_social_emisor" to f["RazonSocialEmisor"],
            "rnc_comprador" to f["RNCComprador"], "encf" to encf, "tipo" to f["TipoeCF"]?.toIntOrNull(), "fecha_emision" to f["FechaEmision"],
            "monto_total_minor" to f["MontoTotal"]?.let(Money::parseMinor), "itbis_minor" to f["TotalITBIS"]?.let(Money::parseMinor),
            "xml" to xml, "sha256" to sha, "estado" to estado, "motivo" to motivo, "arecf_xml" to arecf, "late" to if (late) 1 else 0,
            "received_at" to t.toString(), "keep_until" to ReceivedRepo.keepUntil(t)))
        Ack(arecf, estado, motivo)
    }

    fun onAcecf(env: String, xml: String) = db.tx {
        val f = fields(xml); val t = now()
        repo.insertAcecf(env, f["RNCComprador"], f["eNCF"], f["Estado"], xml, sha256(xml), t)
    }

    companion object {
        private val DR = ZoneId.of("America/Santo_Domingo")
        private val ACK_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss")
        private val WANTED = setOf("Version", "TipoeCF", "eNCF", "RNCEmisor", "RazonSocialEmisor", "FechaEmision", "MontoTotal", "TotalITBIS", "RNCComprador", "Estado")
        fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        private fun esc(s: String?) = (s ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        /** First occurrence of each wanted element (DOM, no DTDs). "_root" = document element local name. Empty map if not XML. */
        fun fields(xml: String): Map<String, String> {
            if (xml.contains("<!DOCTYPE", ignoreCase = true)) return emptyMap()
            val doc = runCatching {
                val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false
                    runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } }
                f.newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(xml)))
            }.getOrNull() ?: return emptyMap()
            val out = HashMap<String, String>()
            out["_root"] = doc.documentElement.localName ?: doc.documentElement.nodeName
            for (k in WANTED) { val nl = doc.getElementsByTagNameNS("*", k); if (nl.length > 0) out[k] = nl.item(0).textContent.trim() }
            return out
        }
    }
}
