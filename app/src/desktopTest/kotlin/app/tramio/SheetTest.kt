package app.tramio

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import app.tramio.core.Fix
import app.tramio.core.live.Vehicle
import app.tramio.core.recognise.Certainty
import app.tramio.core.story.Story
import app.tramio.model.AppModel
import app.tramio.model.Stage
import app.tramio.platform.LocationAccess
import app.tramio.ui.About
import app.tramio.ui.AppleLook
import app.tramio.ui.Detent
import app.tramio.ui.Layers
import app.tramio.ui.LocalMapStandIn
import app.tramio.ui.Look
import app.tramio.ui.MapStandIn
import app.tramio.ui.MaterialLook
import app.tramio.ui.Page
import app.tramio.ui.Screen
import app.tramio.ui.Wish
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.jetbrains.skia.Bitmap
import org.jetbrains.skiko.MainUIDispatcher

/** The real screens in a scene without a window, under a finger. */
class SheetTest {
    private class Hand(val phone: LaptopPhone, val model: AppModel, look: Look, scope: CoroutineScope, private val frame: Int = 16) {
        var ms = 0L
        lateinit var layers: Layers
        /** What the map would tell about the places it shows, as long as somebody wants to know. */
        var sight: ((List<Story>) -> Unit)? = null
        val scene = ImageComposeScene(412, 915, Density(1f), scope.coroutineContext) {
            val inside = rememberCoroutineScope()
            val made = remember { Layers(model, inside, look.spring()).also { layers = it } }
            CompositionLocalProvider(LocalMapStandIn provides MapStandIn { _, _, _, onSight, _ -> sight = onSight; Box(Modifier.fillMaxSize().background(Color.Magenta)) }) { Screen(model, made, look, false) }
        }
        val base get() = layers.base.standing
        val card get() = layers.card.standing

        fun second() { phone.clock += 1000; phone.voice.pass(1.0); model.tick() }

        /** Does something and lets everything come to rest. */
        suspend fun then(what: () -> Unit) { what(); rest(1300) }

        suspend fun pass(time: Int, step: Int = frame) { var left = time; while (left > 0) { ms += step; left -= step; scene.render(ms * 1_000_000); yield(); yield() } }

        /** Time in which nobody looks and no finger moves: fewer pictures of it will do. */
        suspend fun rest(time: Int) = pass(time, maxOf(frame, 64))

        /** Pulls from one height to another in 0.3 s, like somebody in a hurry. The phone draws when it can. */
        suspend fun pull(from: Float, to: Float, meanwhile: (at: Int) -> Unit = {}) {
            val began = ms
            fun send(what: PointerEventType, y: Float, at: Long) = scene.sendPointerEvent(what, Offset(200f, y), timeMillis = began + at, type = PointerType.Touch)
            send(PointerEventType.Press, from, 0)
            for (t in 10L..300L step 10) {
                while (ms + frame <= began + t) pass(frame)
                send(PointerEventType.Move, from + (to - from) * t / 300, t)
                meanwhile(t.toInt())
            }
            send(PointerEventType.Release, to, 300)
            while (ms < began + 300) pass(frame)
        }

        /** Lets go only once the finger rests: how far it went decides, not how fast. */
        suspend fun carry(from: Float, to: Float) {
            fun send(what: PointerEventType, y: Float) = scene.sendPointerEvent(what, Offset(200f, y), timeMillis = ms, type = PointerType.Touch)
            send(PointerEventType.Press, from); pass(frame)
            for (i in 1..20) { send(PointerEventType.Move, from + (to - from) * i / 20); pass(frame) }
            repeat(12) { send(PointerEventType.Move, to); pass(frame) }
            send(PointerEventType.Release, to); rest(1300)
        }

        suspend fun tap(x: Float, y: Float) {
            fun send(what: PointerEventType) = scene.sendPointerEvent(what, Offset(x, y), timeMillis = ms, type = PointerType.Touch)
            send(PointerEventType.Press); pass(80); send(PointerEventType.Release); rest(1300)
        }

        /** The first row that begins at the top of the full sheet, and how far it is out of sight. */
        fun row() = layers.base.list!!.let { it.layoutInfo.visibleItemsInfo.first().key to it.firstVisibleItemScrollOffset }

