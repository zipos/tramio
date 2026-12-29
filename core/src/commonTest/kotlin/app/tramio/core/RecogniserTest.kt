package app.tramio.core

import app.tramio.core.Sample.NOON
import app.tramio.core.live.Call
import app.tramio.core.live.Vehicle
import app.tramio.core.live.Zbiorkom
import app.tramio.core.geo.Point
import app.tramio.core.network.Mode
import app.tramio.core.network.NetworkFile
import app.tramio.core.network.Service
import app.tramio.core.network.Pattern
import app.tramio.core.recognise.Certainty
import app.tramio.core.recognise.Guess
import app.tramio.core.recognise.Recogniser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import okio.Buffer

class RecogniserTest {
    private fun seen(p: Pattern, id: String, along: Double, time: Long) = p.path.at(along).let { at ->
        val next = p.stopAlong.indexOfFirst { it > along }.coerceAtLeast(0)
        Vehicle(id, p.line, p.mode, p.headsign, at, p.path.headingAt(along), time, 0, listOf(Call(next, p.stops[next].name)), id)
    }

    /** Rides [mine] with [others] around for [seconds], each at its own place, all seen by the city. */
    private fun ride(mine: Pattern, seconds: Int, from: Double = 300.0, others: List<Pair<Pattern, Double>> = emptyList(), live: Boolean = true): Guess {
        val r = Recogniser(Sample.network)
        var guess = r.guess(NOON)
        for (i in 0..seconds) {
            val now = NOON + 30_000 + i * 1000L
            val along = from + i * 10.0
            r.onFix(Fix(mine.path.at(along).let { Point(it.x + 4, it.y - 5) }, now, 8.0, 10.0, mine.path.headingAt(along)))
            if (live && i % 8 == 0) r.onVehicles(listOf(seen(mine, "mine", along - 40, now - 4000)) + others.mapIndexed { k, (p, at) -> seen(p, "other$k", at + i * 10.0 - 40, now - 4000) }, now)
            guess = r.guess(now)
        }
        return guess
    }

    @Test fun theVehicleThatMovesWithYouIsYours() {
        val g = ride(Sample.east, 90, others = listOf(Sample.east to 1300.0, Sample.north to 0.0, Sample.beside to 300.0))
        assertEquals(Certainty.SURE, g.certainty)
        assertEquals("mine", assertNotNull(g.best).vehicle?.id)
    }

    @Test fun oneBusBehindAnotherIsNotDecidedTooEarly() {
        // Two lines nose to tail: nobody can tell them apart yet, so the app must not claim to.
        val g = ride(Sample.east, 45, others = listOf(Sample.north to 285.0))
        assertTrue(g.certainty != Certainty.SURE || g.best?.pattern?.line == "1")
        assertTrue(g.options.map { it.pattern.line }.containsAll(listOf("1", "2")))
    }

    @Test fun aVehicleThatFellSilentIsForgotten() {
        for (age in listOf(0, 100, 149, 151, 239, 241, 300, 4000)) {
            val r = Recogniser(Sample.network)
            r.onFix(Fix(Point(300.0, 0.0), NOON, 8.0, 0.0, null))
            repeat(2) { r.onVehicles(listOf(seen(Sample.east, "silent", 300.0, NOON - age * 1000L)), NOON) }
            assertTrue(r.guess(NOON).certainty != Certainty.SURE)
            r.onFix(Fix(Point(300.0, 0.0), NOON + 241_000, 8.0, 0.0, null))
            r.onVehicles(listOf(seen(Sample.east, "silent", 300.0, NOON - age * 1000L)), NOON + 241_000)
            assertTrue(r.guess(NOON + 241_000).options.none { it.vehicle != null }, "seen $age s ago")
        }
    }

    @Test fun whatThePhoneWasInHoursAgoIsNotAnAnswer() {
        val r = Recogniser(Sample.network)
        for (i in 0..120) {
            val now = NOON + i * 1000L
            r.onFix(Fix(Point(300 + i * 10.0, 0.0), now, 8.0, 10.0, 90.0))
            if (i % 8 == 0) r.onVehicles(listOf(seen(Sample.east, "bus", 300 + i * 10.0, now)), now)
        }
        val left = NOON + 120_000
        assertEquals("1", r.guess(left).options.first().pattern.line)
        assertEquals("1", r.guess(left + 60_000).options.first().pattern.line, "a tunnel")
        assertTrue(r.guess(left + 4 * 3_600_000).options.isEmpty())
        assertEquals(Certainty.LOOKING, r.guess(left + 4 * 3_600_000).certainty)
    }

