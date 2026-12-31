package app.tramio.tools

import app.tramio.core.WarsawTime
import app.tramio.core.geo.Course
import app.tramio.core.geo.turn
import app.tramio.core.network.Pattern
import app.tramio.core.ride.Programme
import app.tramio.core.ride.Ride
import app.tramio.core.ride.RideEnd
import app.tramio.core.story.Language
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AllRidesTest {
    private val content = File(System.getProperty("content"))
    private val network = loadNetwork(File(content, "network.bin"))
    private val library = Library.read(File(content, "stories"))
    private val day = network.days.keys.min() + 1

    /** The map turns with the road everywhere in the city, and nowhere so fast that somebody gets dizzy. */
    @Test fun theMapFollowsEveryRoute() {
        val problems = ConcurrentLinkedQueue<String>()
        network.patterns.parallelStream().forEach { p ->
            val course = Course(p.path)
            var pose = course.step(0.0, stands = false, 1.0)
            var astray = 0
            var s = 0.0
            while (s < p.length) {
                s += 8
                val next = course.step(minOf(s, p.length), stands = false, 1.0)
                if (abs(turn(pose.bearing, next.bearing)) > 30.01) problems += "$p: ${turn(pose.bearing, next.bearing)} at $s"
                if (abs(turn(p.path.headingAt(s - 16, 60.0), next.bearing)) > 60) astray++
                pose = next
            }
            if (astray * 8 > maxOf(400.0, p.length * 0.04)) problems += "$p: looks somewhere else for ${astray * 8} m of ${p.length.toInt()}"
        }
        assertTrue(problems.isEmpty(), "${problems.size}: ${problems.take(8)}")
    }

    /**
     * One run of every route in the city that has stories, late and uneven, with drifting GPS, a
     * tunnel without any, and a rider who skips. Nothing may be told twice, over another story, or
     * where it makes no sense. And whatever the live data says about the vehicles of the line, no ride
     * is over before its terminus.
     */
    @Test fun everyRouteCanBeRidden() {
        val city = City(network, day, Random(11))
        val runs = middays(city)
        val lines = city.runs.groupBy { it.pattern.line }
        val problems = ConcurrentLinkedQueue<String>()
        val told = java.util.concurrent.atomic.AtomicInteger()
        val planned = java.util.concurrent.atomic.AtomicInteger()
        runs.parallelStream().forEach { run ->
            val language = if (run.pattern.id % 2 == 0) Language.PL else Language.EN
            val plan = Programme(run.pattern, library, language).plan()
            if (plan.isEmpty()) return@forEach
            planned.addAndGet(plan.size)
            val ride = Ride(run.pattern, library, language)
            val random = Random(run.pattern.id)
            val phone = city.Phone(8.0, Random(1000 + run.pattern.id))
            val gap = run.begins + (run.ends - run.begins) * random.nextDouble(0.2, 0.7)
            var until = Double.MAX_VALUE
            val seen = mutableSetOf<String>()
            var t = run.begins
            while (ride.state.ended == null && t < run.ends + 120) {
                val now = City.millis(day, t)
                if (t >= until) { ride.onSpoken(now); until = Double.MAX_VALUE }
                val at = run.alongAt(t)
                val cue = if (t in gap..gap + 60) ride.onTick(now) else ride.onFix(phone.fix(t, run.pattern.path.at(at)), now)
                if (cue != null) {
                    if (until != Double.MAX_VALUE) problems += "${run.pattern}: ${cue.story.id} cuts in"
                    if (!seen.add(cue.story.group)) problems += "${run.pattern}: ${cue.story.group} twice"
                    val real = run.pattern.timeAt(at)
                    // Without positions it can only guess.
                    val slack = if (t in gap - 5..gap + 75) 110 else 12
                    if (real < cue.earliest - slack || real > cue.latest + slack) problems += "${run.pattern}: ${cue.story.id} told %.0f s away".format(if (real < cue.earliest) real - cue.earliest else real - cue.latest)
                    told.incrementAndGet()
                    until = t + if (random.nextInt(9) == 0) 3.0 else cue.seconds
                }
                if (ride.asks(now)) ride.onVehicles(lines.getValue(run.pattern.line).mapNotNull { it.seen(t, day) }, now)
                t += 1
            }
            if (ride.state.ended != RideEnd.TERMINUS) problems += "${run.pattern}: ended ${ride.state.ended} at ${ride.state.along?.toInt()} of ${run.pattern.length.toInt()} m"
        }
        println("${runs.size} routes, ${told.get()} stories told of ${planned.get()} planned")
        assertEquals("", problems.take(25).joinToString("\n") + if (problems.size > 25) "\n… ${problems.size}" else "")
        assertTrue(told.get() > planned.get() * 0.85)
    }

    private fun middays(city: City) = city.runs.filter { it.begins in 7 * 3600.0..20 * 3600.0 }.groupBy { it.pattern.id }.values.map { it[it.size / 2] }

    private data class Left(val route: Pattern, val seconds: Double, val end: RideEnd?, val at: Double) {
        /** Whoever gets off near the last stop of all, or walks on to it, has arrived. */
        val fine get() = seconds in 0.0..660.0 && (end == RideEnd.LEFT_VEHICLE || end == RideEnd.TERMINUS && at + WALKS * seconds > route.stopAlong.last() - 600)
    }

    /** They get off somewhere on the way, walk on along the street, and forget about the phone in their pocket. */
    @Test fun whoGetsOffIsNoticed() {
        val city = City(network, day, Random(7))
        val lines = city.runs.groupBy { it.pattern.line }
        for (live in listOf(true, false)) {
            val over = middays(city).filter { it.ends - it.begins > 900 }.parallelStream().map { run ->
                val ride = Ride(run.pattern, library, Language.EN)
                val phone = city.Phone(8.0, Random(run.pattern.id))
                val random = Random(run.pattern.id)
                val middle = run.begins + (run.ends - run.begins) * random.nextDouble(0.4, 0.8)
                // As the doors close.
                val stop = run.pattern.stopAlong.first { it > run.alongAt(middle) }
                val off = generateSequence(middle) { it + 1 }.first { run.alongAt(it) > stop - 1 } + 5
                var until = Double.MAX_VALUE
                var due = run.begins
                var t = run.begins
                while (ride.state.ended == null && t < off + 1200) {
                    val now = City.millis(day, t)
                    if (t >= until) { ride.onSpoken(now); until = Double.MAX_VALUE; due = minOf(due, t + 2) }
                    val fix = phone.fix(t, run.pattern.path.at(if (t < off) run.alongAt(t) else stop + WALKS * (t - off)))
                    if (t >= due) {
                        ride.onFix(fix, now)?.let { until = t + it.seconds }
                        if (ride.asks(now) && live) ride.onVehicles(lines.getValue(run.pattern.line).mapNotNull { it.seen(t - 5, day) }, now)
                        due = t + ride.rest(now, seen = false)
                    }
                    t += 1
                }
                Left(run.pattern, t - off, ride.state.ended, stop)
            }.toList()
            val seconds = over.map { it.seconds }.sorted()
            println("got off ${over.size} vehicles, ${if (live) "with" else "without"} live data: over after ${seconds[seconds.size / 2].toInt()} s, nine in ten after ${seconds[seconds.size * 9 / 10].toInt()} s, all after ${seconds.last().toInt()} s")
            assertEquals("", over.filterNot { it.fine }.joinToString("\n"))
            if (live) assertTrue(seconds.count { it <= 150 } > seconds.size * 0.9, "only ${seconds.count { it <= 150 }} of ${seconds.size} within 150 s")
        }
    }

    /** By the clock on the wall: buses stand at stops and at red lights, and in between they are fast. */
    @Test fun theVoiceKeepsToItsPlaces() {
        val drives = Timing.pretended(network, seed = 3)
        val hits = Timing.measure(network, library, drives).hits
        Timing.report("pretended", hits, drives.size)
        fun share(what: (Timing.Hit) -> Boolean) = hits.count(what).toDouble() / hits.size
        assertEquals("", hits.filter { it.late }.joinToString("\n") { "${it.route}: ${it.cue.story.id} ${-it.metres.toInt()} m after its place" })
        assertTrue(share { it.metres < 0 } < 0.04, "one in ${1 / share { it.metres < 0 }} begins after its place")
        assertTrue(share { it.early } < 0.08, "one in ${1 / share { it.early }} is over well before its place")
        assertTrue(hits.map { it.seconds }.sorted()[hits.size / 2] in 6.0..14.0)
    }

    @Test fun theVehicleIsRecognised() {
        val live = Simulate.recognise(network, 120, live = true, seed = 5)
        val sure = live.count { it.sureAfter != null }
        val wrong = live.count { it.sureAfter != null && !it.right }
        println("live: sure $sure of 120, wrong $wrong")
        assertTrue(sure >= 110, "sure in only $sure of 120")
        assertTrue(wrong <= 4, live.mapNotNull { it.wrong }.joinToString("\n"))
    }

    private companion object {
        /** Metres a second on foot. */
        const val WALKS = 1.35
    }
}
