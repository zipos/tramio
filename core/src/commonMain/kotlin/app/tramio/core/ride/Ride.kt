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
    /** When the voice will be through with it, if nobody interferes. */
    private var speakingUntil = 0L
    /** Silence ends at this moment, or where the timetable says it would: whichever comes first. */
    private var quietUntil = 0L
    private var quietTo = 0.0
    /** In any case the voice draws breath. */
    private var breathUntil = 0L
    private var pausedAt: Long? = null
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

    /** The voice has finished, or the rider skipped the story and wants the next one. */
    fun onSpoken(now: Long) {
        val quiet = if (left(now) > CUT_SHORT) BREATH else programme.silence
        speaking?.let { told += it }
        speaking = null
        quietUntil = now + (quiet * 1000).toLong()
        breathUntil = now + (BREATH * 1000).toLong()
        quietTo = (tracker.along?.let(pattern::timeAt) ?: Double.MAX_VALUE) + quiet
        refresh(now)
    }

    /** The rider has moved the voice to another place in the story, [seconds] from its end. */
    fun onSeek(seconds: Double, now: Long) { speakingUntil = (pausedAt ?: now) + (seconds * 1000).toLong() }

    /** Seconds the voice still needs for the story it is telling. */
    private fun left(now: Long) = if (speaking == null) 0.0 else ((speakingUntil - (pausedAt ?: now)) / 1000.0).coerceAtLeast(0.0)

    /** The rider picked a story from the list: tell it whatever the plan says. */
    fun tell(storyId: String, now: Long): Cue? {
        val cue = programme.cues.find { it.story.id == storyId } ?: return null
        speaking?.takeIf { it.story.id != storyId }?.let { told += it }
        begin(cue, now)
        return cue
    }

    /** No new story starts while paused; the ride itself goes on. */
    fun pause(on: Boolean, now: Long) {
        val since = pausedAt
        if (on && since == null) pausedAt = now
        else if (!on && since != null) { speakingUntil += now - since; pausedAt = null }
    }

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
        if (ended == null && along != null && tracker.awaySince == null && speaking == null && pausedAt == null && quiet(now, pattern.timeAt(along)) <= 0) {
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

    /** Seconds of silence still to come. The plan counts by the timetable, and a fast tram must not lose what it promised. */
    private fun quiet(now: Long, time: Double) = maxOf((breathUntil - now) / 1000.0, minOf((quietUntil - now) / 1000.0, quietTo - time), 0.0)

    private fun begin(cue: Cue, now: Long) {
        speaking = cue
        speakingUntil = now + (cue.seconds * 1000).toLong()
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
        val busy = time + if (speaking != null) left(now) + programme.silence else quiet(now, time)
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
        /** Seconds. */
        val BREATH = Amount.ALL.silence
        /** A story that stops with more than this many seconds to go was not heard to its end. */
        const val CUT_SHORT = 3.0
        const val DRIVEN = 4.0
        const val GOT_OFF = 90_000L
        const val STANDSTILL = 30 * 60_000L
        /** Milliseconds beside the route that may be a bad position and are not worth a word. */
        const val STRAY = 6_000L
        const val AT_TERMINUS = 45.0
        const val LAST_MINUTE = 25_000L
    }
}
