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

/** [lag]: by how many seconds the clocks seem to differ if the best option is the right one, see [Recogniser.lag]. */
data class Guess(val options: List<Option>, val certainty: Certainty, val moving: Boolean, val lag: Double? = null) {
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
class Recogniser(network: Network) {
    /** When a newer timetable takes the place of this one, what was seen on the street stays true. */
    var network = network
        set(value) {
            field = value
            patternOf.clear()
            drove = null
            shown = null
        }
    private val track = ArrayDeque<Fix>()
    private val sightings = HashMap<String, ArrayDeque<Vehicle>>()
    private val patternOf = HashMap<String, Pattern?>()
    private var lastFeed = 0L

    /** Seconds by which the phone's clock runs behind the one of the city's reports, as far as earlier rides have shown. */
    var lag = 0.0

    fun reset() {
        drove = null
        shown = null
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
        val lags = HashMap<Int, Double>()
        val driven = steps.size >= 3 && track.any { (it.speed ?: 0.0) > DRIVEN }
        val fits = if (driven) fits(steps) else emptyMap()
        val bestFit = fits.values.maxOfOrNull { it.score } ?: 0.0
        val way = way()
        for ((id, seen) in sightings) {
            val last = seen.last()
            if (seen.none { it.at.distanceTo(here.at) < REACH }) continue
            val c = company(seen) ?: continue
            val score = c.score
            val together = c.together
            if (score < -2) continue
            val pattern = patternOf.getOrPut(key(id, last)) { patternFor(last) } ?: continue
            val along = alongOn(pattern, here) ?: continue
            if (together >= (company[pattern.id] ?: 0.0)) { company[pattern.id] = together; lags[pattern.id] = c.lag }
            // Two that meet are side by side for a moment too, but they do not go the same way.
            val against = way != null && abs(turn(way, pattern.path.headingAt(along))) > OPPOSITE
            // A line that turned off where the phone went straight on is out, long before the next report says so.
            val astray = if (driven) ((fits[pattern]?.score ?: -ASTRAY) - bestFit).coerceIn(-ASTRAY, 0.0) else 0.0
            weights += Option(pattern, last, 0.0, along) to exp(score + astray * TRUST - if (against) 5 else 0)
        }
        // The road alone, once driven: people walk along it too. With fresh live data a vehicle nobody
        // sees is unlikely, though not impossible.
        if (driven) {
            val doubt = if (live) 0.03 else 1.0
            for ((option, score) in roads(fits, now)) weights += option to exp(score) * doubt
        }
        if (weights.isEmpty()) return Guess(emptyList(), Certainty.LOOKING, moving)

        val total = weights.sumOf { it.second } + NONE_OF_THESE
        val options = weights.groupBy { it.first.pattern.id }.map { (_, same) ->
            val best = same.maxWith(compareBy({ it.first.vehicle != null }, { it.second })).first
            best.copy(probability = same.sumOf { it.second } / total)
        }.sortedByDescending { it.probability }.filter { it.probability > 0.02 }.take(5).let(::steady)
        val best = options.firstOrNull() ?: return Guess(emptyList(), Certainty.LOOKING, moving)
        // Several runs of one line to one place are one answer to the rider.
        val sameLine = options.filter { it.pattern.line == best.pattern.line && it.pattern.headsign == best.pattern.headsign }.sumOf { it.probability }
        val together = company[best.pattern.id] ?: 0.0
        val certainty = when {
            sameLine > 0.8 && (together >= 150 || (best.vehicle == null && steps.size >= 6)) -> Certainty.SURE
            // Without live data several lines on one road stay equally likely, and naming three of them is better than none.
            best.probability > (if (live) 0.4 else 0.3) -> Certainty.LIKELY
            else -> Certainty.LOOKING
        }
        return Guess(options, certainty, moving, lags[best.pattern.id])
    }

    private var shown: Pattern? = null

