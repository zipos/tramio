package app.tramio

import app.tramio.core.network.NetworkFile
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import okio.Buffer

/** The city's posts, put together to the stops that people know. */
class StationTest {
    private val network = NetworkFile.read(Buffer().write(File(System.getProperty("content"), "network.bin").readBytes()))

    @Test fun twoVillagesOfOneNameAreTwoStops() {
        val marysin = network.stations.filter { it.name == "Marysin" }
        assertEquals(2, marysin.size)
        assertTrue(marysin[0].at.distanceTo(marysin[1].at) > 10_000)
    }

    @Test fun nobodyHasToLookForAStopFarFromWhereItIs() {
        for (s in network.stations) assertTrue(s.stops.all { a -> s.stops.all { b -> a.at.distanceTo(b.at) < 800 } }, "$s is too wide")
    }

    @Test fun everyPostBelongsToOneStop() {
        assertEquals(network.stops.size, network.stations.sumOf { it.stops.size })
        assertTrue(network.stations.size < network.stops.size / 2, "${network.stations.size} of ${network.stops.size} posts")
        for (s in network.stops) assertTrue(s in network.station(s).stops)
    }

    @Test fun onlyWaysThatGoOnLeadFromAStop() {
        for (s in network.stations.filterIndexed { i, _ -> i % 40 == 0 }) {
            val all = network.patterns.filter { p -> p.stops.dropLast(1).any { it in s.stops } }
            assertEquals(all.map { it.id }.toSet(), network.from(s).keys.map { it.id }.toSet(), "$s")
            for ((p, along) in network.from(s)) assertTrue(p.stops[p.stopAlong.indexOfFirst { it == along }] in s.stops, "$s, $p")
        }
    }
}
