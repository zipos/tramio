package app.tramio.tools

import app.tramio.core.Fix
import app.tramio.core.geo.toLatLon
import app.tramio.core.network.Network
import app.tramio.core.network.NetworkFile
import app.tramio.core.recognise.Recogniser
import app.tramio.core.ride.Amount
import app.tramio.core.ride.Programme
import app.tramio.core.ride.Taste
import app.tramio.core.story.Language
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.random.Random

fun loadNetwork(file: File = File("content/network.bin")): Network = file.source().buffer().use(NetworkFile::read)

fun main(args: Array<String>) {
    when (args.firstOrNull()) {
        "network" -> network(File(args[1]))
        "simulate" -> {
            val network = loadNetwork()
            val n = args.getOrNull(1)?.toInt() ?: 300
            Simulate.report("live", Simulate.recognise(network, n, live = true))
            Simulate.report("no network", Simulate.recognise(network, n, live = false))
        }
        "content" -> Content.assemble(File("content"), File("docs/licences"), File(args[1]))
        "waypoints" -> waypoints(args[1], args[2])
        "due" -> due(args[1], args[2])
        "ride" -> plan(args[1], args.getOrElse(2) { "" })
        "timing" -> timing(args.getOrNull(1)?.let(::File))
        "mix" -> for (amount in Amount.entries.reversed()) mix(args.getOrNull(1)?.toInt() ?: 25, Taste(amount = amount))
        else -> println("usage: network <warsaw-gtfs.zip> | content <folder> | simulate [rides] | ride <line> [headsign] | timing [positions.jsonl] | mix [minutes]")
    }
}

/** Writes content/network.bin from the feed at https://mkuran.pl/gtfs/warsaw.zip */
private fun network(feed: File) {
    val network = Gtfs.read(feed)
    val out = File("content/network.bin")
    out.sink().buffer().use { NetworkFile.write(network, it) }
    println("${network.patterns.map { it.line }.distinct().size} lines, ${network.patterns.size} patterns, ${network.stops.size} stops, version ${network.version}, ${out.length() / 1024} KB")
}

/** Prints what would be told on a line. */
private fun plan(line: String, headsign: String) {
    val library = Library.read(File("content/stories"))
    for (p in loadNetwork().line(line).filter { headsign.isEmpty() || it.headsign.contains(headsign, true) }.distinctBy { it.headsign }) {
        val programme = Programme(p, library, Language.PL)
        val slots = programme.plan()
        println("\n$p ${(p.length / 1000).toInt()} km, ${(p.seconds / 60).toInt()} min: ${slots.size} of ${programme.cues.size} stories, speaking ${(slots.sumOf { it.cue.seconds } * 100 / p.seconds).toInt()}%")
        for (c in programme.cues) {
            val s = slots.find { it.cue === c }
            println("  %5.0f m %5.0f s  %-6s %-28s %s".format(c.along, p.timeAt(c.along), c.side ?: "", c.story.id, s?.let { "from %.0f to %.0f".format(it.start, it.end) } ?: "left out"))
        }
    }
}

/** How early or late the voice is, on pretended rides over the whole city or on recorded ones. */
private fun timing(positions: File?) {
    val network = loadNetwork()
    val library = Library.read(File("content/stories"))
    val drives = if (positions != null) Timing.recorded(network, positions) else Timing.pretended(network)
    val hits = Timing.measure(network, library, drives)
    Timing.report(if (positions != null) "recorded" else "pretended", hits, drives.size)
    Timing.worst(hits)
    Timing.soonest(hits)
}

/** What somebody hears who rides for so many [minutes] on any line, the busy ones more often: how much, and about what. */
private fun mix(minutes: Int, taste: Taste) {
    val library = Library.read(File("content/stories"))
    val routes = loadNetwork().patterns.filter { it.seconds > minutes * 60 }
    val often = routes.runningFold(0) { sum, p -> sum + p.starts.values.maxOf { it.size } }
    val random = Random(5)
    val rides = List(4000) {
        val n = random.nextInt(often.last())
        val p = routes[often.indexOfLast { it <= n }]
        p to random.nextDouble(p.seconds - minutes * 60)
    }.parallelStream().map { (p, from) -> Programme(p, library, Language.PL, taste = taste).plan(from).filter { it.start < from + minutes * 60 } }.toList()
    val told = rides.map { it.size }.sorted()
    val topics = rides.flatten().groupingBy { it.story.topics.first() }.eachCount()
    println("${taste.amount}: in $minutes minutes ${told[400]} to ${told[3600]} stories, half of the rides at least ${told[2000]}, none on ${told.count { it == 0 } / 40}% of them; speaking ${(rides.sumOf { r -> r.sumOf { it.cue.seconds } } / rides.size / minutes / 0.6).toInt()}% of the time")
    println("  " + topics.entries.sortedByDescending { it.value }.joinToString { "${it.key.name.lowercase()} ${it.value * 100 / told.sum()}%" })
}

private fun Network.usual(line: String, headsign: String) = line(line).filter { it.headsign.contains(headsign, true) }.maxBy { p -> p.starts.values.maxOf { it.size } }

/**
 * Prints a moment, in seconds since 1970, at which a run of the line leaves and the timetable alone can
 * tell it from all others on the same road. An emulator whose clock says that will find the right line.
 */
private fun due(line: String, headsign: String) {
    val network = loadNetwork()
    val p = network.usual(line, headsign)
    val today = LocalDate.now(ZoneId.of("Europe/Warsaw")).toEpochDay().toInt()
    val runs = { day: Int -> network.days[day]?.asList().orEmpty().flatMap { p.starts[it]?.asList().orEmpty() } }
    val day = network.days.keys.filter { runs(it).isNotEmpty() }.minBy { abs(it - today) }
    val midnight = LocalDate.ofEpochDay(day.toLong()).atStartOfDay(ZoneId.of("Europe/Warsaw"))
    val best = runs(day).map { minute ->
        val leaves = midnight.plusMinutes(minute.toLong()).toEpochSecond()
        val recogniser = Recogniser(network)
        // How sure it is of the line after 30, 60 and 90 seconds on the way: the least of the three.
        leaves to (0..90).minOf { s ->
            val along = 11.0 * s
            val now = (leaves + 60 + s) * 1000
            recogniser.onFix(Fix(p.path.at(along), now, 6.0, 11.0, p.path.headingAt(along)))
            if (s in listOf(30, 60, 90)) recogniser.guess(now).options.filter { it.pattern.line == line }.sumOf { it.probability } else 1.0
        }
    }.maxBy { it.second }
    System.err.println("$line leaves at ${midnight.zone.let { java.time.Instant.ofEpochSecond(best.first).atZone(it) }}, sure of it by ${(best.second * 100).toInt()}%")
    println(best.first)
}

/** A line as "lat,lon" rows, for a simulator or an emulator that moves along it. */
private fun waypoints(line: String, headsign: String) {
    val p = loadNetwork().usual(line, headsign)
    for (i in 0 until p.path.size) p.path.point(i).toLatLon().let { println("${it.lat},${it.lon}") }
}