        /** True if the sheet covers the map nearly up to the top. */
        fun tall(): Boolean {
            val at = Bitmap.makeFromImage(scene.render(ms * 1_000_000)).asComposeImageBitmap().toPixelMap()[3, 330]
            return at != Color.Magenta
        }
    }

    private fun riding(speaking: Boolean = true, test: suspend Hand.() -> Unit) = runBlocking(MainUIDispatcher) {
        val phone = LaptopPhone(File(System.getProperty("content"))).apply { clock = 1_798_540_200_000 }
        val model = AppModel(phone, this)
        model.load()
        val p = model.network.line("716").filter { it.headsign.contains("Piast") }.maxBy { p -> p.starts.values.maxOf { it.size } }
        model.rehearse(p, p.alongAt(model.stories(p).first().start - 3))
        val hand = Hand(phone, model, material, this)
        if (speaking) while (model.ride?.speaking == null) hand.second() else hand.second()
        hand.rest(3000)
        hand.test()
        hand.scene.close()
    }

    private val material = MaterialLook { if (it) darkColorScheme() else lightColorScheme() }

    @Test fun aPullLeadsToTheNextRestAndNoFarther() = riding {
        assertEquals(Detent.FIT, base)
        pull(500f, 800f); rest(1300)
        assertEquals(Detent.MINI, base)
        pull(860f, 560f); rest(1300)
        assertEquals(Detent.FIT, base)
        pull(700f, 250f); rest(1300)
        assertEquals(Detent.TALL, base)
        // Fast and far, but it began at the top: the card comes first.
        pull(150f, 420f); rest(1300)
        assertEquals(Detent.FIT, base)
        // A finger that carries it all the way down means it.
        carry(700f, 250f)
        assertEquals(Detent.TALL, base)
        carry(120f, 850f)
        assertEquals(Detent.MINI, base)
        assertEquals(Stage.RIDING, model.stage)
        // There is nothing below that: a ride is not thrown away by a pull.
        carry(850f, 912f)
        assertEquals(Detent.MINI, base)
        assertEquals(Stage.RIDING, model.stage)
    }

    @Test fun aStepBackTakesAwayOneThingAndNeverTheRide() = riding {
        val story = model.library.stories.first { it.id !in model.passes(model.ride!!.pattern) }
        then { layers.showRoute() }
        then { layers.open(story, listed = true) }
        assertEquals(Detent.FIT to Detent.MINI, card to base)
        assertEquals(Wish.Near(story.at), layers.wish)
        carry(560f, 200f)
        then { layers.page = Page.Settings }
        val steps = mutableListOf<String>()
        while (layers.canGoBack) {
            then { layers.back() }
            steps += "${if (layers.page != null) "page " else ""}${if (layers.isOpen) "card $card " else ""}$base"
        }
        assertEquals(listOf("card TALL MINI", "card FIT MINI", "TALL", "FIT", "MINI"), steps)
        assertNull(layers.place, "nothing is left of the card")
        assertEquals(Wish.Rider, layers.wish)
        assertEquals(Stage.RIDING, model.stage)
    }

    @Test fun aMapInTheRidersHandsStaysThereUntilTheyWantItBack() = riding {
        then { layers.touched() }
        assertEquals(Detent.MINI to Wish.Fingers, base to layers.wish)
        assertTrue(layers.away)
        // The next story neither moves the map nor lifts the sheet.
        while (model.ride?.speaking != null) second()
        while (model.ride?.speaking == null) second()
        rest(1300)
        assertEquals(Detent.MINI to Wish.Fingers, base to layers.wish)
        // A place opened and closed leaves both as they were.
        val story = model.ride!!.upcoming.last().story
        then { layers.open(story) }
        assertEquals(Detent.FIT to Wish.Seen(story.at), card to layers.wish)
        then { layers.land() }
        assertEquals(Detent.MINI to Wish.Fingers, base to layers.wish)
        assertNull(layers.place)
        // One step back, or the button, or the phone out of the pocket: with the rider again.
        then { layers.back() }
        assertEquals(Detent.FIT to Wish.Rider, base to layers.wish)
        assertFalse(layers.away)
        then { layers.city() }
        assertEquals(Detent.MINI to Wish.City, base to layers.wish)
        then { layers.returned() }
        assertEquals(Detent.FIT to Wish.Rider, base to layers.wish)
    }

