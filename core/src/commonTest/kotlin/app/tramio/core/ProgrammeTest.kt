package app.tramio.core

import app.tramio.core.Sample.library
import app.tramio.core.Sample.story
import app.tramio.core.geo.Point
import app.tramio.core.network.Mode
import app.tramio.core.ride.Amount
import app.tramio.core.ride.Programme
import app.tramio.core.ride.Side
import app.tramio.core.ride.Slot
import app.tramio.core.ride.Taste
import app.tramio.core.story.Language
import app.tramio.core.story.Story
import app.tramio.core.story.Topic
import app.tramio.core.story.Wiki
import app.tramio.core.story.link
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
        val at = Sample.east.alongAt(river.start)
        assertTrue(at in 2900.0..3100.0, "at $at m, the river is at 3000")
    }

    @Test fun pointedStoriesStartBeforeThePlace() {
        val s = plan(story("house", 3000.0, 30.0)).plan().single()
        val at = Sample.east.alongAt(s.start)
        assertTrue(at in 2840.0..2960.0, "at $at m, the house is at 3000")
    }

    private fun valid(slots: List<Slot>) {
        for (s in slots) assertTrue(s.start >= s.cue.earliest - 1 && s.start <= s.cue.latest + 1, "${s.story.id} at ${s.start}, window ${s.cue.earliest}..${s.cue.latest}")
        for ((a, b) in slots.zipWithNext()) assertTrue(b.start >= a.end + 7 - 1, "${b.story.id} cuts into ${a.story.id}")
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
                    t += c.seconds + 7 + 1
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

    private fun tasteful(taste: Taste, vararg s: Story) = Programme(Sample.east, library(*s), Language.PL, taste = taste)

    @Test fun onlyChosenTopicsAreTold() {
        val stories = arrayOf(
            story("tower", 1000.0, 30.0, topics = listOf(Topic.TOWERS)),
            story("battle", 2000.0, 30.0, topics = listOf(Topic.HISTORY)),
            story("station", 3000.0, 30.0, topics = listOf(Topic.RAILS, Topic.TOWERS)),
            story("untold", 4000.0, 30.0),
        )
        assertEquals(listOf("tower", "station", "untold"), tasteful(Taste(setOf(Topic.TOWERS)), *stories).cues.map { it.story.id })
        assertEquals(4, tasteful(Taste(), *stories).cues.size)
    }

    @Test fun whoWantsFewerStoriesHearsTheBest() {
        val stories = (1..9).map { story("s$it", it * 500.0, 30.0, priority = if (it == 5) 90 else 40) }.toTypedArray()
        val told = Amount.entries.associateWith { a -> tasteful(Taste(amount = a), *stories).plan() }
        for ((a, b) in Amount.entries.zipWithNext()) assertTrue(told.getValue(a).size <= told.getValue(b).size, "$a tells more than $b")
        assertTrue(told.getValue(Amount.FEW).size < told.getValue(Amount.ALL).size)
        for ((amount, slots) in told) {
            assertTrue(slots.any { it.story.id == "s5" }, "$amount leaves out the best one")
            for ((a, b) in slots.zipWithNext()) assertTrue(b.start >= a.end + amount.silence - 1, "$amount: ${b.story.id} comes too soon")
        }
    }

    /** An hour through a city where something terrible happened on every corner. */
    @Test fun historyComesInPinchesUnlessItIsAllOneWants() {
        val long = Sample.pattern(9, "9", "Long", app.tramio.core.geo.Point(0.0, 0.0), app.tramio.core.geo.Point(36_000.0, 0.0))
        val past = (1..35).map { story("past$it", it * 1000.0, 30.0, priority = 60 + it % 7, topics = listOf(Topic.HISTORY)) }
        val rest = (1..35).map { story("now$it", it * 1000.0 + 500, 30.0, priority = 40, topics = listOf(Topic.HOW, Topic.HISTORY)) }
        val stories = (past + rest).toTypedArray()
        fun told(taste: Taste, heard: Set<String> = emptySet()) = Programme(long, library(*stories), Language.PL, heard, taste).plan()
        val mixed = told(Taste()).filter { it.story.id.startsWith("past") }
        assertTrue(mixed.size in 2..3, "${mixed.map { it.story.id }}")
        for ((a, b) in mixed.zipWithNext()) assertTrue(b.start - a.start >= 1190, "${a.story.id}, ${b.story.id}")
        assertTrue(mixed.all { it.story.priority >= 65 }, "the best of them: ${mixed.map { it.story.id }}")
        assertEquals(35, told(Taste()).size - mixed.size, "the rest is all there")
        // Tomorrow it is somebody else's turn.
        val again = told(Taste(), mixed.map { it.story.id }.toSet()).filter { it.story.id.startsWith("past") }
        assertTrue(again.size >= 2 && again.none { it in mixed }, "${again.map { it.story.id }}")
        assertEquals(35, told(Taste(setOf(Topic.HISTORY))).count { it.story.id.startsWith("past") })
        assertTrue(told(Taste(Topic.entries.toSet() - Topic.HISTORY)).none { it.story.id.startsWith("past") })
    }

    /** Boarding half way, or missing the best of them, must not cost the rider the rest of the past. */
    @Test fun thePastThatWentByUntoldStandsInNobodysWay() {
        val p = plan(story("best", 600.0, 30.0, priority = 90, topics = listOf(Topic.HISTORY)), story("next", 4000.0, 30.0, priority = 50, topics = listOf(Topic.HISTORY)))
        assertEquals(listOf("best"), p.plan().map { it.story.id })
        val behind = p.cues.first().latest + 1
        assertEquals(listOf("next"), p.plan(behind).map { it.story.id })
        assertEquals(emptyList(), p.plan(behind, done = setOf("best")).map { it.story.id }, "one has just been told")
        assertEquals(listOf("best"), p.plan().map { it.story.id }, "and it can be asked about the beginning again")
    }

    @Test fun thePastThatFindsNoRoomGivesItsTurnToTheNext() {
        // Two long stories about the present on either side leave no room for the best one about the past.
        val told = plan(
            story("before", 2700.0, 30.0, seconds = 40.0, priority = 95), story("best", 3000.0, 30.0, seconds = 40.0, priority = 60, topics = listOf(Topic.HISTORY)), story("after", 3300.0, 30.0, seconds = 40.0, priority = 95),
            story("next", 5000.0, 30.0, priority = 40, topics = listOf(Topic.HISTORY)),
        ).plan().map { it.story.id }
        assertEquals(listOf("before", "after", "next"), told)
    }

    @Test fun ofASubjectWithAPastAndAPresentThePresentComesFirst() {
        val now = story("now", 1000.0, 30.0, group = "castle", priority = 40, topics = listOf(Topic.SOON))
        val then = story("then", 1000.0, 30.0, group = "castle", priority = 90, topics = listOf(Topic.HISTORY))
        assertEquals(listOf("now"), plan(now, then).cues.map { it.story.id })
        assertEquals(listOf("then"), plan(now, then, heard = setOf("now")).cues.map { it.story.id })
        assertEquals(listOf("then"), tasteful(Taste(setOf(Topic.HISTORY)), now, then).cues.map { it.story.id })
    }

    /** Pairs of places side by side, so that only one of each pair can be told. */
    @Test fun noChapterOfThePastDrownsOutTheOthers() {
        val pairs = (1..5).flatMap { listOf(story("war$it", it * 900.0, 30.0, seconds = 75.0, priority = 80 - it, strand = if (it % 2 == 0) "occupation" else "uprising-1944"), story("other$it", it * 900.0, 30.0, seconds = 75.0, priority = 60, topics = listOf(Topic.WORK))) }
        val told = plan(*pairs.toTypedArray()).plan().map { it.story.id }
        assertEquals(5, told.size)
        assertTrue("war1" in told, "the best of them is still told: $told")
        assertTrue(told.count { it.startsWith("war") } in 1..3 && told.count { it.startsWith("other") } >= 2, "$told")
        // With nothing else on the road, all of them are told.
        assertEquals(5, plan(*pairs.filter { it.strand != null }.toTypedArray()).plan().size)
    }

    @Test fun articlesOpenInTheLanguageOfTheRiderIfThereIsOne() {
        val both = Wiki("Łazienki Królewskie", "Łazienki Park")
        assertEquals("https://pl.wikipedia.org/wiki/%C5%81azienki_Kr%C3%B3lewskie", both.link(Language.PL)?.url)
        assertEquals("https://en.wikipedia.org/wiki/%C5%81azienki_Park", both.link(Language.EN)?.url)
        assertEquals(Language.PL, Wiki(pl = "Jamnik (blok)").link(Language.EN)?.language)
        assertNull(Wiki().link(Language.PL))
    }
}
