package app.tramio.tools

import app.tramio.core.Fix
import app.tramio.core.WarsawTime
import app.tramio.core.geo.Point
import app.tramio.core.live.Call
import app.tramio.core.live.Vehicle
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
        private val dwell = DoubleArray(pattern.stops.size) { 8 + random.nextDouble() * 22 }
        private val phase = random.nextDouble() * 12
        /** Seconds at which the run reaches and leaves each stop. */
        private val arrive = DoubleArray(pattern.stops.size)
        private val leave = DoubleArray(pattern.stops.size)
        init {
            var t = begins
            for (i in pattern.stops.indices) {
                if (i > 0) t += ((pattern.stopSeconds[i] - pattern.stopSeconds[i - 1]) * pace - 14).coerceAtLeast((pattern.stopAlong[i] - pattern.stopAlong[i - 1]) / 15)
                arrive[i] = t
                t += dwell[i]
                leave[i] = t
            }
        }
        val ends get() = leave.last()
        fun alongAt(t: Double): Double {
            for (i in pattern.stops.indices) {
                if (t < arrive[i]) {
                    if (i == 0) return pattern.stopAlong[0]
                    val f = (t - leave[i - 1]) / (arrive[i] - leave[i - 1])
                    // Pull away and brake.
                    val eased = f * f * (3 - 2 * f)
                    return pattern.stopAlong[i - 1] + (pattern.stopAlong[i] - pattern.stopAlong[i - 1]) * eased
                }
                if (t <= leave[i]) return pattern.stopAlong[i]
            }
            return pattern.stopAlong.last()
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
        /** Milliseconds since 1970 for a second of a Warsaw day. */
        fun millis(day: Int, second: Double): Long {
            var ms = day * 86_400_000L - 3_600_000L + (second * 1000).toLong()
            val (d, s) = WarsawTime.dayAndSecond(ms)
            ms -= ((d - day) * 86_400L + s - second.toLong()) * 1000L
            return ms
        }
    }
}
