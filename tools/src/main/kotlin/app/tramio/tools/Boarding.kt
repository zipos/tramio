package app.tramio.tools

import app.tramio.core.geo.LatLon
import app.tramio.core.geo.toPoint
import app.tramio.core.live.Call
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Network
import app.tramio.core.recognise.Certainty
import app.tramio.core.recognise.Recogniser
import kotlinx.serialization.json.*
import java.io.File
import java.util.stream.IntStream
import kotlin.random.Random

/** What the city answered at one moment, in seconds since 1970. */
internal class Look(val at: Double, val vehicles: List<Vehicle>)

/** Reads what tooling/record_traces.py has written down. */
internal fun looks(network: Network, file: File): List<Look> = file.readLines().map { row ->
    val (at, all) = Json.parseToJsonElement(row).jsonArray
    Look(at.jsonPrimitive.long / 1000.0, all.jsonArray.map { it.jsonArray }.map { v ->
        val line = v[1].jsonPrimitive.content
        val mode = network.line(line).firstOrNull()?.mode ?: app.tramio.core.network.Mode.BUS
        Vehicle(
            v[0].jsonPrimitive.content, line, mode, v[2].jsonPrimitive.contentOrNull, LatLon(v[3].jsonPrimitive.double, v[4].jsonPrimitive.double).toPoint(),
            v[6].jsonPrimitive.doubleOrNull, v[5].jsonPrimitive.long, (v[7].jsonPrimitive.double / 1000).toInt(),
            v[8].jsonArray.map { Call(it.jsonArray[0].jsonPrimitive.int, it.jsonArray[1].jsonPrimitive.content) }, v[0].jsonPrimitive.content,
        )
    })
}

/**
 * Boards vehicles that really drove, among all others that were around, with every report arriving as late as it did.
 * The recording comes from tooling/record_traces.py.
 */
class Boarding(private val network: Network, file: File) {
    private val looks = looks(network, file)
    private val drives = Timing.recorded(network, file)
    private val city = City(network, network.days.keys.min() + 1, Random(1))

    class Result(val shownAfter: Double?, val shownRight: Boolean, val sureAfter: Double?, val sureRight: Boolean, val rightAfter: Double?, val wrongFor: Int, val changes: Int, val wrong: String?)

    /** [late]: seconds by which the phone's own position lags behind the time it claims. Less than nothing: the city's does. */
    fun ride(n: Int, late: Double, every: Double, known: Boolean, watch: Int = 150): Result? {
        val random = Random(n * 7919 + 3)
        val drive = drives[random.nextInt(drives.size)]
        val first = maxOf(drive.begins, looks.first().at) + 40
        val last = minOf(drive.ends, looks.last().at) - watch - 40
        if (last <= first) return null
        val board = first + random.nextDouble() * (last - first)
        // Whoever only stands cannot be recognised.
        if (drive.alongAt(board + 60) - drive.alongAt(board) < 150) return null
        val r = Recogniser(network)
        if (known) r.lag = late
        val phone = city.Phone(8.0, random)
        val poll = random.nextDouble() * every
        var shownAfter: Double? = null; var shownRight = false; var sureAfter: Double? = null; var sureRight = false; var rightAfter: Double? = null
        var wrongFor = 0; var changes = 0; var showing: String? = null; var wrong: String? = null
        val own = "${drive.pattern.line}|${drive.pattern.headsign}"
        for (s in 0..watch) {
            val now = board + s
            val ms = (now * 1000).toLong()
            val fix = phone.fix(s.toDouble(), drive.pattern.path.at(drive.alongAt(now - late)))
            r.onFix(fix.copy(time = ms))
            if (((s + poll) % every) < 1) looks.lastOrNull { it.at <= now }?.let { look -> r.onVehicles(look.vehicles.filter { it.at.distanceTo(fix.at) < 2500 }, ms) }
            if (s % 2 == 1) continue
            val g = r.guess(ms)
            if (g.certainty == Certainty.LOOKING) continue
            val best = g.best!!
            val name = "${best.pattern.line}|${best.vehicle?.headsign ?: best.pattern.headsign}"
            val right = name.equals(own, true)
            if (name != showing) { if (showing != null) changes++; showing = name }
            if (shownAfter == null) { shownAfter = s.toDouble(); shownRight = right }
            if (right && rightAfter == null) rightAfter = s.toDouble()
            if (!right) wrongFor += 2
            if (g.certainty == Certainty.SURE && sureAfter == null) { sureAfter = s.toDouble(); sureRight = right; if (!right) wrong = "$own taken for $name after $s s: " + g.options.take(3).joinToString { o -> "${o.pattern.line} ${o.vehicle?.number ?: "road"} ${"%.2f".format(o.probability)}" + (o.vehicle?.let { v -> " (${fix.at.distanceTo(v.at).toInt()} m, ${(ms - v.time) / 1000} s old)" } ?: "") }  }
        }
        return Result(shownAfter, shownRight, sureAfter, sureRight, rightAfter, wrongFor, changes, wrong)
    }

