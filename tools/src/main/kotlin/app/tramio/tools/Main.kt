package app.tramio.tools

import app.tramio.core.Fix
import app.tramio.core.geo.toLatLon
import app.tramio.core.network.Network
import app.tramio.core.network.NetworkFile
import app.tramio.core.recognise.Recogniser
import app.tramio.core.ride.Programme
import app.tramio.core.story.Language
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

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
        "pack" -> Packing.pack("warsaw", File(args[1]), File(args[2]))
        "waypoints" -> waypoints(args[1], args[2])
        "due" -> due(args[1], args[2])
        "ride" -> plan(args[1], args.getOrElse(2) { "" })
        "timing" -> timing(args.drop(1).firstOrNull { it != "needed" }?.let(::File), "needed" in args)
        "boarding" -> Boarding(loadNetwork(), File(args[1])).report(args.getOrNull(2)?.toInt() ?: 600, args.getOrNull(3)?.toDouble() ?: 8.0, args.getOrNull(4) == "known", args.getOrNull(5)?.split(",")?.map { it.toDouble() } ?: listOf(-10.0, 0.0, 12.0, 20.0))
        "off" -> Off(loadNetwork(), File(args[1])).report()
        "whereabouts" -> Boarding(loadNetwork(), File(args[1])).whereabouts()
        "mix" -> Riders(args.getOrNull(1)?.toInt() ?: 25).mix()
        "silence" -> Riders(args.getOrNull(1)?.toInt() ?: 25).silence()
        else -> println("usage: network <warsaw-gtfs.zip> | content <folder> | pack <content> <folder> | simulate [rides] | ride <line> [headsign] | timing [positions.jsonl] [needed] | boarding <positions.jsonl> [rides] [seconds between two looks] | off <positions.jsonl> | mix [minutes] | silence [minutes]")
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

/**
 * How early or late the voice is, on pretended rides over the whole city or on recorded ones. With [needed] it also
 * rides them in a pocket, where the phone is only asked for a position when the ride needs one.
 */
private fun timing(positions: File?, needed: Boolean) {
    val network = loadNetwork()
    val library = Library.read(File("content/stories"))
    val drives = if (positions != null) Timing.recorded(network, positions) else Timing.pretended(network)
    val name = if (positions != null) "recorded" else "pretended"
    if (needed) return Timing.Asked.entries.forEach { asked ->
        val all = Timing.measure(network, library, drives, asked = asked)
        println("\n${asked.words}: ${"%.1f".format(60.0 * all.positions / all.seconds)} a minute, ${all.told} stories told, ${all.left} rides taken for left")
        Timing.report(name, all.hits, drives.size)
    }
    val hits = Timing.measure(network, library, drives).hits
    Timing.report(name, hits, drives.size)
    Timing.worst(hits)
    Timing.soonest(hits)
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
