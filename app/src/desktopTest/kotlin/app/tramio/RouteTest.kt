package app.tramio

import app.tramio.core.network.NetworkFile
import app.tramio.core.ride.Programme
import app.tramio.core.ride.RideState
import app.tramio.core.ride.StopAhead
import app.tramio.core.story.Language
import app.tramio.core.story.StoryLibrary
import app.tramio.ui.Leg
import app.tramio.ui.Signs
import app.tramio.ui.legs
import app.tramio.ui.signs
import app.tramio.ui.step
import app.tramio.ui.strings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import okio.Buffer

/** What the banner and the list of the route say. */
class RouteTest {
    private val content = File(System.getProperty("content"))
    private val network = NetworkFile.read(Buffer().write(File(content, "network.bin").readBytes()))
    private val library = Json { ignoreUnknownKeys = true }.decodeFromString<StoryLibrary>(File(content, "library.json").readText())
    private val p = network.line("716").filter { it.headsign.contains("Piast") }.maxBy { p -> p.starts.values.maxOf { it.size } }
    private val t = strings(Language.EN)

    private fun state(stop: Int, seconds: Double = 130.0) = RideState(
        p, along = p.stopAlong[stop] - 400, clock = p.stopSeconds[stop] - seconds,
        next = StopAhead(stop, p.stops[stop].name, 400.0, seconds), secondsLeft = p.seconds - p.stopSeconds[stop] + seconds,
    )

    @Test fun theBannerSaysWhereItGoesAndHowLongItTakes() {
        val s = signs(state(5), false, t)
        assertEquals(listOf(p.stops[5].name, "2 min", p.headsign), listOf(s.first, s.firstTime, s.second))
        assertEquals(t.minutes(((p.seconds - p.stopSeconds[5] + 130) / 60 + 0.5).toInt()), s.secondTime)
        assertTrue(s.towards && s.dot == Signs.Dot.SURE && s.done in 0.01f..0.99f)
        assertEquals("<1 min", signs(state(5, 20.0), false, t).firstTime)
        assertEquals(t.rehearsing, signs(state(5), true, t).second)
    }

    @Test fun withoutAPositionItSaysSo() {
        val s = signs(state(5).copy(guessing = true), false, t)
        assertEquals(listOf(t.estimating, "~2 min"), listOf(s.second, s.firstTime))
        assertEquals(Signs.Dot.GUESSED, s.dot)
        assertFalse(s.towards)
        // "Less than a minute" is a guess in itself.
        assertEquals("<1 min", signs(state(5, 20.0).copy(guessing = true), false, t).firstTime)
        val lost = signs(RideState(p, secondsLeft = p.seconds), false, t)
        assertEquals(t.findingPlace to p.headsign, lost.first to lost.second)
        assertNull(lost.firstTime)
        assertEquals(t.offRoute, signs(state(5).copy(offRoute = true), false, t).first)
    }

    @Test fun theArrowMovesFromStopToStop() {
        fun at(along: Double) = step(legs(p, along, emptyList()), p, along)
        val (a, b) = p.stopAlong[5] to p.stopAlong[6]
        assertEquals(0.5f, at((a + b) / 2), 0.01f)
        assertTrue(at(a + 1) < 0.02f && at(b - 16) > 0.9f)
        // At a stop it begins anew, and at the last one it has arrived.
        assertTrue(at(b) < 0.02f)
        assertEquals(1f, at(p.stopAlong.last()))
    }

    @Test fun theLastStopIsNotNamedTwice() {
        val last = signs(state(p.stops.lastIndex), false, t)
        assertEquals(p.stops.last().name to t.lastStop, last.first to last.second)
        assertNull(last.secondTime)
        assertEquals(t.terminus, signs(state(3).copy(next = null), false, t).first)
    }

    @Test fun theRouteListsWhatIsStillToComeInItsOrder() {
        val plan = Programme(p, library, Language.EN).plan()
        val all = legs(p, 0.0, plan)
        assertEquals(p.stops.size - p.stopAlong.count { it <= 15 }, all.count { it is Leg.Halt })
        assertEquals(plan.size, all.count { it is Leg.Tale })
        assertEquals(all.map { it.along }.sorted(), all.map { it.along })
        assertTrue((all.last() as Leg.Halt).last, "nothing comes after the last stop")
        // On the way: what is behind is gone, and what was told ahead of its place is still to come.
        val from = plan[2].cue.along - 40
        val some = legs(p, from, plan.drop(4), now = plan[3].cue, told = plan.take(3).map { it.cue })
        assertTrue(some.all { it.along > from })
        val states = some.filterIsInstance<Leg.Tale>().associate { it.cue.story.id to it.state }
        assertEquals(Leg.State.TOLD, states[plan[2].story.id])
        assertEquals(Leg.State.NOW, states[plan[3].story.id])
        assertEquals(Leg.State.PLANNED, states[plan[4].story.id])
        assertFalse(plan[0].story.id in states)
        assertEquals(some.size, some.map { if (it is Leg.Tale) it.cue.story.id else "${it.along}" }.toSet().size, "each of them has a key of its own")
    }
}
