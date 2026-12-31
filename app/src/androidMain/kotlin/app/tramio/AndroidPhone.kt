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
import android.content.pm.PackageManager
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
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
import app.tramio.core.ride.Tracker
import app.tramio.core.story.Language
import app.tramio.platform.Answer
import app.tramio.platform.LocationAccess
import app.tramio.platform.Net
import app.tramio.platform.Phone
import app.tramio.platform.Source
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
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath

class AndroidPhone(private val context: Context) : Phone {
    private val places = context.getSystemService(LocationManager::class.java)
    private val notes = context.getSharedPreferences("tramio", Context.MODE_PRIVATE)
    private val networks = context.getSystemService(ConnectivityManager::class.java)

    override val voice = AndroidVoice(context)
    override val access = MutableStateFlow(accessNow())
    override val fixes = MutableSharedFlow<Fix>(extraBufferCapacity = 16)
    override val language = if (Locale.getDefault().language == "pl") Language.PL else Language.EN
    override val version: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    override val device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"

    /** The address is written into the app when it is built: see androidApp/build.gradle.kts. */
    override val source = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA).metaData?.getString("app.tramio.server")?.ifEmpty { null }
        ?.let { Source(it, FileSystem.SYSTEM, File(context.filesDir, "city").toOkioPath()) }
    override val net = MutableStateFlow(netOf(networks.getNetworkCapabilities(networks.activeNetwork)))

    /** The activity on the screen, needed to ask for permissions. */
    var activity: Activity? = null
    var watching = Watch.OFF; private set
    private var serving = false
    private var listeningTo: String? = null
    private var every = 1
    internal val waking = Waking(context) { log("late", "no position in $it s") }

    init {
        // The copy of the map from when it was inside the app.
        if (source != null) context.filesDir.listFiles { f -> f.name.startsWith("map-") }?.forEach { it.deleteRecursively() }
        val changed = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = refresh()
        }
        networks.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, now: NetworkCapabilities) { net.value = netOf(now) }
            override fun onLost(network: Network) { net.value = Net.NONE }
        })
        ContextCompat.registerReceiver(context, changed, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun netOf(now: NetworkCapabilities?) = when {
        now == null -> Net.NONE
        now.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> Net.FREE
        else -> Net.METERED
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

    override fun watch(what: Watch, speaking: Boolean, every: Int) {
        val boarding = what == Watch.RIDING && watching != Watch.RIDING
        val serve = what == Watch.RIDING || what == Watch.TRIAL || speaking
        watching = what
        this.every = every
        if (boarding && Build.VERSION.SDK_INT >= 33 && !has(POST_NOTIFICATIONS)) activity?.requestPermissions(arrayOf(POST_NOTIFICATIONS), ASK_NOTIFICATIONS)
        // A ride needs more from the service than a story does, so it is started anew for one.
        if (serve && !serving || boarding) RideService.start(context)
        if (!serve && serving) RideService.stop()
        serving = serve
        listen()
        waking.set(when {
            what == Watch.TRIAL -> Waking.Need.ALWAYS
            what == Watch.RIDING -> Waking.Need.POSITIONS
            else -> Waking.Need.NONE
        }, every)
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
            // One from masts far away is as good as none: then the ride goes on by the timetable, and the phone has to stay awake.
            if (fix.accuracy <= Tracker.USELESS) waking.onPosition()
            fixes.tryEmit(fix)
        }
        override fun onProviderEnabled(provider: String) = refresh()
        override fun onProviderDisabled(provider: String) = refresh()
        @Deprecated("Called by Android 10") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    @SuppressLint("MissingPermission")
    private fun listen() {
        val provider = when {
            watching == Watch.OFF || watching == Watch.TRIAL || access.value == LocationAccess.NOT_ALLOWED -> null
            Build.VERSION.SDK_INT >= 31 && LocationManager.FUSED_PROVIDER in places.allProviders -> LocationManager.FUSED_PROVIDER
            else -> LocationManager.GPS_PROVIDER
        }
        // Switched off and on again, a request made before may stay silent: ask anew.
        val wanted = provider?.let { "$it ${access.value} $every" }
        if (wanted == listeningTo) return
        // With only another interval the new request takes the place of the old one, and the receiver goes on.
        if (wanted?.substringBeforeLast(' ') != listeningTo?.substringBeforeLast(' ')) places.removeUpdates(listener)
        listeningTo = wanted
        if (provider == null) return
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                // The first answer after a rest may be a coarse one from the network. The good one that follows must get through.
                val request = LocationRequest.Builder(every * 1000L).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setMinUpdateIntervalMillis(800).build()
                places.requestLocationUpdates(provider, request, context.mainExecutor, listener)
            } else places.requestLocationUpdates(provider, every * 1000L, 0f, listener, Looper.getMainLooper())
        } catch (e: Exception) {
            // No GPS in this device, or the permission has just been taken away.
            log("location-error", e.toString())
            places.removeUpdates(listener)
            listeningTo = null
        }
    }

    override suspend fun content(path: String): ByteArray = withContext(Dispatchers.IO) { context.assets.open("content/$path").use { it.readBytes() } }

    /** The map engine reads glyphs straight from the app, but needs random access to the tiles. */
    override suspend fun contentUrl(path: String): String {
        if (!path.endsWith(".pmtiles")) return "asset://content/$path"
        return withContext(Dispatchers.IO) {
            val folder = File(context.filesDir, "map-${context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime}")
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

    override suspend fun download(url: String, to: Path, onBytes: (Long) -> Unit) = request(url) { c ->
        c.inputStream.use { from ->
            to.toFile().outputStream().use { out ->
                val some = ByteArray(1 shl 16)
                var sum = 0L
                while (true) {
                    // Behind a VPN a connection outlives the change from Wi-Fi to mobile data, and would fetch the rest over that.
                    if (Thread.interrupted()) throw InterruptedException()
                    val n = from.read(some)
                    if (n < 0) break
                    out.write(some, 0, n)
                    sum += n
                    onBytes(sum)
                }
            }
        }
    }

    override suspend fun fetch(url: String) = request(url) { c -> Answer(c.inputStream.use { it.readBytes().decodeToString() }, c.date.takeIf { it > 0 }) }

    private suspend fun <T> request(url: String, read: (HttpURLConnection) -> T): T = waking.during(serving) {
        runInterruptible(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 6000
                c.readTimeout = 8000
                check(c.responseCode == 200) { "HTTP ${c.responseCode}" }
                read(c)
            } finally {
                c.disconnect()
            }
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
