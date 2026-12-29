package app.tramio.tools

import app.tramio.core.Fix
import app.tramio.core.WarsawTime
import app.tramio.core.geo.Point
import app.tramio.core.live.Call
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Mode
import app.tramio.core.network.Network
import app.tramio.core.network.Pattern
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** A pretend Warsaw for tests: every run of the timetable drives, late and unevenly, seen through noisy GPS. */
class City(private val network: Network, day: Int, private val random: Random) {
    inner class Run(val pattern: Pattern, start: Double, val name: String) {
        val begins = start
        private val pace = 0.85 + random.nextDouble() * 0.35
        private val phase = random.nextDouble() * 12
        /** What it drives where the road is free, in metres a second. */
        private val top = if (pattern.mode == Mode.TRAM) 10.5 + random.nextDouble() * 3 else 11.5 + random.nextDouble() * 3.5
        /** From standstill to standstill: seconds of leaving and arriving, metres of the same. */
        private val from = mutableListOf<Double>()
        private val to = mutableListOf<Double>()
        private val at = mutableListOf<Double>()
        private val until = mutableListOf<Double>()
        private val fast = mutableListOf<Double>()

        /**
         * It stands at the stop, pulls away, drives as fast as the road allows and brakes. What the timetable
         * leaves over is spent at red lights. So it is much faster than its average, or it does not move at all.
         */
        init {
            var t = begins + 8 + random.nextDouble() * 22
            for (i in 1 until pattern.stops.size) {
                val a = pattern.stopAlong[i - 1]
                val b = pattern.stopAlong[i]
                val hop = (pattern.stopSeconds[i] - pattern.stopSeconds[i - 1]) * pace
                val dwell = if (i == pattern.stops.size - 1) 0.0 else 8 + random.nextDouble() * 22
                val v = maxOf(top, (b - a) / (hop - dwell).coerceAtLeast(1.0) * 1.15).coerceAtMost(19.0)
                val spare = hop - dwell - seconds(b - a, v)
                val lights = (if (spare < 14) 0 else 1 + (spare / 55).toInt() + random.nextInt(2)).coerceAtMost(((b - a) / 120).toInt())
                val places = List(lights) { a + (b - a) * (0.12 + 0.83 * random.nextDouble()) }.sorted() + b
                val driving = (listOf(a) + places).zipWithNext { x, y -> seconds(y - x, v) }.sum()
                val share = List(lights) { 0.3 + random.nextDouble() }
                val wait = (hop - dwell - driving).coerceAtLeast(0.0)
                var x = a
                for ((k, y) in places.withIndex()) {
                    from += t; at += x; until += y; fast += v
                    t += seconds(y - x, v)
                    to += t
                    if (k < lights) t += wait * share[k] / share.sum()
                    x = y
                }
                t += dwell
            }
        }

        private fun seconds(metres: Double, v: Double) = if (metres > v * v / PULL) metres / v + v / PULL else 2 * sqrt(metres / PULL)

        val ends get() = to.last() + 20
        fun alongAt(t: Double): Double {
            if (t <= from[0]) return at[0]
            var i = from.binarySearch(t)
            if (i < 0) i = -i - 2
            if (t >= to[i]) return until[i]
            val metres = until[i] - at[i]
            // Braking is pulling away run backwards.
            val half = (to[i] - from[i]) / 2
            val s = if (t - from[i] < half) t - from[i] else to[i] - t
            val v = minOf(fast[i], sqrt(metres * PULL))
            val done = if (s < v / PULL) PULL * s * s / 2 else v * s - v * v / PULL / 2
            return if (t - from[i] < half) at[i] + done else until[i] - done
        }
        /** Last position the vehicle sent before [t]: it reports every 12 seconds or so. */
        fun seen(t: Double, day: Int): Vehicle? {
            val at = t - (t + phase).mod(12.0)
            if (at < begins - 120 || at > ends) return null
            val along = alongAt(at)
            // The same report reads the same to whoever asks, and however many ask at once.
            val p = pattern.path.at(along).noisy(7.0, Random(name.hashCode() * 31 + at.toInt()))
            val next = pattern.stopAlong.indexOfFirst { it > along - 20 }.coerceAtLeast(0)
            return Vehicle(name, pattern.line, pattern.mode, pattern.headsign, p, pattern.path.headingAt(along), millis(day, at), 0,
                (next until minOf(next + 3, pattern.stops.size)).map { Call(it, pattern.stops[it].name) }, name)
        }
    }

    val day = day
    val runs: List<Run> = buildList {
        val services = network.days.getValue(day)
        for (p in network.patterns) for (s in services) for ((i, m) in (p.starts[s] ?: continue).withIndex()) {
            add(Run(p, m * 60.0 + maxOf(0.0, gauss() * 60 + 40), "${p.id}/$i"))
        }
    }

    fun gauss(random: Random = this.random) = sqrt(-2 * ln(1 - random.nextDouble())) * cos(2 * PI * random.nextDouble())
    private fun Point.noisy(m: Double, random: Random) = Point(x + gauss(random) * m, y + gauss(random) * m)

    /** The phone in a pocket: error that drifts, not a fresh one every second. */
    inner class Phone(private val sigma: Double = 9.0, private val random: Random = this.random) {
        private var ex = gauss(random) * sigma
        private var ey = gauss(random) * sigma
        private var last: Pair<Double, Point>? = null
        fun fix(t: Double, true_: Point): Fix {
            ex = ex * 0.97 + gauss(random) * sigma * 0.24
            ey = ey * 0.97 + gauss(random) * sigma * 0.24
            val before = last
            last = t to true_
            val v = if (before != null && t > before.first) before.second.distanceTo(true_) / (t - before.first) else 0.0
            val h = if (before != null && v > 1) before.second.headingTo(true_) else null
            return Fix(Point(true_.x + ex, true_.y + ey), millis(day, t), 12.0, v, h)
        }
    }

    companion object {
        /** How briskly it pulls away and brakes, in metres a second squared. */
        private const val PULL = 1.0

        /** Milliseconds since 1970 for a second of a Warsaw day. */
        fun millis(day: Int, second: Double): Long {
            var ms = day * 86_400_000L - 3_600_000L + (second * 1000).toLong()
            val (d, s) = WarsawTime.dayAndSecond(ms)
            ms -= ((d - day) * 86_400L + s - second.toLong()) * 1000L
            return ms
        }
    }
}
