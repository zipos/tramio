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

/** A stop as people know it: all posts of one name that stand together, on both sides of the street and round the corner. */
class Station(val name: String, val stops: List<Stop>) {
    /** The middle of its posts. */
    val at = Point(stops.sumOf { it.at.x } / stops.size, stops.sumOf { it.at.y } / stops.size)

    override fun toString() = "$name (${stops.size})"
}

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
    /** Seconds after the first stop at which a normal run leaves each stop. */
    val stopSeconds: DoubleArray,
    val path: Path,
    /** Minutes after midnight at which runs start, by service. */
    val starts: Map<Int, IntArray>,
) {
    val length get() = path.length
    val seconds get() = stopSeconds.last()

    /**
     * Seconds a normal run stands at a stop before the minute it leaves. The timetable does not say, but
     * whoever leaves it out takes a bus for half as fast as it is.
     */
    private fun stand(i: Int) = if (i == 0 || i == stops.size - 1) 0.0 else minOf(STAND, 0.3 * (stopSeconds[i] - stopSeconds[i - 1]))

    /** Normal running time from the first stop to a point on the path; at a stop, to getting there. */
    fun timeAt(along: Double): Double {
        if (along <= stopAlong.first()) return stopSeconds.first()
        if (along >= stopAlong.last()) return stopSeconds.last()
        val i = hop(stopAlong, along)
        val there = stopSeconds[i + 1] - stand(i + 1)
        val metres = stopAlong[i + 1] - stopAlong[i]
        return if (metres <= 0) there else stopSeconds[i] + (there - stopSeconds[i]) * (along - stopAlong[i]) / metres
    }

    /** Where a normal run is after so many seconds. */
    fun alongAt(seconds: Double): Double {
        if (seconds <= stopSeconds.first()) return stopAlong.first()
        if (seconds >= stopSeconds.last()) return stopAlong.last()
        val i = hop(stopSeconds, seconds)
        val driving = stopSeconds[i + 1] - stand(i + 1) - stopSeconds[i]
        val part = if (driving <= 0) 1.0 else ((seconds - stopSeconds[i]) / driving).coerceAtMost(1.0)
        return stopAlong[i] + (stopAlong[i + 1] - stopAlong[i]) * part
    }

    /** Metres a second between the stops here, with the usual red lights. */
    fun paceAt(along: Double): Double {
        val i = hop(stopAlong, along)
        val driving = stopSeconds[i + 1] - stand(i + 1) - stopSeconds[i]
        return if (driving <= 0) TOP else (stopAlong[i + 1] - stopAlong[i]) / driving
    }

    /** Metres a second it drives here when nothing holds it up. */
    fun cruiseAt(along: Double): Double = maxOf(if (mode == Mode.TRAM) 11.0 else 12.0, paceAt(along) * 1.15).coerceAtMost(TOP)

    /** The stop at most [metres] away, or null. */
    fun stopAt(along: Double, metres: Double): Int? = stopAlong.indices.minByOrNull { kotlin.math.abs(stopAlong[it] - along) }?.takeIf { kotlin.math.abs(stopAlong[it] - along) <= metres }

    /** When a normal run gets to a stop. */
    fun comesAt(stop: Int): Double = stopSeconds[stop] - stand(stop)

    /** Stops it calls at between two points of the path. */
    fun stopsBetween(from: Double, to: Double): Int = stopAlong.count { it > from && it < to }

    /** The last stop before [value], short of the terminus. */
    private fun hop(from: DoubleArray, value: Double): Int {
        var low = 0
        var high = from.size - 2
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (from[mid] < value) low = mid else high = mid - 1
        }
        return low
    }

    val service = Service.of(line, mode)

    override fun toString() = "$line→$headsign#$id"

    private companion object {
        const val STAND = 16.0
        /** Metres a second, on the fastest road a bus takes. */
        const val TOP = 20.0
    }
}

/** The city's trams and buses as published for a range of days. */
class Network(
    val version: String,
    val stops: List<Stop>,
    val patterns: List<Pattern>,
    /** Which services run on a day, by days since 1970-01-01. */
    val days: Map<Int, IntArray>,
) {
    /** The stops as people know them. The same name far away, in another village, is another one. */
    val stations: List<Station> = stops.groupBy { it.name }.values.flatMap(::together)
    private val stationOf = HashMap<String, Station>().also { of -> for (s in stations) for (stop in s.stops) of[stop.id] = s }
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

    /** A ride may go on with the stops of the timetable before this one. Most of them are still there. */
    fun station(stop: Stop): Station = stationOf[stop.id] ?: Station(stop.name, listOf(stop))

    /** Every way that calls at a stop and goes on from there, and how many metres along it the stop is. */
    fun from(station: Station): Map<Pattern, Double> {
        val ids = station.stops.mapTo(HashSet()) { it.id }
        return buildMap {
            for (p in station.stops.flatMapTo(LinkedHashSet()) { near(it.at) }) {
                val i = p.stops.indexOfFirst { it.id in ids }
                if (i in 0 until p.stops.lastIndex) put(p, p.stopAlong[i])
            }
        }
    }

    private fun together(same: List<Stop>): List<Station> {
        val left = same.toMutableList()
        return buildList {
            while (left.isNotEmpty()) {
                val posts = mutableListOf(left.removeAt(0))
                var i = 0
                while (i < posts.size) {
                    val near = left.filter { it.at.distanceTo(posts[i].at) < TOGETHER }
                    posts += near
                    left -= near.toSet()
                    i++
                }
                add(Station(posts.first().name, posts))
            }
        }
    }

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
        /** Metres from one post to the next that can still be the same stop, across the largest squares. */
        const val TOGETHER = 400.0
    }
}
