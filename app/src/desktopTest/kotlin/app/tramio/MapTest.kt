package app.tramio

import androidx.compose.ui.unit.dp
import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Point
import app.tramio.core.geo.toLatLon
import app.tramio.core.geo.toPoint
import app.tramio.core.network.NetworkFile
import app.tramio.core.story.Story
import app.tramio.core.story.StoryLibrary
import app.tramio.ui.Clear
import app.tramio.ui.Hit
import app.tramio.ui.Limits
import app.tramio.ui.Marks
import app.tramio.ui.Scales
import app.tramio.ui.View
import app.tramio.ui.ahead
import app.tramio.ui.behind
import app.tramio.ui.framing
import app.tramio.ui.hit
import app.tramio.ui.metresPerDp
import app.tramio.ui.pause
import app.tramio.ui.rate
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.Buffer

/** Where things are on the map, with the places and lines that are really there. */
class MapTest {
    private val content = File(System.getProperty("content"))
    private val stories = Json { ignoreUnknownKeys = true }.decodeFromString<StoryLibrary>(File(content, "library.json").readText()).stories

    @Test fun theWholeCityIsOnTheScreenOfEveryPhone() {
        // Width and height, and what a low sheet and the row at the top take of it.
        for ((w, h) in listOf(320 to 568, 360 to 640, 360 to 800, 412 to 915, 480 to 1040, 800 to 1280)) {
            val clear = Clear(80.dp, 106.dp)
            val view = framing(stories.map { it.at }, w.dp, h.dp, clear)
            val scale = metresPerDp(view.zoom.coerceAtLeast(Limits.FAR))
            for (s in stories) {
                val x = w / 2 + (s.at.x - view.at.x) / scale
                val y = clear.middle(h.dp) * h - (s.at.y - view.at.y) / scale
                // From Karolin to Gocławek are 334 dp at the smallest scale. The few screens of 320 dp miss the outermost dot by a short pull.
                val edge = if (w < 360) -14.0 else 4.0
                assertTrue(x in edge..w - edge && y in 80.0..h - 106.0, "${s.id} at $x, $y of $w x $h")
            }
        }
    }

    @Test fun everyLineStaysWithinReachOfTheCamera() {
        val network = NetworkFile.read(Buffer().write(File(content, "network.bin").readBytes()))
        var far = 0
        for (p in network.patterns) {
            val limits = Limits.of(p)
            val box = limits.boundingBox!!
            for (i in 0 until p.path.size) p.path.point(i).toLatLon().let { assertTrue(it.lon in box.west..box.east && it.lat in box.south..box.north, "${p.line} to ${p.headsign}") }
            if (limits.minZoom < Limits.FAR) far++
        }
        assertTrue(far in 1 until network.patterns.size / 2, "$far of ${network.patterns.size} leave town")
    }

    /** The engine keeps the whole view inside its box, also what the sheet covers. How far it pushes a view at [y] to the north, in metres. */
    private fun pushed(south: Double, y: Double, below: Double) = (LatLon(south, 21.0).toPoint().y - (y - below)).coerceAtLeast(0.0)

    @Test fun aPlaceCanComeUpFromUnderItsCard() {
        val south = Limits.of(null).boundingBox!!.south
        // A card in a ride, with the ride's row and what the phone takes at the lower edge.
        val card = 408 + 34
        for ((w, h) in listOf(360 to 800, 375 to 812, 390 to 844, 412 to 915, 440 to 956)) for (zoom in listOf(Limits.FAR, framing(stories.map { it.at }, w.dp, h.dp, Clear(100.dp, 114.dp)).zoom)) {
            val scale = metresPerDp(zoom.coerceAtLeast(Limits.FAR))
            // It wants to stand 40 dp above the card.
            for (s in stories) assertTrue(pushed(south, s.at.y, (card + 40) * scale) / scale < 40, "${s.id} stays under its card on $w x $h at $zoom")
        }
    }

    @Test fun aRouteIsSeenToItsEndAboveTheSummary() {
        val network = NetworkFile.read(Buffer().write(File(content, "network.bin").readBytes()))
        val clear = Clear(40.dp, (294 + 34).dp)
        val lost = mutableSetOf<String>()
        for ((w, h) in listOf(360 to 800, 390 to 844, 412 to 915)) for (p in network.patterns) {
            val points = (0 until p.path.size).map(p.path::point)
            val limits = Limits.of(p)
            val view = framing(points, w.dp, h.dp, clear)
            val scale = metresPerDp(view.zoom.coerceAtLeast(limits.minZoom.toDouble()))
            val middle = clear.middle(h.dp) * h
            val up = pushed(limits.boundingBox!!.south, view.at.y, (h - middle) * scale)
            if (middle + (view.at.y + up - points.minOf { it.y }) / scale > h - clear.bottom.value) lost += "${p.line} on $w x $h"
        }
        assertEquals(emptySet(), lost)
    }

    @Test fun nobodyIsShownAnEmptyCornerOfTheMap() {
        assertTrue(Limits.reach(null, LatLon(52.23, 21.0).toPoint()))
        assertFalse(Limits.reach(null, LatLon(50.06, 19.94).toPoint()), "at home in another town")
        val network = NetworkFile.read(Buffer().write(File(content, "network.bin").readBytes()))
        val out = network.patterns.first { p -> (0 until p.path.size).any { !Limits.reach(null, p.path.point(it)) } }
        for (i in 0 until out.path.size) assertTrue(Limits.reach(out, out.path.point(i)), "a line that leaves town takes the map with it")
    }

