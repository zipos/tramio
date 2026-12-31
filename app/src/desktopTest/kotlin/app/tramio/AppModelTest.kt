package app.tramio

import app.tramio.core.Fix
import app.tramio.core.geo.Point
import app.tramio.core.geo.toLatLon
import app.tramio.core.network.Pattern
import app.tramio.core.ride.Amount
import app.tramio.core.ride.Taste
import app.tramio.core.recognise.Certainty
import app.tramio.core.story.Language
import app.tramio.core.story.Topic
import app.tramio.model.AppModel
import app.tramio.model.Stage
import app.tramio.platform.Answer
import app.tramio.platform.LocationAccess
import app.tramio.platform.Watch
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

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

    /** Picked by hand before the phone may say where it is: the way through its dialogs must not cost the choice. */
    @Test fun aLinePickedWithoutLocationBeginsOnceItIsAllowed() = bench(LocationAccess.NOT_ALLOWED) {
        val p = route("716", "Piast")
        model.onScreen(true)
        model.onScreen(false)
        model.begin(p)
        assertEquals(LocationAccess.ALLOWED, phone.access.value)
        assertEquals(Stage.WELCOME, model.stage, "not behind another app")
        model.onScreen(true)
        assertEquals(p, assertNotNull(model.ride).pattern)
        // Once, and not hours later.
        model.stopRide()
        model.onScreen(true)
        assertEquals(Stage.LOOKING, model.stage)
        phone.access.value = LocationAccess.NOT_ALLOWED
        model.begin(p)
        phone.clock += 60 * 60_000
        model.onScreen(true)
        assertEquals(Stage.LOOKING, model.stage)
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
        model.rehearse(route("716", "Piast"))
        assertEquals(Watch.TRIAL, phone.watching, "it goes by the clock")
    }

    @Test fun findsTheLineWithoutANetworkAndTellsItsStories() = bench {
        val p = route("716", "Piast")
        // A run of the timetable around eleven, two minutes late.
        val today = model.network.days.getValue(phone.clock.floorDiv(86_400_000L).toInt()).toSet()
        val start = p.starts.filterKeys { it in today }.values.flatMap { it.toList() }.first { it > 11 * 60 }
        phone.clock = phone.clock.floorDiv(86_400_000L) * 86_400_000L + (start - 60) * 60_000L + 140_000L
        model.onScreen(true)
        drive(p, 20.0, 200)
        assertTrue(model.certainty != Certainty.LOOKING, "${model.offers.map { "${it.pattern.line} ${it.option.probability}" }}")
        // Several lines share this road, and without live data the timetable cannot say which one came.
        val offer = assertNotNull(model.offers.find { it.pattern.line == "716" }, "offers ${model.offers.map { it.pattern.line }}")
        model.begin(offer)
        drive(offer.pattern, 220.0, 900)
        assertTrue(phone.voice.played.size >= 5, "told ${phone.voice.played}")
        val told = phone.voice.played.map { it.last() }
        assertEquals(told.size, told.toSet().size)
        assertTrue(phone.voice.played.any { it.size == 2 && it[0].startsWith("voice/") })
    }

    @Test fun aRidePickedTheWrongWayRoundTurnsRound() = bench {
        val right = route("520", "Centralny")
        model.begin(route("520", "Marysin"))
        drive(right, 300.0, 60)
        assertEquals(right.headsign, assertNotNull(model.ride).pattern.headsign)
        // It stays with that, through a detour as well.
        drive(right, 360.0, 400)
        val told = model.ride!!.told.map { it.story.id }
        assertTrue(told.isNotEmpty(), "at ${model.ride!!.along}, next ${model.ride!!.upcoming.firstOrNull()?.start}")
        drive(right, 760.0, 60, aside = 200.0)
        assertTrue(model.ride!!.offRoute)
        drive(right, 820.0, 40)
        assertFalse(model.ride!!.offRoute)
        assertTrue(model.ride!!.told.map { it.story.id }.containsAll(told), "$told, then ${model.ride!!.told.map { it.story.id }}")
    }

    /** A phone in a pocket gets a position only as often as the app has asked for one. */
    private suspend fun Bench.pocket(seconds: Int, metres: (Int) -> Double, on: Pattern): Map<Int, Int> {
        val asked = mutableMapOf<Int, Int>()
        var last = 0
        repeat(seconds) { i ->
            second()
            asked[phone.every] = (asked[phone.every] ?: 0) + 1
            if (i - last < phone.every && i > 0) return@repeat
            val speed = (metres(i) - metres(last)) / (i - last).coerceAtLeast(1)
            last = i
            val along = metres(i)
            model.onFix(Fix(on.path.at(along), phone.clock, 7.0, speed, on.path.headingAt(along)))
            delay(1)
        }
        return asked
    }

    @Test fun inAPocketThePhoneRestsAndTheStoriesComeAllTheSame() {
        val told = mutableListOf<List<String>>()
        for (dark in listOf(false, true)) bench {
            val p = route("523", "Bemowo")
            model.onScreen(true)
            model.begin(p)
            model.onScreen(!dark)
            val asked = pocket(1500, { p.alongAt(120.0 + it) }, p)
            if (dark) assertTrue((asked[1] ?: 0) < 900 && asked.filterKeys { it >= 5 }.values.sum() > 500, "$asked")
            else assertTrue(asked.keys.max() <= 3, "$asked")
            told += model.heard.keys.toList()
        }
        assertTrue(told[0].size > 5)
        assertEquals(told[0], told[1])
    }

    @Test fun theRideIsOverWhenTheVehicleGoesOnWithoutThem() = bench {
        val p = route("523", "Bemowo")
        var requests = 0
        var bus = 0.0
        phone.network = { requests++; feed(p, bus, phone.clock) }
        model.onScreen(true)
        model.begin(p)
        model.onScreen(false)
        val start = p.stopAlong[2]
        pocket(400, { bus = p.alongAt(p.timeAt(start) + it); bus }, p)
        assertEquals(Stage.RIDING, model.stage)
        assertNotNull(model.vehicle, "found by itself, though the line was picked by hand")
        assertTrue(requests in 1..10, "$requests")
        // They get off, wait a moment and walk on along the same street. The bus does not wait.
        val off = bus
        val from = p.timeAt(off)
        pocket(300, { bus = p.alongAt(from + it); off + (it - 20).coerceAtLeast(0) * 1.3 }, p)
        assertEquals(Stage.ENDED, model.stage)
        assertEquals(p, model.unfinished, "if it was wrong, one tap brings it back")
        assertTrue(requests < 25, "$requests")
        assertEquals(Watch.OFF, phone.watching)
    }

    @Test fun aReportSaysWhatButNotWhereOrWhen() = bench {
        val p = route("523", "Bemowo")
        model.begin(p)
        drive(p, 300.0, 600)
        model.report()
        val url = phone.opened.single()
        assertTrue(url.all { it.code in 33..126 && it !in "\"<> #&" }, "an iPhone refuses anything else: $url")
        val text = java.net.URLDecoder.decode(url.substringAfter("?body=").replace("+", "%2B"), "UTF-8")
        assertTrue(text.startsWith("**Ta strona jest publiczna."), text)
        assertTrue("523 → ${p.headsign}" in text, text)
        assertTrue(model.ride!!.told.last().story.id in text, text)
        val at = model.here!!.at.toLatLon()
        for (secret in listOf("${at.lat}".take(6), "${at.lon}".take(6), "${phone.clock}".take(7))) assertFalse(secret in text, "$secret in $text")
        assertTrue(url.length < 2000)
        // They notice it later, when the summary is gone.
        val told = model.ride!!.told.last().story.id
        model.stopRide()
        model.again()
        model.report()
        val later = java.net.URLDecoder.decode(phone.opened.last().substringAfter("?body=").replace("+", "%2B"), "UTF-8")
        assertTrue("523 → ${p.headsign}, stopped" in later && told in later, later)
    }

    /** Under ground a phone may still get positions, from masts far away. They say nothing, and the ride goes on by the timetable. */
    @Test fun uselessPositionsDoNotHoldTheRideUp() = bench {
        val p = route("523", "Bemowo")
        model.begin(p)
        drive(p, 300.0, 60)
        val at = model.here!!
        val along = model.ride!!.along!!
        repeat(80) { second(); model.onFix(Fix(at.at, phone.clock, 400.0, null, null)) }
        assertTrue(model.ride!!.along!! > along + 200, "$along ${model.ride!!.along}")
    }

    @Test fun aRideOnHoldStaysOnHoldWhenItTurnsRound() = bench {
        val right = route("520", "Centralny")
        model.begin(route("520", "Marysin"))
        phone.voice.pause()
        assertTrue(model.held)
        drive(right, 300.0, 400)
        assertEquals(right.headsign, assertNotNull(model.ride).pattern.headsign)
        assertTrue(model.held)
        assertEquals(emptyList(), phone.voice.played, "nobody asked for a story")
        model.toggle()
        assertFalse(model.held)
        drive(right, 700.0, 300)
        assertTrue(phone.voice.played.isNotEmpty())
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

    private fun feed(p: Pattern, along: Double, time: Long, now: Long = time, to: String? = p.headsign): Answer {
        val at = p.path.at(along).toLatLon()
        return Answer("""{"positions":[{"vehicle":{"id":"9415","type":"3","agency":"0"},"routeName":"${p.line}","location":[${at.lon},${at.lat}],"timestamp":$time,"headsign":${to?.let { "\"$it\"" }}}]}""", now)
    }

    /** Lets a request that a tick has started come back. */
    private suspend fun Bench.seconds(n: Int, at: Point) = repeat(n) { second(); model.onFix(Fix(at, phone.clock, 7.0, 0.0, null)); delay(4) }

    @Test fun vehiclesLeaveTheMapWhenTheNetworkDoes() = bench {
        val p = route("716", "Piast")
        phone.network = { feed(p, 100.0, phone.clock) }
        model.onScreen(true)
        seconds(20, p.path.at(90.0))
        assertEquals(1, model.vehicles.size)
        phone.network = { throw java.io.IOException("no network") }
        seconds(12, p.path.at(90.0))
        assertEquals(1, model.vehicles.size, "one missed answer is nothing")
        seconds(40, p.path.at(90.0))
        assertEquals(emptyList(), model.vehicles)
        assertFalse(model.online)
        // What the card still says about a delay came from them, so their name has to stay beside it.
        assertTrue(model.offers.any { it.live }, "${model.offers}")
        assertTrue(model.showsLiveData)
        repeat(300) { second(); model.onFix(Fix(p.path.at(90.0), phone.clock, 7.0, 0.0, null)) }
        assertFalse(model.showsLiveData)
    }

    @Test fun aPhoneWithAWrongClockStillSeesWhoMovesWithIt() = bench {
        val p = route("716", "Piast")
        // The phone is five minutes fast. The city's clock is right.
        var along = 300.0
        phone.network = { feed(p, along, phone.clock - 302_000, phone.clock - 300_000) }
        model.onScreen(true)
        repeat(60) {
            second()
            along += 10
            model.onFix(Fix(p.path.at(along), phone.clock, 7.0, 10.0, p.path.headingAt(along)))
            delay(4)
        }
        assertTrue(kotlin.math.abs(phone.clock - model.vehicles.single().time) < 24_000, "by the clock of the phone")
        assertEquals("716", assertNotNull(model.offers.firstOrNull()).pattern.line)
        assertNotNull(model.offers.first().option.vehicle)
    }

    @Test fun aSlowNetworkIsNotAWrongClock() = bench {
        val p = route("716", "Piast")
        var written = 0L
        // The answer is written at once and takes 12 seconds to arrive.
        phone.network = { written = phone.clock; feed(p, 300.0, written - 2000, written).also { phone.clock += 12_000 } }
        model.onScreen(true)
        model.onFix(Fix(p.path.at(300.0), phone.clock, 7.0, 0.0, null))
        second()
        delay(50)
        assertEquals(written - 2000, model.vehicles.single().time)
    }

    @Test fun theLineOfThisMorningIsNotOfferedInTheEvening() = bench {
        val p = route("716", "Piast")
        model.onScreen(true)
        drive(p, 60.0, 90)
        val old = assertNotNull(model.offers.firstOrNull())
        phone.clock += 4 * 3_600_000
        model.tick()
        assertEquals(emptyList(), model.offers)
        model.begin(old)
        repeat(3) { second() }
        assertEquals(emptyList(), phone.voice.played, "no story for where the phone was hours ago")
    }

    @Test fun asksAgainWhenLocationIsTakenAway() = runBlocking(Dispatchers.Default.limitedParallelism(1)) {
        val phone = LaptopPhone(File(System.getProperty("content"))).apply { clock = 1_798_540_200_000 }
        val life = CoroutineScope(coroutineContext + Job())
        val model = AppModel(phone, life).also { it.start() }
        withTimeout(20_000) { while (model.stage != Stage.LOOKING) delay(20) }
        phone.access.value = LocationAccess.NOT_ALLOWED
        withTimeout(2000) { while (model.stage != Stage.WELCOME) delay(20) }
        phone.access.value = LocationAccess.ALLOWED
        withTimeout(2000) { while (model.stage != Stage.LOOKING) delay(20) }
        life.cancel()
    }

    @Test fun theStoryBeingToldDoesNotStartAgain() = bench {
        val p = route("13", "Kaw")
        model.rehearse(p, p.alongAt(model.stories(p).first().start - 3))
        repeat(12) { second() }
        val id = assertNotNull(model.ride?.speaking).story.id
        model.tell(id)
        assertEquals(1, phone.voice.played.size)
        model.stopRide()
        assertEquals(listOf(id), assertNotNull(model.ride).told.map { it.story.id })
    }

    @Test fun aTrialRideWaitsWhileThePhoneSleeps() = bench {
        val p = route("13", "Kaw")
        model.rehearse(p, 0.0)
        repeat(20) { second() }
        val along = assertNotNull(model.ride?.along)
        phone.clock += 600_000
        second()
        assertTrue(assertNotNull(model.ride?.along) < along + 60)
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

    @Test fun theWomanReadsWhereThereIsARecordingByHer() = bench {
        val (hers, plain) = model.library.stories.partition { s -> s.readings.any { it.language == Language.PL } }.let { (a, b) -> a.first() to b.first() }
        fun played(story: app.tramio.core.story.Story): String { model.listen(story); model.hush(); return phone.voice.played.last().single() }
        assertEquals("stories/${hers.id}/pl.m4a", played(hers), "a man unless told otherwise")
        model.choose(woman = true)
        assertEquals("stories/${hers.id}/pl-woman.m4a", played(hers))
        assertEquals("stories/${plain.id}/pl.m4a", played(plain))
        model.choose(Language.EN)
        assertEquals("stories/${hers.id}/en.m4a", played(hers), "she reads Polish only")
    }

    @Test fun aVehicleSaysWhereItGoes() = bench {
        val p = route("716", "Piast")
        var to: String? = p.headsign
        phone.network = { feed(p, 400.0, phone.clock, to = to) }
        model.onScreen(true)
        seconds(20, p.path.at(90.0))
        model.eye(model.vehicles.single())
        val offer = assertNotNull(model.eyed?.offer)
        assertEquals(p.headsign, offer.headsign)
        assertTrue(offer.option.along in 390.0..410.0, "${offer.option.along}")
        // On its way to the depot it goes a way that the timetable does not know.
        to = "Zjazd do zajezdni Ostrobramska"
        seconds(10, p.path.at(90.0))
        assertEquals(to, model.eyed?.vehicle?.headsign)
        assertNull(model.eyed?.offer)
        // Without a destination it carries nobody.
        to = null
        seconds(10, p.path.at(90.0))
        assertEquals(emptyList(), model.vehicles)
        phone.network = { throw java.io.IOException("no network") }
        seconds(50, p.path.at(90.0))
        assertNull(model.eyed, "nobody knows where it is by now")
    }

    @Test fun aStoryIsToldWithoutARide() = bench {
        model.onScreen(true)
        val story = model.library.stories.first { it.photo != null }
        model.listen(story)
        assertEquals(story, model.listening)
        assertEquals(listOf("stories/${story.id}/pl.m4a"), phone.voice.played.single(), "without a side: nobody knows where it is")
        assertEquals(story.name[Language.PL], assertNotNull(phone.voice.card).title)
        assertTrue(phone.speaking, "it may not fall silent with the screen off")
        assertEquals(Stage.LOOKING, model.stage)
        assertTrue(story.id in model.heard)
        repeat(3) { second() }
        model.toggle()
        assertTrue(model.held)
        model.toggle()
        assertFalse(model.held)
        repeat(90) { second() }
        assertNull(model.listening)
        assertNull(phone.voice.card)
        assertFalse(phone.speaking)
    }

    @Test fun aStoryOnHoldIsForgottenAfterAWhile() = bench {
        val story = model.library.stories.first()
        model.listen(story)
        repeat(3) { second() }
        model.toggle()
        repeat(9 * 60) { second() }
        assertEquals(story, model.listening, "a phone call is no reason")
        repeat(2 * 60) { second() }
        assertNull(model.listening)
        assertFalse(phone.speaking, "the phone may sleep")
    }

    @Test fun whoStopsAStoryHearsNothingMoreOfIt() = bench {
        val (a, b) = model.library.stories.take(2)
        model.listen(a)
        repeat(3) { second() }
        model.listen(b)
        assertEquals(b, model.listening)
        assertEquals(2, phone.voice.played.size)
        model.hush()
        assertNull(model.listening)
        assertFalse(phone.voice.playback.value.busy)
        assertNull(phone.voice.card)
        // The button of the notification says the same.
        model.listen(a)
        phone.voice.onStopRide()
        assertNull(model.listening)
        assertEquals(Stage.LOOKING, model.stage)
        // And so does a film.
        model.listen(a)
        val film = model.library.stories.firstNotNullOf { it.video }
        model.watch(film)
        assertNull(model.listening)
        assertEquals(listOf(film.url), phone.opened)
    }

    @Test fun aRideTakesTheSoundFromAStory() = bench {
        val story = model.library.stories.first()
        model.listen(story)
        val p = route("13", "Kaw")
        model.rehearse(p, 0.0)
        assertNull(model.listening)
        assertFalse(phone.voice.playback.value.busy)
        assertEquals("13 → ${p.headsign}", assertNotNull(phone.voice.card).title)
        // From here on a picked story belongs to the ride.
        repeat(3) { second() }
        model.listen(story)
        assertNull(model.listening)
        assertEquals(story.id, assertNotNull(model.ride).speaking?.story?.id)
        // The hold on a story is not one on the ride that follows, and its button works.
        model.stopRide()
        model.listen(story)
        model.toggle()
        model.rehearse(p, 0.0)
        assertFalse(model.held)
        model.toggle()
        assertTrue(model.held)
    }

    /** The card of a place offers it in the middle of a ride. */
    @Test fun aTopicSwitchedOnCountsForTheRideUnderWay() = bench {
        val p = route("13", "Kaw")
        val all = model.stories(p).size
        model.choose(model.taste.copy(topics = setOf(Topic.WILD)))
        model.rehearse(p, 0.0)
        second()
        val few = assertNotNull(model.ride).upcoming.size
        assertTrue(few < all)
        model.choose(model.taste.copy(topics = Topic.entries.toSet()))
        assertTrue(assertNotNull(model.ride).upcoming.size > few)
        // And between the end by mistake and the way back.
        repeat(400) { second() }
        model.stopRide()
        model.choose(model.taste.copy(topics = setOf(Topic.WILD)))
        model.goOn()
        second()
        assertTrue(assertNotNull(model.ride).upcoming.all { Topic.WILD in it.story.topics })
    }

    @Test fun aRideEndedByMistakeGoesOn() = bench {
        val p = route("716", "Piast")
        model.begin(p)
        drive(p, 0.0, 300)
        while (model.ride?.speaking != null) second()
        val told = phone.voice.played.size
        assertTrue(told > 0)
        model.stopRide()
        assertEquals(Watch.OFF, phone.watching)
        assertEquals(p, model.unfinished)
        // Closing the summary in a hurry does not take it away either.
        model.again()
        assertEquals(Stage.LOOKING, model.stage)
        assertEquals(p, model.unfinished)
        model.goOn()
        assertEquals(Stage.RIDING, model.stage)
        assertEquals(Watch.RIDING, phone.watching)
        assertNull(assertNotNull(model.ride).ended)
        assertNotNull(phone.voice.card)
        assertNull(model.unfinished)
        drive(p, 300.0, 600)
        assertTrue(phone.voice.played.size > told)
        val ids = phone.voice.played.map { it.last() }
        assertEquals(ids.size, ids.toSet().size, "nothing twice")
        model.stopRide()
        repeat(11 * 60) { second() }
        assertNull(model.unfinished, "nobody is on that bus any more")
        model.goOn()
        assertEquals(Stage.ENDED, model.stage)
    }

    @Test fun theWrongLineIsLeftAtOnce() = bench {
        model.onScreen(true)
        val p = route("716", "Piast")
        drive(p, 60.0, 90)
        val offers = model.offers.map { it.pattern.line }
        assertTrue(offers.isNotEmpty())
        model.begin(model.offers.first())
        model.stopRide()
        assertEquals(Stage.LOOKING, model.stage, "a summary of nothing helps nobody")
        assertEquals(offers, model.offers.map { it.pattern.line }, "what it knew a moment ago is still true")
    }

    @Test fun atTheTerminusThereIsNothingToGoOnWith() = bench {
        val p = route("716", "Piast")
        model.rehearse(p, p.length - 300)
        repeat(240) { second() }
        assertEquals(Stage.ENDED, model.stage)
        assertNull(model.unfinished)
    }

    @Test fun knowsWhenThePhoneComesOutOfThePocket() = bench {
        model.onScreen(true)
        val before = model.returns
        model.onScreen(false)
        phone.clock += 5_000
        model.onScreen(true)
        assertEquals(before, model.returns, "a glance at a message is not a pocket")
        model.onScreen(false)
        phone.clock += 60_000
        model.onScreen(true)
        assertEquals(before + 1, model.returns)
        // An iPhone passes through "inactive" on the way back.
        model.onScreen(false)
        phone.clock += 60_000
        model.onScreen(false)
        phone.clock += 200
        model.onScreen(true)
        assertEquals(before + 2, model.returns)
    }

    @Test fun aTrialRideGoesOnFromWhereItWas() = bench {
        val p = route("13", "Kaw")
        model.rehearse(p, 0.0)
        repeat(120) { second() }
        val along = assertNotNull(model.ride?.along)
        model.stopRide()
        repeat(60) { second() }
        model.goOn()
        assertTrue(model.isDemo)
        repeat(5) { second() }
        assertTrue(assertNotNull(model.ride?.along) in along..along + 120, "${model.ride?.along} after $along")
    }

    @Test fun nobodyWantsTheSummaryOfThisMorningInTheEvening() = bench {
        model.onScreen(true)
        val p = route("716", "Piast")
        model.begin(p)
        drive(p, 0.0, 120)
        assertTrue(phone.voice.played.isNotEmpty())
        model.stopRide()
        model.onScreen(false)
        phone.clock += 10 * 60_000
        model.onScreen(true)
        assertEquals(Stage.ENDED, model.stage)
        // Whoever listens to one of its stories again is not done with it.
        phone.clock += 21 * 60_000
        model.listen(model.ride!!.told.first().story)
        model.onScreen(true)
        assertNotNull(model.listening)
        model.hush()
        phone.clock -= 21 * 60_000
        model.onScreen(false)
        phone.clock += 30 * 60_000
        model.onScreen(true)
        assertEquals(Stage.LOOKING, model.stage)
    }

    @Test fun knowsTheLinesThatPassAPlace() = bench {
        val p = route("716", "Piast")
        val story = model.stories(p).first { it.story.modes == null }.story
        val lines = model.linesPast(story)
        assertTrue("716" in lines.map { it.first }, "$lines")
        assertEquals(lines.size, lines.toSet().size)
        fun runs(line: String) = model.network.line(line).sumOf { p -> p.starts.values.maxOf { it.size } }
        assertTrue(runs(lines.first().first) > runs(lines.last().first), "the one that comes most often is first: $lines")
    }

    @Test fun knowsWhatIsAtTheSameSpotAndWhereToGetOff() = bench {
        val all = model.library.stories
        val (a, b) = all.firstNotNullOf { s -> model.sameSpot(s).firstOrNull()?.let { s to it } }
        assertTrue(a in model.sameSpot(b))
        assertFalse(a in model.sameSpot(a))
        val stops = all.mapNotNull(model::stopBy)
        assertTrue(stops.size > all.size * 0.95, "a place that lines pass has a stop: ${stops.size} of ${all.size}")
    }

    @Test fun theLastStoryHeardComesFirst() = bench {
        val (a, b, c) = model.library.stories.take(3)
        for (s in listOf(a, b, c, a)) { model.listen(s); model.hush() }
        assertEquals(listOf(a, c, b), model.heardLast())
        // The next time the app is opened it still knows the order.
        val again = AppModel(LaptopPhone(File(System.getProperty("content"))).apply { notes += phone.notes }, CoroutineScope(Dispatchers.Default))
        assertEquals(listOf(b.id, c.id, a.id), again.heard.keys.toList())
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

    @Test fun tellsOnlyWhatTheRiderHasChosen() = bench {
        val p = route("180", "Wilanów")
        val all = model.stories(p).size
        model.choose(Taste(setOf(Topic.GLITCHES), Amount.ALL))
        val some = model.stories(p)
        assertTrue(some.isNotEmpty() && some.size < all / 2 && some.all { Topic.GLITCHES in it.story.topics }, "${some.map { it.story.id }}")
        model.choose(Taste(amount = Amount.FEW))
        assertTrue(model.stories(p).size < all / 2)
        // The next time the app is opened it still knows.
        assertEquals(Taste(amount = Amount.FEW), AppModel(phone, CoroutineScope(Dispatchers.Default)).taste)
    }

    @Test fun tellsNothingAboutTheTopicsSwitchedOff() = bench {
        val p = route("180", "Wilanów")
        model.choose(Taste(setOf(Topic.TOWERS), Amount.ALL))
        assertTrue("180" in model.linesWithStories())
        model.rehearse(p, 0.0)
        repeat(2400) { second() }
        val told = phone.voice.played.map { it.last().split('/')[1] }
        assertTrue(told.size >= 4, "$told")
        val topics = model.library.stories.associate { it.id to it.topics }
        assertTrue(told.all { Topic.TOWERS in topics.getValue(it) }, "$told")
    }

    @Test fun saysWhetherThereIsNothingOrOnlyNothingChosen() = bench {
        val p = route("180", "Wilanów")
        assertFalse(model.hiddenByTaste(p))
        val about = model.library.stories.flatMap { it.topics }.toSet()
        val without = Topic.entries.filter { topic -> model.choose(Taste(setOf(topic), Amount.ALL)); model.stories(p, p.length * 0.9).isEmpty() }
        assertTrue(about.size == Topic.entries.size)
        for (topic in without) { model.choose(Taste(setOf(topic), Amount.ALL)); assertEquals(model.stories(p, p.length * 0.9, Taste()).isNotEmpty(), model.hiddenByTaste(p, p.length * 0.9)) }
    }

    @Test fun whatWasSwitchedOffStaysOffUnderItsNewNames() {
        fun with(off: String) = AppModel(LaptopPhone(File(System.getProperty("content"))).apply { notes["topics-off"] = off }, CoroutineScope(Dispatchers.Default)).taste.topics
        assertEquals(setOf(Topic.HISTORY), with("ARCHITECTURE TRANSPORT PEOPLE CULTURE NATURE CITY"))
        assertEquals(Topic.entries.toSet() - Topic.RAILS - Topic.HOW, with("TRANSPORT"))
        assertEquals(Topic.entries.toSet() - Topic.HISTORY - Topic.FOOD, with("HISTORY FOOD"))
    }

    @Test fun aFilmEndsTheStoryAndNotTheRide() = bench {
        val p = route("180", "Wilanów")
        val film = model.library.stories.firstNotNullOf { it.video }
        model.rehearse(p, p.alongAt(model.stories(p).first().start - 3))
        repeat(9) { second() }
        assertTrue(phone.voice.playback.value.busy)
        model.watch(film)
        assertEquals(listOf(film.url), phone.opened)
        assertFalse(phone.voice.playback.value.busy || model.held)
        repeat(600) { second() }
        assertTrue(phone.voice.played.size > 1, "the next stories come as if nothing had happened")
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
