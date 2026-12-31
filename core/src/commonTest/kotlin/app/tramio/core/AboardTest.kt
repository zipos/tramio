package app.tramio.core

import app.tramio.core.Sample.NOON
import app.tramio.core.Sample.library
import app.tramio.core.Sample.story
import app.tramio.core.geo.Point
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Pattern
import app.tramio.core.ride.Ride
import app.tramio.core.ride.RideEnd
import app.tramio.core.story.Language
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Getting off ends the ride by itself, and nothing else does. */
class AboardTest {
    /** Reports say where a vehicle was every 12 seconds, and come five seconds late. */
    private class Bus(val id: String, val line: String = "1", val clock: Double = 0.0, val at: (Double) -> Point) {
        fun report(t: Double): Vehicle {
            val then = t - 5 - (t - 5).mod(12.0)
            return Vehicle(id, line, Sample.east.mode, "East", at(then), null, NOON + ((then + clock) * 1000).toLong(), 0, emptyList(), id)
        }
    }

    /** A phone that is at [at] in second t, among [buses], or without a network. [pocket]: with positions only as needed. */
    private class Rider(val buses: List<Bus>?, known: String? = null, val pattern: Pattern = Sample.east, val pocket: Boolean = false, stories: Boolean = false, driven: Boolean = false, val answers: (Double) -> Boolean = { true }) {
        val ride = Ride(pattern, if (stories) library(story("a", 1000.0, 40.0), story("b", 3000.0, -40.0)) else library(), Language.EN, vehicle = buses?.find { it.id == known }?.report(0.0), driven = driven)
        var t = 0.0
        val asked = mutableListOf<Double>()
        val began = mutableListOf<String>()
        private var due = 0.0
        val now get() = NOON + (t * 1000).toLong()

        /** Until second [until] or the end of the ride. */
        fun go(until: Double, accuracy: Double = 8.0, at: (Double) -> Point?): Rider {
            while (t < until && ride.state.ended == null) {
                val here = at(t)
                val before = at(t - 1)
                if (here == null) ride.onTick(now)?.let { began += it.story.id; ride.onSpoken(now) }
                else if (t >= due) {
                    val speed = before?.distanceTo(here) ?: 0.0
                    ride.onFix(Fix(here, now, accuracy, speed, if (speed > 0.5) before!!.headingTo(here) else null), now)?.let { began += it.story.id; ride.onSpoken(now) }
                    if (pocket) due = t + ride.rest(now, seen = false)
                }
                if (ride.asks(now)) { asked += t; buses?.takeIf { answers(t) }?.let { all -> ride.onVehicles(all.map { it.report(t) }, now) } }
                t += 1
            }
            return this
        }
        val ended get() = ride.state.ended
    }

    /** From the first stop at ten metres a second, with half a minute at the stop where they get off. */
    private fun drive(t: Double) = Point(10 * minOf(t, OFF) + 10 * maxOf(0.0, t - OFF - 30), 0.0)
    private val ours = Bus("ours", at = ::drive)
    private fun walk(t: Double, dx: Double, dy: Double) = Point(10 * OFF + dx * 1.35 * (t - OFF), dy * 1.35 * (t - OFF))

    /** With a network, however the line was picked and however often positions come. */
    private fun everybody(vararg buses: Bus) = listOf(null, "ours").flatMap { known -> listOf(false, true).map { Rider(buses.toList(), known, pocket = it) } }

    private fun assertOff(r: Rider, within: Double, what: String) {
        assertEquals(RideEnd.LEFT_VEHICLE, r.ended, what)
        assertTrue(r.t - OFF in 30.0..within, "$what: over after ${r.t - OFF} s")
    }

    @Test fun whoWalksOnAlongTheRouteHasGotOff() {
        for (r in everybody(ours)) assertOff(r.go(OFF, at = ::drive).go(900.0) { walk(it, 1.0, 0.0) }, 150.0, "along")
        for (r in everybody(ours)) assertOff(r.go(OFF, at = ::drive).go(900.0) { walk(it, -1.0, 0.0) }, 150.0, "back")
    }

    @Test fun withoutANetworkItTakesTenMinutes() {
        for (pocket in listOf(false, true)) for (way in listOf(1.0, -1.0, 0.0)) {
            val r = Rider(null, pocket = pocket).go(OFF, at = ::drive).go(2000.0) { walk(it, way, 0.0) }
            assertOff(r, 630.0, "$way")
            assertTrue(r.t - OFF > 590, "$way: over after ${r.t - OFF} s")
        }
    }

