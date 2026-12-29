package app.tramio.tools

import app.tramio.core.WarsawTime
import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Path
import app.tramio.core.geo.Point
import app.tramio.core.geo.toPoint
import app.tramio.core.network.Mode
import app.tramio.core.network.Network
import app.tramio.core.network.Pattern
import app.tramio.core.network.Service
import app.tramio.core.network.Stop
import java.io.BufferedReader
import java.io.File
import java.util.zip.ZipFile

/** Turns a GTFS feed of Warsaw into the network the app carries. */
class Gtfs(private val zip: ZipFile) {
    private class Trip(val route: Int, val service: Int, val shape: String, val headsign: String)
    private class Run(val stops: IntArray, val offsets: IntArray, val along: DoubleArray)
    private class Group(val stops: IntArray, val headsign: String, val route: Int) {
        var trips = 0
        val shapes = HashMap<String, Int>()
        val seconds = DoubleArray(stops.size)
        val starts = HashMap<Int, MutableList<Int>>()
    }

    /** Lines that the city paints in another colour than the app does. */
    fun paintedOtherwise(): List<String> {
        val paint = mapOf(Service.TRAM to "B60000", Service.FAST to "B60000", Service.REGULAR to "880077", Service.SUBURBAN to "006800", Service.LOCAL to "000088", Service.NIGHT to "000000")
        return rows("routes.txt") { r -> Triple(r["route_short_name"], r["route_type"], r["route_color"]) }
            .filter { (line, type, colour) -> (type == "0" || type == "3") && paint[Service.of(line, if (type == "0") Mode.TRAM else Mode.BUS)] != colour }.map { it.first }
    }

    fun network(): Network {
        val routes = rows("routes.txt") { r -> Triple(r["route_id"], r["route_short_name"], r["route_type"]) }
            .filter { it.third == "0" || it.third == "3" }
        val routeIndex = routes.withIndex().associate { it.value.first to it.index }

        val dates = sortedMapOf<Int, MutableSet<String>>()
        rows("calendar_dates.txt") { r -> Triple(r["date"], r["service_id"], r["exception_type"]) }.forEach { (d, s, type) ->
            if (type == "1") dates.getOrPut(day(d)) { mutableSetOf() } += s
        }
        val services = dates.values.flatten().distinct().withIndex().associate { it.value to it.index }

        val trips = HashMap<String, Trip>()
        rows("trips.txt") { r ->
            val route = routeIndex[r["route_id"]]
            val service = services[r["service_id"]]
            if (route != null && service != null) trips[r["trip_id"]] = Trip(route, service, r["shape_id"], r["trip_headsign"].trim())
        }

        val stopRows = rows("stops.txt") { r ->
            Stop(r["stop_id"], r["stop_name"].trim(), LatLon(r["stop_lat"].toDouble(), r["stop_lon"].toDouble()).toPoint())
        }
        val stopIndex = stopRows.withIndex().associate { it.value.id to it.index }

        val groups = HashMap<List<Any>, Group>()
        fun finish(id: String, stops: List<Int>, times: List<Int>) {
            val trip = trips[id] ?: return
            if (stops.size < 3) return
            val seq = stops.toIntArray()
            val g = groups.getOrPut(listOf(trip.route, trip.headsign, seq.asList())) { Group(seq, trip.headsign, trip.route) }
            g.trips++
            g.shapes.merge(trip.shape, 1, Int::plus)
            for (i in seq.indices) g.seconds[i] += (times[i] - times[0]).toDouble()
            g.starts.getOrPut(trip.service) { mutableListOf() } += times[0] / 60
        }
        var current = ""
        val stops = ArrayList<Int>()
        val times = ArrayList<Int>()
        rows("stop_times.txt") { r ->
            val id = r["trip_id"]
            if (id != current) {
                finish(current, stops, times)
                current = id
                stops.clear()
                times.clear()
            }
            stops += stopIndex.getValue(r["stop_id"])
            times += seconds(r["departure_time"])
        }
        finish(current, stops, times)

        val wanted = groups.values.map { g -> g.shapes.maxBy { it.value }.key }.toHashSet()
        val shapes = HashMap<String, MutableList<Point>>()
        rows("shapes.txt") { r ->
            val id = r["shape_id"]
            if (id in wanted) shapes.getOrPut(id) { mutableListOf() } += LatLon(r["shape_pt_lat"].toDouble(), r["shape_pt_lon"].toDouble()).toPoint()
        }

        val classes = dayClasses(dates, services, groups.values)
        val used = groups.values.flatMap { it.stops.asList() }.toSortedSet().toList()
        val kept = used.withIndex().associate { it.value to it.index }
        val outStops = used.map { stopRows[it] }
        var bad = 0
        val patterns = groups.values
            .sortedWith(compareBy({ routes[it.route].second.padStart(4, '0') }, { -it.trips }, { it.headsign }))
            .mapNotNull { g ->
                val points = shapes[g.shapes.maxBy { it.value }.key] ?: return@mapNotNull null.also { bad++ }
                val path = Path(points.zipWithNext().filter { (a, b) -> a != b }.map { it.first } + points.last()).simplified(2.5)
                val called = g.stops.map { outStops[kept.getValue(it)] }
                val along = placeStops(path, called) ?: return@mapNotNull null.also { bad++ }
                g to Pattern(
                    0, routes[g.route].second, if (routes[g.route].third == "0") Mode.TRAM else Mode.BUS, g.headsign,
                    called, along, steady(along, DoubleArray(g.stops.size) { g.seconds[it] / g.trips }), path,
                    classes.starts(g.starts),
                )
            }
            .mapIndexed { i, (_, p) -> Pattern(i, p.line, p.mode, p.headsign, p.stops, p.stopAlong, p.stopSeconds, p.path, p.starts) }
        if (bad > 0) println("left out $bad patterns whose stops do not lie on their shape")
        val version = rows("feed_info.txt") { it["feed_version"] }.first()
        return Network(version, outStops, patterns, classes.days)
    }