    @Test fun theCardOfAPlaceIsPulledAwayOrPushedAside() = riding {
        val story = model.ride!!.upcoming.last().story
        then { layers.open(story, listed = true) }
        pull(600f, 860f); rest(1500)
        assertFalse(layers.isOpen)
        assertNull(layers.place)
        assertEquals(Detent.FIT, base, "the ride stands again where it stood")
        // The row of the ride in front of it can be pulled up. Then the card goes.
        then { layers.open(story, listed = true) }
        pull(870f, 560f); rest(1500)
        assertEquals(Detent.FIT, base)
        assertNull(layers.place)
        // What is told goes on in the sheet of the ride.
        then { layers.open(story, listed = true) }
        then { layers.listen(story) }
        assertEquals(story, model.ride?.speaking?.story)
        assertNull(layers.place)
        assertEquals(Detent.FIT, base)
    }

    @Test fun aLookAtAStopEndsAtTheSameRowOfTheList() = riding {
        val told = model.ride!!.speaking
        then { layers.showRoute() }
        layers.base.list!!.scrollToItem(9, 20)
        rest(300)
        val row = row()
        val list = layers.base.list!!.layoutInfo
        val halt = list.visibleItemsInfo.filter { "${it.key}".startsWith("stop ") }[3]
        // The head of a full sheet pushes its list down by so much.
        tap(200f, 915 - layers.base.pixels + 36 + halt.offset + halt.size / 2)
        val about = layers.about as About.Halt
        val p = model.ride!!.pattern
        assertEquals("stop ${p.stopAlong[p.stops.indexOfFirst { it.name == about.station.name }]}", halt.key)
        assertEquals(Detent.FIT to Detent.MINI, card to base)
        assertEquals(Wish.Near(about.at), layers.wish)
        // One of the lines that stop there, and back to the stop.
        then { layers.page = Page.Lines(model.linesFrom(about.station).first()) }
        then { layers.back() }
        assertEquals(about to Detent.FIT, layers.about to card)
        second()
        then { layers.back() }
        assertNull(layers.about)
        assertEquals(Detent.TALL to Wish.Rider, base to layers.wish)
        assertEquals(row, row())
        assertEquals(Stage.RIDING to told, model.stage to model.ride!!.speaking)
        assertFalse(model.held)
        // The same by a pull and by a tap on the map.
        val (station, at) = about
        then { layers.open(station, at, listed = true) }
        pull(600f, 860f); rest(1500)
        assertEquals(Detent.TALL to row, base to row())
        then { layers.open(station, at, listed = true) }
        then { layers.land() }
        assertEquals(Detent.TALL to row, base to row())
        assertEquals(told, model.ride!!.speaking)
    }

    /** Its lists would have it twice, and a list with the same row twice takes the app down. */
    @Test fun aStoryCanBeHeardTwiceInARide() = riding {
        val first = model.ride!!.speaking!!.story
        then { model.skip() }
        repeat(2) {
            then { layers.open(first, listed = true) }
            then { layers.listen(first) }
            assertEquals(first, model.ride!!.speaking!!.story)
            then { layers.showRoute() }
            then { model.skip() }
        }
        then { layers.listen(first) }
        then { model.stopRide() }
        assertEquals(1, model.ride!!.told.count { it.story.id == first.id })
    }

    @Test fun theSummaryComesBackFromUnderACard() = riding {
        then { model.stopRide() }
        val story = model.ride!!.told.first().story
        then { layers.open(story, listed = true) }
        assertEquals(Detent.FIT to Detent.GONE, card to base)
        then { layers.touched() }
        assertNull(layers.place)
        assertEquals(Detent.FIT to Wish.Fingers, base to layers.wish)
        // The same once a story told from there is over.
        then { layers.open(story, listed = true) }
        then { layers.listen(story) }
        then { layers.city() }
        assertEquals(Detent.MINI to Detent.GONE, card to base)
        while (model.listening != null) second()
        rest(1500)
        assertEquals(Detent.FIT, base)
    }

