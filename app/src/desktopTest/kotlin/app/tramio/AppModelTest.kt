package app.tramio

import app.tramio.core.Fix
import app.tramio.core.geo.Point
import app.tramio.core.network.Pattern
import app.tramio.core.recognise.Certainty
import app.tramio.core.story.Language
import app.tramio.model.AppModel
import app.tramio.model.Stage
import app.tramio.platform.LocationAccess
import app.tramio.platform.Watch
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** The whole app without a screen: the real content, a phone wound by hand. */
class AppModelTest {
    private class Bench(val phone: LaptopPhone, val model: AppModel) {
        fun route(line: String, to: String): Pattern = model.network.line(line).filter { it.headsign.contains(to) }.maxBy { p -> p.starts.values.maxOf { it.size } }

        fun second() { phone.clock += 1000; phone.voice.pass(1.0); model.tick() }

        /** Moves along [p] by the timetable for [seconds]. */
        fun drive(p: Pattern, from: Double, seconds: Int, aside: Double = 0.0) = repeat(seconds) { i ->
            val along = p.alongAt(from + i)
            val at = p.path.at(along)
            second()
            model.onFix(Fix(Point(at.x + aside, at.y + aside), phone.clock, 7.0, 9.0, p.path.headingAt(along)))
        }
    }

    private fun bench(access: LocationAccess = LocationAccess.ALLOWED, test: suspend Bench.() -> Unit) = runBlocking(Dispatchers.Default.limitedParallelism(1)) {
        val phone = LaptopPhone(File(System.getProperty("content"))).apply { clock = 1_798_540_200_000; this.access.value = access }
        val model = AppModel(phone, this)
        model.load()
        Bench(phone, model).test()
    }

    @Test fun asksForLocationFirst() = bench(LocationAccess.NOT_ALLOWED) { assertEquals(Stage.WELCOME, model.stage) }

    @Test fun noRideWithoutLocation() = bench(LocationAccess.NOT_ALLOWED) {
        model.begin(route("716", "Piast"))
        assertEquals(Stage.WELCOME, model.stage)
        phone.access.value = LocationAccess.ALLOWED
        model.begin(route("716", "Piast"))
        assertEquals(Stage.RIDING, model.stage)
    }

    @Test fun listensOnlyWhileLookedAtOrRiding() = bench {
        assertEquals(Watch.OFF, phone.watching)
        model.onScreen(true)
        assertEquals(Watch.LOOKING, phone.watching)
        model.onScreen(false)
        assertEquals(Watch.OFF, phone.watching)
        model.begin(route("716", "Piast"))
        assertEquals(Watch.RIDING, phone.watching)
        model.onScreen(false)
        assertEquals(Watch.RIDING, phone.watching)
        model.stopRide()
        assertEquals(Watch.OFF, phone.watching)
    }

    @Test fun findsTheLineWithoutANetworkAndTellsItsStories() = bench {
        val p = route("716", "Piast")
        // A run of the timetable around eleven, two minutes late.
        val today = model.network.days.getValue(phone.clock.floorDiv(86_400_000L).toInt()).toSet()
        val start = p.starts.filterKeys { it in today }.values.flatMap { it.toList() }.first { it > 11 * 60 }
        phone.clock = phone.clock.floorDiv(86_400_000L) * 86_400_000L + (start - 60) * 60_000L + 140_000L
        model.onScreen(true)
        drive(p, 20.0, 200)
        assertTrue(model.certainty != Certainty.LOOKING)
        // Several lines share this road, and without live data the timetable cannot say which one came.
        val offer = assertNotNull(model.offers.find { "716" in it.lines }, "offers ${model.offers.map { it.lines }}")
        model.begin(offer)
        drive(offer.pattern, 220.0, 900)
        assertTrue(phone.voice.played.size >= 5, "told ${phone.voice.played}")
        val told = phone.voice.played.map { it.last() }
        assertEquals(told.size, told.toSet().size)
        assertTrue(phone.voice.played.any { it.size == 2 && it[0].startsWith("voice/") })
    }

    @Test fun aTrialRideNeedsNoPositionAndLeavesNoTrace() = bench(LocationAccess.NOT_ALLOWED) {
        val p = route("13", "Kaw")
        model.rehearse(p, p.alongAt(model.stories(p).first().start - 6))
        repeat(12) { second() }
        assertEquals(1, phone.voice.played.size)
        assertNotNull(phone.voice.card)
        model.stopRide()
        assertEquals(Stage.ENDED, model.stage)
        assertNull(phone.voice.card)
        assertFalse(phone.voice.playback.value.busy)
        model.again()
        assertEquals(Stage.WELCOME, model.stage)
        assertNull(model.here, "the pretended position is gone")
    }

    @Test fun pauseHoldsTheStoryAndTheNextOnes() = bench {
        val p = route("13", "Kaw")
        model.rehearse(p, p.alongAt(model.stories(p).first().start - 3))
        repeat(12) { second() }
        val at = phone.voice.playback.value.seconds
        model.toggle()
        assertTrue(model.held)
        repeat(8) { second() }
        assertEquals(at, phone.voice.playback.value.seconds)
        model.toggle()
        assertFalse(model.held)
        repeat(3) { second() }
        assertTrue(phone.voice.playback.value.seconds > at)
        model.toggle()
        repeat(240) { second() }
        assertEquals(1, phone.voice.played.size, "nothing new while on hold")
        model.toggle()
        assertTrue("dropped ${phone.voice.played.single().last().split('/')[1]}" in phone.logged, "its place is long gone")
    }

    @Test fun aStoryFromTheListComesAtOnce() = bench {
        val p = route("13", "Kaw")
        model.rehearse(p, 0.0)
        repeat(30) { second() }
        val pick = assertNotNull(model.ride).upcoming.last().story.id
        model.tell(pick)
        assertTrue(phone.voice.played.last().last().contains(pick))
        model.skip()
        assertFalse(phone.voice.playback.value.busy)
        assertTrue(assertNotNull(model.ride).told.any { it.story.id == pick })
    }

    @Test fun whatWasHeardMakesRoomForTheNew() = bench {
        val p = route("716", "Piast")
        val first = model.stories(p).map { it.story.id }
        model.begin(p)
        drive(p, 0.0, 700)
        model.stopRide()
        val heard = assertNotNull(model.ride).told.size
        assertTrue(heard > 0)
        assertEquals(heard, model.heardCount)
        assertTrue(phone.notes.getValue("heard").isNotEmpty())
        model.forgetHeard()
        assertEquals(first, model.stories(p).map { it.story.id })
    }

    @Test fun speaksTheChosenLanguage() = bench {
        model.choose(Language.EN)
        val p = route("716", "Piast")
        model.rehearse(p, p.alongAt(model.stories(p).first().start - 3))
        repeat(9) { second() }
        assertTrue(phone.voice.played.single().last().endsWith("/en.m4a"))
        assertEquals("EN", phone.notes["language"])
    }
}