    /** What was the likeliest a second ago stays on top until something else is clearly better: a card that changes back and forth helps nobody. */
    private fun steady(options: List<Option>): List<Option> {
        val first = options.firstOrNull()
        val old = shown?.let { p -> options.find { it.pattern.line == p.line && it.pattern.headsign == p.headsign } }
        val top = if (old != null && first != null && old.probability * CLEARLY > first.probability) old else first
        shown = top?.pattern
        return if (top == null || top === first) options else listOf(top) + (options - top)
    }

    private fun key(id: String, v: Vehicle) = "$id|${v.line}|${v.headsign}|${v.calls.firstOrNull()?.sequence?.div(8)}"

    /**
     * What one vehicle has going for it. [score]: how much better "I am in it" explains the sightings than "it is
     * just near", as a logarithm. [together]: metres the two have covered side by side. [lag]: see [lag].
     */
    private class Company(val score: Double, val together: Double, val lag: Double)

    /**
     * The phone and the city do not write down the same second for the same moment, and by how much they differ
     * nobody says. So every difference is tried, the usual ones first of all: a bus fifteen seconds ahead is a
     * worse guess than the one right here, but not out of the question.
     */
    private fun company(seen: ArrayDeque<Vehicle>): Company? {
        val all = LAGS.mapNotNull { late -> side(seen, late)?.let { late to it } }
        if (all.isEmpty()) return null
        val weights = all.map { (late, it) -> usual(late) * exp(it.first) }
        val total = weights.sum()
        val best = all[weights.indices.maxBy { weights[it] }]
        return Company(ln(total), best.second.second, all.indices.sumOf { all[it].first * weights[it] } / total)
    }

    /** How likely it is, before anything is seen, that the city's clock differs from the phone's by [late] seconds. */
    private fun usual(late: Double): Double {
        fun bell(width: Double) = exp(-square((late - lag) / width) / 2) / (width * 2.507) * LAG_STEP
        return 0.75 * bell(4.0) + 0.25 * bell(12.0)
    }

    private fun bell(d2: Double, spread: Double) = exp(-d2 / (2 * spread)) / (2 * PI * spread)

    /** The two of them side by side if the phone's clock is [late] seconds behind: score and metres together. */
    private fun side(seen: ArrayDeque<Vehicle>, late: Double): Pair<Double, Double>? {
        var score = 0.0
        var together = 0.0
        var counted: Point? = null
        var pending: Double? = null
        var any = false
        /** How far apart the two were at the report before. */
        var apart: Point? = null
        for (v in seen) {
            val mine = positionAt(v.time + (late * 1000).toLong()) ?: continue
            any = true
            val spread = SIGHT * SIGHT + mine.speed * mine.speed * LAG * LAG + mine.age * mine.age * 25
            val now = Point(v.at.x - mine.at.x, v.at.y - mine.at.y)
            val same = 0.95 * bell(square(now.x) + square(now.y), spread) + 0.05 * ELSEWHERE / 4
            val from = counted
            val before = apart
            // Another bus that was near a moment ago is still near. Only the way since then tells the two apart,
            // so what counts is how far they have come together, and not how often one of them reports.
            val other = if (from == null || before == null) ELSEWHERE else {
                val drift = 10 + DRIFT * from.distanceTo(mine.at)
                0.9 * bell(square(now.x - before.x) + square(now.y - before.y), spread + drift * drift) + 0.1 * ELSEWHERE
            }
            val gain = ln(same / other).coerceIn(-5.0, 3.0)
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
            apart = now
        }
        if (!any) return null
        return score + (pending?.let { minOf(it, 0.0) } ?: 0.0) to together
    }

    private class Mine(val at: Point, val speed: Double, val age: Double)

    /** The first position of the phone from [time] on, or -1. */
    private fun firstSince(time: Long): Int {
        var low = 0
        var high = track.size
        while (low < high) { val mid = (low + high) / 2; if (track[mid].time >= time) high = mid else low = mid + 1 }
        return if (low == track.size) -1 else low
    }