    @Test fun aCardCaughtOnItsWayOutIsStillOpen() = riding {
        val story = model.ride!!.upcoming.last().story
        then { layers.open(story, listed = true) }
        layers.close()
        pass(64)
        assertFalse(layers.isOpen)
        pull(700f, 450f); rest(1500)
        assertTrue(card != Detent.GONE && layers.isOpen, "$card, open: ${layers.isOpen}")
        while (layers.isOpen) then { layers.back() }
        assertNull(layers.place)
        assertEquals(Detent.FIT, base)
    }

    @Test fun theSummaryGoesAwayLikeEverythingElse() = riding {
        then { model.stopRide() }
        assertEquals(Stage.ENDED, model.stage)
        assertTrue(layers.canGoBack)
        pull(700f, 900f); rest(1500)
        assertEquals(Stage.LOOKING, model.stage)
        assertEquals(Detent.FIT, base)
        assertNotNull(model.unfinished)
        then { model.goOn() }
        then { model.stopRide() }
        then { layers.back() }
        assertEquals(Stage.LOOKING, model.stage)
    }

    @Test fun aStoryToldWithoutARideGoesOnInARow() = runBlocking(MainUIDispatcher) {
        val phone = LaptopPhone(File(System.getProperty("content"))).apply { clock = 1_798_540_200_000 }
        val model = AppModel(phone, this)
        model.load()
        with(Hand(phone, model, AppleLook, this)) {
            rest(2000)
            val story = model.library.stories.first { it.photo != null }
            then { layers.open(story) }
            assertEquals(Detent.FIT, card)
            then { layers.listen(story) }
            assertEquals(story, model.listening)
            // Off to look at the map: the voice goes on.
            then { layers.touched() }
            assertEquals(Detent.MINI, card)
            assertEquals(story, model.listening)
            pull(860f, 560f); rest(1300)
            assertEquals(Detent.FIT, card)
            pull(650f, 900f); rest(1300)
            assertEquals(Detent.MINI, card)
            // Back to the rider on the map is no word against the voice either.
            then { layers.home() }
            assertEquals(Detent.MINI to Wish.Rider, card to layers.wish)
            assertEquals(story, model.listening)
            // Neither is a look at a stop.
            val stop = model.network.stations.first { it.name == "Centrum" }
            then { layers.open(stop, stop.at) }
            assertEquals(Detent.FIT to About.Halt(stop, stop.at), card to layers.about)
            assertEquals(story, model.listening)
            then { layers.back() }
            assertEquals(Detent.MINI to story, card to layers.place)
            assertEquals(story to Wish.Rider, model.listening to layers.wish)
            // It is over: a row that says so helps nobody.
            while (model.listening != null) second()
            rest(1500)
            assertNull(layers.place)
            assertEquals(Detent.FIT, base)
            // Put away while it speaks, it falls silent.
            then { layers.open(story) }
            then { layers.listen(story) }
            then { layers.back() }
            assertNull(model.listening)
            assertNull(layers.place)
            scene.close()
        }
    }

    /** A model with the whole city, and nobody on their way yet. */
    private fun looking(access: LocationAccess = LocationAccess.ALLOWED, test: suspend Hand.() -> Unit) = runBlocking(MainUIDispatcher) {
        val phone = LaptopPhone(File(System.getProperty("content"))).apply { clock = 1_798_540_200_000; this.access.value = access }
        val model = AppModel(phone, this)
        model.load()
        val hand = Hand(phone, model, material, this)
        hand.rest(2000)
        hand.test()
        hand.scene.close()
    }

