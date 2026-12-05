package com.listo.pos.ecf

import com.listo.pos.core.Clock
import com.listo.pos.core.TaxClass
import com.listo.pos.core.UuidV7
import com.listo.pos.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Owner-entered DGII configuration (wizard). Stored in app_settings. */
data class DgiiConfig(
    val mode: String,          // NONE | DIRECT | PROVIDER | DEMO
    val env: String,           // TESTECF | CERTECF | ECF
    val endpoints: DgiiEndpoints,
    val providerUrl: String, val providerKey: String,
    val connectionTestedOk: Boolean,
) {
    companion object {
        fun load(s: SettingsRepo, secret: (String) -> String = { it }): DgiiConfig {
            val env = s.business()?.env ?: s.get("dgii.env") ?: "TESTECF"
            val d = DgiiEndpoints.defaults(env)
            return DgiiConfig(
                s.get("dgii.mode") ?: "NONE", env,
                DgiiEndpoints.withDefaults(DgiiEndpoints(s.get("dgii.url.recepcion.$env").orEmpty(), s.get("dgii.url.recepcionFc.$env").orEmpty(),
                    s.get("dgii.url.seed.$env").orEmpty(), s.get("dgii.url.validateSeed.$env").orEmpty(), s.get("dgii.url.trackStatus.$env").orEmpty()), env),
                s.get("dgii.provider.url").orEmpty(), s.get("dgii.provider.key")?.let { runCatching { secret(it) }.getOrDefault("") }.orEmpty(), s.get("dgii.tested.$env") == "1")
        }
    }
}

/** Wizard checklist. Each step is independent so the owner sees exactly what is missing. */
data class SetupStatus(val business: Boolean, val certificate: Boolean, val ranges: Boolean, val environment: Boolean, val tested: Boolean, val mode: String,
                       /** Cloudflare e-CF inbox installed and its outside self-test is green (DGII: every issuer must also receive). */
                       val receiving: Boolean = false,
                       /** The owner confirmed the inbox URLs are registered at the DGII (Directorio FE / postulación). */
                       val directory: Boolean = false) {
    val complete get() = when (mode) {
        "PROVIDER" -> business && ranges && environment && tested
        "DIRECT" -> business && certificate && ranges && environment && receiving && directory && tested
        "DEMO" -> business && ranges
        else -> false
    }
    val doneCount get() = listOf(business, certificate || mode == "PROVIDER", ranges, environment, tested).count { it }
}

