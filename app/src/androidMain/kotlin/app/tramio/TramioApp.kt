package app.tramio

import android.app.Application
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import app.tramio.model.AppModel
import app.tramio.model.Stage
import app.tramio.ui.MaterialLook
import app.tramio.ui.Root
import kotlinx.coroutines.MainScope

/** The colours of the wallpaper. Before Android 12 there are none, and Material's own have to do. */
private val AndroidLook = MaterialLook { dark ->
    val context = LocalContext.current
    when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> if (dark) darkColorScheme() else expressiveLightColorScheme()
        dark -> dynamicDarkColorScheme(context)
        else -> dynamicLightColorScheme(context)
    }
}

/** Holds the one ride there can be. It outlives the screen. */
class TramioApp : Application() {
    val phone by lazy { AndroidPhone(this) }
    val model by lazy { AppModel(phone, MainScope()).also { it.start() } }
}

class MainActivity : ComponentActivity() {
    private val app get() = application as TramioApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.phone.activity = this
        setContent {
            // Nobody scrolls much during a ride, and a display that draws twice as often needs more than the app itself.
            val riding = app.model.stage == Stage.RIDING
            LaunchedEffect(riding) { window.attributes = window.attributes.apply { preferredRefreshRate = if (riding) 60f else 0f } }
            Root(app.model, AndroidLook)
        }
    }

    override fun onStart() {
        super.onStart()
        app.phone.activity = this
        app.phone.refresh()
        app.model.onScreen(true)
    }

    override fun onStop() {
        app.model.onScreen(false)
        super.onStop()
    }

    override fun onDestroy() {
        if (app.phone.activity === this) app.phone.activity = null
        super.onDestroy()
    }

    @Deprecated("Enough for two plain questions")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Empty: a second tap while the dialog was still on its way. The first one is answered later.
        if (permissions.isNotEmpty()) app.phone.answered(requestCode)
    }
}
