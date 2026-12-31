package app.tramio.core

import app.tramio.core.Sample.NOON
import app.tramio.core.Sample.library
import app.tramio.core.Sample.story
import app.tramio.core.geo.Point
import app.tramio.core.ride.Ride
import app.tramio.core.ride.RideEnd
import app.tramio.core.story.Language
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** In a pocket a ride gets by with few positions, and nobody hears the difference. */
class RestTest {
    /** Asks for a position only when the ride wants one, and gets it [late] seconds later after a long rest. Nothing happens in between. */
    private class Pocket(val late: Int = 0, val seen: Boolean = false, val at: (Double) -> Point?) {
        val ride = Ride(Sample.east, library(story("a", 1000.0, 40.0), story("b", 3500.0, -40.0), story("c", 5000.0, 40.0)), Language.PL)
        val began = mutableMapOf<String, Double>()
        val rests = mutableListOf<Int>()
        var positions = 0
        var t = 0.0
        private var due = 0.0
        private var spoken = Double.MAX_VALUE
        val now get() = NOON + (t * 1000).toLong()
        val state get() = ride.state

        fun rest() = ride.rest(now, seen).also { rests += it }

        fun go(until: Double): Pocket {
            while (t < until && state.ended == null) {
                if (t >= spoken) { ride.onSpoken(now); spoken = Double.MAX_VALUE; due = minOf(due, t + maxOf(2, rest())) }
                val here = at(t)
                if (t >= due && here != null) {
                    val speed = at(t - 1)?.distanceTo(here) ?: 0.0
                    ride.onFix(Fix(here, now, 8.0, speed, if (speed > 1) at(t - 1)!!.headingTo(here) else null), now)?.let { began[it.story.id] = here.x; spoken = t + it.seconds }
                    positions++
                    if (ride.asks(now)) ride.onVehicles(emptyList(), now)
                    assertFalse(state.guessing && !state.offRoute, "in second $t")
                    due = t + rest().let { if (it >= 10) it + late else it }
                } else if (t >= due) due = t + rest()
                t += 1
            }
            return this
        }
    }

    private val normal = { t: Double -> Point((10 * t).coerceIn(0.0, 6000.0), 0.0) }

    @Test fun everyStoryStillBeginsAtItsPlace() {
        for (pace in listOf(7.0, 10.0, 14.0)) for (late in listOf(0, 15)) {
            val drive = { t: Double -> Point((pace * t).coerceIn(0.0, 6000.0), 0.0) }
            val every = Pocket(seen = true, at = drive).go(1000.0)
            val some = Pocket(late, at = drive).go(1000.0)
            assertEquals(setOf("a", "b", "c"), some.began.keys, "at $pace m/s")
            for ((id, x) in some.began) assertEquals(every.began.getValue(id), x, 2.5 * pace, "$id at $pace m/s")
            assertEquals(RideEnd.TERMINUS, some.state.ended)
            assertTrue(some.positions < every.positions * 0.55, "${some.positions} instead of ${every.positions}")
        }
    }

    /** The voice of the first story is through at about 1150 m, and the next one comes at 3400 m. */
    @Test fun farFromAnyStoryItRestsForTwentySeconds() {
        val r = Pocket(at = normal).go(150.0)
        assertTrue(r.rests.none { it in 2..4 }, "${r.rests}")
        r.rests.clear()
        r.go(280.0)
        assertTrue(r.rests.all { it in 10..20 }, "${r.rests}")
        r.rests.clear()
        r.go(330.0)
        assertTrue(r.rests.last() == 1 && r.rests.count { it == 1 } < 40, "${r.rests}")
    }

    @Test fun atARedLightWithAStoryDueItSlowsDownAfterAWhile() {
        val r = Pocket { Point(minOf(10 * it, 3300.0), 0.0) }.go(332.0)
        r.rests.clear()
        r.go(350.0)
        assertTrue(r.rests.all { it == 1 }, "${r.rests}")
        r.rests.clear()
        r.go(500.0)
        assertTrue(r.rests.drop(10).all { it == 5 }, "${r.rests}")
    }

    @Test fun onTheScreenItIsEverySecondAndLessWhileItStands() {
        val r = Pocket(seen = true) { Point(minOf(10 * it, 2000.0), 0.0) }.go(205.0)
        assertTrue(r.rests.all { it == 1 })
        r.rests.clear()
        r.go(260.0)
        assertTrue(r.rests.takeLast(10).all { it == 3 }, "${r.rests}")
    }

    @Test fun onHoldOrWithNothingLeftItStillNoticesTheEnd() {
        val r = Pocket(at = normal).go(300.0)
        r.ride.pause(true, r.now)
        assertTrue(r.ride.rest(r.now, seen = false) in 10..20)
        r.ride.pause(false, r.now)
        r.go(560.0)
        assertEquals(emptyList(), r.state.upcoming)
        assertTrue(r.rests.last() in 10..20)
        assertEquals(RideEnd.TERMINUS, r.go(700.0).state.ended)
    }

    @Test fun goneOnWithItWantsToKnowAtOnceWhereItIs() {
        val r = Pocket(at = normal).go(200.0)
        r.ride.stop(r.now)
        r.ride.goOn(r.now + 300_000)
        assertEquals(1, r.ride.rest(r.now + 300_000, seen = false))
    }

    @Test fun besideTheRouteItLooksOftenAtFirst() {
        val r = Pocket { Point(10 * it, if (it < 150) 0.0 else 300.0) }.go(180.0)
        r.rests.clear()
        r.go(270.0)
        assertTrue(r.rests.all { it == 5 }, "${r.rests}")
        r.go(320.0)
        r.rests.clear()
        r.go(400.0)
        assertTrue(r.rests.all { it == 15 }, "${r.rests}")
    }

    @Test fun withoutPositionsItSearchesOnlyNowAndThen() {
        val r = Pocket { if (it < 200) normal(it) else null }.go(400.0)
        assertEquals(30, r.rests.last())
        assertTrue(r.state.ended == null)
        // Nor does it search every second for the first one.
        assertEquals(30, Pocket { null }.go(120.0).rests.last())
    }

    /** Half a minute without a position is nothing unusual then, and nothing moves on and jumps back. */
    @Test fun aLongRestIsNoTunnel() {
        val r = Pocket(at = normal).go(240.0)
        assertTrue(r.ride.rest(r.now, seen = false) >= 10)
        val along = r.state.along
        val from = r.now
        for (s in 1..25) {
            r.ride.onTick(from + s * 1000)
            assertFalse(r.state.guessing, "after $s s")
            assertEquals(along, r.state.along)
        }
        for (s in 26..60) r.ride.onTick(from + s * 1000)
        assertTrue(r.state.guessing, "a minute is one")
        // The screen comes on: the first position takes a moment.
        val other = Pocket(at = normal).go(216.0)
        other.ride.rest(other.now, seen = true)
        other.ride.onTick(other.now + 3000)
        assertFalse(other.state.guessing)
    }
}
