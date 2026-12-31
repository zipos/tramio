@file:OptIn(ExperimentalForeignApi::class)

package app.tramio

import app.tramio.core.Fix
import app.tramio.core.geo.LatLon
import app.tramio.core.geo.toPoint
import app.tramio.core.story.Language
import app.tramio.platform.Answer
import app.tramio.platform.LocationAccess
import app.tramio.platform.Net
import app.tramio.platform.Phone
import app.tramio.platform.Source
import app.tramio.platform.Watch
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import okio.Path
import platform.CoreLocation.CLAccuracyAuthorization
import platform.CoreLocation.CLActivityTypeOtherNavigation
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.CoreLocation.kCLLocationAccuracyThreeKilometers
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSLocale
import platform.Foundation.NSLog
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLSession
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dataTaskWithURL
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.preferredLanguages
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIDevice
import platform.darwin.NSObject
import platform.posix.memcpy

class IosPhone : Phone {
    private val root = NSBundle.mainBundle.resourcePath + "/content/"
    private val notes = NSUserDefaults.standardUserDefaults
    private val places = CLLocationManager()

    override val voice = IosVoice(root)
    override val access = MutableStateFlow(accessNow())
    override val fixes = MutableSharedFlow<Fix>(extraBufferCapacity = 16)
    override val language = if ((NSLocale.preferredLanguages.firstOrNull() as? String)?.startsWith("pl") == true) Language.PL else Language.EN
    override val version = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String ?: "?"
    override val device get() = UIDevice.currentDevice.let { "${it.model}, ${it.systemName} ${it.systemVersion}" }

    private val httpDate = NSDateFormatter().apply {
        locale = NSLocale(localeIdentifier = "en_US_POSIX")
        dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
    }

    // Held here: CoreLocation keeps only a weak reference.
    private val delegate = object : NSObject(), CLLocationManagerDelegateProtocol {
        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            for (l in didUpdateLocations) if (l is CLLocation) fixes.tryEmit(l.toFix())
        }
        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) { access.value = accessNow() }
        override fun locationManager(manager: CLLocationManager, didFailWithError: platform.Foundation.NSError) { log("location-error", didFailWithError.localizedDescription) }
    }

    init {
        places.delegate = delegate
        places.desiredAccuracy = kCLLocationAccuracyBest
        places.activityType = CLActivityTypeOtherNavigation
        places.pausesLocationUpdatesAutomatically = false
    }

    private fun CLLocation.toFix() = Fix(
        at = coordinate.useContents { LatLon(latitude, longitude) }.toPoint(),
        time = (timestamp.timeIntervalSince1970 * 1000).toLong(),
        accuracy = horizontalAccuracy.takeIf { it >= 0 } ?: 1000.0,
        speed = speed.takeIf { it >= 0 },
        heading = course.takeIf { it >= 0 },
    )

    // Location Services off for the whole phone reads as "denied" here, and the settings help with both.
    // An approximate position is off by kilometres: no line can be told from another with it.
    private fun accessNow() = when (places.authorizationStatus) {
        kCLAuthorizationStatusAuthorizedAlways, kCLAuthorizationStatusAuthorizedWhenInUse ->
            if (places.accuracyAuthorization == CLAccuracyAuthorization.CLAccuracyAuthorizationFullAccuracy) LocationAccess.ALLOWED else LocationAccess.NOT_ALLOWED
        else -> LocationAccess.NOT_ALLOWED
    }

    override fun askForLocation() {
        if (places.authorizationStatus == kCLAuthorizationStatusNotDetermined) places.requestWhenInUseAuthorization()
        else open(UIApplicationOpenSettingsURLString)
    }

    /** An iPhone knows no intervals, and [every] is lost on it: positions are what keeps the app running in a pocket. */
    override fun watch(what: Watch, speaking: Boolean, every: Int) {
        val allowed = access.value == LocationAccess.ALLOWED
        val riding = what == Watch.RIDING || what == Watch.TRIAL
        // The most exact kind of all is meant for a phone that is plugged in, says Apple. A trial ride only has to stay awake.
        places.desiredAccuracy = if (what == Watch.TRIAL) kCLLocationAccuracyThreeKilometers else kCLLocationAccuracyBest
        // With this on, a ride goes on in a pocket; iOS shows that the app uses the location.
        places.allowsBackgroundLocationUpdates = riding && allowed
        places.showsBackgroundLocationIndicator = true
        if (what != Watch.OFF && allowed) places.startUpdatingLocation() else places.stopUpdatingLocation()
        voice.riding(riding || speaking)
        // Without positions iOS puts a locked app to sleep in the first silence, so a trial ride keeps the screen on.
        UIApplication.sharedApplication.idleTimerDisabled = riding && !allowed
    }

    // It is installed from a computer, and carries its city.
    override val source: Source? = null
    override val net = MutableStateFlow(Net.NONE)
    override suspend fun download(url: String, to: Path, onBytes: (Long) -> Unit) = error("nothing to download")

    override suspend fun content(path: String): ByteArray = NSData.dataWithContentsOfFile(root + path)?.toByteArray() ?: error("no $path")
    override suspend fun contentUrl(path: String): String = "file://$root$path"

    override suspend fun fetch(url: String): Answer = suspendCancellableCoroutine { waiting ->
        val task = NSURLSession.sharedSession.dataTaskWithURL(NSURL(string = url)) { data, response, error ->
            val http = response as? NSHTTPURLResponse
            val status = http?.statusCode
            val time = (http?.allHeaderFields?.get("Date") as? String)?.let(httpDate::dateFromString)?.timeIntervalSince1970
            if (data != null && status == 200L) waiting.resume(Answer(NSString.create(data, NSUTF8StringEncoding).toString(), time?.let { (it * 1000).toLong() }))
            else waiting.resumeWithException(IllegalStateException("HTTP $status ${error?.localizedDescription}"))
        }
        waiting.invokeOnCancellation { task.cancel() }
        task.resume()
    }

    override fun read(key: String): String? = notes.stringForKey(key)
    override fun write(key: String, value: String?) { if (value == null) notes.removeObjectForKey(key) else notes.setObject(value, key) }
    override fun open(url: String) { UIApplication.sharedApplication.openURL(NSURL(string = url), emptyMap<Any?, Any>(), null) }
    override fun now() = (NSDate().timeIntervalSince1970 * 1000).toLong()
    override fun log(event: String, detail: String) = NSLog("[tramio] $event $detail".replace("%", "%%"))
}

internal fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { out ->
    if (out.isNotEmpty()) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
}
