package app.tramio

import androidx.compose.ui.unit.dp
import app.tramio.core.geo.toLatLon
import app.tramio.core.network.NetworkFile
import app.tramio.core.story.Story
import app.tramio.core.story.StoryLibrary
import app.tramio.ui.Clear
import app.tramio.ui.Hit
import app.tramio.ui.Limits
import app.tramio.ui.Scales
import app.tramio.ui.framing
import app.tramio.ui.hit
import app.tramio.ui.metresPerDp
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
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
                assertTrue(x in 4.0..w - 4.0 && y in 80.0..h - 106.0, "${s.id} at $x, $y of $w x $h")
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
