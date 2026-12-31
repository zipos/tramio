package app.tramio

import android.app.AlarmManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/**
 * Keeps the processor awake in a pocket, but only as long as there is something to do. The system wakes it for every
 * position, and the player does so while it speaks. What is left is the moment after a position, a download, and a
 * tunnel: when positions stay away, the ride goes on by the timetable, and for that somebody has to look at the clock.
 */
internal class Waking(context: Context, private val onLate: (Int) -> Unit) {
    enum class Need { NONE, POSITIONS, ALWAYS }

    private val power = context.getSystemService(PowerManager::class.java)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val ride = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tramio:ride").apply { setReferenceCounted(false) }
    private var need = Need.NONE
    private var every = 1
    /** When the alarm rings, by the clock that also counts the time asleep. Zero if it is not set. */
    private var rings = 0L
    private var missing = false

    private val late = AlarmManager.OnAlarmListener {
        rings = 0
        if (need != Need.POSITIONS) return@OnAlarmListener
        if (!missing) onLate(every + GRACE)
        missing = true
        // From here on without a pause, until there is a position again.
        stay((LOOK + GRACE) * 1000L)
        expect(LOOK)
    }

    fun set(need: Need, every: Int) {
        if (need == this.need && every == this.every) return
        this.need = need
        this.every = every
        when (need) {
            Need.NONE -> { quiet(); if (ride.isHeld) ride.release() }
            Need.ALWAYS -> { quiet(); ride.acquire(HOURS) }
            // In a tunnel it stays as it is: awake.
            Need.POSITIONS -> if (!missing) { rings = 0; onPosition() }
        }
    }

    /** Something has happened that the ride may answer: with a story, or by asking for the next position sooner. */
    fun onPosition() {
        if (need != Need.POSITIONS) return
        missing = false
        stay(MOMENT)
        // Not with every position: half of the grace is left at least.
        if (rings - SystemClock.elapsedRealtime() < (every + GRACE / 2) * 1000L) expect(every + GRACE)
    }

    /** With Battery Saver on Android holds back even alarms like this one, for up to an hour. Then nothing but staying awake helps. */
    private fun stay(ms: Long) = ride.acquire(if (power.isPowerSaveMode) HOURS else ms)

    private fun quiet() {
        if (rings > 0) alarms.cancel(late)
        rings = 0
        missing = false
    }

    private fun expect(seconds: Int) {
        rings = SystemClock.elapsedRealtime() + seconds * 1000L
        // With a listener instead of an intent this needs no permission, and it takes the place of the one set before.
        alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, rings, "tramio:late", late, main)
    }

    /** Stays awake until [work] is done, if a ride goes on. */
    suspend fun <T> during(on: Boolean, work: suspend () -> T): T {
        if (!on) return work()
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tramio:network").apply { acquire(5 * 60 * 1000L) }
        return try { work() } finally { if (lock.isHeld) lock.release() }
    }

    private companion object {
        /** Long enough to begin a story, after which the player keeps the phone awake. */
        const val MOMENT = 4_000L
        const val HOURS = 4 * 60 * 60 * 1000L
        /** Seconds that a position may come later than it was asked for. */
        const val GRACE = 10
        const val LOOK = 30
    }
}
