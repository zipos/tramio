package app.tramio.core.ride

import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Point
import app.tramio.core.geo.toPoint
import app.tramio.core.geo.turn
import app.tramio.core.network.Pattern
import app.tramio.core.story.Language
import app.tramio.core.story.Story
import app.tramio.core.story.StoryLibrary
import app.tramio.core.story.Topic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin

enum class Side { LEFT, RIGHT }

/** A story as this ride meets it. Times are seconds of a normal run from the first stop. */
data class Cue(
    val story: Story,
    /** Metres along the route at which the vehicle is level with the place. */
    val along: Double,
    /** Where to look, or null if it is all around or the road turns on the way. */
    val side: Side?,
    val earliest: Double,
    val ideal: Double,
    val latest: Double,
    /** When it is level with the place. */
    val level: Double,
    /** How many real seconds before that the voice had best begin, and how many at most. */
    val lead: Double,
    val most: Double,
    /** Spoken length including "On your right." */
    val seconds: Double,
    /** How many times faster than its timetable the vehicle drives here when nothing holds it up. */
    val brisk: Double,
)

/** A cue with the moment the voice should start. */
data class Slot(val cue: Cue, val start: Double) {
    val end get() = start + cue.seconds
    val story get() = cue.story
}

/**
 * Decides what can be told on a route, and when.
 *
 * There are no trigger circles. The route turns the city into one line, the timetable turns that
 * line into time, and choosing stories becomes a small scheduling problem: each has a span in which
 * it makes sense, a length and a worth, only one can be told at a time, and there must be silence in
 * between. The best selection is found exactly, and found again whenever the ride drifts from plan.
 *
 * A place that is already behind the rider is not told any more. Where places crowd, that leaves some
 * of them out, and the others are told where they stand.
 */