    /** The feed lists every date by itself; most of them are the same few timetables again. */
    private class DayClasses(val days: Map<Int, IntArray>, private val representative: Map<Int, Int>) {
        fun starts(all: Map<Int, List<Int>>): Map<Int, IntArray> =
            all.filterKeys { it in representative }.map { (service, minutes) -> representative.getValue(service) to minutes.sorted().toIntArray() }.toMap()
    }

    private fun dayClasses(dates: Map<Int, Set<String>>, services: Map<String, Int>, groups: Collection<Group>): DayClasses {
        val print = HashMap<Int, Long>()
        for ((i, g) in groups.withIndex()) for ((service, minutes) in g.starts) {
            print.merge(service, (i * 1_000_003L + 17) * (minutes.sorted().hashCode().toLong() * 31 + 7), Long::plus)
        }
        val first = HashMap<Long, Int>()
        val number = LinkedHashMap<Int, Int>()
        val alias = services.values.filter { it in print }.associateWith { s -> first.getOrPut(print.getValue(s)) { s } }
        alias.values.distinct().forEach { number[it] = number.size }
        val days = dates.mapValues { (_, ids) -> ids.mapNotNull { alias[services.getValue(it)]?.let(number::getValue) }.distinct().toIntArray() }
        println("${dates.size} days, ${number.size} different timetables")
        return DayClasses(days, number)
    }

    /** Metres along the path of each stop, in order, also where the path passes a stop twice. */
    private fun placeStops(path: Path, stops: List<Stop>): DoubleArray? {
        val options = stops.map { s -> path.passes(s.at, 70.0, apart = 60.0).ifEmpty { path.passes(s.at, 180.0, apart = 60.0) } }
        if (options.any { it.isEmpty() }) return null
        // The cheapest increasing choice.
        val cost = options.map { DoubleArray(it.size) { Double.MAX_VALUE } }
        val from = options.map { IntArray(it.size) { -1 } }
        options[0].forEachIndexed { i, o -> cost[0][i] = o.distance }
        for (s in 1 until stops.size) for ((i, o) in options[s].withIndex()) for ((j, b) in options[s - 1].withIndex()) {
            if (cost[s - 1][j] < Double.MAX_VALUE && b.along <= o.along + 1 && cost[s - 1][j] + o.distance < cost[s][i]) {
                cost[s][i] = cost[s - 1][j] + o.distance
                from[s][i] = j
            }
        }
        var at = cost.last().indices.minBy { cost.last()[it] }
        if (cost.last()[at] == Double.MAX_VALUE) return null
        val out = DoubleArray(stops.size)
        for (s in stops.indices.reversed()) {
            out[s] = options[s][at].along
            at = from[s][at]
        }
        for (i in 1 until out.size) if (out[i] < out[i - 1]) out[i] = out[i - 1]
        return out
    }

    /** The feed rounds to whole minutes. Nothing here drives faster than 60 km/h or stands still. */
    private fun steady(along: DoubleArray, seconds: DoubleArray): DoubleArray {
        val out = DoubleArray(seconds.size)
        for (i in 1 until out.size) out[i] = maxOf(seconds[i], out[i - 1] + 5 + (along[i] - along[i - 1]) / 16.7)
        return out
    }

    private fun day(yyyymmdd: String) =
        WarsawTime.day(yyyymmdd.take(4).toInt(), yyyymmdd.substring(4, 6).toInt(), yyyymmdd.substring(6, 8).toInt())

    private fun seconds(hms: String): Int {
        val (h, m, s) = hms.split(':')
        return h.toInt() * 3600 + m.toInt() * 60 + s.toInt()
    }

    private class Row(private val names: Map<String, Int>) {
        lateinit var cells: List<String>
        operator fun get(name: String) = cells[names.getValue(name)]
    }

    private inline fun <T> rows(name: String, read: (Row) -> T): List<T> {
        val out = ArrayList<T>()
        zip.getInputStream(zip.getEntry(name)).bufferedReader().use { reader: BufferedReader ->
            val header = split(reader.readLine().removePrefix("\uFEFF"))
            val row = Row(header.withIndex().associate { it.value to it.index })
            while (true) {
                row.cells = split(reader.readLine() ?: break)
                val value = read(row)
                if (value !is Unit) out += value
            }
        }
        return out
    }

    private fun split(line: String): List<String> {
        val out = ArrayList<String>(14)
        if ('"' !in line) {
            var from = 0
            while (true) {
                val to = line.indexOf(',', from)
                if (to < 0) { out += line.substring(from); return out }
                out += line.substring(from, to)
                from = to + 1
            }
        }
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += cell.toString(); cell.clear() }
                else -> cell.append(c)
            }
            i++
        }
        out += cell.toString()
        return out
    }

    companion object {
        fun read(file: File): Network = ZipFile(file).use { zip ->
            val gtfs = Gtfs(zip)
            gtfs.paintedOtherwise().ifEmpty { null }?.let { println("The city paints these lines in another colour: $it") }
            gtfs.network()
        }
    }
}
