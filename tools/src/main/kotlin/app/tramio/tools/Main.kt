package app.tramio.tools

import app.tramio.core.geo.toLatLon
import app.tramio.core.network.Network
import app.tramio.core.network.NetworkFile
import app.tramio.core.ride.Programme
import app.tramio.core.story.Language
import okio.buffer
import okio.sink
import okio.source
import java.io.File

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
        "ride" -> plan(args[1], args.getOrElse(2) { "" })
        "timing" -> timing(args.getOrNull(1)?.let(::File))
        else -> println("usage: network <warsaw-gtfs.zip> | content <folder> | simulate [rides] | ride <line> [headsign] | timing [positions.jsonl]")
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

/** A line as "lat,lon" rows, for a simulator or an emulator that moves along it. */
private fun waypoints(line: String, headsign: String) {
    val p = loadNetwork().line(line).filter { it.headsign.contains(headsign, true) }.maxBy { p -> p.starts.values.maxOf { it.size } }
    for (i in 0 until p.path.size) p.path.point(i).toLatLon().let { println("${it.lat},${it.lon}") }
}