    /** [known]: the phone has learned from earlier rides how the clocks differ. */
    /** How far from its true place each vehicle is drawn: where the last report had it, and where [Recogniser.now] thinks it is. */
    fun whereabouts() {
        val r = Recogniser(network)
        val byName = drives.groupBy { it.name }
        val asSeen = mutableListOf<Double>(); val moved = mutableListOf<Double>()
        for (look in looks) {
            val ms = (look.at * 1000).toLong()
            r.onVehicles(look.vehicles, ms)
            if (look.at < looks.first().at + 60) continue
            // Between two looks it is on the screen for some seconds more.
            for (v in look.vehicles) for (more in listOf(0, 4, 8)) {
                val at = look.at + more
                val d = byName[v.id]?.find { at > it.begins && at < it.ends } ?: continue
                val true_ = d.alongAt(at)
                if (d.alongAt(at) - d.alongAt(v.time / 1000.0) < 20) continue
                asSeen += true_ - d.alongAt(v.time / 1000.0)
                moved += kotlin.math.abs(r.now(v, ms + more * 1000L).distanceTo(d.pattern.path.at(true_)))
            }
        }
        fun q(x: List<Double>, p: Double) = x.sorted()[((x.size - 1) * p).toInt()]
        println("vehicles that moved, metres from the truth (half, 90 of 100): as reported %.0f %.0f, moved on %.0f %.0f (%d cases)".format(q(asSeen, .5), q(asSeen, .9), q(moved, .5), q(moved, .9), moved.size))
    }

    fun report(rides: Int, every: Double, known: Boolean, lates: List<Double> = listOf(-10.0, 0.0, 12.0, 20.0)) {
        println("${drives.size} drives, ${looks.size} looks; asks every ${every.toInt()} s")
        println("  the phone is late by |  shown after (half, 90%%)  right at once |  right after (half, 90%%)  never |  sure after (half, 90%%)  of all  wrong |  wrong on top  changes".format())
        for (late in lates) {
            val all = IntStream.range(0, rides).parallel().mapToObj { java.util.Optional.ofNullable(ride(it, late, every, known)) }.toList().mapNotNull { it.orElse(null) }
            fun q(x: List<Double>, p: Double) = x.sorted().let { if (it.isEmpty()) Double.NaN else it[((it.size - 1) * p).toInt()] }
            fun part(n: Int) = 100.0 * n / all.size
            val shown = all.mapNotNull { it.shownAfter }; val sure = all.mapNotNull { it.sureAfter }; val right = all.mapNotNull { it.rightAfter }
            println("  %18.0f s | %10.0f %4.0f s %14.0f%% | %12.0f %4.0f s %6.0f%% | %10.0f %4.0f s %8.0f%% %5.1f%% | %8.1f s %8.1f".format(
                late, q(shown, .5), q(shown, .9), part(all.count { it.shownRight }), q(right, .5), q(right, .9), part(all.count { it.rightAfter == null }),
                q(sure, .5), q(sure, .9), part(sure.size), part(all.count { it.sureAfter != null && !it.sureRight }), all.map { it.wrongFor }.average(), all.map { it.changes }.average()))
            if (late == 0.0) all.mapNotNull { it.wrong }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(9).forEach { println("        ${it.key}") }
        }
    }
}