    @Test fun intoAHouseByTheStop() {
        fun house(t: Double) = Point(10 * OFF + 15, 25.0 + (t * 7).mod(20.0))
        for (r in everybody(ours)) assertOff(r.go(OFF, at = ::drive).go(900.0, accuracy = 45.0) { house(it) }, 150.0, "house")
    }

    /** Positions stop on the stairs. The bus drives on, and the ride does not drive on with it. */
    @Test fun downToTheMetro() {
        val r = Rider(listOf(ours), stories = true).go(OFF, at = ::drive).go(OFF + 25) { walk(it, 1.0, 0.0) }
        val told = r.began.toList()
        val along = assertNotNull(r.ride.state.along)
        r.go(2000.0) { null }
        assertEquals(along, r.ride.state.along)
        assertEquals(told, r.began)
        assertOff(r, 640.0, "metro")
    }

    /** One stop on by foot, and then with another line on the same street, which later turns off. */
    @Test fun changedToAnotherTram() {
        val other = { t: Double -> (10 * (t - OFF - 40)).let { if (it < 0) Point(10 * OFF, 0.0) else if (it < 600) Point(10 * OFF + it, 0.0) else Point(10 * OFF + 600, it - 600) } }
        for (r in everybody(ours, Bus("other", line = "2", at = other))) {
            r.go(OFF, at = ::drive).go(900.0, at = other)
            assertEquals(RideEnd.LEFT_VEHICLE, r.ended)
            assertTrue(r.t < OFF + 40 + 60 + 100, "over ${r.t - OFF - 100} s after the turning")
        }
    }

    /** Off, and straight back on the line in the other direction: nobody may take that for a ride picked the wrong way round. */
    @Test fun onTheWayBackTheVehicleIsElsewhere() {
        for (r in everybody(ours)) {
            r.go(OFF, at = ::drive)
            assertFalse(r.ride.elsewhere)
            r.go(OFF + 20) { walk(it, 0.0, 1.0) }.go(OFF + 45) { Point(10 * OFF - 10 * (it - OFF - 20), 0.0) }
            assertNull(r.ended)
            assertTrue(r.ride.state.offRoute)
            assertTrue(r.ride.elsewhere)
        }
        // Picked the wrong way round, no vehicle is known yet, and it may turn.
        val wrong = Rider(listOf(ours), pattern = Sample.west).go(40.0) { drive(it) }
        assertTrue(wrong.ride.state.offRoute)
        assertFalse(wrong.ride.elsewhere)
    }

    @Test fun aLongJamBesideOurVehicleIsStillTheRide() {
        // It creeps, a few metres a minute.
        val jam = { t: Double -> if (t < OFF) drive(t) else if (t < OFF + JAM) Point(10 * OFF + (t - OFF) * 0.1, 0.0) else Point(10 * OFF + JAM * 0.1 + 10 * (t - OFF - JAM), 0.0) }
        for (r in everybody(Bus("ours", at = jam))) {
            r.go(OFF + JAM + 40, at = jam)
            assertNull(r.ended)
            assertTrue(r.asked.size < 45, "${r.asked.size} requests in 25 minutes of standing")
        }
    }

    @Test fun nothingEndsBeforeItHasDriven() {
        for (r in everybody(Bus("ours") { Point(-900.0, 0.0) })) {
            r.go(15 * 60.0) { Point(-20.0 + it.mod(7.0), 5.0) }
            assertNull(r.ended)
            assertEquals(emptyList(), r.asked, "nobody asks while they wait")
            assertFalse(r.ride.state.waiting, "they are at the stop")
        }
    }

    /** By metro, on a tram out of a side street, at a run, or just with a first position that is a street off. */
    @Test fun howeverTheyComeToTheStopTheRideWaitsForItsVehicle() {
        val bus = { t: Double -> Point((10 * (t - 900)).coerceAtLeast(-900.0), 0.0) }
        val ways = mapOf<String, (Double) -> Point?>(
            "metro" to { t -> if (t < 30) Point(-300.0, 4000.0) else if (t < 100) null else Point(0.0, maxOf(0.0, 80 - 1.3 * (t - 100))) },
            "metro, up beside the route" to { t -> if (t < 30) Point(300.0, 4000.0) else if (t < 100) null else Point(0.0, maxOf(0.0, 250 - 1.3 * (t - 100))) },
            "tram" to { t -> Point(0.0, maxOf(0.0, 1500 - 9 * t)) },
            "run" to { t -> Point(maxOf(0.0, 180 - 4.0 * t), 5.0) },
        )
        for (known in listOf(null, "ours")) for (pocket in listOf(false, true)) for ((name, way) in ways) for (net in listOf(true, false)) {
            val r = Rider(listOf(Bus("ours", at = bus)).takeIf { net }, known, pocket = pocket)
            r.go(900.0, at = way)
            assertNull(r.ended, "$name: over at ${r.t}")
            r.go(1100.0, at = bus)
            assertNull(r.ended, name)
            if (net) assertEquals("ours", r.ride.vehicle?.id, name)
        }
        for (pocket in listOf(false, true)) {
            val r = Rider(null, pocket = pocket).go(40.0, accuracy = 30.0) { Point(100.0, 90.0) }.go(900.0) { Point(0.0, 0.0) }
            assertNull(r.ended, "vague: over at ${r.t}")
        }
    }

