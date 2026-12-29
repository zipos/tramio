package app.tramio

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import app.tramio.core.Fix
import app.tramio.core.geo.LatLon
import app.tramio.core.geo.toPoint
import app.tramio.core.story.Language
import app.tramio.platform.Answer
import app.tramio.platform.LocationAccess
import app.tramio.platform.Phone
import app.tramio.platform.Watch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

class AndroidPhone(private val context: Context) : Phone {
    private val places = context.getSystemService(LocationManager::class.java)
    private val notes = context.getSharedPreferences("tramio", Context.MODE_PRIVATE)
    private val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)

    override val voice = AndroidVoice(context)
    override val access = MutableStateFlow(accessNow())
    override val fixes = MutableSharedFlow<Fix>(extraBufferCapacity = 16)
    override val language = if (Locale.getDefault().language == "pl") Language.PL else Language.EN
    override val version: String = packageInfo.versionName ?: "?"

    /** The activity on the screen, needed to ask for permissions. */
    var activity: Activity? = null
    var watching = Watch.OFF; private set
    private var serving = false
    private var listeningTo: String? = null

    init {
        val changed = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = refresh()
        }
        ContextCompat.registerReceiver(context, changed, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun has(permission: String) = context.checkSelfPermission(permission) == PERMISSION_GRANTED

    private fun accessNow() = when {
        // An approximate position is off by kilometres: no line can be told from another with it.
        !has(ACCESS_FINE_LOCATION) -> LocationAccess.NOT_ALLOWED
        !places.isLocationEnabled -> LocationAccess.SWITCHED_OFF
        else -> LocationAccess.ALLOWED
    }

    /** Looks again at what is allowed: after a dialog, after the settings, after a quick-settings tap. */
    fun refresh() {
        if (has(ACCESS_FINE_LOCATION)) write(REFUSED, null)
        access.value = accessNow()
        listen()
    }

    override fun askForLocation() {
        val a = activity ?: return
        when {
            access.value == LocationAccess.SWITCHED_OFF -> a.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            // Refused twice, Android shows no dialog any more: only its settings help.
            read(REFUSED) != null && !a.shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION) -> openSettings()
            else -> {
                askedAt = SystemClock.elapsedRealtime()
                a.requestPermissions(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION), ASK_LOCATION)
            }
        }
    }

    private var askedAt = 0L

    private fun openSettings() {
        activity?.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
    }

    /** The rider has answered a permission dialog, or Android has done so for them. */
    fun answered(request: Int) {
        if (request == ASK_LOCATION && !has(ACCESS_FINE_LOCATION)) {
            if (activity?.shouldShowRequestPermissionRationale(ACCESS_FINE_LOCATION) == true) write(REFUSED, "once")
            else if (SystemClock.elapsedRealtime() - askedAt < 500) openSettings()
        }
        refresh()
    }

    override fun watch(what: Watch, speaking: Boolean) {
        val boarding = what == Watch.RIDING && watching != Watch.RIDING
        val serve = what == Watch.RIDING || speaking
        watching = what
        if (boarding && Build.VERSION.SDK_INT >= 33 && !has(POST_NOTIFICATIONS)) activity?.requestPermissions(arrayOf(POST_NOTIFICATIONS), ASK_NOTIFICATIONS)
        // A ride needs more from the service than a story does, so it is started anew for one.
        if (serve && !serving || boarding) RideService.start(context)
        if (!serve && serving) RideService.stop()
        serving = serve
        listen()
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val fix = Fix(
                at = LatLon(location.latitude, location.longitude).toPoint(),
                // The time of the fix by the phone's own clock: GPS time may differ by seconds.
                time = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000,
                accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else 50.0,
                speed = if (location.hasSpeed()) location.speed.toDouble() else null,
                heading = if (location.hasBearing()) location.bearing.toDouble() else null,
            )
            fixes.tryEmit(fix)
        }
        override fun onProviderEnabled(provider: String) = refresh()
        override fun onProviderDisabled(provider: String) = refresh()
        @Deprecated("Called by Android 10") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        val provider = when {
            watching == Watch.OFF || access.value == LocationAccess.NOT_ALLOWED -> null
            Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in places.allProviders -> LocationManager.FUSED_PROVIDER
            else -> LocationManager.GPS_PROVIDER
        }
        // Switched off and on again, a request made before may stay silent: ask anew.
        val wanted = provider?.let { "$it ${access.value}" }
        if (wanted == listeningTo) return
        places.removeUpdates(listener)
        listeningTo = wanted
        if (provider == null) return
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val request = LocationRequest.Builder(1000).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setMinUpdateIntervalMillis(800).build()
                places.requestLocationUpdates(provider, request, context.mainExecutor, listener)
            } else places.requestLocationUpdates(provider, 1000, 0f, listener, Looper.getMainLooper())
        } catch (e: Exception) {
            // No GPS in this device, or the permission has just been taken away.
            log("location-error", e.toString())
            listeningTo = null
        }
    }

    override suspend fun content(path: String): ByteArray = withContext(Dispatchers.IO) { context.assets.open("content/$path").use { it.readBytes() } }

    /** The map engine reads glyphs straight from the app, but needs random access to the tiles. */
    override suspend fun contentUrl(path: String): String {
        if (!path.endsWith(".pmtiles")) return "asset://content/$path"
        return withContext(Dispatchers.IO) {
            val folder = File(context.filesDir, "map-${packageInfo.lastUpdateTime}")
            val file = File(folder, path.substringAfterLast('/'))
            if (!file.exists()) {
                context.filesDir.listFiles { f -> f.name.startsWith("map-") }?.forEach { it.deleteRecursively() }
                folder.mkdirs()
                val part = File(folder, "part")
                context.assets.open("content/$path").use { from -> part.outputStream().use { from.copyTo(it, 1 shl 16) } }
                part.renameTo(file)
            }
            "file://${file.path}"
        }
    }

    override suspend fun fetch(url: String): Answer = runInterruptible(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000
            c.readTimeout = 8000
            check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
            Answer(c.inputStream.use { it.readBytes().decodeToString() }, c.date.takeIf { it > 0 })
        } finally {
            c.disconnect()
        }
    }

    override fun read(key: String): String? = notes.getString(key, null)
    override fun write(key: String, value: String?) = notes.edit { putString(key, value) }

    override fun open(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: android.content.ActivityNotFoundException) {
            // A phone without a browser: nothing to open it with.
        }
    }

    override fun now() = System.currentTimeMillis()
    override fun log(event: String, detail: String) { Log.i("tramio", "$event $detail".trim()) }

    private companion object {
        const val ASK_LOCATION = 1
        const val REFUSED = "location-refused"
        const val ASK_NOTIFICATIONS = 2
    }
}