class Programme(
    private val pattern: Pattern,
    private val library: StoryLibrary,
    private val language: Language,
    private val heard: Set<String> = emptySet(),
    private val taste: Taste = Taste(),
) {
    /** Whoever wants to hear about nothing but history gets all of it. */
    private val pinched = taste.topics.size > 1

    /** Everything this route passes, in the order it passes it. One story per subject. */
    val cues: List<Cue> = library.stories
        .filter(taste::wants)
        .mapNotNull(::cueFor)
        .groupBy { it.story.group }
        // Of a subject with a past and a present, the present comes first.
        .map { (_, same) -> same.maxWith(compareBy({ it.story.id !in heard }, { !(pinched && it.past) }, { it.story.priority }, { it.story.id })) }
        .sortedBy { it.ideal }

    val passes: Set<String> = cues.map { it.story.id }.toSet()

    /** Seconds of silence after a story: time to look out of the window. */
    val silence get() = taste.amount.silence

    /**
     * What each story is worth among those of its strand, 1 for the best of them. Warsaw has enough
     * war memorials to fill any ride with nothing else, and each of them is worth telling. So the
     * further ones of the same strand have to stand back for something different.
     */
    private val variety: Map<String, Double> = cues.filter { it.story.strand != null }.groupBy { family(it.story.strand!!) }.values.flatMap { same ->
        same.sortedWith(compareBy({ it.story.id in heard }, { -it.story.priority }, { it.story.id })).mapIndexed { i, cue -> cue.story.id to 1 / (1 + AGAIN * i) }
    }.toMap()

    private val Cue.past get() = story.topics.firstOrNull() == Topic.HISTORY

    /**
     * The past comes in pinches: of [all] these stories the best one about it, and no other within
     * [PINCH] of that one or of one in [told]. Left to themselves the wars would take over any ride
     * through this city.
     */
    private fun pinch(all: List<Cue>, told: List<Cue>): List<Cue> {
        val kept = told.toMutableList()
        for (cue in all.filter { it.past }.sortedByDescending(::value)) if (kept.none { abs(it.ideal - cue.ideal) < PINCH }) kept += cue
        return all.filter { !it.past || it in kept }
    }

    private fun cueFor(story: Story): Cue? {
        if (story.modes != null && pattern.mode !in story.modes) return null
        val place = story.at
        val pass = pattern.path.passes(place, story.reachM)
            .filter { pass -> story.heading?.let { abs(turn(it.deg, pattern.path.headingAt(pass.along))) <= it.tolerance } ?: true }
            .minByOrNull { it.distance } ?: return null
        val street = story.along?.let { runsAlong(it) ?: return null }

        val along = pass.along
        val level = pattern.timeAt(along)
        val side = if (story.pointsAt) sideOf(along, level, place) else null
        val seconds = story.seconds[language] + if (side != null) library.sideSeconds[language] else 0.0
        val (before, lead) = when { story.here -> HERE; story.pointsAt -> POINTED; else -> AROUND }
        // Something seen from afar stays in view longer than a house front.
        val slack = if (story.pointsAt) (story.reachM / 150).coerceIn(1.0, 3.0) else 1.0
        // Between the stops it drives faster than the timetable has it, or it waits at a red light.
        val brisk = (pattern.cruiseAt(along) / pattern.paceAt(along)).coerceIn(1.0, 2.0)
        // The place should come up while the voice still speaks of it.
        val most = minOf(before * slack, maxOf(lead + 2, seconds - 3))
        var from = level - brisk * most
        var until = when {
            story.here -> along + story.reachM
            // By the time the voice says what it is, something close by has gone past the window.
            story.pointsAt -> along + pass.distance * 0.25 - 10
            else -> along + minOf(story.reachM * 0.3, 60.0)
        }
        if (side != null) from = maxOf(from, pattern.timeAt(along - maxOf(IN_SIGHT, pass.distance * 2.1)))
        // What is true of a whole street can be told anywhere on it.
        if (street != null && side == null) {
            from = minOf(from, pattern.timeAt(maxOf(street.start, along - FAR)) - lead)
            until = maxOf(until, minOf(street.endInclusive - 80, along + FAR))
        }
        // The first and last stretch: a story may start at once, and must fit before the terminus.
        val last = (pattern.seconds - LAST_WORD).coerceAtLeast(0.0)
        val latest = pattern.timeAt(until).coerceIn(0.0, last)
        // The plan closes before a place beside the last stop comes up, so there the voice may not wait as long.
        val leeway = if (latest >= last) LAST_WORD + 2 else 0.0
        return Cue(
            story, along, side,
            earliest = from.coerceIn(0.0, latest),
            ideal = (level - lead * brisk).coerceIn(from.coerceIn(0.0, latest), latest),
            latest = latest,
            level = level,
            lead = maxOf(lead, leeway),
            most = maxOf(most, leeway),
            seconds = seconds,
            brisk = brisk,
        )
    }

    /** The part of the route that follows the given street, in either direction, or null if it only crosses it. */
    private fun runsAlong(street: List<List<Double>>): ClosedFloatingPointRange<Double>? {
        val points = street.map { (lat, lon) -> LatLon(lat, lon).toPoint() }
        val hits = points.map { p -> pattern.path.passes(p, STREET_WIDTH).minByOrNull { it.distance }?.along ?: return null }
        val onRoute = abs(hits.last() - hits.first())
        val onStreet = points.zipWithNext { a, b -> a.distanceTo(b) }.sum()
        return if (onStreet < 1 || onRoute in onStreet * 0.7..onStreet * 1.5) hits.min()..hits.max() else null
    }

    private fun sideOf(along: Double, level: Double, place: Point): Side? {
        val heading = pattern.path.headingAt(along)
        val lateral = lateral(along, heading, place)
        if (abs(lateral) < ON_THE_ROAD) return null
        // Said a little earlier than level: if the road bends in between, left may still be right.
        val said = (along - POINTED.second * pattern.cruiseAt(along)).coerceAtLeast(0.0)
        if (abs(turn(pattern.path.headingAt(said), heading)) > BEND) {
            val then = turn(pattern.path.headingAt(said), pattern.path.at(said).headingTo(place))
            if (then * lateral < 0) return null
        }
        return if (lateral > 0) Side.RIGHT else Side.LEFT
    }

    private fun lateral(along: Double, heading: Double, place: Point): Double {
        val from = pattern.path.at(along)
        val away = turn(heading, from.headingTo(place)) * PI / 180
        return sin(away) * from.distanceTo(place)
    }

    /** What was still to come and what had been told of the past when the plan was last thought over, and what it has chosen from since. */
    private var basis: Pair<List<Cue>, List<Cue>>? = null
    private var open: List<Cue> = emptyList()
    private var table: Array<DoubleArray> = emptyArray()

    /**
     * The best line-up from [now] on, in seconds of a normal run. [done] are stories already told or
     * let go, by group.
     */
    fun plan(now: Double = 0.0, done: Set<String> = emptySet()): List<Slot> {
        // A story of the past that went by untold stands in nobody's way.
        val left = cues.filter { it.story.group !in done && !(pinched && it.past && it.latest < now) }
        val told = if (pinched) cues.filter { it.past && it.story.group in done } else emptyList()
        var slots = if (basis == left to told) lineUp(now) else null
        // Nor does one that finds no room in the plan: then it is the turn of the next best.
        val idle = mutableSetOf<String>()
        while (slots == null || pinched && idle.addAll(open.filter { cue -> cue.past && slots.none { it.cue === cue } }.map { it.story.group })) {
            basis = left to told
            open = if (pinched) pinch(left.filter { it.story.group !in idle }, told) else left
            table = solve(open)
            slots = lineUp(now)
        }
        return slots
    }

    /** Reads the best line-up from [now] on out of the table. */
    private fun lineUp(now: Double): List<Slot> {
        val end = table[0].size - 1
        val slots = mutableListOf<Slot>()
        var t = ceil(now).toInt()
        for ((i, cue) in open.withIndex()) {
            if (t >= end) break
            if (table[i][t] <= table[i + 1][t]) continue
            // Its moment is the last second to which waiting costs nothing.
            var start = t
            while (start < end && table[i][start + 1] == table[i][t]) start++
            slots += Slot(cue, start.toDouble())
            t = (start + cue.steps).coerceAtMost(end)
        }
        return slots
    }

    /**
     * Works backwards from the terminus: `table[i][t]` is the most worth that can still be told from
     * second t on with the cues from i on. One table answers the question for every moment of the
     * ride, so it is only built again when there is something else to choose from.
     */
    private fun solve(open: List<Cue>): Array<DoubleArray> {
        val end = (open.maxOfOrNull { it.latest.toInt() + it.steps } ?: 0) + 1
        val out = Array(open.size + 1) { DoubleArray(end + 1) }
        for (i in open.indices.reversed()) {
            val cue = open[i]
            val from = ceil(cue.earliest).toInt()
            val until = cue.latest.toInt()
            for (t in end - 1 downTo 0) {
                var best = maxOf(out[i][t + 1], out[i + 1][t])
                if (t in from..until) best = maxOf(best, worth(cue, t.toDouble()) + out[i + 1][(t + cue.steps).coerceAtMost(end)])
                out[i][t] = best
            }
        }
        return out
    }

    /**
     * Seconds of a normal run that a story and the silence after it take. While the voice speaks the
     * vehicle may get ahead of them, and then the next place is gone too soon. Or it meets a red light.
     */
    private val Cue.steps get() = ceil(seconds * (1 + AHEAD * (brisk - 1)) + silence).toInt()

    /** What a story is worth to this rider, told at its best moment. */
    private fun value(cue: Cue) = (10 + cue.story.priority) * (if (cue.story.id in heard) HEARD_BEFORE else 1.0) * (variety[cue.story.id] ?: 1.0)

    private fun worth(cue: Cue, start: Double): Double {
        val early = start < cue.ideal
        val span = if (early) cue.ideal - cue.earliest else cue.latest - cue.ideal
        val off = if (span > 0) abs(start - cue.ideal) / span else 0.0
        return value(cue) * (1 - (if (early) 0.3 else 0.5) * off * off) +
            // Of two plans as good as each other, the one that begins sooner.
            SOONER * (1 - cue.ideal / pattern.seconds)
    }

    companion object {
        /** Real seconds before being level: at most, and ideally. */
        private val POINTED = 26.0 to 10.0
        private val AROUND = 26.0 to 8.0
        private val HERE = 9.0 to 4.0
        /** Metres ahead at which a house can be told from its neighbours. */
        private const val IN_SIGHT = 150.0
        /** Metres from its place at which a story about a street is still about this part of it. */
        private const val FAR = 350.0
        /** Seconds of a normal run between two stories of the past. */
        private const val PINCH = 1200.0
        /** The part of the way between a normal run and a brisk one that a story is reckoned with. */
        private const val AHEAD = 0.25
        /** How much less every further story of the same strand is worth. */
        private const val AGAIN = 0.2
        private const val SOONER = 0.5
        /** Strands that a rider hears as one. */
        private fun family(strand: String) = when (strand) { "occupation", "uprising-1944" -> "war"; "ghetto", "jewish-warsaw" -> "jewish"; else -> strand }
        /** No story starts in the last seconds before the terminus. */
        private const val LAST_WORD = 12.0
        private const val HEARD_BEFORE = 0.3
        private const val STREET_WIDTH = 45.0
        private const val ON_THE_ROAD = 9.0
        private const val BEND = 35.0
    }
}
