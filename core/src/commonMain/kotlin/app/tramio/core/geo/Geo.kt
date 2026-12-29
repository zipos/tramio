package app.tramio.core.geo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

data class LatLon(val lat: Double, val lon: Double)

/**
 * A position in metres, x to the east and y to the north, on a flat plane laid over Warsaw.
 * Within 40 km of the centre the plane is off by less than half a percent, far below GPS error,
 * and it turns every distance and projection into plain school geometry.
 */
data class Point(val x: Double, val y: Double) {
    fun distanceTo(other: Point) = hypot(other.x - x, other.y - y)
    fun headingTo(other: Point) = headingOf(other.x - x, other.y - y)
}

private const val LAT0 = 52.23
private const val LON0 = 21.01
private const val METRES_PER_LAT = 111_271.7
private const val METRES_PER_LON = 68_325.0

fun LatLon.toPoint() = Point((lon - LON0) * METRES_PER_LON, (lat - LAT0) * METRES_PER_LAT)
fun Point.toLatLon() = LatLon(LAT0 + y / METRES_PER_LAT, LON0 + x / METRES_PER_LON)

/** Degrees clockwise from north, 0 until 360. */
fun headingOf(dx: Double, dy: Double): Double = (atan2(dx, dy) * 180 / PI + 360) % 360

/** Smallest signed turn from one heading to another, -180 to 180. Positive is to the right. */
fun turn(from: Double, to: Double): Double {
    val d = (to - from) % 360
    return if (d > 180) d - 360 else if (d <= -180) d + 360 else d
}

/** Where a point falls on a [Path]: how far along it, and how far beside it (right is positive). */
data class Projection(val along: Double, val offset: Double) {
    val distance get() = abs(offset)
}

/** A line on the ground, addressed by metres from its start. */
class Path(val xs: DoubleArray, val ys: DoubleArray) {
    private val cumulative = DoubleArray(xs.size)
    val length: Double
    val size get() = xs.size

    init {
        require(xs.size == ys.size && xs.size >= 2) { "a path needs two points" }
        for (i in 1 until xs.size) cumulative[i] = cumulative[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        length = cumulative.last()
    }

    constructor(points: List<Point>) : this(
        DoubleArray(points.size) { points[it].x },
        DoubleArray(points.size) { points[it].y },
    )

    fun point(i: Int) = Point(xs[i], ys[i])

    private fun segmentAt(along: Double): Int {
        var low = 0
        var high = xs.size - 2
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (cumulative[mid] <= along) low = mid else high = mid - 1
        }
        return low
    }

    fun at(along: Double): Point {
        val s = along.coerceIn(0.0, length)
        val i = segmentAt(s)
        val step = cumulative[i + 1] - cumulative[i]
        val f = if (step > 0) (s - cumulative[i]) / step else 0.0
        return Point(xs[i] + (xs[i + 1] - xs[i]) * f, ys[i] + (ys[i + 1] - ys[i]) * f)
    }

    /** Direction of travel, taken over [span] metres so that a kink in the drawing does not count. */
    fun headingAt(along: Double, span: Double = 30.0): Double {
        val a = at((along - span / 2).coerceAtLeast(0.0))
        val b = at((along + span / 2).coerceAtMost(length))
        return a.headingTo(b)
    }

    /** The nearest place on the path between [from] and [to] metres. */
    fun project(p: Point, from: Double = 0.0, to: Double = length): Projection {
        val start = from.coerceIn(0.0, length)
        val end = to.coerceIn(start, length)
        var best = Projection(start, Double.MAX_VALUE)
        var i = segmentAt(start)
        while (i < xs.size - 1 && cumulative[i] <= end) {
            projectOn(i, p, start, end)?.let { if (it.distance < best.distance) best = it }
            i++
        }
        return best
    }

    /** Every separate time the path comes within [reach] of [p]; a route may pass a place twice. */
    fun passes(p: Point, reach: Double, apart: Double = 400.0): List<Projection> {
        val out = mutableListOf<Projection>()
        for (i in 0 until xs.size - 1) {
            val hit = projectOn(i, p, 0.0, length) ?: continue
            if (hit.distance > reach) continue
            val last = out.lastOrNull()
            if (last == null || hit.along - last.along > apart) out += hit
            else if (hit.distance < last.distance) out[out.size - 1] = hit
        }
        return out
    }

    private fun projectOn(i: Int, p: Point, from: Double, to: Double): Projection? {
        val dx = xs[i + 1] - xs[i]
        val dy = ys[i + 1] - ys[i]
        val step = cumulative[i + 1] - cumulative[i]
        if (step <= 0.0) return null
        val raw = ((p.x - xs[i]) * dx + (p.y - ys[i]) * dy) / step
        val s = (cumulative[i] + raw.coerceIn(0.0, step)).coerceIn(from, to)
        val t = (s - cumulative[i]).coerceIn(0.0, step) / step
        val qx = p.x - (xs[i] + dx * t)
        val qy = p.y - (ys[i] + dy * t)
        val d = hypot(qx, qy)
        return Projection(s, if (dx * qy - dy * qx > 0) -d else d)
    }

    /** Fewer points for the same line: nothing moves by more than [tolerance] metres. */
    fun simplified(tolerance: Double): Path {
        val keep = BooleanArray(xs.size)
        keep[0] = true
        keep[xs.size - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to xs.size - 1)
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var far = 0.0
            var at = -1
            for (i in a + 1 until b) {
                val d = distanceToSegment(i, a, b)
                if (d > far) { far = d; at = i }
            }
            if (at >= 0 && far > tolerance) {
                keep[at] = true
                stack.addLast(a to at)
                stack.addLast(at to b)
            }
        }
        return Path((0 until xs.size).filter { keep[it] }.map(::point))
    }

    private fun distanceToSegment(i: Int, a: Int, b: Int): Double {
        val dx = xs[b] - xs[a]
        val dy = ys[b] - ys[a]
        val l2 = dx * dx + dy * dy
        val t = if (l2 > 0) (((xs[i] - xs[a]) * dx + (ys[i] - ys[a]) * dy) / l2).coerceIn(0.0, 1.0) else 0.0
        return hypot(xs[i] - xs[a] - dx * t, ys[i] - ys[a] - dy * t)
    }
}

fun Point.moved(heading: Double, metres: Double): Point {
    val r = heading * PI / 180
    return Point(x + sin(r) * metres, y + cos(r) * metres)
}