    @Test fun whoeverLooksAroundOnTheMapSeesInTheSheetWhatItShows() = looking {
        val all = model.library.stories
        assertNull(sight, "with the rider nobody wants to know")
        assertNull(layers.free)
        then { layers.touched() }
        assertNull(layers.free, "not before the map has come to rest")
        then { sight!!(all.take(12)) }
        assertEquals(12, layers.free?.size)
        then { layers.touched(); sight!!(all.takeLast(3)) }
        assertEquals(3, layers.free?.size)
        then { sight!!(emptyList()) }
        assertEquals(0, layers.free?.size)
        then { layers.raise() }
        then { layers.city() }
        then { sight!!(all) }
        assertEquals(all.size, layers.free?.size)
        // A place out of the list and back: the same list at the same row, whatever the map has shown meanwhile.
        then { layers.raise() }
        pull(700f, 250f); rest(1300)
        assertEquals(Detent.TALL, base)
        layers.base.list!!.scrollToItem(6, 10)
        rest(300)
        val row = row()
        then { layers.open(all.first(), listed = true) }
        assertNull(sight, "a card open over the map leaves the list alone")
        then { layers.back() }
        assertEquals(Detent.TALL to Wish.City, base to layers.wish)
        assertEquals(row to all.size, row() to layers.free?.size)
        // A vehicle that was tapped, and is lost when the network goes: the map is with the rider, and the old list is not back.
        val way = model.network.line("523").first()
        then { layers.eye(Vehicle("9415", way.line, way.mode, way.headsign, way.path.at(900.0), null, phone.clock, 0, emptyList(), "9415")) }
        assertNotNull(model.eyed)
        then { model.eye(null) }
        assertNull(layers.free)
        then { layers.city() }
        then { sight!!(all) }
        // With the rider again everything is as before.
        then { layers.home() }
        assertNull(layers.free)
        assertNull(sight)
    }

    @Test fun theRidersOwnLineComesBeforeThePlacesOnTheMap() = looking {
        then { layers.touched() }
        then { sight!!(model.library.stories.take(12)) }
        assertNotNull(layers.free)
        model.onScreen(true)
        val p = model.network.line("523").maxBy { p -> p.starts.values.maxOf { it.size } }
        for (i in 0 until 120) {
            val along = p.alongAt(p.timeAt(900.0) + i)
            model.onFix(Fix(p.path.at(along), phone.clock, 6.0, 8.0, p.path.headingAt(along)))
            second()
            if (model.offers.isNotEmpty() && model.certainty != Certainty.LOOKING) break
        }
        rest(1300)
        assertTrue(model.certainty != Certainty.LOOKING)
        assertNull(layers.free)
        assertTrue(layers.away, "and the map stays where it is")
        then { layers.home() }
        assertNull(layers.free)
    }

    @Test fun beforeTheFirstRideTheCityCanBeLookedAtToo() = looking(LocationAccess.NOT_ALLOWED) {
        assertEquals(Stage.WELCOME, model.stage)
        then { layers.city() }
        then { sight!!(model.library.stories) }
        assertEquals(Detent.MINI to model.library.stories.size, base to layers.free?.size)
        pull(860f, 560f); rest(1300)
        pull(700f, 250f); rest(1300)
        assertEquals(Detent.TALL, base)
        then { layers.back() }
        then { layers.back() }
        assertNull(layers.free)
        assertEquals(Detent.FIT to Wish.Rider, base to layers.wish)
    }

    @Test fun theSheetFollowsTheFingerWhateverHappensInIt() {
        val lost = mutableListOf<String>()
        for ((name, look) in listOf("apple" to AppleLook, "material" to material)) for (frame in listOf(16, 600)) for (wait in -240..960 step 240) runBlocking(MainUIDispatcher) {
            val phone = LaptopPhone(File(System.getProperty("content"))).apply { clock = 1_798_540_200_000 }
            val model = AppModel(phone, this)
            model.load()
            val p = model.network.line("716").filter { it.headsign.contains("Piast") }.maxBy { p -> p.starts.values.maxOf { it.size } }
            model.rehearse(p, p.alongAt(model.stories(p).first().start - 3))
            val hand = Hand(phone, model, look, this, frame)
            while (model.ride?.speaking == null) hand.second()
            hand.rest(3000)
            assertFalse(hand.tall())
            // The story ends, before the finger comes or while it is pulling, and its card makes room for the next one.
            fun end() { while (model.ride?.speaking != null) hand.second() }
            if (wait >= 0) { end(); hand.pass(wait) }
            hand.pull(700f, 200f) { if (it == -wait) end() }
            assertNull(model.ride?.speaking)
            hand.rest(2500)
            if (!hand.tall()) lost += "$name, a picture every $frame ms, $wait ms after the story"
            hand.scene.close()
        }
        assertEquals(emptyList(), lost)
    }
}
