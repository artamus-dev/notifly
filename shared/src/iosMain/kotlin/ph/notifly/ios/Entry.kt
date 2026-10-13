package ph.notifly.ios

import androidx.compose.ui.window.ComposeUIViewController
import org.koin.core.context.startKoin
import org.koin.mp.KoinPlatform
import ph.notifly.di.androidModule
import ph.notifly.di.sharedModule
import ph.notifly.ui.NotiflyApp
import platform.UIKit.UIViewController

/** Idempotent: the app and a background App Intent launch both call it in the same process. */
fun startNotifly() {
    if (KoinPlatform.getKoinOrNull() == null) startKoin { modules(sharedModule, androidModule) }
}

fun MainViewController(): UIViewController = ComposeUIViewController { NotiflyApp() }
