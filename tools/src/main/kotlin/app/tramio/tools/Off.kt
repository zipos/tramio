package app.tramio.tools

import app.tramio.core.geo.Point
import app.tramio.core.geo.moved
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Network
import app.tramio.core.ride.Ride
import app.tramio.core.ride.RideEnd
import app.tramio.core.story.Language
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

/**
 * Rides vehicles that really drove and gets off them, with every report arriving as late as it did: how often a ride
 * ends while its rider is still aboard, and how long it goes on after they have left. The recording comes from
 * tooling/record_traces.py.
 */
class Off(private val network: Network, file: File) {
    /** Where people go who have got off. */
    private enum class Way(val words: String) { ALONG("walks on along the route"), BACK("walks back along it"), ASIDE("walks away from it"), STAYS("stays at the stop") }

    /** How the phone is used: [pocket] with positions only as needed, [live] with a network, [known] with the vehicle known from the start, [late] seconds behind the city's clock. */
    private data class Phone(val pocket: Boolean, val live: Boolean = true, val known: Boolean = false, val late: Double = 0.0)

    /** [gone]: seconds until the ride took its rider for gone. [found]: seconds until it knew the vehicle, and [right] if it was the right one. */
    private class Ridden(val seconds: Double, val gone: Double?, val byVehicle: Boolean, val requests: Int, val found: Double?, val right: Boolean)

    private class Stop(val drive: Timing.Drive, val at: Double)

    private val library = Library.read(File("content/stories"))
    private val looks = looks(network, file)
    private val drives = Timing.recorded(network, file)
    private val city = City(network, network.days.keys.min() + 1, Random(1))

    /** Every time a vehicle stood at a stop, with enough of its way before and after. They get off just before it leaves. */
    private val stops = drives.flatMap { d ->
        d.pattern.stopAlong.toList().mapNotNull { s ->
            val seconds = generateSequence(d.begins) { it + 1 }.takeWhile { it < d.ends }
            val comes = seconds.firstOrNull { d.alongAt(it) > s - 20 } ?: return@mapNotNull null
            val leaves = seconds.lastOrNull { d.alongAt(it) < s + 10 } ?: return@mapNotNull null
            Stop(d, leaves - 4).takeIf { leaves - comes >= 8 && comes - d.begins > 120 && d.ends - leaves > 120 && leaves + 300 < looks.last().at }
        }
    }.shuffled(Random(4)).take(400)

    /** [drive] from [from] on, until [off] in the vehicle and then on foot. */
    private fun ride(drive: Timing.Drive, from: Double, until: Double, phone: Phone, off: Double = until, way: Way = Way.STAYS): Ridden {
        fun report(at: Double) = looks.lastOrNull { it.at <= at }?.vehicles.orEmpty()
        val known: Vehicle? = if (phone.known) report(from).find { it.id == drive.name } else null
        val ride = Ride(drive.pattern, library, Language.PL, vehicle = known)
        val receiver = city.Phone(8.0, Random(from.toLong()))
        val left = drive.alongAt(off)
        val heading = drive.pattern.path.headingAt(left)
        fun walked(metres: Double) = when (way) {
            Way.ALONG -> drive.pattern.path.at(left + metres)
            Way.BACK -> drive.pattern.path.at(left - metres)
            Way.ASIDE -> drive.pattern.path.at(left).moved(heading + 90, metres)
            Way.STAYS -> drive.pattern.path.at(left)
        }
        var due = from
        var spoken = Double.MAX_VALUE
        var answer: Pair<Double, List<Vehicle>>? = null
        var requests = 0
        var found: Double? = null
        var t = from
        while (t < until && ride.state.ended == null) {
            val now = (t * 1000).toLong()
            fun rest() = if (phone.pocket) ride.rest(now, seen = false) else 1
            if (t >= spoken) { ride.onSpoken(now); spoken = Double.MAX_VALUE; due = minOf(due, t + maxOf(2, rest())) }
            answer?.takeIf { t >= it.first }?.let { ride.onVehicles(it.second, now); answer = null }
            if (found == null && known == null && ride.vehicle != null) found = t - from
            val then = t - phone.late
            val here: Point = if (then < off) drive.pattern.path.at(drive.alongAt(then)) else walked(1.35 * (then - off))
            val fix = receiver.fix(t, here).copy(time = now)
            if (t >= due) {
                ride.onFix(fix, now)?.let { spoken = t + it.seconds }
                due = t + rest()
                if (ride.asks(now) && phone.live) {
                    requests++
                    answer = t + 1 to report(t).filter { abs(it.at.x - here.x) < 1200 && abs(it.at.y - here.y) < 1200 }
                }
            }
            t += 1
        }
        return Ridden(t - from, (t - off).takeIf { ride.state.ended == RideEnd.LEFT_VEHICLE }, ride.elsewhere, requests, found, ride.vehicle?.id == drive.name)
    }

    private fun q(all: List<Double>, part: Double) = all.sorted().let { if (it.isEmpty()) Double.NaN else it[((it.size - 1) * part).toInt()] }

    fun report() {
        println("${drives.size} drives, ${"%.1f".format(drives.sumOf { it.ends - it.begins } / 3600)} h; ${stops.size} times off")
        println("\nstill aboard                                         |  requests an hour |  vehicle found, after (half, 90 of 100)  the wrong one |  ended by mistake")
        for (phone in listOf(
            Phone(false), Phone(false, known = true), Phone(true), Phone(true, known = true), Phone(true, late = 12.0), Phone(true, late = -12.0), Phone(true, late = 24.0), Phone(true, late = -24.0), Phone(true, live = false),
        )) {
            val all = drives.parallelStream().map { ride(it, it.begins, it.ends, phone) }.toList()
            val found = all.mapNotNull { it.found }
            println("  %-50s | %17.0f | %4.0f%% %11.0f %4.0f s %21.1f%% | %3d, by the vehicle %d".format(
                name(phone), all.sumOf { it.requests } * 3600 / all.sumOf { it.seconds }, 100.0 * found.size / all.size, q(found, .5), q(found, .9),
                100.0 * all.count { it.found != null && !it.right } / found.size.coerceAtLeast(1), all.count { it.gone != null }, all.count { it.gone != null && it.byVehicle }))
        }
        println("\ngot off: seconds until the ride is over (half, 90 and 97 of 100), and how many go on for longer than 5 minutes, without live positions than 15")
        for (phone in listOf(Phone(false), Phone(true), Phone(true, known = true), Phone(true, live = false))) for (way in Way.entries) {
            val limit = if (phone.live) 300 else 900
            val all = stops.parallelStream().map { ride(it.drive, maxOf(it.drive.begins, it.at - 480), it.at + limit, phone, it.at, way) }.toList()
            val gone = all.map { it.gone ?: 9999.0 }
            println("  %-50s %-26s | %5.0f %5.0f %5.0f | %3.0f%% | before they got off %d".format(name(phone), way.words, q(gone, .5), q(gone, .9), q(gone, .97), 100.0 * gone.count { it > limit } / all.size, gone.count { it < 0 }))
        }
    }

    private fun name(p: Phone) = listOfNotNull(
        if (p.pocket) "positions as needed" else "a position every second", if (!p.live) "no network" else if (p.known) "vehicle known" else "picked by hand",
        if (p.late == 0.0) null else "clock %+.0f s".format(-p.late),
    ).joinToString()
}
