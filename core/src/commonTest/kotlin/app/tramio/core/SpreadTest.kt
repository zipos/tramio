package app.tramio.core

import app.tramio.core.geo.Point
import app.tramio.core.geo.Spread
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpreadTest {
    private val room = generateSequence(2400.0) { it / 1.4 }.takeWhile { it > 20 }.toList()

    @Test fun theFirstPlaceHasRoomEverywhereAndItsNeighbourOnlyUpClose() {
        val s = Spread(listOf(Point(0.0, 0.0), Point(100.0, 0.0), Point(5000.0, 0.0), Point(3.0, 0.0)), room)
        assertTrue(room.indices.all { s.shows(0, it) && s.shows(2, it) })
        val since = room.indexOfFirst { it <= 100 }
        assertEquals(List(room.size) { it >= since }, room.indices.map { s.shows(1, it) })
        // Three metres from the first: no scale of this map keeps them apart.
        assertTrue(room.indices.none { s.shows(3, it) })
    }

    @Test fun nothingOverlapsAndNothingGoesAwayWhileTheMapComesCloser() {
        val random = Random(7)
        val places = List(300) { Point(random.nextDouble(-7000.0, 7000.0), random.nextDouble(-5000.0, 5000.0)) }
        val s = Spread(places, room)
        var before = emptySet<Int>()
        for ((scale, metres) in room.withIndex()) {
            val now = places.indices.filter { s.shows(it, scale) }.toSet()
            assertTrue(now.containsAll(before))
            for (a in now) for (b in now) if (a < b) assertTrue(places[a].distanceTo(places[b]) >= metres)
            // And whoever is a dot has a picture near it, or it would have one itself.
            for (d in places.indices - now) assertTrue(now.any { places[it].distanceTo(places[d]) < metres })
            before = now
        }
        assertTrue(before.size > 290)
    }

    @Test fun theFirstOnesGetRoomAsIfTheyWereAlone() {
        val random = Random(11)
        val places = List(200) { Point(random.nextDouble(-6000.0, 6000.0), random.nextDouble(-4000.0, 4000.0)) }
        val alone = Spread(places.take(30), room)
        val s = Spread(places, room, first = 30, later = 4)
        for ((scale, metres) in room.withIndex()) {
            for (i in 0 until 30) assertEquals(alone.shows(i, scale), s.shows(i, scale))
            val now = places.indices.filter { s.shows(it, scale) }
            if (scale < 4) assertTrue(now.all { it < 30 }) else assertTrue(now.any { it >= 30 })
            for (a in now) for (b in now) if (a < b) assertTrue(places[a].distanceTo(places[b]) >= metres)
        }
    }
}