    @Test fun walkingAlongTheStreetIsNotRiding() {
        for (live in listOf(true, false)) {
            val r = Recogniser(Sample.network)
            for (i in 0..230) {
                val now = NOON + i * 1000L
                r.onFix(Fix(Point(300 + i * 1.4, 11.0), now, 8.0, 1.4, 90.0))
                if (live && i % 8 == 0) r.onVehicles(emptyList(), now)
                assertEquals(Certainty.LOOKING, r.guess(now).certainty, "after $i s on foot, live $live")
            }
        }
    }

    @Test fun standingAtAStopProvesNothing() {
        val r = Recogniser(Sample.network)
        for (i in 0..120) {
            val now = NOON + i * 1000L
            r.onFix(Fix(Sample.east.stops[1].at, now, 8.0, 0.0, null))
            if (i % 8 == 0) r.onVehicles(listOf(seen(Sample.east, "parked", 500.0, now - 3000)), now)
            assertTrue(r.guess(now).certainty != Certainty.SURE, "sure after $i s of standing")
        }
    }

    @Test fun withoutANetworkTheRoadAndTheTimetableStillLeaveAFewLines() {
        val g = ride(Sample.north, 200, from = 1500.0, live = false)
        assertEquals("2", assertNotNull(g.best).pattern.line)
        assertTrue(g.certainty != Certainty.LOOKING)
    }

    @Test fun theOppositeDirectionIsNotOffered() {
        val g = ride(Sample.west, 100, from = 1000.0, live = false)
        assertEquals("West", assertNotNull(g.best).pattern.headsign)
    }

    @Test fun theNetworkFileKeepsEverything() {
        val file = Buffer().also { NetworkFile.write(Sample.network, it) }
        val back = NetworkFile.read(file)
        assertEquals(Sample.network.patterns.map { it.toString() }, back.patterns.map { it.toString() })
        assertEquals(Sample.network.days.keys, back.days.keys)
        for ((a, b) in Sample.network.patterns.zip(back.patterns)) {
            assertEquals(a.length, b.length, 1.0)
            assertEquals(a.seconds, b.seconds, 1.0)
            assertEquals(a.stops.map { it.name }, b.stops.map { it.name })
            assertEquals(a.starts.mapValues { it.value.toList() }, b.starts.mapValues { it.value.toList() })
        }
    }

    @Test fun readsTheLiveFeedAndSkipsWhatItDoesNotKnow() {
        val found = Zbiorkom.parse("""{"cursor":1,"positions":[
            {"vehicle":{"id":"9415","type":"3","agency":"0","extra":true},"routeName":"716","location":[20.93,52.22],"timestamp":1798540200000,"bearing":12.5,"delay":125000,"headsign":"Karolin","upcomingStops":[{"sequence":4,"name":"Fort Wola"}]},
            {"vehicle":{"id":"3112","type":"0","agency":"0"},"routeName":"13","location":[20.94,52.23],"timestamp":1798540201000},
            {"vehicle":{"id":"R1","type":"2","agency":"KM"},"routeName":"R1","location":[20.94,52.23],"timestamp":1798540201000}]}""")
        assertEquals(listOf("716", "13"), found.map { it.line })
        assertEquals(listOf(Mode.BUS, Mode.TRAM), found.map { it.mode })
        assertEquals(125, found[0].delaySeconds)
        assertEquals(Call(4, "Fort Wola"), found[0].calls.single())
    }

    @Test fun theNumberSaysWhatSortOfLineItIs() {
        val sorts = mapOf(
            Service.REGULAR to "102 175 262 331 900", Service.FAST to "401 414 500 527 E-1", Service.SUBURBAN to "702 716 755 809",
            Service.LOCAL to "L-1 L10 L85", Service.NIGHT to "N01 N95",
        )
        for ((sort, lines) in sorts) for (line in lines.split(" ")) assertEquals(sort, Service.of(line, Mode.BUS), line)
        for (line in listOf("1", "13", "76")) assertEquals(Service.TRAM, Service.of(line, Mode.TRAM))
    }

    @Test fun askingForVehiclesTellsOnlyThePartOfTown() {
        val a = Zbiorkom.url(Point(120.0, 340.0))
        assertEquals(a, Zbiorkom.url(Point(180.0, 210.0)))
        assertTrue(a.startsWith("https://api.zbiorkom.live/api6-open/warsaw/positions/"))
    }
}
