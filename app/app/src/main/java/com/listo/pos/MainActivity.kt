package com.listo.pos

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.listo.pos.ui.*
import androidx.compose.animation.togetherWith

class MainActivity : ComponentActivity() {
    private val vm: AppVm by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) vm.relayStart()
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) vm.relayStop()
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) { vm.onResumeInstall(this); vm.checkUpdates(); vm.subResume(); vm.cfSync() }   // throttled to 6 h; silent offline
        })
        setContent {
            ListoTheme {
                Surface(Modifier.fillMaxSize(), color = C.Bg) {
                    if (vm.g == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    else {
                        LaunchedEffect(Unit) { vm.checkUpdates(); vm.checkSub(force = true) }   // on launch, once the DB is ready
                        BackHandler(enabled = vm.stack.size > 1) { vm.back() }
                        androidx.compose.animation.AnimatedContent(vm.screen, label = "nav", transitionSpec = {
                            val dir = if (vm.stack.size >= 2 && vm.stack[vm.stack.size - 2] == initialState) 1 else -1
                            (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) + androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(220)) { it / 12 * dir }) togetherWith
                                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                        }) { s -> when (s) {
                            Screen.Pos -> PosScreen(vm)
                            Screen.Checkout -> if (vm.subGate().blocked) SubBlockScreen(vm) else CheckoutScreen(vm)   // only NEW sales are ever blocked
                            is Screen.Receipt -> ReceiptScreen(vm, s.saleId)
                            Screen.Menu -> MenuScreen(vm)
                            Screen.Catalog -> CatalogScreen(vm)
                            is Screen.EditItem -> EditItemScreen(vm, s.id, s.folder)
                            is Screen.EditFolder -> EditFolderScreen(vm, s.id)
                            Screen.Options -> OptionsScreen(vm)
                            Screen.Settings -> SettingsScreen(vm)
                            Screen.Printer -> PrinterScreen(vm)
                            Screen.Taxes -> TaxesScreen(vm)
                            Screen.Wizard -> DgiiWizardScreen(vm)
                            Screen.Help -> HelpScreen(vm)
                            Screen.Guide -> GuideScreen(vm)
                            Screen.Updates -> UpdatesScreen(vm)
                            Screen.Backup -> BackupScreen(vm)
                            Screen.Cash -> CashScreen(vm)
                            Screen.Stock -> StockScreen(vm)
                            Screen.Analytics -> AnalyticsScreen(vm)
                            Screen.Facturas -> FacturasScreen(vm)
                            is Screen.FacturaDetail -> FacturaDetailScreen(vm, s.saleId)
                            Screen.Recibidas -> RecibidasScreen(vm)
                            is Screen.RecibidaDetail -> RecibidaDetailScreen(vm, s.id)
                            Screen.Cloudflare -> CloudflareScreen(vm)
                            is Screen.WizardAt -> DgiiWizardScreen(vm, s.step)
                            Screen.Queue -> QueueScreen(vm)
                            Screen.Sales -> SalesScreen(vm)
                            Screen.Subscription -> SubscriptionScreen(vm)
                            Screen.SubInvoices -> SubInvoicesScreen(vm)
                            Screen.SubWizard -> SubWizardScreen(vm)
                        } }
                    }
                    val ctx = LocalContext.current
                    LaunchedEffect(vm.toast) { vm.toast?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show(); vm.toast = null } }
                }
            }
        }
    }
}
