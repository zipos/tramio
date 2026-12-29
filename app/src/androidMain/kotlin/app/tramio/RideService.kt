package app.tramio

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
import android.graphics.drawable.Icon
import android.os.IBinder
import android.os.PowerManager
import app.tramio.shared.R

/** Keeps the app running, with positions and sound, while the phone is locked in a pocket. */
class RideService : Service() {
    private val app get() = application as TramioApp
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == END) {
            app.phone.voice.onStopRide()
            return START_NOT_STICKY
        }
        val canLocate = checkSelfPermission(ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED
        startForeground(ID, notification(), FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or if (canLocate) FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        running = this
        if (lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tramio:ride").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }
        app.phone.voice.onCard = { getSystemService(NotificationManager::class.java).notify(ID, notification()) }
        app.phone.log("service", "started")
        if (!wanted) stopSelf()
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val voice = app.phone.voice
        val card = voice.card
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val open = packageManager.getLaunchIntentForPackage(packageName)!!.setPackage(null)
        val end = PendingIntent.getService(this, 1, Intent(this, RideService::class.java).setAction(END), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_ride)
            .setContentTitle(card?.title ?: getString(R.string.channel))
            .setContentText(card?.subtitle)
            .setLargeIcon(card?.let(voice::picture)?.let(Icon::createWithBitmap))
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(if (android.os.Build.VERSION.SDK_INT >= 31) Notification.FOREGROUND_SERVICE_IMMEDIATE else 0)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), card?.stopLabel ?: getString(R.string.end), end).build())
            .setStyle(Notification.MediaStyle().setMediaSession(voice.session.sessionToken))
            .build()
    }

    override fun onDestroy() {
        app.phone.voice.onCard = {}
        running = null
        lock?.release()
        lock = null
        app.phone.log("service", "stopped")
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "ride"
        private const val END = "app.tramio.END"
        private const val ID = 1

        private var wanted = false
        private var running: RideService? = null

        fun start(context: Context) {
            wanted = true
            context.startForegroundService(Intent(context, RideService::class.java))
        }

        /** A service that is still starting must reach the foreground first, or Android ends the app. */
        fun stop() {
            wanted = false
            running?.stopSelf()
        }
    }
}
