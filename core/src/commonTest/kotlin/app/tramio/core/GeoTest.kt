package app.tramio.core

import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Path
import app.tramio.core.geo.Point
import app.tramio.core.geo.toLatLon
import app.tramio.core.geo.toPoint
import app.tramio.core.geo.turn
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeoTest {
    @Test fun coordinatesSurviveTheTripToMetresAndBack() {
        val at = LatLon(52.2249, 20.9307)
        val back = at.toPoint().toLatLon()
        assertEquals(at.lat, back.lat, 1e-9)
        assertEquals(at.lon, back.lon, 1e-9)
    }

    @Test fun distancesAgreeWithTheGlobe() {
        // Palace of Culture to the Wilanów palace, 7,9 km by the haversine formula.
        val a = LatLon(52.23183, 21.00667)
        val b = LatLon(52.16515, 21.09038)
        val r = 6_371_008.8
        val dLat = (b.lat - a.lat) * kotlin.math.PI / 180
        val dLon = (b.lon - a.lon) * kotlin.math.PI / 180
        val h = kotlin.math.sin(dLat / 2).let { it * it } + kotlin.math.cos(a.lat * kotlin.math.PI / 180) * kotlin.math.cos(b.lat * kotlin.math.PI / 180) * kotlin.math.sin(dLon / 2).let { it * it }
        val real = 2 * r * kotlin.math.asin(kotlin.math.sqrt(h))
        assertTrue(abs(a.toPoint().distanceTo(b.toPoint()) - real) < real * 0.005)
    }

    @Test fun rightIsPositive() {
        val east = Path(listOf(Point(0.0, 0.0), Point(100.0, 0.0)))
        assertEquals(10.0, east.project(Point(50.0, -10.0)).offset, 1e-9)
        assertEquals(-10.0, east.project(Point(50.0, 10.0)).offset, 1e-9)
        assertEquals(90.0, east.headingAt(50.0), 1e-9)
        assertEquals(20.0, turn(350.0, 10.0), 1e-9)
        assertEquals(-20.0, turn(10.0, 350.0), 1e-9)
    }

    @Test fun aLoopIsPassedTwice() {
        val loop = Path(listOf(Point(0.0, 0.0), Point(1000.0, 0.0), Point(1000.0, 1000.0), Point(0.0, 1000.0), Point(0.0, 10.0), Point(1000.0, 10.0)))
        assertEquals(2, loop.passes(Point(500.0, 5.0), 50.0).size)
        assertEquals(1, loop.passes(Point(1000.0, 500.0), 50.0).size)
    }

    @Test fun simplifyingMovesNothingFar() {
        val random = Random(4)
        val wavy = Path(List(400) { Point(it * 10.0, random.nextDouble() * 6) })
        val plain = wavy.simplified(4.0)
        assertTrue(plain.size < wavy.size)
        for (i in 0 until wavy.size) assertTrue(plain.project(wavy.point(i)).distance <= 4.0 + 1e-6)
    }

    @Test fun warsawKeepsItsOwnTime() {
        // 2026-12-29 11:30 in winter, 2026-07-01 00:30 in summer, both given in UTC.
        assertEquals(WarsawTime.day(2026, 12, 29) to 41_400, WarsawTime.dayAndSecond(1_798_540_200_000))
        val summer = WarsawTime.day(2026, 6, 30) * 86_400_000L + 22 * 3_600_000L + 1_800_000L
        assertEquals(WarsawTime.day(2026, 7, 1) to 1800, WarsawTime.dayAndSecond(summer))
    }
}
