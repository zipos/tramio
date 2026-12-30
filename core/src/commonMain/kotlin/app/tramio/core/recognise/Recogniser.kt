package app.tramio.core.recognise

import app.tramio.core.Fix
import app.tramio.core.WarsawTime
import app.tramio.core.geo.Point
import app.tramio.core.geo.turn
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Network
import app.tramio.core.network.Pattern
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

enum class Certainty {
    /** Nothing fits yet. */
    LOOKING,
    /** The best fit so far, worth showing, still open to change. */
    LIKELY,
    /** Moving together with it, and nothing else fits as well. */
    SURE,
}

data class Option(
    val pattern: Pattern,
    /** The vehicle itself, if the city's live data shows it. */
    val vehicle: Vehicle?,
    val probability: Double,
    /** Metres along the route now. */
    val along: Double,
)

data class Guess(val options: List<Option>, val certainty: Certainty, val moving: Boolean) {
    val best get() = options.firstOrNull()
}

/**
 * Works out which vehicle the phone is in.
 *
 * Two kinds of evidence are weighed together. The strong one is company: the city publishes where
 * every tram and bus was and when, and only the one you sit in keeps being where you were at that
 * same second. The weaker one is the road: without a network, the shape of your way and the
 * timetable leave a few lines that would have taken you there.
 *
 * Each candidate gets a likelihood compared with "just some vehicle nearby", so the numbers are
 * honest probabilities and "none of these" is always one of the answers.
 */
class Recogniser(private val network: Network) {
    private val track = ArrayDeque<Fix>()
    private val sightings = HashMap<String, ArrayDeque<Vehicle>>()
    private val patternOf = HashMap<String, Pattern?>()
    private var lastFeed = 0L

    fun reset() {
        track.clear()
        sightings.clear()
        patternOf.clear()
        lastFeed = 0
    }

    fun onFix(fix: Fix) {
        if (fix.accuracy > 100 || (track.isNotEmpty() && fix.time <= track.last().time)) return
        track.addLast(fix)
        while (track.first().time < fix.time - MEMORY) track.removeFirst()
    }

    fun onVehicles(vehicles: List<Vehicle>, now: Long) {
        lastFeed = now
        for (v in vehicles) {
            // The feed goes on listing a vehicle for minutes after its last word.
            if (v.time < now - STALE) continue
            val seen = sightings.getOrPut(v.id) { ArrayDeque() }
            if (seen.isNotEmpty() && seen.last().time >= v.time) continue
            if (seen.isNotEmpty() && (seen.last().line != v.line || seen.last().headsign != v.headsign)) {
                seen.clear() // It has turned round at a terminus: a new run.
            }
            seen.addLast(v)
            while (seen.first().time < now - MEMORY) seen.removeFirst()
        }
        sightings.entries.removeAll { it.value.last().time < now - STALE }
    }

    fun guess(now: Long): Guess {
        // Where the phone was long ago says nothing about what it is in now.
        val here = track.lastOrNull()?.takeIf { now - it.time < RECENT } ?: return NOTHING
        val steps = thinned()
        val moving = steps.size >= 2 && steps.last().time - steps.first().time > 0 &&
            here.time - steps[steps.size - 2].time < 60_000
        val live = now - lastFeed < FRESH
        val weights = mutableListOf<Pair<Option, Double>>()

        val company = HashMap<Int, Double>()
        val way = way()
        for ((id, seen) in sightings) {
            val last = seen.last()
            if (last.at.distanceTo(here.at) > 1500) continue
            val (score, together) = company(seen) ?: continue
            if (score < -2) continue
            val pattern = patternOf.getOrPut(key(id, last)) { patternFor(last) } ?: continue
            val along = alongOn(pattern, here) ?: continue
            company[pattern.id] = maxOf(company[pattern.id] ?: 0.0, together)
            // Two that meet are side by side for a moment too, but they do not go the same way.
            val against = way != null && abs(turn(way, pattern.path.headingAt(along))) > OPPOSITE
            weights += Option(pattern, last, 0.0, along) to exp(if (against) score - 5 else score)
        }
        // The road alone, once driven: people walk along it too. With fresh live data a vehicle nobody
        // sees is unlikely, though not impossible.
        if (steps.size >= 3 && track.any { (it.speed ?: 0.0) > DRIVEN }) {
            val doubt = if (live) 0.03 else 1.0
            for ((option, score) in roads(steps, now)) weights += option to exp(score) * doubt
        }
        if (weights.isEmpty()) return Guess(emptyList(), Certainty.LOOKING, moving)

        val total = weights.sumOf { it.second } + NONE_OF_THESE
        val options = weights.groupBy { it.first.pattern.id }.map { (_, same) ->
            val best = same.maxWith(compareBy({ it.first.vehicle != null }, { it.second })).first
            best.copy(probability = same.sumOf { it.second } / total)
        }.sortedByDescending { it.probability }.filter { it.probability > 0.02 }.take(5)
        val best = options.firstOrNull() ?: return Guess(emptyList(), Certainty.LOOKING, moving)
        // Several runs of one line to one place are one answer to the rider.
        val sameLine = options.filter { it.pattern.line == best.pattern.line && it.pattern.headsign == best.pattern.headsign }.sumOf { it.probability }
        val together = company[best.pattern.id] ?: 0.0
        val certainty = when {
            sameLine > 0.85 && (together >= 120 || (best.vehicle == null && steps.size >= 6)) -> Certainty.SURE
            best.probability > 0.3 -> Certainty.LIKELY
            else -> Certainty.LOOKING
        }
        return Guess(options, certainty, moving)
    }

