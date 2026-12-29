package app.tramio

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.tramio.model.AppModel
import app.tramio.ui.Root
import kotlinx.coroutines.MainScope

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
        setContent { Root(app.model) }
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
