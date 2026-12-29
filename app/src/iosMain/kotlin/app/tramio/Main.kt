package app.tramio

import androidx.compose.ui.window.ComposeUIViewController
import app.tramio.model.AppModel
import app.tramio.ui.AppleLook
import app.tramio.ui.Root
import kotlinx.coroutines.MainScope
import platform.UIKit.UIViewController

/** Everything Swift needs to know about the app. */
object AppScreen {
    private val model by lazy { AppModel(IosPhone(), MainScope()).also { it.start() } }

    fun screen(): UIViewController = ComposeUIViewController { Root(model, AppleLook) }
    fun onScreen(on: Boolean) = model.onScreen(on)
}