    private fun key(id: String, v: Vehicle) = "$id|${v.line}|${v.headsign}|${v.calls.firstOrNull()?.sequence?.div(8)}"

    /**
     * How much better "I am in it" explains the sightings than "it is just near", as a logarithm,
     * and how many metres the two have covered together.
     */
    private fun company(seen: ArrayDeque<Vehicle>): Pair<Double, Double>? {
        var score = 0.0
        var together = 0.0
        var counted: Point? = null
        var pending: Double? = null
        var any = false
        for (v in seen) {
            val mine = positionAt(v.time) ?: continue
            any = true
            val spread = SIGHT * SIGHT + mine.speed * mine.speed * LAG * LAG + mine.age * mine.age * 25
            val d2 = square(v.at.x - mine.at.x) + square(v.at.y - mine.at.y)
            val same = 0.95 * exp(-d2 / (2 * spread)) / (2 * PI * spread) + 0.05 * ELSEWHERE / 4
            val gain = ln(same / ELSEWHERE).coerceIn(-5.0, 3.0)
            val from = counted
            if (from != null && from.distanceTo(mine.at) < 35) {
                // Standing side by side says it once, however long it lasts. The worst moment counts.
                pending = minOf(pending ?: gain, gain)
                continue
            }
            score += pending ?: 0.0
            pending = null
            if (from != null && gain > 0) together += from.distanceTo(mine.at) else if (gain < 0) together = 0.0
            score += gain
            counted = mine.at
        }
        if (!any) return null
        return score + (pending?.let { minOf(it, 0.0) } ?: 0.0) to together
    }

    private class Mine(val at: Point, val speed: Double, val age: Double)

    /** Where the phone was at a moment in the past. */
    private fun positionAt(time: Long): Mine? {
        val after = track.indexOfFirst { it.time >= time }
        if (after == 0) return track.first().takeIf { it.time - time < 4000 }?.let { Mine(it.at, it.speed ?: 0.0, (it.time - time) / 1000.0) }
        if (after < 0) {
            val last = track.last()
            val age = (time - last.time) / 1000.0
            return if (age < 12) Mine(last.at, last.speed ?: 5.0, age) else null
        }
        val a = track[after - 1]
        val b = track[after]
        val span = (b.time - a.time) / 1000.0
        if (span > 25) return null
        val f = (time - a.time) / 1000.0 / span
        return Mine(Point(a.at.x + (b.at.x - a.at.x) * f, a.at.y + (b.at.y - a.at.y) * f), a.at.distanceTo(b.at) / span, 0.0)
    }

    /** Where the last few dozen metres led, or null after standing for a while. */
    private fun way(): Double? {
        val here = track.last()
        val from = track.lastOrNull { it.at.distanceTo(here.at) > 30 } ?: return null
        return if (here.time - from.time < 30_000) from.at.headingTo(here.at) else null
    }

    /** The way so far, one point every 40 metres or so: standing still adds nothing. */
    private fun thinned(): List<Fix> {
        val out = mutableListOf<Fix>()
        for (f in track) if (f.accuracy < 45 && (out.isEmpty() || out.last().at.distanceTo(f.at) > STEP)) out += f
        return out.takeLast(12)
    }

