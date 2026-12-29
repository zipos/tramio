package app.tramio.tools

import app.tramio.core.WarsawTime
import app.tramio.core.ride.Programme
import app.tramio.core.ride.Ride
import app.tramio.core.ride.RideEnd
import app.tramio.core.story.Language
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AllRidesTest {
    private val content = File(System.getProperty("content"))
    private val network = loadNetwork(File(content, "network.bin"))
    private val library = Library.read(File(content, "stories"))
    private val day = network.days.keys.min() + 1

    /**
     * One run of every route in the city that has stories, late and uneven, with drifting GPS, a
     * tunnel without any, and a rider who skips. Nothing may be told twice, over another story, or
     * where it makes no sense.
     */
    @Test fun everyRouteCanBeRidden() {
        val city = City(network, day, Random(11))
        val runs = city.runs.filter { it.begins in 7 * 3600.0..20 * 3600.0 }.groupBy { it.pattern.id }.values.map { it[it.size / 2] }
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
            val phone = city.Phone(8.0)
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
                    val slack = if (t in gap - 5..gap + 75) 90 else 25
                    if (real < cue.earliest - slack || real > cue.latest + slack) problems += "${run.pattern}: ${cue.story.id} told %.0f s away".format(if (real < cue.earliest) real - cue.earliest else real - cue.latest)
                    told.incrementAndGet()
                    until = t + if (random.nextInt(9) == 0) 3.0 else cue.seconds
                }
                t += 1
            }
            if (ride.state.ended != RideEnd.TERMINUS) problems += "${run.pattern}: ended ${ride.state.ended} at ${ride.state.along?.toInt()} of ${run.pattern.length.toInt()} m"
        }
        println("${runs.size} routes, ${told.get()} stories told of ${planned.get()} planned")
        assertEquals("", problems.take(25).joinToString("\n") + if (problems.size > 25) "\n… ${problems.size}" else "")
        assertTrue(told.get() > planned.get() * 0.85)
    }

    @Test fun theVehicleIsRecognised() {
        val live = Simulate.recognise(network, 120, live = true, seed = 5)
        val sure = live.count { it.sureAfter != null }
        val wrong = live.count { it.sureAfter != null && !it.right }
        println("live: sure $sure of 120, wrong $wrong")
        assertTrue(sure >= 110, "sure in only $sure of 120")
        assertTrue(wrong <= 4, live.mapNotNull { it.wrong }.joinToString("\n"))
    }
}
