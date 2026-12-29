package app.tramio.core.network

import app.tramio.core.geo.Path
import app.tramio.core.geo.Point

enum class Mode { TRAM, BUS }

/** What sort of line it is. Warsaw writes that in the number, and paints each sort in its own colour. */
enum class Service(val mode: Mode) {
    TRAM(Mode.TRAM), REGULAR(Mode.BUS), FAST(Mode.BUS), SUBURBAN(Mode.BUS), LOCAL(Mode.BUS), NIGHT(Mode.BUS);

    companion object {
        fun of(line: String, mode: Mode) = when {
            mode == Mode.TRAM -> TRAM
            line.startsWith("N") -> NIGHT
            line.startsWith("L") -> LOCAL
            line.startsWith("E") || line.length == 3 && line[0] in "45" -> FAST
            line.length == 3 && line[0] in "78" -> SUBURBAN
            else -> REGULAR
        }
    }
}

/** A platform or a post, not a pair of them: the two sides of a street are two stops. */
class Stop(val id: String, val name: String, val at: Point)

/**
 * One way a line runs: a fixed list of stops along a fixed path. A line has at least two, and more
 * for short runs and detours.
 */
class Pattern(
    val id: Int,
    val line: String,
    val mode: Mode,
    val headsign: String,
    val stops: List<Stop>,
    /** Metres along [path] of each stop. */
    val stopAlong: DoubleArray,
    /** Seconds after the first stop at which a normal run reaches each stop. */
    val stopSeconds: DoubleArray,
    val path: Path,
    /** Minutes after midnight at which runs start, by service. */
    val starts: Map<Int, IntArray>,
) {
    val length get() = path.length
    val seconds get() = stopSeconds.last()

    /** Normal running time from the first stop to a point on the path. */
    fun timeAt(along: Double): Double = interpolate(stopAlong, stopSeconds, along)

    /** Where a normal run is after so many seconds. */
    fun alongAt(seconds: Double): Double = interpolate(stopSeconds, stopAlong, seconds)

    private fun interpolate(from: DoubleArray, to: DoubleArray, value: Double): Double {
        if (value <= from.first()) return to.first()
        if (value >= from.last()) return to.last()
        var low = 0
        var high = from.size - 2
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (from[mid] <= value) low = mid else high = mid - 1
        }
        val step = from[low + 1] - from[low]
        return if (step <= 0) to[low + 1] else to[low] + (to[low + 1] - to[low]) * (value - from[low]) / step
    }

    val service = Service.of(line, mode)

    override fun toString() = "$line→$headsign#$id"
}

/** The city's trams and buses as published for a range of days. */
class Network(
    val version: String,
    val stops: List<Stop>,
    val patterns: List<Pattern>,
    /** Which services run on a day, by days since 1970-01-01. */
    val days: Map<Int, IntArray>,
) {
    private val byLine = patterns.groupBy { it.line }
    private val cells = HashMap<Long, MutableList<Int>>()

    init {
        for (p in patterns) {
            val seen = HashSet<Long>()
            var s = 0.0
            while (s <= p.length) {
                seen += cell(p.path.at(s))
                s += CELL / 3
            }
            seen += cell(p.path.at(p.length))
            for (c in seen) cells.getOrPut(c) { mutableListOf() } += p.id
        }
    }

    fun line(name: String): List<Pattern> = byLine[name].orEmpty()

    /** Patterns that may run within about a street's width of [at]. A coarse filter: check distances after. */
    fun near(at: Point): List<Pattern> {
        val out = LinkedHashSet<Int>()
        for (dx in -1..1) for (dy in -1..1) cells[cell(Point(at.x + dx * CELL, at.y + dy * CELL))]?.let(out::addAll)
        return out.map { patterns[it] }
    }

    private fun cell(p: Point): Long {
        val x = kotlin.math.floor(p.x / CELL).toInt()
        val y = kotlin.math.floor(p.y / CELL).toInt()
        return x.toLong().shl(32) xor (y.toLong() and 0xffffffffL)
    }

    private companion object {
        const val CELL = 250.0
    }
}