    private fun roads(steps: List<Fix>, now: Long): List<Pair<Option, Double>> {
        val here = steps.last()
        val (day, second) = WarsawTime.dayAndSecond(now)
        val fits = network.near(here.at).mapNotNull { p ->
            val end = p.path.passes(here.at, 60.0).minByOrNull { it.distance } ?: return@mapNotNull null
            var score = 0.0
            var before = Double.NEGATIVE_INFINITY
            var last = 0.0
            for (f in steps) {
                val hit = p.path.project(f.at, end.along - 2500, end.along + 40)
                val lateral = exp(-square(hit.offset / ROAD) / 2) / (ROAD * 2.507) + 1e-5
                score += ln(lateral * 2 * BESIDE).coerceIn(-3.0, 1.6)
                if (hit.along < before - 25) score -= 3
                before = hit.along
                last = hit.along
            }
            if (score < 1) null else Triple(p, last, score)
        }
        return fits.mapNotNull { (p, along, score) ->
            val due = due(p, along, day, second)
            if (due <= 0) null else Option(p, null, 0.0, along) to score.coerceAtMost(9.0) + ln(due)
        }
    }

    /** How well the timetable expects this pattern here now: about 1 for a run right on time. */
    private fun due(p: Pattern, along: Double, day: Int, second: Int): Double {
        val since = p.timeAt(along)
        var sum = 0.0
        for ((date, offset) in listOf(day to 0, day - 1 to 86_400)) {
            for (service in network.days[date] ?: continue) for (minute in p.starts[service] ?: continue) {
                val late = second + offset - minute * 60 - since
                if (late in -180.0..1200.0) sum += exp(-square((late - 60) / 240) / 2)
            }
        }
        return (sum + 0.01).coerceAtMost(1.5)
    }

    /** The pattern a vehicle of the live feed is running. */
    fun patternFor(v: Vehicle): Pattern? = network.line(v.line).filter { it.mode == v.mode }.map { p ->
        val pass = pass(p, v)
        var score = if (pass == null) -4.0 else 1.0 - pass.distance / 90
        if (v.headsign != null && p.headsign.equals(v.headsign, ignoreCase = true)) score += 2
        for (c in v.calls) {
            if (p.stops.getOrNull(c.sequence)?.name == c.stop) score += 2
            else if (p.stops.any { it.name == c.stop }) score += 0.5
        }
        score += p.starts.values.sumOf { it.size }.coerceAtMost(500) / 1000.0
        p to score
    }.maxByOrNull { it.second }?.takeIf { it.second > 0 }?.first

    /** The run [v] is on and how far it has got, if the timetable knows a run to where it says it is going. */
    fun run(v: Vehicle): Option? = patternFor(v)?.takeIf { it.headsign.equals(v.headsign, ignoreCase = true) }?.let { p -> pass(p, v)?.let { Option(p, v, 1.0, it.along) } }

    private fun pass(p: Pattern, v: Vehicle) = p.path.passes(v.at, 90.0).minByOrNull {
        it.distance + (v.heading?.let { h -> abs(turn(h, p.path.headingAt(it.along))) / 2 } ?: 0.0)
    }

    private fun alongOn(p: Pattern, here: Fix): Double? = p.path.passes(here.at, 120.0).minByOrNull {
        val heading = here.heading?.takeIf { (here.speed ?: 0.0) > 2.5 }
        it.distance + (heading?.let { h -> abs(turn(h, p.path.headingAt(it.along))) } ?: 0.0)
    }?.along

    private fun square(x: Double) = x * x

    companion object {
        /** Milliseconds for which a position still says where the phone is: a tunnel, but not a change of vehicle. */
        const val RECENT = 90_000L
        private val NOTHING = Guess(emptyList(), Certainty.LOOKING, false)
        private const val MEMORY = 240_000L
        private const val STALE = 150_000L
        private const val FRESH = 60_000L
        /** Metres: phone and vehicle GPS together. */
        private const val SIGHT = 24.0
        /** Seconds by which the published time of a sighting may be wrong. */
        private const val LAG = 3.0
        /** Density of "some vehicle nearby": spread over a circle of 250 m. */
        private const val ELSEWHERE = 1 / (PI * 250 * 250)
        private const val NONE_OF_THESE = 3.0
        private const val STEP = 40.0
        /** Metres a second that nobody walks. */
        private const val DRIVEN = 4.0
        /** Metres: how far a phone strays from the middle of the road it is on. */
        private const val ROAD = 14.0
        private const val BESIDE = 60.0
        /** Degrees between the way travelled and a route that runs the other way. */
        private const val OPPOSITE = 120.0
    }
}
