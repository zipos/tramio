package app.tramio.tools

import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Point
import app.tramio.core.geo.toPoint
import app.tramio.core.network.Network
import app.tramio.core.network.Pattern
import app.tramio.core.ride.Cue
import app.tramio.core.ride.Ride
import app.tramio.core.ride.Taste
import app.tramio.core.story.Language
import app.tramio.core.story.StoryLibrary
import kotlinx.serialization.json.*
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

/** How well the voice hits its places, by the clock on the wall and not by the timetable. */
object Timing {
    /**
     * One story of one ride: how many seconds and metres before the place the voice began (less than
     * nothing: after it), how far to the side the place lies, and how far it still was when the voice ended.
     */
    class Hit(val route: Pattern, val cue: Cue, val seconds: Double, val metres: Double, val aside: Double, val metresAfter: Double) {
        /** It speaks of something that is already behind the rider. */
        val late get() = metres < -(12 + if (cue.story.pointsAt) aside * 0.3 else cue.story.reachM * 0.6)
        /** The voice was through and the place still a good way off. */
        val early get() = metresAfter > maxOf(50.0, aside)
    }

    /** Where a vehicle was at each second, however that is known. */
    class Drive(val pattern: Pattern, val begins: Double, val ends: Double, val alongAt: (Double) -> Double)

    fun pretended(network: Network, seed: Int = 11): List<Drive> {
        val city = City(network, network.days.keys.min() + 1, Random(seed))
        return city.runs.filter { it.begins in 7 * 3600.0..20 * 3600.0 }.groupBy { it.pattern.id }.values.map { it[it.size / 2] }
            .map { Drive(it.pattern, it.begins, it.ends, it::alongAt) }
    }

    /** Rides that really took place: the positions of vehicles as written down by tooling/record_traces.py. */
    fun recorded(network: Network, file: File): List<Drive> {
        class Seen(val at: Double, val here: Point)
        val seen = HashMap<Triple<String, String, String>, MutableMap<Long, Seen>>()
        file.forEachLine { row ->
            for (r in Json.parseToJsonElement(row).jsonArray[1].jsonArray) {
                val v = r.jsonArray
                val time = v[5].jsonPrimitive.long
                seen.getOrPut(Triple(v[0].jsonPrimitive.content, v[1].jsonPrimitive.content, v[2].jsonPrimitive.contentOrNull.orEmpty())) { sortedMapOf() }[time] =
                    Seen(time / 1000.0, LatLon(v[3].jsonPrimitive.double, v[4].jsonPrimitive.double).toPoint())
            }
        }
        return seen.flatMap { (key, all) ->
            // A break in the reports is the end of one ride.
            val parts = mutableListOf(mutableListOf<Seen>())
            for (s in all.values) { if (parts.last().isNotEmpty() && s.at - parts.last().last().at > 45) parts += mutableListOf<Seen>(); parts.last() += s }
            parts.mapNotNull { part ->
                if (part.size < 12) return@mapNotNull null
                network.line(key.second).filter { it.headsign.equals(key.third, true) }.mapNotNull { p ->
                    var last = -1.0
                    val along = part.map { s -> p.path.passes(s.here, 60.0).filter { last < 0 || it.along in last - 60..last + 900 }.minByOrNull { it.distance }?.along?.also { last = maxOf(it, last) } }
                    if (along.any { it == null }) return@mapNotNull null
                    val steady = along.map { it!! }.runningReduce(::maxOf)
                    if (steady.last() - steady.first() < 1500) null else p to steady
                }.maxByOrNull { (p, _) -> p.starts.values.maxOf { it.size } }?.let { (p, along) ->
                    Drive(p, part.first().at, part.last().at) { t ->
                        val i = part.indexOfLast { it.at <= t }.coerceIn(0, part.size - 2)
                        val f = ((t - part[i].at) / (part[i + 1].at - part[i].at)).coerceIn(0.0, 1.0)
                        along[i] + (along[i + 1] - along[i]) * f
                    }
                }
            }
        }
    }

    fun ride(drive: Drive, library: StoryLibrary, language: Language, taste: Taste = Taste(), city: City): List<Hit> {
        val ride = Ride(drive.pattern, library, language, taste = taste)
        val phone = city.Phone(6.0, Random(drive.pattern.id))
        val day = 20000
        val began = mutableListOf<Triple<Cue, Double, Double>>()
        var until = Double.MAX_VALUE
        var t = 0.0
        while (ride.state.ended == null && drive.begins + t < drive.ends) {
            val now = City.millis(day, t)
            if (t >= until) { ride.onSpoken(now); until = Double.MAX_VALUE }
            val along = drive.alongAt(drive.begins + t)
            // The phone knows where it was a second ago.
            val told = ride.onFix(phone.fix(t, drive.pattern.path.at(drive.alongAt(drive.begins + t - 1))), now)
            if (told != null) { began += Triple(told, t, along); until = t + told.seconds }
            t += 1
        }
        return began.mapNotNull { (cue, at, along) ->
            var level = if (along >= cue.along) at else at + 1
            val step = if (along >= cue.along) -1 else 1
            while (level in 0.0..drive.ends - drive.begins && (drive.alongAt(drive.begins + level) >= cue.along) == (step < 0)) level += step
            if (level < 0 || level > drive.ends - drive.begins) return@mapNotNull null
            val place = LatLon(cue.story.place.lat, cue.story.place.lon).toPoint()
            Hit(drive.pattern, cue, level - at, cue.along - along, drive.pattern.path.at(cue.along).distanceTo(place), cue.along - drive.alongAt(drive.begins + at + cue.seconds))
        }
    }

    fun measure(network: Network, library: StoryLibrary, drives: List<Drive>, taste: Taste = Taste()): List<Hit> {
        val city = City(network, network.days.keys.min() + 1, Random(1))
        return drives.parallelStream().map { ride(it, library, Language.PL, taste, city) }.toList().flatten()
    }

    fun report(name: String, hits: List<Hit>, drives: Int) {
        println("$name: $drives rides, ${hits.size} stories")
        for ((what, some) in listOf("on your left/right" to hits.filter { it.cue.side != null }, "streets and districts" to hits.filter { it.cue.side == null })) {
            if (some.isEmpty()) continue
            val s = some.map { it.seconds }.sorted()
            fun q(p: Double) = s[((s.size - 1) * p).toInt()]
            println("  %-22s %5d   before the place: %4.0f %4.0f %4.0f %4.0f %4.0f s (5, 25, 50, 75, 95 of 100)   after it %4.1f%%   too late %4.1f%%   over before it %4.1f%%".format(
                what, s.size, q(.05), q(.25), q(.5), q(.75), q(.95), 100.0 * some.count { it.metres < 0 } / s.size, 100.0 * some.count { it.late } / s.size, 100.0 * some.count { it.early } / s.size))
        }
    }

    fun soonest(hits: List<Hit>, n: Int = 12) = hits.filter { it.early }.sortedByDescending { it.metresAfter }.distinctBy { it.cue.story.id }.take(n)
        .forEach { println("    ${it.route}: ${it.cue.story.id} begun %.0f m before its place, over %.0f m before it".format(it.metres, it.metresAfter)) }

    fun worst(hits: List<Hit>, n: Int = 12) = hits.filter { it.late }.sortedBy { it.metres }.distinctBy { it.cue.story.id }.take(n)
        .forEach { println("    ${it.route}: ${it.cue.story.id} %.0f s and %.0f m after its place".format(abs(it.seconds), abs(it.metres))) }
}
