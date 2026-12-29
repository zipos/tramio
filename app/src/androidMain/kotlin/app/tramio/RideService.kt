package app.tramio

import android.Manifest.permission.ACCESS_FINE_LOCATION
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
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.tramio.platform.Watch
import app.tramio.shared.R

/** Keeps the app running, with positions and sound, while the phone is locked in a pocket: for a ride, or for a story told without one. */
class RideService : Service() {
    private val app get() = application as TramioApp
    private var lock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val voice = app.phone.voice
        when (intent?.action) {
            END -> { voice.onStopRide(); return START_NOT_STICKY }
            TOGGLE -> { if (voice.held) voice.resume() else voice.pause(); return START_NOT_STICKY }
            SKIP -> { voice.skip(); return START_NOT_STICKY }
        }
        val canLocate = app.phone.watching == Watch.RIDING && checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED
        startForeground(ID, notification(), FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or if (canLocate) FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        running = this
        if (lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tramio:ride").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }
        voice.onCard = { getSystemService(NotificationManager::class.java).notify(ID, notification()) }
        app.phone.log("service", "started")
        if (!wanted) stopSelf()
        return START_NOT_STICKY
    }

    /** Swiped away from the recent apps: whoever does that wants to be rid of it. */
    override fun onTaskRemoved(rootIntent: Intent?) = app.phone.voice.onStopRide()

    private fun notification(): Notification {
        val voice = app.phone.voice
        val card = voice.card
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val open = packageManager.getLaunchIntentForPackage(packageName)!!.setPackage(null)
        // From Android 13 on the system draws play and skip from the session; before that, from here.
        val buttons = buildList {
            if (Build.VERSION.SDK_INT < 33) {
                add(if (voice.held) button(TOGGLE, android.R.drawable.ic_media_play, getString(R.string.play)) else button(TOGGLE, android.R.drawable.ic_media_pause, getString(R.string.pause)))
                if (voice.busy) add(button(SKIP, android.R.drawable.ic_media_next, getString(R.string.skip)))
            }
            add(button(END, android.R.drawable.ic_menu_close_clear_cancel, card?.stopLabel ?: getString(R.string.end)))
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_ride)
            .setContentTitle(card?.title ?: getString(R.string.channel))
            .setContentText(card?.subtitle)
            .setLargeIcon(card?.let(voice::picture)?.let(Icon::createWithBitmap))
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .setActions(*buttons.toTypedArray())
            .setStyle(Notification.MediaStyle().setMediaSession(voice.session.sessionToken).setShowActionsInCompactView(*IntArray(minOf(2, buttons.size)) { it }))
            .build()
    }

    private fun button(action: String, icon: Int, label: String): Notification.Action = Notification.Action.Builder(
        Icon.createWithResource(this, icon), label,
        PendingIntent.getService(this, 1, Intent(this, RideService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE),
    ).build()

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
        private const val TOGGLE = "app.tramio.TOGGLE"
        private const val SKIP = "app.tramio.SKIP"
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
