package app.tramio.core

import app.tramio.core.geo.Point
import app.tramio.core.network.Network
import app.tramio.core.network.Stop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Which posts are one stop. */
class StationTest {
    private fun network(vararg stops: Stop) = Network("test", stops.toList(), emptyList(), emptyMap())
    private fun post(id: String, name: String, x: Double, y: Double = 0.0) = Stop(id, name, Point(x, y))

    @Test fun theTwoSidesOfAStreetAreOneStop() {
        val (here, there, next) = listOf(post("a", "Mill", 0.0), post("b", "Mill", 60.0, 20.0), post("c", "Church", 500.0))
        val network = network(here, there, next)
        assertEquals(listOf("Mill", "Church"), network.stations.map { it.name })
        assertSame(network.station(here), network.station(there))
        assertEquals(Point(30.0, 10.0), network.station(here).at)
    }

    /** From one end of a large square to the other it is farther than from any post to the next. */
    @Test fun aSquareIsOneStopThoughItsEndsAreFarApart() {
        val posts = listOf(0.0, 700.0, 350.0).mapIndexed { i, x -> post("$i", "Square", x) }
        assertEquals(1, network(*posts.toTypedArray()).stations.size)
    }

    @Test fun theSameNameInAnotherVillageIsAnotherStop() {
        val network = network(post("a", "School", 0.0), post("b", "School", 9000.0), post("c", "School", 9040.0))
        assertEquals(listOf(1, 2), network.stations.map { it.stops.size })
    }

    /** A ride may be older than the timetable that has come meanwhile. */
    @Test fun aPostOfAnOlderTimetableIsFoundByItsNumberOrStandsAlone() {
        val network = network(post("a", "Mill", 0.0), post("b", "Mill", 60.0))
        assertSame(network.stations.single(), network.station(post("b", "Mill", 61.0)))
        val gone = post("z", "Harbour", 0.0)
        assertEquals("Harbour" to listOf(gone), network.station(gone).let { it.name to it.stops })
    }
}