    /** Where the phone was at a moment in the past. */
    private fun positionAt(time: Long): Mine? {
        val after = firstSince(time)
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

    /** How well the way so far fits the road of a pattern, as a logarithm, and how far along it that is. */
    private class Fit(val along: Double, val score: Double)

    private var drove: Pair<List<Fix>, Map<Pattern, Fit>>? = null

    /** The same answer until the vehicle has got on a little: looking through all roads is a lot of work. */
    private fun fits(steps: List<Fix>): Map<Pattern, Fit> = drove?.takeIf { it.first == steps }?.second ?: search(steps).also { drove = steps to it }

    private fun search(steps: List<Fix>): Map<Pattern, Fit> {
        val here = steps.last()
        val out = HashMap<Pattern, Fit>()
        for (p in network.near(here.at)) {
            val end = p.path.passes(here.at, 60.0).minByOrNull { it.distance } ?: continue
            var score = 0.0
            var before = Double.NEGATIVE_INFINITY
            for (f in steps) {
                val hit = p.path.project(f.at, end.along - 2500, end.along + 40)
                val lateral = exp(-square(hit.offset / ROAD) / 2) / (ROAD * 2.507) + 1e-5
                score += ln(lateral * 2 * BESIDE).coerceIn(-3.0, 1.6)
                if (hit.along < before - 25) score -= 3
                before = hit.along
            }
            out[p] = Fit(before, score)
        }
        return out
    }

    private fun roads(fits: Map<Pattern, Fit>, now: Long): List<Pair<Option, Double>> {
        val (day, second) = WarsawTime.dayAndSecond(now)
        return fits.mapNotNull { (p, fit) ->
            if (fit.score < 1) return@mapNotNull null
            val due = due(p, fit.along, day, second)
            if (due <= 0) null else Option(p, null, 0.0, fit.along) to fit.score.coerceAtMost(9.0) + ln(due)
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

    /**
     * Where a vehicle is at this moment. A report is ten to thirty seconds old, and a bus has gone 200 metres since. So it
     * is moved on along its route, as fast as it was between its last two reports, but not past the next stop: there it
     * may be standing, and nobody has said yet that it has left.
     */
    fun now(v: Vehicle, now: Long): Point {
        val seen = sightings[v.id]?.takeIf { it.size > 1 && it.last().time == v.time } ?: return v.at
        val pattern = patternOf.getOrPut(key(v.id, v)) { patternFor(v) } ?: return v.at
        val here = pass(pattern, v)?.along ?: return v.at
        val before = seen.lastOrNull { v.time - it.time >= 8_000 } ?: return v.at
        val from = pattern.path.project(before.at, here - 900, here + 60).along
        val pace = ((here - from) / ((v.time - before.time) / 1000.0)).coerceIn(0.0, 20.0)
        val gone = pace * ((now - v.time) / 1000.0 - lag).coerceIn(0.0, FORESEEN)
        val stop = pattern.stopAlong.firstOrNull { it > here + 15 } ?: pattern.length
        return pattern.path.at(minOf(here + gone, stop))
    }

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
        /** Seconds by which a single report may be off, whatever the clocks do. */
        private const val LAG = 1.5
        private const val LAG_STEP = 3.0
        /** The part of the way by which two buses in the same traffic draw apart or together. */
        private const val DRIFT = 0.4
        private val LAGS = List(17) { (it - 8) * LAG_STEP }
        /** Density of "some vehicle nearby": spread over a circle of 250 m. */
        private const val ELSEWHERE = 1 / (PI * 250 * 250)
        private const val NONE_OF_THESE = 1.0
        /** How many times likelier another line has to be to take the place of the one that is shown. */
        private const val CLEARLY = 1.8
        private const val STEP = 40.0
        /** Metres: farther from the phone than this in all of its reports, it is not the one, however late they are. */
        private const val REACH = 700.0
        /** Seconds for which it is likely that a vehicle has gone on as before. */
        private const val FORESEEN = 25.0
        /** The most that a road which does not fit may count against a vehicle, and which part of it does. */
        private const val ASTRAY = 16.0
        private const val TRUST = 0.35
        /** Metres a second that nobody walks. */
        private const val DRIVEN = 4.0
        /** Metres: how far a phone strays from the middle of the road it is on. */
        private const val ROAD = 14.0
        private const val BESIDE = 60.0
        /** Degrees between the way travelled and a route that runs the other way. */
        private const val OPPOSITE = 120.0
    }
}
