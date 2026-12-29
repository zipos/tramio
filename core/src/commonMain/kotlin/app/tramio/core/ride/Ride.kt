package app.tramio.core.ride

import app.tramio.core.Fix
import app.tramio.core.geo.Point
import app.tramio.core.network.Pattern
import app.tramio.core.story.Language
import app.tramio.core.story.StoryLibrary

enum class RideEnd { TERMINUS, LEFT_VEHICLE, STOPPED }

data class StopAhead(val index: Int, val name: String, val metres: Double, val seconds: Double)

/** Everything the screen, the lock screen and the notification need to know. */
data class RideState(
    val pattern: Pattern,
    /** Metres along the route, null until the first position. */
    val along: Double? = null,
    val guessing: Boolean = false,
    val offRoute: Boolean = false,
    val next: StopAhead? = null,
    /** Seconds to the terminus on a normal run. */
    val secondsLeft: Double = 0.0,
    val speaking: Cue? = null,
    /** What comes after, in order. */
    val upcoming: List<Slot> = emptyList(),
    val told: List<Cue> = emptyList(),
    val ended: RideEnd? = null,
)

/**
 * One ride from boarding to getting off. It has no clock, no sound and no screen of its own:
 * positions and time go in, "tell this story now" comes out. That makes a ride of an hour a test of
 * a few milliseconds.
 */
class Ride(
    val pattern: Pattern,
    library: StoryLibrary,
    language: Language,
    heard: Set<String> = emptySet(),
    taste: Taste = Taste(),
) {
    private val programme = Programme(pattern, library, language, heard, taste)
    private val tracker = Tracker(pattern)
    private val done = mutableSetOf<String>()
    private val told = mutableListOf<Cue>()
    private var speaking: Cue? = null
    private var quietUntil = 0L
    private var paused = false
    private var ended: RideEnd? = null
    private var terminusSince: Long? = null
    private var movedAt: Long? = null
    private var movedTo: Point? = null
    /** When the phone last moved faster than anybody walks. */
    private var drivenAt = 0L

    var state = RideState(pattern, secondsLeft = pattern.seconds, upcoming = programme.plan())
        private set

    /** Returns the story to start now, if there is one. */
    fun onFix(fix: Fix, now: Long = fix.time): Cue? {
        if (ended != null) return null
        if ((fix.speed ?: 0.0) > DRIVEN) drivenAt = now
        tracker.onFix(fix)
        return step(now)
    }

    fun onTick(now: Long): Cue? {
        if (ended != null) return null
        tracker.onTick(now)
        return step(now)
    }

    /** The voice has finished, or the rider skipped the story. */
    fun onSpoken(now: Long) {
        speaking?.let { told += it }
        speaking = null
        quietUntil = now + (programme.silence * 1000).toLong()
        refresh(now)
    }

    /** The rider picked a story from the list: tell it whatever the plan says. */
    fun tell(storyId: String, now: Long): Cue? {
        val cue = programme.cues.find { it.story.id == storyId } ?: return null
        speaking?.takeIf { it.story.id != storyId }?.let { told += it }
        begin(cue, now)
        return cue
    }

    /** No new story starts while paused; the ride itself goes on. */
    fun pause(on: Boolean) { paused = on }

    /** True if the story being told was put on hold for so long that its place is out of sight. */
    fun outlived(): Boolean {
        val cue = speaking ?: return false
        val along = tracker.along ?: return false
        return pattern.timeAt(along) > cue.latest + if (cue.side != null) 20 else 60
    }

    fun stop(now: Long) = end(RideEnd.STOPPED, now)

    private fun step(now: Long): Cue? {
        val along = tracker.along
        checkEnd(now, along)
        if (ended == null && along != null && tracker.awaySince == null && speaking == null && !paused && now >= quietUntil) {
            val time = pattern.timeAt(along)
            val first = programme.plan(time, done).firstOrNull()
            if (first != null && first.start <= time + START_EARLY) {
                begin(first.cue, now)
                return first.cue
            }
        }
        refresh(now)
        return null
    }

    private fun begin(cue: Cue, now: Long) {
        speaking = cue
        done += cue.story.group
        refresh(now)
    }

    private fun checkEnd(now: Long, along: Double?) {
        val away = tracker.awaySince
        // Beside the route and no longer driving. A detour is driven, and before boarding nothing is.
        if (away != null && drivenAt > 0 && now - maxOf(away, drivenAt) > GOT_OFF) return end(RideEnd.LEFT_VEHICLE, now)
        // Got off beside the route, or location is switched off: no use listening for hours.
        // Real positions count, not `along`, which the timetable moves on when there are none.
        val moved = movedAt
        val at = tracker.lastAt
        if (moved == null || at != null && (movedTo?.distanceTo(at) ?: 1e9) > 150) { movedAt = now; movedTo = at }
        else if (now - moved > STANDSTILL) return end(RideEnd.LEFT_VEHICLE, now)
        if (along != null && atTerminus(along)) {
            val since = terminusSince ?: now.also { terminusSince = it }
            if (speaking == null && now - since > LAST_MINUTE) end(RideEnd.TERMINUS, now)
        } else terminusSince = null
    }

    /** The last street often doubles back on itself, so being beside the last stop counts as well. */
    private fun atTerminus(along: Double): Boolean {
        val last = pattern.stopAlong.last()
        return along >= last - AT_TERMINUS || (along > last - 600 && (tracker.lastAt?.distanceTo(pattern.stops.last().at) ?: 999.0) < AT_TERMINUS)
    }

    private fun end(why: RideEnd, now: Long) {
        ended = why
        speaking?.let { told += it }
        speaking = null
        refresh(now)
    }

    private fun refresh(now: Long) {
        val along = tracker.along
        val time = along?.let(pattern::timeAt) ?: 0.0
        // What is told next has to wait for the end of this story, and for the silence after it.
        val busy = speaking?.let { time + it.seconds + programme.silence } ?: (time + (quietUntil - now).coerceAtLeast(0) / 1000.0)
        state = RideState(
            pattern = pattern,
            along = along,
            guessing = tracker.isGuessing(now),
            offRoute = tracker.awaySince?.let { now - it > STRAY } == true,
            next = along?.let { nextStop(it, time) },
            secondsLeft = pattern.seconds - time,
            speaking = speaking,
            upcoming = if (ended == null) programme.plan(busy, done) else emptyList(),
            told = told.toList(),
            ended = ended,
        )
    }

    private fun nextStop(along: Double, time: Double): StopAhead? {
        val i = pattern.stopAlong.indexOfFirst { it > along + 15 }
        if (i < 0) return null
        return StopAhead(i, pattern.stops[i].name, pattern.stopAlong[i] - along, pattern.stopSeconds[i] - time)
    }

    private companion object {
        /** Seconds: the plan counts in whole ones, so what is due now may be up to one ahead. */
        const val START_EARLY = 1.0
        const val DRIVEN = 4.0
        const val GOT_OFF = 90_000L
        const val STANDSTILL = 30 * 60_000L
        /** Milliseconds beside the route that may be a bad position and are not worth a word. */
        const val STRAY = 6_000L
        const val AT_TERMINUS = 45.0
        const val LAST_MINUTE = 25_000L
    }
}
