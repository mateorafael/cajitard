package com.listo.pos

import android.app.Application
import android.content.Context
import androidx.work.*
import com.listo.pos.data.*
import com.listo.pos.ecf.EcfProcessor
import com.listo.pos.ecf.RsaXmlDsigSigner
import com.listo.pos.ecf.NoSigner
import com.listo.pos.security.CertStore
import java.util.concurrent.TimeUnit

class ListoApp : Application()

/** Manual DI container. Built lazily off the main thread (see MainActivity). */
class Graph private constructor(ctx: Context) {
    val db = AndroidDb(ctx.applicationContext).also { it.migrate() }
    val settings = SettingsRepo(db).also { DemoOff.apply(it, CertStore.has()) }
    val fiscal = FiscalRepo(db)
    val catalog = CatalogRepo(db)
    val seq = SequenceRepo(db)
    val cash = CashRepo(db)
    val sales = SalesRepo(db, fiscal, cash, settings)
    val stock = StockRepo(db)
    val analytics = AnalyticsRepo(db)
    val reports = ReportRepo(db)
    val invoices = InvoiceRepo(db)
    val ecf = EcfProcessor(db, settings, seq, { CertStore.has() },
        { if (CertStore.has()) RsaXmlDsigSigner({ CertStore.key() }, { CertStore.cert() }) else NoSigner },
        secret = { CertStore.decrypt(it) }, testTransport = transportForTests)
    val received = com.listo.pos.relay.ReceivedRepo(db)
    /** Incoming e-CF from suppliers via CajitaRD Relay; ARECF signed with the same Keystore certificate (never leaves the device). */
    val incoming = com.listo.pos.relay.IncomingDocs(db, received, { settings.business()?.rnc },
        { if (CertStore.has()) RsaXmlDsigSigner({ CertStore.key() }, { CertStore.cert() }) else NoSigner })

    /** The business's own e-CF inbox on ITS free Cloudflare account (never on CajitaRD's servers). */
    val cf = com.listo.pos.cf.CfNode(db, settings, received, { CertStore.encrypt(it) }, { CertStore.decrypt(it) },
        { ctx.applicationContext.assets.open("cf/cajitard-ecf.js").bufferedReader().use { it.readText() } },
        http = cfHttpForTests ?: com.listo.pos.cf.DefaultHttp)

    companion object {
        /** Tests only: stands in for Cloudflare + the business inbox. Never set by the app. */
        @Volatile var cfHttpForTests: com.listo.pos.cf.CfHttp? = null
        @Volatile private var g: Graph? = null
        /** Tests only (screenshot of "Probar conexión"): stands in for the DGII. Never set by the app. */
        @Volatile var transportForTests: com.listo.pos.ecf.FiscalTransport? = null
        fun get(ctx: Context): Graph = g ?: synchronized(this) { g ?: Graph(ctx).also { g = it } }
        /** Closes and forgets the current graph (used by Respaldo restore before swapping the DB file). */
        fun reset() = synchronized(this) { g?.db?.close(); g = null }
    }
}

/** Background e-CF pipeline: prepare (allocate/build/sign) → submit → poll. */
class EcfWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        val g = Graph.get(applicationContext)
        return try {
            g.ecf.prepareAll()
            g.ecf.transport()?.let { t -> g.ecf.submitDue(t); g.ecf.pollStatus(t) }
            Result.success()
        } catch (e: Exception) { Result.retry() }
    }
    companion object {
        private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        fun schedule(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("ecf-periodic", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<EcfWorker>(15, TimeUnit.MINUTES).setConstraints(net).build())
        }
        /** Wakes the queue when a sale's correction window ends (the 15-min periodic job is the fallback). */
        fun kickAt(ctx: Context, saleId: String, atMs: Long) {
            val delay = (atMs - System.currentTimeMillis()).coerceAtLeast(0) + 5_000
            WorkManager.getInstance(ctx).enqueueUniqueWork("ecf-hold-$saleId", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<EcfWorker>().setConstraints(net).setInitialDelay(delay, TimeUnit.MILLISECONDS).build())
        }
        fun kick(ctx: Context) {
            WorkManager.getInstance(ctx).enqueueUniqueWork("ecf-now", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<EcfWorker>().setConstraints(net)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS).build())
        }
    }
}