    /** Nobody has answered for the first minutes. That says nothing about which vehicle is theirs, and they ask on. */
    @Test fun aRequestWithoutAnAnswerIsNoSearch() {
        val r = Rider(listOf(ours), answers = { it > 220 }).go(OFF, at = ::drive)
        assertEquals("ours", r.ride.vehicle?.id)
        assertOff(r.go(900.0) { walk(it, 1.0, 0.0) }, 150.0, "late answers")
        // But not for ever: whoever searches wants more positions.
        val alone = Rider(listOf(ours), answers = { false }).go(560.0) { Point(10 * it, 0.0) }
        assertEquals(10, alone.asked.size)
    }

    @Test fun besideTheRouteTheyWaitForTheRideUntilItHasDriven() {
        // On the way a position goes astray, which is no drive.
        val walk = { t: Double -> if (t == 100.0) Point(-300.0, 500.0) else Point(0.0, maxOf(0.0, 400.0 - 1.3 * t)) }
        val r = Rider(null).go(240.0, at = walk)
        assertTrue(r.ride.state.waiting && r.ride.state.offRoute)
        r.go(420.0) { if (it < 340) walk(it) else Point(10 * (it - 340), 0.0) }
        assertFalse(r.ride.state.waiting || r.ride.state.offRoute)
        r.go(450.0) { Point(800.0, 400.0) }
        assertTrue(r.ride.state.offRoute && !r.ride.state.waiting)
    }

    /** The one behind comes to the stop, stands there and leaves. It does not matter which of the two was theirs. */
    @Test fun twoOfOneLineNoseToTail() {
        val behind = Bus("behind") { drive(it - 9) }
        val before = Bus("before") { drive(it + 9) }
        for (other in listOf(behind, before)) {
            for (r in everybody(ours, other)) assertOff(r.go(OFF, at = ::drive).go(900.0) { walk(it, 0.0, 0.0) }, 150.0, other.id)
            // Theirs stands at a light for minutes, and the other one is through already, or not there yet.
            val light = { t: Double -> if (t < 250) drive(t) else if (t < 550) drive(250.0) else drive(t - 300) }
            for (r in everybody(Bus("ours", at = light), Bus(other.id) { t -> if (other === behind) drive(minOf(t - 9, 230.0)) else drive(t + 9) })) {
                r.go(540.0, at = light)
                assertNull(r.ended, "${other.id}: over at ${r.t}")
            }
        }
    }

    @Test fun clocksThatDifferMakeNoDifference() {
        for (clock in listOf(-12.0, 12.0)) {
            for (r in everybody(Bus("ours", clock = clock, at = ::drive))) assertOff(r.go(OFF, at = ::drive).go(900.0) { walk(it, 1.0, 0.0) }, 170.0, "clock $clock")
            val stops = { t: Double -> Point(10 * (t - (t / 160).toInt() * 80 - (t.mod(160.0) - 80).coerceAtLeast(0.0)), 0.0) }
            for (r in everybody(Bus("ours", clock = clock, at = stops))) {
                r.go(1100.0, at = stops)
                assertNull(r.ended, "clock $clock: over at ${r.t}")
            }
        }
    }

    /** Diverted, and then stuck: only the vehicle beside them says that it is not over. */
    @Test fun aDetourInAJamIsStillTheRide() {
        val detour = { t: Double -> if (t < 200) drive(t) else if (t < 230) Point(2000.0, 10 * (t - 200)) else if (t < 530) Point(2000.0, 300.0) else Point(2000 + 10 * (t - 530), 300.0) }
        for (r in everybody(Bus("ours", at = detour))) {
            r.go(600.0, at = detour)
            assertNull(r.ended, "over at ${r.t}")
            assertTrue(r.ride.state.offRoute)
            assertFalse(r.ride.elsewhere)
        }
        assertEquals(RideEnd.LEFT_VEHICLE, Rider(null).go(600.0, at = detour).ended)
    }

