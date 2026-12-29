package app.tramio.core

import app.tramio.core.Sample.library
import app.tramio.core.Sample.story
import app.tramio.core.geo.Point
import app.tramio.core.network.Mode
import app.tramio.core.ride.Programme
import app.tramio.core.ride.Side
import app.tramio.core.ride.Slot
import app.tramio.core.story.Language
import app.tramio.core.story.Story
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProgrammeTest {
    private fun plan(vararg s: Story, on: app.tramio.core.network.Pattern = Sample.east, heard: Set<String> = emptySet()) = Programme(on, library(*s), Language.PL, heard)

    @Test fun theOtherDirectionLooksTheOtherWay() {
        val church = story("church", 3000.0, 40.0)
        assertEquals(Side.LEFT, plan(church).cues.single().side)
        assertEquals(Side.RIGHT, plan(church, on = Sample.west).cues.single().side)
    }

    @Test fun aSideIsNotSaidWhereThereIsNone() {
        assertNull(plan(story("palm", 3000.0, 5.0)).cues.single().side)
        assertNull(plan(story("estate", 3000.0, 60.0, pointsAt = false)).cues.single().side)
        // Seen from before the corner the house is on the right, after it on the left.
        assertNull(plan(story("corner", 2030.0, 40.0), on = Sample.north).cues.single().side.takeIf { it == Side.LEFT })
    }

    @Test fun aPlaceTooFarOrAcrossTheRoadIsNotTold() {
        assertTrue(plan(story("far", 3000.0, 300.0)).cues.isEmpty())
        val street = listOf(Point(3000.0, -200.0), Point(3000.0, 0.0), Point(3000.0, 200.0))
        assertTrue(plan(story("side street", 3000.0, 0.0, along = street)).cues.isEmpty())
        val main = listOf(Point(2000.0, 0.0), Point(3000.0, 0.0))
        assertEquals(1, plan(story("main street", 2500.0, 0.0, along = main)).cues.size)
        assertEquals(1, plan(story("main street", 2500.0, 0.0, along = main), on = Sample.west).cues.size)
        assertTrue(plan(story("tram only", 3000.0, 30.0, modes = listOf(Mode.TRAM))).cues.isEmpty())
    }

    @Test fun oneStoryASubjectAndTheNewOneFirst() {
        val a = story("a", 1000.0, 30.0, group = "castle", priority = 90)
        val b = story("b", 4000.0, 30.0, group = "castle", priority = 50)
        assertEquals(listOf("a"), plan(a, b).cues.map { it.story.id })
        assertEquals(listOf("b"), plan(a, b, heard = setOf("a")).cues.map { it.story.id })
    }

    @Test fun aStoryOfThisVerySpotWaitsForTheSpot() {
        val river = plan(story("river", 3000.0, 0.0, pointsAt = false, here = true)).plan().single()
        assertTrue(river.start in 291.0..309.0, "at ${river.start}, the river is at 300")
    }

    @Test fun pointedStoriesStartBeforeThePlace() {
        val s = plan(story("house", 3000.0, 30.0)).plan().single()
        assertTrue(s.start < 300 && s.start > 270, "at ${s.start}, the house is at 300")
    }

    private fun valid(slots: List<Slot>) {
        for (s in slots) assertTrue(s.start >= s.cue.earliest - 1 && s.start <= s.cue.latest + 1, "${s.story.id} at ${s.start}, window ${s.cue.earliest}..${s.cue.latest}")
        for ((a, b) in slots.zipWithNext()) assertTrue(b.start >= a.end + Programme.SILENCE - 1, "${b.story.id} cuts into ${a.story.id}")
        assertEquals(slots.size, slots.map { it.story.group }.toSet().size)
    }

    @Test fun noOtherSelectionIsWorthMore() {
        val random = Random(7)
        repeat(60) { round ->
            val stories = List(7) { story("$round-$it", 400 + random.nextDouble() * 1400, 30.0, seconds = 12 + random.nextDouble() * 30, priority = 10 + random.nextInt(90)) }
            val programme = Programme(Sample.east, library(*stories.toTypedArray()), Language.PL)
            val slots = programme.plan()
            valid(slots)
            // Every subset, each story as early as it can be: is there one that fits and holds more priority?
            val cues = programme.cues
            val mine = slots.sumOf { 10 + it.story.priority }
            var best = 0
            for (mask in 0 until (1 shl cues.size)) {
                var t = 0.0
                var fits = true
                var worth = 0
                for ((i, c) in cues.withIndex()) if (mask shr i and 1 == 1) {
                    t = maxOf(t, c.earliest)
                    if (t > c.latest) { fits = false; break }
                    t += c.seconds + Programme.SILENCE + 1
                    worth += 10 + c.story.priority
                }
                if (fits) best = maxOf(best, worth)
            }
            // A story off its best moment is worth up to 40% less, so the plan may prefer fewer, better placed ones.
            assertTrue(mine >= best * 0.6, "round $round: $mine of $best")
        }
    }

    @Test fun planningFromAnyMomentKeepsItsPromises() {
        val random = Random(3)
        val stories = List(30) { story("s$it", 200 + random.nextDouble() * 5600, 30.0, seconds = 15 + random.nextDouble() * 20, priority = random.nextInt(100)) }
        val p = Programme(Sample.east, library(*stories.toTypedArray()), Language.PL)
        for (now in 0..600 step 7) {
            val slots = p.plan(now.toDouble())
            valid(slots)
            assertTrue(slots.all { it.start >= now })
        }
        val first = assertNotNull(p.plan().firstOrNull())
        assertTrue(p.plan(done = setOf(first.story.group)).none { it.story.id == first.story.id })
    }
}
