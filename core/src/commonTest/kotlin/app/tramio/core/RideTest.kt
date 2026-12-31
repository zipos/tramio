package app.tramio.core

import app.tramio.core.Sample.NOON
import app.tramio.core.Sample.library
import app.tramio.core.Sample.story
import app.tramio.core.geo.Point
import app.tramio.core.network.Pattern
import app.tramio.core.ride.Amount
import app.tramio.core.ride.Cue
import app.tramio.core.ride.Ride
import app.tramio.core.ride.RideEnd
import app.tramio.core.ride.Taste
import app.tramio.core.story.Language
import app.tramio.core.story.Story
import app.tramio.core.story.Topic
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
        fun second(fix: Point? = pattern.path.at(pattern.alongAt(t)), accuracy: Double = 8.0, speed: Double = 10.0, heading: Double? = pattern.path.headingAt(pattern.alongAt(t))) {
            val now = NOON + (t * 1000).toLong()
            if (t >= speakingUntil) { ride.onSpoken(now); speakingUntil = Double.MAX_VALUE }
            val cue = if (fix != null) ride.onFix(Fix(fix, now, accuracy, speed, heading), now) else ride.onTick(now)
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

    /** In front of a red light for a minute and a half. What the phone reports meanwhile is no way driven, and nothing to draw anew. */
    @Test fun atARedLightNothingMoves() {
        val r = rider()
        while (r.t < 100) r.second()
        val at = r.pattern.alongAt(r.t)
        repeat(8) { r.second(fix = Point(at, 3.0), speed = 0.0, heading = null) }
        val before = r.ride.state
        assertTrue(before.stands)
        repeat(90) { i ->
            r.second(fix = Point(at + (i * 7).mod(23) - 11, (i * 5).mod(13) - 6.0), speed = (i % 5) * 0.2, heading = null)
            assertTrue(r.ride.state.stands)
            assertEquals(before.along, r.ride.state.along)
        }
        repeat(4) { i -> r.second(fix = Point(at + 4 * i, 3.0), speed = 4.0) }
        assertFalse(r.ride.state.stands)
    }

    /** The stop is in front of a tunnel. It has pulled away, and then there are no positions any more. */
    @Test fun intoATunnelStraightFromTheStop() {
        val r = rider()
        while (r.t < 230) r.second()
        repeat(40) { r.second(fix = Point(2500.0, 0.0), speed = 0.0, heading = null) }
        repeat(5) { i -> r.second(fix = Point(2500.0 + i * i / 2.0, 0.0), speed = i.toDouble()) }
        while (r.t < 360) r.second(fix = null)
        assertTrue(r.ride.state.guessing)
        assertTrue(assertNotNull(r.ride.state.along) > 3000)
        assertTrue(r.began.any { it.first.story.id == "b" })
    }

    /** Nobody may promise "in 3 min" what cannot be told, and what can be told moves up. */
    @Test fun whatHasNoRecordingIsCountedAndNotPromised() {
        val here = mutableSetOf("a", "c")
        val ride = Ride(Sample.east, library, Language.PL, ready = { it.id in here })
        assertEquals(listOf("a", "c"), ride.state.upcoming.map { it.story.id })
        assertEquals(1, ride.state.missing)
        val r = Rider(ride, Sample.east)
        while (r.t < 200) r.second()
        assertEquals(listOf("c"), ride.state.upcoming.map { it.story.id })
        assertEquals(1, ride.state.missing)
        here += "b"
        r.second()
        assertEquals(listOf("b", "c"), ride.state.upcoming.map { it.story.id })
        assertEquals(0, ride.state.missing)
        here.clear()
        while (r.t < 280) r.second()
        assertEquals(emptyList(), ride.state.upcoming)
        assertEquals(2, ride.state.missing)
        while (ride.state.ended == null && r.t < 900) r.second()
        assertEquals(listOf("a"), r.began.map { it.first.story.id })
        assertEquals(0, ride.state.missing, "what is behind is not missing any more")
    }

    @Test fun gettingOffEndsTheRide() {
        val r = rider()
        while (r.t < 120) r.second()
        var walked = 0.0
        while (r.ride.state.ended == null && r.t < 600) { walked += 1.4; r.second(fix = Point(1200.0, 80 + walked), speed = 1.4) }
        assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
        assertTrue(r.t < 260)
    }

    @Test fun gettingOffIntoAHouseByTheRouteEndsTheRideToo() {
        val r = rider()
        while (r.t < 60) r.second()
        val home = r.pattern.path.at(r.pattern.alongAt(r.t))
        while (r.t < 60 + 9 * 60) r.second(fix = home, speed = 0.0, heading = null)
        assertNull(r.ride.state.ended, "a long red light is still a ride")
        while (r.t < 60 + 11 * 60) r.second(fix = home, speed = 0.0, heading = null)
        assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
    }

    @Test fun positionsThatComeOnlyNowAndThenEndItAsWell() {
        // Indoors a position comes every 20 seconds, and in between the timetable guesses on.
        val r = rider()
        while (r.t < 60) r.second()
        val home = r.pattern.path.at(r.pattern.alongAt(r.t))
        while (r.t < 60 + 11 * 60) r.second(fix = home.takeIf { r.t.toInt() % 20 == 0 }, speed = 0.0, heading = null)
        assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
    }

    @Test fun aLongDetourIsStillTheRide() {
        val r = rider()
        while (r.t < 130) r.second()
        while (r.t < 330) r.second(fix = r.pattern.path.at(r.pattern.alongAt(r.t)).let { Point(it.x, it.y + 220) }, speed = 8.0)
        assertNull(r.ride.state.ended)
        assertTrue(r.ride.state.offRoute)
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(RideEnd.TERMINUS, r.ride.state.ended)
        assertEquals("c", r.began.last().first.story.id)
    }

    @Test fun aBadPositionBeforeATunnelIsNotTheEnd() {
        val r = rider()
        while (r.t < 200) r.second()
        r.second(fix = r.pattern.path.at(r.pattern.alongAt(r.t)).let { Point(it.x, it.y + 120) }, accuracy = 40.0)
        while (r.t < 320) r.second(fix = null)
        assertNull(r.ride.state.ended)
        assertTrue(r.ride.state.guessing)
        while (r.t < 420) r.second()
        assertFalse(r.ride.state.offRoute)
        assertTrue(r.began.any { it.first.story.id == "b" })
    }

    @Test fun badPositionsAtBothEndsOfATunnelAreNotTheEnd() {
        val r = rider()
        while (r.t < 200) r.second()
        fun bad() = r.second(fix = r.pattern.path.at(r.pattern.alongAt(r.t)).let { Point(it.x, it.y + 120) }, accuracy = 40.0, speed = 0.0, heading = null)
        bad()
        while (r.t < 320) r.second(fix = null)
        bad()
        assertNull(r.ride.state.ended)
        while (r.t < 420) r.second()
        assertNull(r.ride.state.ended)
        assertFalse(r.ride.state.offRoute)
    }

    @Test fun waitingWhereTheRouteTurnsBackIsStillTheRide() {
        // Down a side street to a stop and back, 12 m apart, with the direction the phone reports while braking.
        val spur = Sample.pattern(9, "9", "Spur", Point(0.0, 0.0), Point(2000.0, 0.0), Point(2000.0, 600.0), Point(2012.0, 600.0), Point(2012.0, 0.0), Point(5000.0, 0.0))
        for (short in 0..60 step 5) {
            val r = rider(spur)
            val tip = 2600.0 - short
            while (spur.alongAt(r.t) < tip) r.second()
            // Braking, the position slides over to the leg that runs back.
            r.second(fix = Point(2011.0, tip - 2000), speed = 3.0, heading = 0.0)
            repeat(150) { i -> r.second(fix = Point(2006.0 + i % 3 * 4, tip - 2000 + i % 5), speed = 0.0, heading = null) }
            assertNull(r.ride.state.ended, "$short m before the end of the street")
            assertFalse(r.ride.state.offRoute, "$short m before the end of the street")
        }
    }

    @Test fun begunAtHomeItWaitsForTheVehicle() {
        val r = rider()
        repeat(200) { i -> r.second(fix = Point(0.0, 420.0 - 2 * i), speed = 1.4, heading = null) }
        assertNull(r.ride.state.ended)
        r.t = 0.0
        val late = Rider(r.ride, r.pattern).apply { t = 0.0 }
        var s = 210
        while (late.ride.state.ended == null && s < 1000) {
            val time = s - 210.0
            val at = late.pattern.path.at(late.pattern.alongAt(time))
            val cue = late.ride.onFix(Fix(at, NOON + s * 1000L, 8.0, 10.0, late.pattern.path.headingAt(late.pattern.alongAt(time))), NOON + s * 1000L)
            if (cue != null) { late.began += cue to time; late.speakingUntil = time + cue.seconds }
            if (time >= late.speakingUntil) { late.ride.onSpoken(NOON + s * 1000L); late.speakingUntil = Double.MAX_VALUE }
            s++
        }
        assertEquals(listOf("a", "b", "c"), late.began.map { it.first.story.id })
        assertEquals(RideEnd.TERMINUS, late.ride.state.ended)
    }

    @Test fun theWrongDirectionIsNoticedAndNotTold() {
        val r = rider()
        val length = r.pattern.length
        // Standing at the stop, then off the other way.
        repeat(20) { r.second(fix = r.pattern.path.at(length - 400), speed = 0.0, heading = null) }
        var along = length - 400
        repeat(300) { i ->
            val stop = i % 60 > 45
            if (!stop) along -= 10
            r.second(fix = r.pattern.path.at(along), speed = if (stop) 0.0 else 10.0, heading = if (stop) null else (r.pattern.path.headingAt(along) + 180) % 360)
        }
        assertEquals(emptyList(), r.began.map { it.first.story.id })
        assertTrue(r.ride.state.offRoute)
    }

    @Test fun aClockThatIsNeverOnTheSecondMissesNothing() {
        for (phase in 1..9) {
            val ride = Ride(Sample.east, library, Language.PL)
            val told = mutableListOf<String>()
            var until = Long.MAX_VALUE
            var now = NOON
            while (ride.state.ended == null && now < NOON + 900_000) {
                val s = (now - NOON) / 1000.0 + phase / 10.0
                if (now >= until) { ride.onSpoken(now); until = Long.MAX_VALUE }
                val along = Sample.east.alongAt(s)
                ride.onFix(Fix(Sample.east.path.at(along), now, 5.0, 10.0, Sample.east.path.headingAt(along)), now)?.let { told += it.story.id; until = now + (it.seconds * 1000).toLong() }
                now += 1003
            }
            assertEquals(listOf("a", "b", "c"), told, "ticks $phase tenths after the second")
        }
    }

    @Test fun askingForTheStoryBeingToldCountsItOnce() {
        val r = rider()
        while (r.began.isEmpty()) r.second()
        val id = r.began.first().first.story.id
        r.ride.tell(id, NOON + (r.t * 1000).toLong())
        r.ride.onSpoken(NOON + (r.t * 1000).toLong() + 30_000)
        assertEquals(listOf(id), r.ride.state.told.map { it.story.id })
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
        r.ride.pause(true, NOON + (r.t * 1000).toLong())
        assertFalse(r.ride.outlived())
        while (r.t < 170) r.second()
        assertEquals(1, r.began.size)
        assertTrue(r.ride.outlived(), "the place was passed more than a minute ago")
        r.ride.pause(false, NOON + (r.t * 1000).toLong())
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

    /** Every 60 seconds something to tell about, for a rider who wants two minutes of quiet in between. */
    private fun calm(pattern: Pattern = Sample.east) =
        Rider(Ride(pattern, library(*Array(9) { story("s$it", 500.0 + it * 600, 40.0) }), Language.PL, taste = Taste(amount = Amount.SOME)), pattern)

    @Test fun twoMinutesOfQuietAreTwoMinutes() {
        val r = calm()
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertTrue(r.began.size >= 3, "${r.began.map { it.first.story.id }}")
        r.began.zipWithNext { (a, from), (b, to) -> assertTrue(to - from - a.seconds >= Amount.SOME.silence - 2, "${a.story.id} at $from, ${b.story.id} at $to") }
    }

    @Test fun aFastTramLosesNoneOfTheStoriesItWasPromised() {
        // A third faster than the timetable: quiet lasts as many stops as planned, not as many minutes.
        val r = calm()
        val promised = r.ride.state.upcoming.size
        var along = 0.0
        while (r.ride.state.ended == null && r.t < 900) { along = (along + 13.3).coerceAtMost(r.pattern.length); r.second(fix = r.pattern.path.at(along), speed = 13.3) }
        assertTrue(r.began.size >= promised - 1, "${r.began.size} of $promised")
    }

    @Test fun whoSkipsAStoryWantsTheNextOneAndNotQuiet() {
        val r = calm()
        while (r.began.isEmpty()) r.second()
        repeat(4) { r.second() }
        r.speakingUntil = Double.MAX_VALUE
        r.ride.onSpoken(NOON + (r.t * 1000).toLong())
        val skipped = r.t
        while (r.began.size < 2 && r.t < 600) r.second()
        assertTrue(r.began[1].second - skipped < 75, "the next one came ${r.began[1].second - skipped} s after the skip")
    }

    @Test fun whatIsAnnouncedStaysAnnouncedWhileTheVoiceSpeaks() {
        val r = calm()
        while (r.began.isEmpty()) r.second()
        val seen = mutableSetOf<List<String>>()
        repeat(18) { r.second(); seen += r.ride.state.upcoming.map { it.story.id } }
        assertEquals(1, seen.size, "$seen")
    }

    /** Drives by a list of speeds, a second each, and tells where the vehicle was when each story began. */
    private fun drive(vararg stories: Story, from: Double = 0.0, speed: (Double, Int) -> Double): List<Pair<Cue, Double>> {
        val r = Rider(Ride(Sample.east, library(*stories), Language.PL), Sample.east)
        var along = from
        val where = mutableListOf<Pair<Cue, Double>>()
        while (r.ride.state.ended == null && r.t < 900 && along < Sample.east.length) {
            val v = speed(along, r.t.toInt())
            along += v
            r.second(fix = Sample.east.path.at(along), speed = v, heading = if (v > 1) 90.0 else null)
            if (r.began.size > where.size) where += r.began.last().first to along
        }
        return where
    }

    /**
     * Bus 716, Połczyńska, 29 December 2026: a school, repair shops and a district within 400 m, stories
     * of half a minute, and a bus that drives half as fast again as the timetable. The shops came up when
     * they were out of sight.
     */
    @Test fun ofThreePlacesInARowNoneIsToldWhenItIsBehind() {
        for (v in listOf(8.0, 10.0, 12.0, 14.0, 16.0)) {
            val told = drive(
                story("school", 2079.0, 25.0, seconds = 28.0), story("shops", 2336.0, 5.0, seconds = 26.0, pointsAt = false, reach = 80.0),
                story("district", 2471.0, 60.0, seconds = 31.0, pointsAt = false, reach = 200.0), story("later", 4000.0, 30.0),
            ) { _, _ -> v }
            assertTrue(told.size >= 2 && told.last().first.story.id == "later", "at $v m/s only ${told.map { it.first.story.id }}")
            for ((cue, at) in told) assertTrue(at <= cue.along + if (cue.story.pointsAt) 0.0 else 60.0, "at $v m/s ${cue.story.id} is told ${(at - cue.along).toInt()} m after its place")
        }
    }

    @Test fun howFastItGoesDecidesHowFarAheadTheVoiceBegins() {
        for (v in listOf(5.0, 10.0, 15.0, 19.0)) {
            val (cue, at) = drive(story("house", 3200.0, 25.0)) { _, _ -> v }.single()
            val seconds = (cue.along - at) / v
            assertTrue(seconds in 6.0..17.0, "at $v m/s it begins ${seconds.toInt()} s before the house")
        }
    }

    /** The light is close enough to the house for the voice to begin, and the timetable says it is time. */
    @Test fun atARedLightItWaitsForTheVehicleToMove() {
        var stood = 0
        val told = drive(story("house", 3200.0, 25.0, seconds = 15.0), from = 3175.0) { _, _ -> if (stood < 70) { stood++; 0.0 } else 9.0 }
        val at = told.single().second
        assertEquals(70, stood)
        assertTrue(at in 3176.0..3195.0, "it begins at $at m")
    }

    /** The plan closes a little before the terminus, and a place beside the last stop comes up only then. */
    @Test fun theLastStopIsToldAboutBeforeTheRideIsOver() {
        for (v in listOf(6.0, 9.0, 12.0)) {
            val told = drive(story("loop", 6000.0, 10.0, seconds = 15.0, pointsAt = false, reach = 80.0), from = 4500.0) { _, _ -> v }
            assertEquals(listOf("loop"), told.map { it.first.story.id }, "at $v m/s")
        }
    }

    @Test fun besideAStopItSpeaksWhileTheVehicleStandsThere() {
        // The stop is at 3000 m, the house 10 m on. It brakes, stands for half a minute and goes on.
        var stood = 0
        val told = drive(story("house", 3010.0, 25.0)) { along, _ -> if (along >= 2995 && stood < 30) { stood++; 0.0 } else if (along in 2900.0..2995.0) 5.0 else 10.0 }
        assertTrue(told.single().second in 2850.0..2999.0, "it begins at ${told.single().second} m")
    }

    /** Ended by a slip of the finger: it goes on from where the vehicle is by then, and tells nothing twice. */
    @Test fun anEndCanBeTakenBack() {
        val r = rider()
        while (r.t < 160) r.second()
        assertEquals(listOf("a"), r.began.map { it.first.story.id })
        r.ride.stop(NOON + 160_000)
        assertEquals(RideEnd.STOPPED, r.ride.state.ended)
        assertEquals(emptyList(), r.ride.state.upcoming)
        r.speakingUntil = Double.MAX_VALUE
        while (r.t < 200) r.second()
        assertEquals(1, r.began.size, "a ride that is over tells nothing")
        r.ride.goOn(NOON + 200_000)
        assertNull(r.ride.state.ended)
        assertEquals(listOf("b", "c"), r.ride.state.upcoming.map { it.story.id })
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(listOf("a", "b", "c"), r.began.map { it.first.story.id })
        assertEquals(RideEnd.TERMINUS, r.ride.state.ended)
    }

    @Test fun aStoryCutOffByMistakeBeginsAgainWhileItsPlaceIsThere() {
        val r = rider()
        while (r.began.isEmpty()) r.second()
        r.second()
        r.ride.stop(NOON + (r.t * 1000).toLong())
        assertEquals(listOf("a"), r.ride.state.told.map { it.story.id })
        r.speakingUntil = Double.MAX_VALUE
        r.ride.goOn(NOON + (r.t * 1000).toLong())
        assertEquals(emptyList(), r.ride.state.told)
        r.second()
        assertEquals(listOf("a", "a"), r.began.map { it.first.story.id })
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(listOf("a", "a", "b", "c"), r.began.map { it.first.story.id })
        assertEquals(listOf("a", "b", "c"), r.ride.state.told.map { it.story.id })
    }

    @Test fun andNotOnceItsPlaceHasGoneBy() {
        val r = rider()
        while (r.began.isEmpty()) r.second()
        r.second()
        r.ride.stop(NOON + (r.t * 1000).toLong())
        r.speakingUntil = Double.MAX_VALUE
        repeat(60) { r.second() }
        r.ride.goOn(NOON + (r.t * 1000).toLong())
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(listOf("a", "b", "c"), r.began.map { it.first.story.id })
        assertEquals(listOf("a", "b", "c"), r.ride.state.told.map { it.story.id }, "what was heard in part is still among those told")
    }

    /** Minutes later the last known position says nothing about where the vehicle is by now. */
    @Test fun goneOnWithLaterItWaitsForAPosition() {
        val r = rider()
        while (r.t < 270) r.second()
        assertEquals(listOf("a"), r.began.map { it.first.story.id }, "the next one is near")
        r.ride.stop(NOON + 270_000)
        r.t = 460.0
        r.ride.goOn(NOON + 460_000)
        repeat(20) { r.second(fix = null) }
        assertEquals(1, r.began.size, "nothing is told by guesswork")
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(listOf("a", "c"), r.began.map { it.first.story.id })
    }

    @Test fun aStoryHeardTwiceIsStillOneStory() {
        val r = rider()
        fun now() = NOON + (r.t * 1000).toLong()
        fun told() = r.ride.state.told.map { it.story.id }
        while (r.t < 30) r.second()
        // Before its place: skipped, and asked for again.
        r.ride.tell("b", now()); r.ride.onSpoken(now())
        assertEquals(listOf("b"), told())
        r.ride.tell("b", now())
        assertEquals(emptyList(), told(), "it is being told, not told")
        r.ride.tell("c", now())
        assertEquals(listOf("b"), told())
        r.ride.onSpoken(now())
        // Long after its place, and the ride ends in the middle of it.
        while (r.t < 400) r.second()
        r.ride.tell("b", now())
        r.ride.stop(now())
        assertEquals(told().distinct(), told())
        assertEquals("b", told().last())
    }

    @Test fun otherTopicsCountFromNowOn() {
        val walls = story("a", 1000.0, 40.0)
        val past = story("b", 3000.0, -40.0).copy(topics = listOf(Topic.HISTORY))
        val without = Taste(topics = Topic.entries.toSet() - Topic.HISTORY)
        val r = Rider(Ride(Sample.east, library(walls, past, story("c", 5000.0, 40.0)), Language.PL, taste = without), Sample.east)
        while (r.t < 160) r.second()
        assertEquals(listOf("c"), r.ride.state.upcoming.map { it.story.id })
        r.ride.retune(Language.PL, Taste(), NOON + (r.t * 1000).toLong())
        assertEquals(listOf("b", "c"), r.ride.state.upcoming.map { it.story.id })
        assertTrue("b" in r.ride.passes)
        while (r.ride.state.ended == null && r.t < 900) r.second()
        assertEquals(listOf("a", "b", "c"), r.ride.state.told.map { it.story.id })
    }

    /** Off the vehicle, walking, and listening to the story of a place in front of them. */
    @Test fun nobodyIsCutOffInTheMiddleOfASentence() {
        for (held in listOf(false, true)) {
            val r = rider()
            while (r.t < 120) r.second()
            var walked = 0.0
            fun walk() { walked += 1.4; r.second(fix = Point(1200.0, 80 + walked), speed = 1.4) }
            while (r.t < 200) walk()
            r.ride.tell("c", NOON + (r.t * 1000).toLong())
            if (held) r.ride.pause(true, NOON + (r.t * 1000).toLong())
            repeat(60) { walk() }
            assertEquals(if (held) RideEnd.LEFT_VEHICLE else null, r.ride.state.ended)
            r.ride.onSpoken(NOON + (r.t * 1000).toLong())
            walk()
            assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
        }
    }

    /** What made it look like the end counts no more, or it would end again in the same second. */
    @Test fun aRideTakenForLeftGoesOnAndMayEndOnceMore() {
        val r = rider()
        while (r.t < 120) r.second()
        var walked = 0.0
        fun walk() { walked += 1.4; r.second(fix = Point(1200.0, 80 + walked), speed = 1.4) }
        while (r.ride.state.ended == null && r.t < 600) walk()
        assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
        r.ride.goOn(NOON + (r.t * 1000).toLong())
        repeat(120) { walk() }
        assertNull(r.ride.state.ended)
        // Driven on, back to the route and off again: now it is over.
        repeat(25) { i -> r.second(fix = Point(1300.0 + 9 * i, 300.0), speed = 9.0) }
        while (r.ride.state.ended == null && r.t < 1200) walk()
        assertEquals(RideEnd.LEFT_VEHICLE, r.ride.state.ended)
    }

    @Test fun anyStoryCanBePickedAndSaysWhereToLookOnlyWhenItIsNear() {
        val far = story("far", 2000.0, 4000.0)
        val r = Rider(Ride(Sample.east, library(story("a", 1000.0, 40.0), story("b", 3000.0, -40.0), far), Language.PL), Sample.east)
        while (r.t < 30) r.second()
        assertEquals(listOf("a", "b"), r.ride.state.upcoming.map { it.story.id }, "the route does not pass the third")
        // One that this line never comes near.
        val aside = assertNotNull(r.ride.tell("far", NOON + 30_000))
        assertNull(aside.side)
        assertEquals("far", r.ride.state.speaking?.story?.id)
        // One that is still two kilometres off, and the first is just ahead.
        assertNull(assertNotNull(r.ride.tell("b", NOON + 31_000)).side)
        while (assertNotNull(r.ride.state.along) < 800) r.second()
        assertNotNull(assertNotNull(r.ride.tell("a", NOON + (r.t * 1000).toLong())).side)
        assertEquals(listOf("far", "b"), r.ride.state.told.map { it.story.id })
        assertNull(r.ride.tell("nothing", NOON))
        // Its place is far behind or ahead, so a pause cannot make it stale.
        r.ride.tell("far", NOON + (r.t * 1000).toLong())
        while (r.t < 400) r.second()
        assertFalse(r.ride.outlived())
        r.ride.stop(NOON + 400_000)
        assertNull(r.ride.tell("b", NOON + 400_000))
    }

    @Test fun boardingHalfWay() {
        val r = rider()
        r.t = 250.0
        while (r.t < 400) r.second()
        assertEquals(listOf("b"), r.began.map { it.first.story.id })
    }
}