    @Test fun aNormalRideAsksSeldom() {
        // It stands for 25 seconds at every second stop.
        val normal = { t: Double -> Point(10 * (t - (t / 125).toInt() * 25 - (t.mod(125.0) - 100).coerceAtLeast(0.0)), 0.0) }
        val r = Rider(listOf(Bus("ours", at = normal))).go(700.0, at = normal)
        assertTrue(r.asked.size in 1..3, "${r.asked}")
        assertEquals("ours", r.ride.vehicle?.id)
        // And if nobody answers, it gives up.
        val alone = Rider(emptyList()).go(700.0, at = normal)
        assertEquals(6, alone.asked.size)
        alone.asked.zipWithNext { a, b -> assertTrue(b - a >= 30) }
        assertNull(alone.ride.vehicle)
    }

    @Test fun whileInDoubtItAsksEveryFifteenSecondsAndThenOnceAMinute() {
        val jam = { t: Double -> drive(minOf(t, OFF)) }
        val r = Rider(listOf(Bus("ours", at = jam))).go(OFF + 900, at = jam)
        val doubted = r.asked.filter { it > OFF }
        assertTrue(abs(doubted.first() - OFF - 60) < 10, "$doubted")
        doubted.zipWithNext { a, b -> assertEquals(if (b - OFF < 240) 15.0 else 60.0, b - a, 5.0) }
    }

    /** They are on it and say so: then the vehicle that has left was another one. */
    @Test fun goneOnWithItForgetsTheVehicleThatHasLeft() {
        val r = Rider(listOf(ours)).go(OFF, at = ::drive).go(900.0) { drive(OFF) }
        assertEquals(RideEnd.LEFT_VEHICLE, r.ended)
        assertTrue(r.ride.elsewhere)
        r.ride.goOn(r.now)
        assertNull(r.ride.vehicle)
        val since = r.t
        r.go(since + 120) { drive(OFF) }.go(since + 200) { Point(10 * OFF + 10 * (it - since - 120), 0.0) }
        assertNull(r.ended)
    }

    /** They said they were still aboard, and get off at the next stop: that is a ride like any other. */
    @Test fun goneOnWithAfterAJamItEndsAgain() {
        for (pocket in listOf(false, true)) {
            val r = Rider(null, pocket = pocket).go(2000.0) { drive(minOf(it, OFF)) }
            assertEquals(RideEnd.LEFT_VEHICLE, r.ended)
            r.ride.goOn(r.now)
            val since = r.t
            val on = { t: Double -> Point(10 * OFF + 10 * (t - since).coerceIn(0.0, 15.0), 0.0) }
            r.go(since + 60, at = on).go(since + 1500) { t -> on(t).let { Point(it.x, 1.35 * (t - since - 60)) } }
            assertEquals(RideEnd.LEFT_VEHICLE, r.ended)
            assertTrue(r.t - since < 760, "over after ${r.t - since} s")
        }
    }

    /** The app had seen for a while which line it was. So it need not see that again, on a detour or a minute before they get off. */
    @Test fun whoeverIsKnownToBeAboardNeedNotDriveAnyFarther() {
        for (pocket in listOf(false, true)) {
            fun rider() = Rider(null, pocket = pocket, driven = true).also { it.t = OFF - 60 }
            val r = rider().go(OFF, at = ::drive).go(2000.0) { walk(it, 0.0, 1.0) }
            assertEquals(RideEnd.LEFT_VEHICLE, r.ended)
            assertTrue(r.t - OFF < 630, "over after ${r.t - OFF} s")
            val detour = rider().go(OFF - 20) { drive(it).let { at -> Point(at.x, 300.0) } }
            assertTrue(detour.ride.state.offRoute && !detour.ride.state.waiting)
        }
    }

    /** Two stops with another line on the same street, and then a long wait: the city shows that theirs is not here yet. */
    @Test fun broughtByAnotherLineTheyWaitForTheirs() {
        val way = { t: Double -> Point(10 * minOf(t, 120.0), 0.0) }
        for (pocket in listOf(false, true)) {
            val r = Rider(listOf(Bus("ours") { Point(-2500.0, 0.0) }), pocket = pocket).go(120.0 + 14 * 60, at = way)
            assertNull(r.ended, "over at ${r.t}")
        }
    }

    /** Between tall houses no position is good, but nobody walks a kilometre in two minutes. */
    @Test fun vaguePositionsAreNoReasonToEndIt() {
        val r = Rider(null).go(700.0, accuracy = 60.0) { Point(6.0 * it + (it * 13).mod(50.0) - 25, 0.0) }
        assertNull(r.ended, "over at ${r.t}")
    }

    private companion object {
        /** The second in which they get off, at a stop. */
        const val OFF = 300.0
        const val JAM = 25 * 60.0
    }
}