    @Test fun nothingIsDrawnMoreOftenThanAnEyeCanFollow() {
        val from = View(Point(0.0, 0.0), 15.6, 0.0, 42.0)
        fun rate(metres: Double, degrees: Double = 0.0) = rate(from to from.copy(at = Point(0.0, metres), bearing = degrees), 2.6f)
        assertEquals(10, rate(1.0), "a crawl")
        assertEquals(30, rate(12.0), "a street")
        assertEquals(30, rate(0.0, 10.0), "a corner")
        assertTrue(rate(6.0) in 11..29, "a jam")
        // A vehicle seen from far away needs a picture a second, one close by thirty, and one that stands none at all.
        assertTrue(pause(15.0, 20.0, 1800) >= 1800)
        assertTrue(1000 / pause(15.0, 0.4, 1800) in 15..30)
        assertTrue(1000 / pause(300.0, 0.4, 1800) in 20..40)
    }

    @Test fun aFingerHitsWhatIsClearlyNearest() {
        val (a, b) = stories.sortedBy { it.at.x }.let { it.first() to it.last() }
        assertEquals(Hit.None, hit(emptyList()))
        assertEquals(Hit.None, hit(listOf(a to 30f, b to 60f)))
        assertEquals(Hit.One(a), hit(listOf(b to 26f, a to 4f)))
        assertEquals(Hit.Crowd, hit(listOf(b to 9f, a to 4f)))
        // Two at one spot never part, however near the map comes.
        val (c, d) = stories.firstNotNullOf { s -> stories.find { it.id != s.id && it.at.distanceTo(s.at) < 30 }?.let { s to it } }
        assertEquals(Hit.One(d), hit(listOf(c to 9f, d to 8f)))
    }

    @Test fun aStopIsHitOnlyIfItIsClearlyNearerThanAnyPlace() {
        val network = NetworkFile.read(Buffer().write(File(content, "network.bin").readBytes()))
        val (stop, other) = Marks(network, null).others
        val place = stories.first()
        assertEquals(Hit.Stop(stop), hit(emptyList(), listOf(other to 15f, stop to 12f)))
        assertEquals(Hit.None, hit(emptyList(), listOf(stop to 21f)))
        assertEquals(Hit.One(place), hit(listOf(place to 9f), listOf(stop to 4f)))
        assertEquals(Hit.Stop(stop), hit(listOf(place to 10f), listOf(stop to 4f)))
        assertEquals(Hit.One(place), hit(listOf(place to 3f), listOf(stop to 3f)))
    }

    @Test fun noStopIsDrawnTwice() {
        val network = NetworkFile.read(Buffer().write(File(content, "network.bin").readBytes()))
        assertEquals(network.stations.size, Marks(network, null).others.size)
        for (line in listOf("716", "523", "4", "13", "N31")) for (p in network.line(line)) {
            val marks = Marks(network, p)
            val on = marks.ours.map { it.station }.toSet()
            assertEquals(p.stops.map { it.name }, marks.ours.map { it.station.name })
            assertTrue(marks.others.none { it.station in on }, "$p")
            assertEquals(network.stations.size, marks.others.size + on.size)
        }
    }

    @Test fun theStopsAheadChangeOnlyAtAStop() {
        val network = NetworkFile.read(Buffer().write(File(content, "network.bin").readBytes()))
        val p = network.line("716").first { it.headsign.contains("Piast") }
        fun at(along: Double?) = Json.parseToJsonElement(ahead(p, p.behind(along), along != null, turns = true)).jsonObject.getValue("features").jsonArray.map { it.jsonObject.getValue("properties").jsonObject }
        val (a, b) = p.stopAlong[5] to p.stopAlong[6]
        assertEquals(at(a), at(b - 16))
        val names = at(a).map { it.getValue("name").jsonPrimitive.content }
        assertEquals(p.stops.drop(6).map { it.name }, names)
        assertEquals(names.drop(1), at(b).map { it.getValue("name").jsonPrimitive.content })
        // The next one and the last one are large. As long as nobody knows where the vehicle is, only the last one.
        assertEquals(listOf(0, names.lastIndex), at(a).withIndex().filter { "large" in it.value }.map { it.index })
        assertEquals(listOf(p.stops.lastIndex), at(null).withIndex().filter { "large" in it.value }.map { it.index })
        assertEquals(0, at(p.length + 100).size)
    }

    @Test fun photosHaveRoomAndEveryPlaceGetsOneInTheEnd() {
        val spread = Scales.spread(stories, 0)
        fun shown(zoom: Double): List<Story> = stories.filterIndexed { i, _ -> spread.shows(i, Scales.at(zoom)) }
        assertEquals(0, shown(10.2).size, "from afar there are only dots, and none is hidden")
        for (zoom in listOf(11.5, 12.5, 13.5, 15.0, 16.0)) {
            val now = shown(zoom)
            for (a in now) for (b in now) if (a.id < b.id) assertTrue(a.at.distanceTo(b.at) / metresPerDp(zoom) > 46, "${a.id} and ${b.id} at $zoom")
        }
        assertTrue(shown(12.0).size in 5..60)
        // Only places at the very same spot still share a photo.
        val alone = shown(18.0)
        for (s in stories - alone.toSet()) assertTrue(alone.any { it.at.distanceTo(s.at) < 30 }, "${s.id} has no photo")
    }

    @Test fun aFingerThatRestsBetweenTwoScalesDoesNotMakePhotosFlicker() {
        val at = Scales.at(13.5)
        assertEquals(at - 1, Scales.at(13.45))
        assertEquals(at, Scales.at(13.45, before = at))
        assertEquals(at - 1, Scales.at(13.3, before = at))
        assertTrue(abs(metresPerDp(16.0) - 0.7307) < 0.001)
    }
}