class EcfProcessor(
    private val db: Db, private val settings: SettingsRepo, private val seq: SequenceRepo,
    private val hasCertificate: () -> Boolean, private val signer: () -> XmlSigner,
    private val validator: XsdValidator = StructuralValidator,
    private val secret: (String) -> String = { it },
    /** The simulated "DEMO" mode exists only for tests. The app passes false: an old "DEMO" setting is treated as not configured. */
    private val allowSimulated: Boolean = false,
    /** Tests only: a stand-in for the DGII/provider transport. */
    private val testTransport: FiscalTransport? = null,
) {
    private fun config(): DgiiConfig = DgiiConfig.load(settings, secret).let { if (it.mode == "DEMO" && !allowSimulated) it.copy(mode = "NONE") else it }
    private val zone get() = ZoneId.systemDefault()
    private val dmy = DateTimeFormatter.ofPattern("dd-MM-yyyy")
    private val dmyhms = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss")

    fun setupStatus(): SetupStatus {
        val c = config()
        val env = c.env
        return SetupStatus(
            business = settings.business()?.let { !it.address.isNullOrBlank() } == true,   // DireccionEmisor is mandatory in the XSD
            certificate = hasCertificate(),
            ranges = seq.hasUsable(env, 32) || seq.hasUsable(env, 31),
            environment = settings.get("dgii.env.confirmed") == "1" && (c.mode != "DIRECT" || c.endpoints.recepcion.isNotBlank()) && (c.mode != "PROVIDER" || c.providerUrl.isNotBlank()),
            tested = c.connectionTestedOk, mode = c.mode,
            receiving = settings.get("cf.tested") == "1" && settings.get("cf.url") != null,
            directory = settings.get("dgii.dir.confirmed") == "1")
    }

    fun transport(c: DgiiConfig = config()): FiscalTransport? = testTransport ?: when (c.mode) {
        "DIRECT" -> DgiiDirectTransport(c.endpoints, signer())
        "PROVIDER" -> GenericProviderTransport(c.providerUrl, c.providerKey)
        "DEMO" -> if (allowSimulated) SimulatedTransport() else null
        else -> null
    }

    /** Allocate e-NCF, build, validate and (direct/demo) sign every PENDING_SETUP row that can be prepared now. */
    fun prepareAll(): Int {
        val c = config(); val biz = settings.business() ?: return 0
        if (c.mode == "NONE") return 0
        val signs = c.mode != "PROVIDER"
        if (signs && !hasCertificate()) return 0
        var n = 0
        for (q in db.query("SELECT * FROM e_cf_queue WHERE state='PENDING_SETUP' ORDER BY created_at")) {
            val type = q.int("ecf_type")!!
            if (!seq.hasUsable(c.env, type)) continue
            if (prepareOne(q, biz, c, signs)) n++ else break // keep order: a refund must not jump ahead of its sale
        }
        return n
    }

    private fun prepareOne(q: Row, biz: SettingsRepo.Business, c: DgiiConfig, signs: Boolean): Boolean = db.tx {
        val saleId = q.str("sale_id")!!; val qid = q.str("id")!!; val type = q.int("ecf_type")!!
        val sale = db.one("SELECT * FROM sales WHERE id=?", saleId)!!
        val ref = if (type == 34) {
            val orig = db.one("SELECT q.encf, s.created_at, s.total_minor + s.tip_minor total_minor FROM sales s JOIN e_cf_queue q ON q.sale_id=s.id WHERE s.id=?", sale.str("original_sale_id"))
            val oe = orig?.str("encf") ?: return@tx false
            // CodigoModificacion (VERIFIED, Formato e-CF v1.0): 1 anula el NCF (devolución total), 3 corrige montos (devolución parcial)
            val full = kotlin.math.abs((sale.long("total_minor") ?: 0) + (sale.long("tip_minor") ?: 0)) >= kotlin.math.abs(orig.long("total_minor") ?: 0)
            EcfRef(oe, dmy.format(Instant.parse(orig.str("created_at")).atZone(zone)), if (full) 1 else 3)
        } else null
        val encf = seq.allocate(c.env, type, saleId) ?: return@tx false
        val range = db.one("SELECT r.expires_on FROM encf_allocations a JOIN encf_sequence_ranges r ON r.id=a.range_id WHERE a.encf=?", encf)
        val doc = buildDoc(sale, db.query("SELECT * FROM sale_lines WHERE sale_id=? ORDER BY line_no", saleId), biz, type, encf,
            range?.str("expires_on")?.let { dmy.format(LocalDate.parse(it)) }, ref)
        val now = Clock.iso()
        try {
            val signedAt = dmyhms.format(Instant.ofEpochMilli(Clock.nowMs()).atZone(ZoneId.of("America/Santo_Domingo")))   // DR time; FechaHoraFirma goes INSIDE the signed XML
            val xml = EcfXmlBuilder.build(doc, signedAt)
            val errs = validator.validate(xml, type)
            if (errs.isNotEmpty()) error(errs.joinToString())
            if (!signs) {
                db.exec("UPDATE e_cf_queue SET encf=?, environment=?, xml_unsigned=?, state='BUILT', updated_at=?, next_attempt_at=? WHERE id=?", encf, c.env, xml, now, now, qid)
            } else {
                val s = signer().sign(xml, "ECF")
                val qr = if (q.str("submission_kind") == "RFCE") QrUrl.consumo(c.env, biz.rnc, encf, doc.totalMinor, s.securityCode)
                    else QrUrl.standard(c.env, biz.rnc, sale.str("buyer_rnc"), encf, doc.issueDate, doc.totalMinor, signedAt, s.securityCode)
                val rfce = if (q.str("submission_kind") == "RFCE") signer().sign(EcfXmlBuilder.buildRfce(doc, s.securityCode), "RFCE").xml else null
                db.exec("""UPDATE e_cf_queue SET encf=?, environment=?, xml_unsigned=?, xml_signed=?, rfce_signed=?, signed_at=?, security_code=?, qr_url=?,
                           state='SIGNED', updated_at=?, next_attempt_at=? WHERE id=?""", encf, c.env, xml, s.xml, rfce, signedAt, s.securityCode, qr, now, now, qid)
            }
        } catch (e: Exception) {
            db.exec("UPDATE e_cf_queue SET encf=?, state='DEAD', last_error=?, updated_at=? WHERE id=?", encf, e.message, now, qid)
            db.exec("UPDATE encf_allocations SET state='VOID_PENDING_ANECF' WHERE encf=?", encf)
        }
        true
    }

    fun buildDoc(sale: Row, lines: List<Row>, biz: SettingsRepo.Business, type: Int, encf: String, seqExpiry: String?, ref: EcfRef?): EcfDoc {
        fun abs(v: Long?) = kotlin.math.abs(v ?: 0)
        val tip = abs(sale.long("tip_minor"))
        val tl = lines.map { l ->
            val tc = TaxClass.valueOf(l.str("tax_class")!!)
            val item = l.str("item_id")?.let { db.one("SELECT kind FROM items WHERE id=?", it) }
            EcfLine(l.int("line_no")!!, l.str("description")!!, item?.str("kind") == "SERVICE", abs(l.long("qty_milli")), l.str("unit")!!,
                l.long("unit_price_minor")!!, abs(l.long("discount_minor")), abs(l.long("net_minor")),
                when (tc) { TaxClass.ITBIS_STANDARD -> BillingIndicator.ITBIS1_18; TaxClass.ITBIS_REDUCED -> BillingIndicator.ITBIS2_16; TaxClass.ITBIS_EXEMPT -> BillingIndicator.EXEMPT },
                propina = tip > 0)
        }
        fun sum(tc: TaxClass, col: String) = lines.filter { it.str("tax_class") == tc.name }.sumOf { abs(it.long(col)) }
        return EcfDoc(type, encf, seqExpiry, dmy.format(Instant.parse(sale.str("created_at")).atZone(zone)),
            EcfParty(biz.rnc, biz.legalName, biz.address), EcfParty(sale.str("buyer_rnc"), sale.str("buyer_name")), tl,
            sum(TaxClass.ITBIS_STANDARD, "net_minor"), sum(TaxClass.ITBIS_REDUCED, "net_minor"), sum(TaxClass.ITBIS_EXEMPT, "net_minor"),
            sum(TaxClass.ITBIS_STANDARD, "itbis_minor"), sum(TaxClass.ITBIS_REDUCED, "itbis_minor"), abs(sale.long("total_minor")) + tip, 1, ref, tipMinor = tip)
    }

    /** Submit due rows. Idempotent: rows already SUBMITTED/ACCEPTED are never re-sent; signed XML is immutable. */
    /** "Enviar ya": ends the correction window now. */
    fun sendNow(saleId: String) = db.exec("UPDATE e_cf_queue SET hold_until=NULL, updated_at=? WHERE sale_id=? AND hold_until IS NOT NULL", Clock.iso(), saleId)
    /** The signed RI was printed or shared: from now on a correction needs a Nota de Crédito. */
    fun markDelivered(saleId: String) = db.exec("UPDATE e_cf_queue SET delivered_at=COALESCE(delivered_at,?) WHERE sale_id=? AND encf IS NOT NULL", Clock.iso(), saleId)
    /** Epoch ms when the window of [saleId] ends, if it is holding. */
    fun holdEndMs(saleId: String): Long? = db.one("SELECT hold_until FROM e_cf_queue WHERE sale_id=?", saleId)?.str("hold_until")?.let { Instant.parse(it).toEpochMilli() }
    /** e-NCF taken but voided before sending: report them with the Formato de Anulación de e-NCF (ANECF) in the OFV. */
    fun pendingAnecf(): List<String> = db.query("SELECT encf FROM encf_allocations WHERE state='VOID_PENDING_ANECF' ORDER BY encf").mapNotNull { it.str("encf") }

    fun submitDue(t: FiscalTransport, nowMs: Long = Clock.nowMs()): Int {
        val now = Instant.ofEpochMilli(nowMs).toString()
        db.exec("UPDATE e_cf_queue SET state='SIGNED' WHERE state='SUBMITTING' AND updated_at<?", Instant.ofEpochMilli(nowMs - QueueEngine.LEASE_MS).toString())
        val biz = settings.business() ?: return 0
        var sent = 0
        val due = db.query("""SELECT * FROM e_cf_queue WHERE state IN ('SIGNED','BUILT','FAILED_RETRYABLE') AND encf IS NOT NULL
                              AND (next_attempt_at IS NULL OR next_attempt_at<=?) AND (hold_until IS NULL OR hold_until<=?)
                              AND NOT EXISTS (SELECT 1 FROM sales n JOIN e_cf_queue oq ON oq.sale_id=n.original_sale_id WHERE n.id=e_cf_queue.sale_id AND oq.hold_until>?)
                              ORDER BY created_at LIMIT 50""", now, now, now)
        for (q in due) {
            val id = q.str("id")!!
            db.exec("UPDATE e_cf_queue SET state='SUBMITTING', updated_at=? WHERE id=? AND state IN ('SIGNED','BUILT','FAILED_RETRYABLE') AND voided_at IS NULL", now, id)
            if (db.one("SELECT state FROM e_cf_queue WHERE id=?", id)?.str("state") != "SUBMITTING") continue   // voided/claimed meanwhile
            val kind = q.str("submission_kind")!!
            val payload = (if (kind == "RFCE") q.str("rfce_signed") else null) ?: q.str("xml_signed") ?: q.str("xml_unsigned")!!
            val started = Clock.iso()
            val r = try { t.submit(kind, EcfXmlBuilder.fileName(biz.rnc, q.str("encf")!!), payload) } catch (e: Exception) { SubmitResult.Retryable(e.message ?: "error") }
            val tr = QueueEngine.afterSubmit(r)
            val attempts = q.int("attempts")!! + 1
            val next = if (tr.retry) Instant.ofEpochMilli(nowMs + QueueEngine.backoffMs(attempts)).toString()
                       else Instant.ofEpochMilli(nowMs + QueueEngine.pollDelayMs(0)).toString()
            val contingency = if (tr.retry && q.int("is_contingency") == 0 && attempts == 1) 1 else q.int("is_contingency")!!
            val deadline = if (contingency == 1) (q.str("submit_deadline_at") ?: Instant.parse(q.str("created_at")).plusMillis(QueueEngine.CONTINGENCY_WINDOW_MS).toString()) else null
            db.exec("""UPDATE e_cf_queue SET state=?, track_id=COALESCE(?,track_id), last_error=?, attempts=?, next_attempt_at=?, is_contingency=?, submit_deadline_at=?,
                       provider_ref=COALESCE(?,provider_ref), security_code=COALESCE(security_code,?), qr_url=COALESCE(qr_url,?), updated_at=? WHERE id=?""",
                tr.state.name, tr.trackId, tr.error, attempts, next, contingency, deadline,
                (r as? SubmitResult.Received)?.trackId, (r as? SubmitResult.Received)?.providerSecurityCode, (r as? SubmitResult.Received)?.providerQr, Clock.iso(), id)
            db.exec("INSERT INTO e_cf_attempts(id,queue_id,operation,response_body,error,started_at,finished_at) VALUES(?,?,'SUBMIT',?,?,?,?)",
                UuidV7.new(), id, (r as? SubmitResult.Received)?.trackId, tr.error, started, Clock.iso())
            if (tr.state == QueueEngine.State.SUBMITTED) sent++
        }
        return sent
    }

    fun pollStatus(t: FiscalTransport, nowMs: Long = Clock.nowMs()): Int {
        val now = Instant.ofEpochMilli(nowMs).toString(); var done = 0
        for (q in db.query("SELECT * FROM e_cf_queue WHERE state='SUBMITTED' AND (next_attempt_at IS NULL OR next_attempt_at<=?) LIMIT 50", now)) {
            val polls = db.scalarLong("SELECT COUNT(*) FROM e_cf_attempts WHERE queue_id=? AND operation='STATUS'", q.str("id")).toInt()
            val r = t.status(q.str("track_id") ?: continue)
            db.exec("INSERT INTO e_cf_attempts(id,queue_id,operation,error,started_at) VALUES(?,?,'STATUS',?,?)", UuidV7.new(), q.str("id"), r.toString(), Clock.iso())
            val tr = QueueEngine.afterStatus(r)
            if (tr != null) { db.exec("UPDATE e_cf_queue SET state=?, dgii_status=?, last_error=?, updated_at=? WHERE id=?", tr.state.name, r.toString(), tr.error, Clock.iso(), q.str("id")); done++ }
            else db.exec("UPDATE e_cf_queue SET next_attempt_at=?, updated_at=? WHERE id=?", Instant.ofEpochMilli(nowMs + QueueEngine.pollDelayMs(polls + 1)).toString(), Clock.iso(), q.str("id"))
        }
        return done
    }

    fun counts(): Map<String, Long> = db.query("SELECT state, COUNT(*) c FROM e_cf_queue GROUP BY state").associate { it.str("state")!! to it.long("c")!! }
    fun queueRow(saleId: String) = db.one("SELECT * FROM e_cf_queue WHERE sale_id=?", saleId)
    fun list(limit: Int = 200) = db.query("SELECT q.*, s.total_minor + s.tip_minor total_minor FROM e_cf_queue q JOIN sales s ON s.id=q.sale_id ORDER BY q.created_at DESC LIMIT ?", limit)
    fun retryNow(id: String) = db.exec("UPDATE e_cf_queue SET next_attempt_at=NULL, updated_at=? WHERE id=? AND state='FAILED_RETRYABLE'", Clock.iso(), id)
}
