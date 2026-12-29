package app.tramio.core

import app.tramio.core.Sample.NOON
import app.tramio.core.Sample.library
import app.tramio.core.Sample.story
import app.tramio.core.geo.Point
import app.tramio.core.network.Pattern
import app.tramio.core.ride.Cue
import app.tramio.core.ride.Ride
import app.tramio.core.ride.RideEnd
import app.tramio.core.story.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RideTest {
    private val library = library(story("a", 1000.0, 40.0), story("b", 3000.0, -40.0), story("c", 5000.0, 40.0))

    /** Rides along second by second, telling whatever comes up, and returns when each story began. */
    private class Rider(val ride: Ride, val pattern: Pattern) {
        val began = mutableListOf<Pair<Cue, Double>>()
        var speakingUntil = Double.MAX_VALUE
        var t = 0.0
        fun second(fix: Point? = pattern.path.at(pattern.alongAt(t)), accuracy: Double = 8.0) {
            val now = NOON + (t * 1000).toLong()
            if (t >= speakingUntil) { ride.onSpoken(now); speakingUntil = Double.MAX_VALUE }
            val cue = if (fix != null) ride.onFix(Fix(fix, now, accuracy, 10.0, pattern.path.headingAt(pattern.alongAt(t))), now) else ride.onTick(now)
            if (cue != null) { began += cue to t; speakingUntil = t + cue.seconds }
            t += 1
        }
    }

    private fun rider(pattern: Pattern = Sample.east) = Rider(Ride(pattern, library, Language.PL), pattern)

    @Test fun everyStoryAtItsPlaceAndTheEndAtTheTerminus() {
        val r = rider()
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(listOf("a", "b", "c"), r.began.map { it.first.story.id })
        for ((cue, at) in r.began) assertTrue(at in cue.earliest - 1..cue.latest + 1, "${cue.story.id} at $at")
        assertEquals(RideEnd.TERMINUS, r.ride.state.ended)
        assertEquals(3, r.ride.state.told.size)
    }

    @Test fun aTunnelDoesNotSilenceIt() {
        val r = rider()
        while (r.t < 240) r.second()
        while (r.t < 340) r.second(fix = null)
        assertTrue(r.ride.state.guessing)
        assertTrue(r.began.any { it.first.story.id == "b" }, "the story in the tunnel is told by the timetable")
        while (r.t < 420) r.second()
        assertFalse(r.ride.state.guessing)
    }

    @Test fun oneWildPositionChangesNothing() {
        val r = rider()
        while (r.t < 60) r.second()
        val before = assertNotNull(r.ride.state.along)
        r.second(fix = Point(4000.0, 0.0))
        assertTrue(assertNotNull(r.ride.state.along) < before + 50)
        r.second(fix = Point(600.0, 900.0), accuracy = 400.0)
        assertFalse(r.ride.state.offRoute)
    }

    @Test fun standingStillDoesNotRollBack() {
        val r = rider()
        while (r.t < 100) r.second()
        val at = r.ride.state.along!!
        repeat(30) { i -> r.second(fix = Point(at + if (i % 2 == 0) -12.0 else 9.0, 6.0)) }
        assertTrue(r.ride.state.along!! >= at)
    }

    @Test fun gettingOffEndsTheRide() {
        val r = rider()
        while (r.t < 120) r.second()
        var walked = 0.0
        while (r.ride.state.ended == null && r.t < 600) { walked += 1.4; r.second(fix = Point(1200.0, 80 + walked)) }
        assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
        assertTrue(r.t < 260)
    }

    @Test fun gettingOffIntoAHouseByTheRouteEndsTheRideToo() {
        val r = rider()
        while (r.t < 60) r.second()
        val home = r.pattern.path.at(r.pattern.alongAt(r.t))
        while (r.t < 60 + 25 * 60) r.second(fix = home)
        assertNull(r.ride.state.ended, "a long jam is still a ride")
        while (r.t < 60 + 32 * 60) r.second(fix = home)
        assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
    }

    @Test fun withoutAnyPositionTheRideDoesNotLastForever() {
        val r = rider()
        while (r.t < 32 * 60) r.second(fix = null)
        assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
    }

    @Test fun aDetourIsForgiven() {
        val r = rider()
        while (r.t < 150) r.second()
        while (r.t < 200) r.second(fix = Point(r.t * 10, 300.0))
        assertTrue(r.ride.state.offRoute)
        while (r.t < 420) r.second()
        assertFalse(r.ride.state.offRoute)
        assertTrue(r.began.any { it.first.story.id == "b" })
    }

    @Test fun nothingNewWhileOnHoldAndNothingStaleAfter() {
        val r = rider()
        while (r.began.isEmpty()) r.second()
        r.speakingUntil = Double.MAX_VALUE
        r.ride.pause(true)
        assertFalse(r.ride.outlived())
        while (r.t < 170) r.second()
        assertEquals(1, r.began.size)
        assertTrue(r.ride.outlived(), "the place was passed more than a minute ago")
        r.ride.pause(false)
        r.ride.onSpoken(NOON + 170_000)
        while (r.t < 330) r.second()
        assertEquals("b", r.began.last().first.story.id)
    }

    @Test fun aStoryPickedByHandIsToldAtOnceAndNotAgain() {
        val r = rider()
        while (r.t < 20) r.second()
        assertEquals("c", r.ride.tell("c", NOON + 20_000)?.story?.id)
        assertNull(r.ride.tell("nothing", NOON + 20_000))
        r.speakingUntil = 41.0
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(listOf("a", "b"), r.began.map { it.first.story.id })
    }

    @Test fun aStreetUsedTwiceIsSortedOut() {
        // Out along a street, round a block and back over the same street before going on.
        val p = Sample.pattern(9, "9", "Loop", Point(0.0, 0.0), Point(1500.0, 0.0), Point(1500.0, 300.0), Point(1400.0, 300.0), Point(1400.0, 8.0), Point(100.0, 8.0), Point(100.0, 3000.0))
        val r = Rider(Ride(p, library(story("end", 60.0, 2000.0)), Language.PL), p)
        // The first position is off by a few metres, onto the way back.
        r.second(fix = Point(120.0, 9.0))
        r.t = 12.0
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(RideEnd.TERMINUS, r.ride.state.ended)
        assertEquals(listOf("end"), r.began.map { it.first.story.id })
    }

    @Test fun boardingHalfWay() {
        val r = rider()
        r.t = 250.0
        while (r.t < 400) r.second()
        assertEquals(listOf("b"), r.began.map { it.first.story.id })
    }
}
