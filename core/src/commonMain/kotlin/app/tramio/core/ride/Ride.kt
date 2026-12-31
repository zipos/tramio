package app.tramio.core.ride

import app.tramio.core.Fix
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Pattern
import app.tramio.core.story.Language
import app.tramio.core.story.Story
import app.tramio.core.story.StoryLibrary
import kotlin.math.floor

enum class RideEnd { TERMINUS, LEFT_VEHICLE, STOPPED }

data class StopAhead(val index: Int, val name: String, val metres: Double, val seconds: Double)

/** Everything the screen, the lock screen and the notification need to know. */
data class RideState(
    val pattern: Pattern,
    /** Metres along the route, null until the first position. */
    val along: Double? = null,
    /** Seconds of a normal run that has got this far: what the times of the plan are counted in. */
    val clock: Double = 0.0,
    val guessing: Boolean = false,
    val offRoute: Boolean = false,
    /** Beside the route because the vehicle has not come yet: it has not driven once. */
    val waiting: Boolean = false,
    /** The vehicle is not moving. */
    val stands: Boolean = false,
    val next: StopAhead? = null,
    /** Seconds to the terminus on a normal run. */
    val secondsLeft: Double = 0.0,
    val speaking: Cue? = null,
    /** What comes after, in order. Only what can be told: its recording is here. */
    val upcoming: List<Slot> = emptyList(),
    /** How many more it would be if their recordings were here. */
    val missing: Int = 0,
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
    private val library: StoryLibrary,
    private var language: Language,
    private val heard: Set<String> = emptySet(),
    taste: Taste = Taste(),
    /** False for a story whose recording has not come yet. The ride tells another one meanwhile, or none. */
    private val ready: (Story) -> Boolean = { true },
    /** The vehicle itself, if the live data has shown which one it is. */
    vehicle: Vehicle? = null,
    /** True if the phone has been driven on this line already. Whoever only waits for it is not aboard before it has driven. */
    driven: Boolean = false,
) {
    private var programme = Programme(pattern, library, language, heard, taste)
    private val tracker = Tracker(pattern)
    private val aboard = Aboard(pattern, vehicle, driven)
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
    /** The story that broke off when the ride ended. */
    private var cut: Cue? = null
    /** When the ride was gone on with, as long as nobody knows where it has got to meanwhile. */
    private var backAt: Long? = null
    private var terminusSince: Long? = null
    /** When there last was any position, or when somebody first asked for one. */
    private var heardAt: Long? = null
    /** The stop it is at, and since when. */
    private var stop: Int? = null
    private var stopSince = 0L

    var state = plan(0.0).let { (slots, missing) -> RideState(pattern, secondsLeft = pattern.seconds, upcoming = slots, missing = missing) }
        private set

    /** Every story this ride passes, told or not, by its id. The same from the first stop to the last. */
    val passes: Set<String> get() = programme.passes

    /** The rider wants to hear about other things, or in another language. What has been told stays told. */
    fun retune(language: Language, taste: Taste, now: Long) {
        this.language = language
        programme = Programme(pattern, library, language, heard, taste)
        refresh(now)
    }

    /** Returns the story to start now, if there is one. */
    fun onFix(fix: Fix, now: Long = fix.time): Cue? {
        if (ended != null) return null
        if (fix.accuracy <= Tracker.USELESS) heardAt = now
        tracker.onFix(fix)
        aboard.onFix(fix, now, tracker.awaySince)
        return step(now)
    }

    fun onTick(now: Long): Cue? {
        if (ended != null) return null
        tracker.onTick(now)
        return step(now)
    }

    /** The vehicle that is ridden, as last reported, if anybody knows which one it is. */
    val vehicle: Vehicle? get() = aboard.vehicle

    /** True if that vehicle has gone somewhere else, as far as anybody can tell. Whoever is driven now is on another one. */
    val elsewhere: Boolean get() = aboard.elsewhere(tracker.awaySince)

    /** True if the live positions of the vehicles around are worth a request now. Whoever asks has to make it: it counts as made. */
    fun asks(now: Long): Boolean = ended == null && aboard.asks(now, tracker.awaySince)

    /** The answer to that request. The ride may be over after it. */
    fun onVehicles(all: List<Vehicle>, now: Long) {
        if (ended != null) return
        aboard.onVehicles(all, now)
        checkEnd(now)
        refresh(now)
    }

    /**
     * Seconds until the next position is needed. [seen]: somebody looks at the screen, and the map lives from them. In a
     * pocket they are only for the next story, and to notice that the rider has got off. The answer holds until the next
     * position, or until something happens: a story is over, the ride is on hold or goes on, the screen comes on.
     */
    fun rest(now: Long, seen: Boolean): Int = (if (!seen) unseen(now) else if (stood(now) >= 10) 3 else 1).also { tracker.expect(it, now) }

    private fun unseen(now: Long): Int {
        val silent = now - (heardAt ?: now.also { heardAt = it })
        // Indoors the receiver finds nothing, and looking for it costs the most.
        if (silent > 90_000) return 30
        tracker.strayAt?.let { return if (now - it < 120_000) 5 else 15 }
        val along = tracker.along?.takeIf { backAt == null } ?: return 1
        val most = if (aboard.searches) 10 else 20
        val next = state.upcoming.firstOrNull()?.takeIf { pausedAt == null } ?: return most
        val still = maxOf(left(now), (next.start - clock(along, now)) / next.cue.brisk - silent / 1000.0) - READY
        // In steps: every other number is a new request to the receiver.
        return if (still >= 5) minOf(still.toInt() / 5 * 5, most) else if (stood(now) > 20) 5 else 1
    }

    /** Seconds for which it has been standing. */
    private fun stood(now: Long) = tracker.stoodSince?.let { (now - it) / 1000 } ?: 0

    /** The voice has finished, or the rider skipped the story and wants the next one. */
    fun onSpoken(now: Long) {
        val quiet = if (left(now) > CUT_SHORT) BREATH else programme.silence
        speaking?.let { told += it }
        speaking = null
        quietUntil = now + (quiet * 1000).toLong()
        breathUntil = now + (BREATH * 1000).toLong()
        quietTo = (tracker.along?.let { clock(it, now) } ?: Double.MAX_VALUE) + quiet
        refresh(now)
    }

    /** The rider has moved the voice to another place in the story, [seconds] from its end. */
    fun onSeek(seconds: Double, now: Long) { speakingUntil = (pausedAt ?: now) + (seconds * 1000).toLong() }

    /** Seconds the voice still needs for the story it is telling. */
    private fun left(now: Long) = if (speaking == null) 0.0 else ((speakingUntil - (pausedAt ?: now)) / 1000.0).coerceAtLeast(0.0)

    /** The rider picked a story, from the list or anywhere on the map: tell it whatever the plan says. */
    fun tell(storyId: String, now: Long): Cue? {
        if (ended != null) return null
        val planned = programme.cues.find { it.story.id == storyId }
        val along = tracker.along
        // "On your left" is only true just before the place.
        val near = planned != null && along != null && planned.along - along in -20.0..NEARBY
        val cue = if (near) planned!! else aside(planned, library.stories.find { it.id == storyId } ?: return null)
        speaking?.takeIf { it.story.id != storyId }?.let { told += it }
        begin(cue, now)
        return cue
    }

    /** A story told away from its place. It has no side, and it does not grow stale. */
    private fun aside(planned: Cue?, story: Story): Cue {
        val seconds = story.seconds[language]
        return planned?.copy(side = null, seconds = seconds, latest = Double.MAX_VALUE)
            ?: Cue(story, tracker.along ?: 0.0, null, 0.0, 0.0, Double.MAX_VALUE, Double.MAX_VALUE, 0.0, 0.0, seconds, 1.0)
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
        return pattern.timeAt(along) > maxOf(cue.latest, cue.level) + if (cue.side != null) 22 else 75
    }

    fun stop(now: Long) = end(RideEnd.STOPPED, now)

    /** It was not over yet: ended by a slip of the finger, or taken for left on a long detour. */
    fun goOn(now: Long) {
        if (ended == null) return
        ended = null
        pausedAt = null
        // As if just boarded: what made it look finished must happen anew.
        terminusSince = null
        heardAt = now
        aboard.again()
        if (now - tracker.lastFix < STILL_THERE) mend(now) else backAt = now
        refresh(now)
    }

    /** What broke off begins again, unless its place has gone by meanwhile. */
    private fun mend(now: Long) {
        backAt = null
        val broken = cut ?: return
        cut = null
        val along = tracker.along ?: return
        val again = done - broken.story.group
        if (programme.plan(clock(along, now), again).any { it.story.id == broken.story.id }) { done -= broken.story.group; told -= broken }
    }

    /** Seconds of a normal run that has got as far. Standing at a stop, they go on until the minute to leave. */
    private fun clock(along: Double, now: Long): Double {
        val at = pattern.stopAt(along, AT_STOP)
        if (at != stop) { stop = at; stopSince = now }
        return if (at == null) pattern.timeAt(along) else (pattern.comesAt(at) + (now - stopSince) / 1000.0).coerceAtMost(pattern.stopSeconds[at])
    }

    private fun step(now: Long): Cue? {
        val along = tracker.along
        backAt?.let { if (tracker.lastFix > it) mend(now) }
        checkEnd(now)
        refresh(now)
        val time = state.clock
        if (ended != null || backAt != null || along == null || tracker.awaySince != null || speaking != null || pausedAt != null || quiet(now, time) > 0) return null
        val first = state.upcoming.firstOrNull()?.takeIf { due(it, along, time, now) } ?: return null
        begin(first.cue, now)
        return first.cue
    }

    /** What can be told from [time] on, and how many better ones have no recording yet. */
    private fun plan(time: Double): Pair<List<Slot>, Int> {
        val best = programme.plan(time, done)
        val missing = best.count { !ready(it.story) }
        if (missing == 0) return best to 0
        return programme.plan(time, done + programme.cues.map { it.story }.filterNot(ready).map { it.group }) to missing
    }

    /**
     * The plan says which story comes next, and it goes by a normal run. When to begin is for the
     * vehicle to say: it may be twice as fast, or stand at a red light in front of the place.
     */
    private fun due(slot: Slot, along: Double, time: Double, now: Long): Boolean {
        val cue = slot.cue
        if (time < cue.earliest - START_EARLY) return false
        val left = toGo(cue, along, time, now)
        // The plan closes a little before the terminus. If it crawls there, what is at the last stop is told now or never.
        if (time + CLOSING >= floor(cue.latest) && tracker.speed >= STANDS) return true
        // Moved ahead of its best moment, because there is more to tell right after it.
        val pressed = slot.start < cue.ideal - START_EARLY && slot.start <= time + START_EARLY
        return left <= if (pressed) cue.most else cue.lead
    }

    /** Real seconds until the vehicle is level with the place. */
    private fun toGo(cue: Cue, along: Double, time: Double, now: Long): Double {
        val metres = cue.along - along
        if (metres <= 0) return 0.0
        if (tracker.drivesOn(now)) return (cue.level - time) / cue.brisk
        // It will not stay as slow as it is while it pulls away. And if it stands, nobody knows for how long.
        val pace = if (tracker.speed < STANDS) CRAWL else 0.75 * tracker.speed + 0.25 * pattern.cruiseAt(along)
        return metres / pace + STOPS * pattern.stopsBetween(along + 20, minOf(cue.along - 10, pattern.stopAlong.last()))
    }

    /** Seconds of silence still to come. The plan counts by the timetable, and a fast tram must not lose what it promised. */
    private fun quiet(now: Long, time: Double) = maxOf((breathUntil - now) / 1000.0, minOf((quietUntil - now) / 1000.0, quietTo - time), 0.0)

    private fun begin(cue: Cue, now: Long) {
        // The rider may hear a story again. It still was only one.
        told.removeAll { it.story.id == cue.story.id }
        if (cut?.story?.id == cue.story.id) cut = null
        speaking = cue
        speakingUntil = now + (cue.seconds * 1000).toLong()
        done += cue.story.group
        refresh(now)
    }

    private fun checkEnd(now: Long) {
        // Nobody is cut off in the middle of a sentence, unless they have put it on hold.
        val busy = speaking != null && pausedAt == null
        if (!busy && aboard.over(now, tracker.awaySince)) return end(RideEnd.LEFT_VEHICLE, now)
        val along = tracker.along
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
        cut = speaking
        speaking?.let { told += it }
        speaking = null
        refresh(now)
    }

    private fun refresh(now: Long) {
        val along = tracker.along
        val time = along?.let { clock(it, now) } ?: 0.0
        // What is told next has to wait for the end of this story, and for the silence after it.
        val busy = time + if (speaking != null) left(now) + programme.silence else quiet(now, time)
        val (upcoming, missing) = if (ended == null) plan(busy) else emptyList<Slot>() to 0
        val offRoute = tracker.awaySince?.let { now - it > STRAY } == true
        state = RideState(
            pattern = pattern,
            along = along,
            clock = time,
            guessing = tracker.isGuessing(now),
            offRoute = offRoute,
            waiting = offRoute && !aboard.hasDriven,
            stands = tracker.stoodSince != null,
            next = along?.let { nextStop(it, time) },
            secondsLeft = pattern.seconds - time,
            speaking = speaking,
            upcoming = upcoming,
            missing = missing,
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
        /** As much of the timetable as may go by from one look at the plan to the next. */
        const val CLOSING = 2.0
        /** Metres a second below which it is as good as standing, and what to reckon with then. */
        const val STANDS = 1.2
        const val CRAWL = 2.0
        /** Seconds that a stop costs, with braking and pulling away. */
        const val STOPS = 14.0
        /** Metres from a stop within which it is at the stop. */
        const val AT_STOP = 20.0
        /** Seconds. */
        val BREATH = Amount.ALL.silence
        /** A story that stops with more than this many seconds to go was not heard to its end. */
        const val CUT_SHORT = 3.0
        /** Milliseconds after a position in which the vehicle is still as good as there. */
        const val STILL_THERE = 8_000L
        /** Milliseconds beside the route that may be a bad position and are not worth a word. */
        const val STRAY = 6_000L
        const val AT_TERMINUS = 45.0
        /** Metres ahead within which a picked story still says where to look. */
        const val NEARBY = 350.0
        const val LAST_MINUTE = 25_000L
        /** Seconds before a story from when on it needs every position. */
        const val READY = 30
    }
}
