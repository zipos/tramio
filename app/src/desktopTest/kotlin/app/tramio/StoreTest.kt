package app.tramio

import app.tramio.core.story.Language
import app.tramio.model.AppModel
import app.tramio.model.Stage
import app.tramio.platform.Arrival
import app.tramio.platform.LocationAccess
import app.tramio.platform.Net
import app.tramio.platform.Source
import app.tramio.platform.Store
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.Path.Companion.toOkioPath

/** An app that carries no city, and the server it gets one from. */
class StoreTest {
    private val content = File(System.getProperty("content"))
    private val folder = Files.createTempDirectory("tramio").toFile()
    private val server = LaptopServer(content)

    @AfterTest fun tidy() { folder.deleteRecursively() }

    /** The same phone each time: what was downloaded stays. */
    private fun phone(net: Net = Net.METERED) = LaptopPhone(content, source = Source("https://example.org/warsaw", FileSystem.SYSTEM, folder.toOkioPath())).also {
        it.clock = 1_798_540_200_000
        it.net.value = net
        server.serve(it)
    }

    private fun run(test: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default.limitedParallelism(1)) {
        coroutineScope { test(); coroutineContext.job.cancelChildren() }
    }

    private suspend fun until(what: () -> Boolean) = withTimeout(20_000) { while (!what()) delay(5) }

    private val kept get() = folder.list()!!.toSet()

    @Test fun beginsWithLittle() = run {
        val model = AppModel(phone(), this)
        model.load()
        assertEquals(Stage.LOOKING, model.stage)
        assertEquals(setOf("network.bin", "library.json"), server.asked.toSet())
        assertNull(model.store.arrival)
        val (here, whole) = model.store.share(Language.PL)
        assertTrue(here in 1_000_000..3_000_000, "$here")
        assertTrue(whole > 50_000_000, "$whole")
    }

    @Test fun waitsForTheServerAndSaysSo() = run {
        server.up = false
        val model = AppModel(phone(), this)
        launch { model.load() }
        until { model.store.arrival == Arrival.NO_ANSWER }
        assertEquals(Stage.LOADING, model.stage)
        server.up = true
        model.store.again()
        until { model.stage == Stage.LOOKING }
        assertNull(model.store.arrival)
    }

    @Test fun beginsWithoutANetworkTheSecondTime() = run {
        AppModel(phone(), this).load()
        server.up = false
        server.asked.clear()
        val model = AppModel(phone(Net.NONE), this)
        model.load()
        assertEquals(Stage.LOOKING, model.stage)
        assertTrue(server.asked.isEmpty())
    }

    @Test fun aRideFetchesWhatItTells() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        model.rehearse(model.network.line("716").filter { it.headsign.contains("Piast") }.maxBy { p -> p.starts.values.maxOf { it.size } })
        until { phone.logged.any { it.startsWith("provided") } }
        assertTrue(server.asked.none { it.endsWith("pmtiles") || "/en" in it }, "only recordings in Polish")
        // Whatever comes, the rest of the ride needs no network.
        server.up = false
        repeat(1200) { phone.clock += 1000; phone.voice.pass(1.0); model.tick(); if (it % 20 == 0) delay(1) }
        assertTrue(phone.voice.played.size >= 3, "${phone.voice.played}")
        assertTrue(phone.voice.played.flatten().filter { "voice/" !in it }.all { it.startsWith(folder.path) })
    }

    @Test fun aRideWithoutRecordingsIsSilentAndForgetsNothing() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        server.up = false
        model.rehearse(model.network.line("716").filter { it.headsign.contains("Piast") }.maxBy { p -> p.starts.values.maxOf { it.size } })
        repeat(900) { phone.clock += 1000; phone.voice.pass(1.0); model.tick(); if (it % 20 == 0) delay(1) }
        assertTrue(phone.voice.played.isEmpty())
        assertTrue(model.heard.isEmpty(), "nothing was heard")
        assertTrue(model.ride!!.told.isEmpty())
        assertNull(model.ride!!.speaking)
    }

    /** In a pocket the phone sleeps from one position to the next, and only the clock on the wall goes on. */
    @Test fun missingRecordingsAreTriedAgainByTheClock() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        server.up = false
        model.begin(model.network.line("13").first())
        until { phone.logged.count { it.startsWith("no-recordings") } == 1 }
        server.up = true
        delay(2500)
        assertTrue(phone.logged.none { it.startsWith("provided") }, "not before its time")
        phone.clock += 16_000
        until { phone.logged.any { it.startsWith("provided") } }
    }

    @Test fun theSameNetworkComingBackIsWorthATry() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        server.up = false
        model.begin(model.network.line("13").first())
        until { phone.logged.any { it.startsWith("no-recordings") } }
        // It only flickers, and nobody asks again and again.
        repeat(3) { phone.net.value = Net.NONE; delay(1100); phone.net.value = Net.METERED; delay(1100) }
        assertEquals(1, phone.logged.count { it.startsWith("no-recordings") })
        server.up = true
        phone.clock += 9_000
        until { phone.logged.any { it.startsWith("provided") } }
    }

    /** Tapped in a ride, a story says that it is on its way. A second tap changes nothing. */
    @Test fun aStoryOnItsWaySaysSo() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        model.begin(model.network.line("13").first())
        val story = model.library.stories.last { !model.store.has("stories/${it.id}/pl.m4a") && it.id !in model.passes(model.ride!!.pattern) }
        val serve = phone.server
        var open = false
        phone.server = { url -> val got = serve(url); if (server.asked.last().contains("/${story.id}/")) while (!open) delay(5); got }
        repeat(2) { model.tell(story.id) }
        delay(100)
        assertEquals(story, model.awaited)
        open = true
        until { phone.voice.played.isNotEmpty() }
        delay(100)
        assertEquals(1, phone.voice.played.size)
        assertNull(model.awaited)
        // And one that cannot be had is not awaited for ever.
        server.up = false
        val other = model.library.stories.first { !model.store.has("stories/${it.id}/pl.m4a") }
        model.tell(other.id)
        until { model.lost == other }
        assertNull(model.awaited)
    }

    @Test fun ofTwoStoriesTappedTheLastOneIsTold() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        model.begin(model.network.line("13").first())
        val (slow, quick) = model.stories(model.ride!!.pattern).map { it.story.id }.take(2)
        val serve = phone.server
        // Nothing has come when they are tapped, and the first one takes longer.
        var open = false
        phone.server = { url -> val got = serve(url); if (server.asked.last().contains("/$slow/")) while (!open) delay(5); got }
        model.tell(slow)
        model.tell(quick)
        until { phone.voice.played.isNotEmpty() }
        open = true
        until { model.store.has("stories/$slow/pl.m4a") }
        delay(50)
        assertEquals(1, phone.voice.played.size)
        assertEquals(quick, model.ride!!.speaking?.story?.id)
    }

    @Test fun aStoryIsFetchedWhenItIsWanted() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        val (one, other) = model.library.stories.filter { it.readings.isEmpty() }
        model.listen(one)
        assertEquals(one, model.listening)
        until { phone.voice.played.isNotEmpty() }
        assertTrue(one.id in model.heard)
        server.up = false
        model.listen(other)
        until { model.lost != null }
        assertEquals(other, model.lost)
        assertNull(model.listening)
        assertFalse(other.id in model.heard)
        assertEquals(1, phone.voice.played.size)
        // What is here is here.
        model.listen(one)
        assertNull(model.lost)
        assertEquals(2, phone.voice.played.size)
    }

    @Test fun changedOnesMindWhileItWasComing() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        model.listen(model.library.stories.first())
        model.hush()
        delay(200)
        assertTrue(phone.voice.played.isEmpty())
        assertTrue(model.heard.isEmpty())
    }

    @Test fun theMapIsStreamedUntilItIsHere() = run {
        val phone = phone()
        val store = Store(phone)
        store.open()
        assertTrue(store.url("map/warsaw.pmtiles").startsWith("https://example.org/warsaw/f/"))
        assertTrue(store.url("map/fonts").startsWith("file://"), "the app's own")
        store.bring(listOf("map/warsaw.pmtiles"))
        assertTrue(store.url("map/warsaw.pmtiles").startsWith("file://${folder.path}/"))
    }

    @Test fun allOfItComesOverWifiOnly() = run {
        val phone = phone(Net.METERED)
        val model = AppModel(phone, this)
        model.start()
        until { model.stage == Stage.LOOKING }
        delay(150)
        assertTrue(server.asked.none { it.endsWith("m4a") || it.endsWith("pmtiles") }, "nothing of this over mobile data")
        phone.net.value = Net.FREE
        until { phone.logged.any { it.startsWith("whole-city") } }
        assertFalse(model.store.filling)
        val (here, whole) = model.store.share(Language.PL)
        assertEquals(whole, here)
        assertTrue(server.asked.none { "/en" in it })
        assertEquals(server.asked.size, server.asked.toSet().size, "nothing twice")
        model.clearCity()
        until { kept.size == 3 }
        assertFalse(model.store.auto)
        assertTrue(model.store.has("network.bin"))
        assertFalse(model.store.has("map/warsaw.pmtiles"))
    }

    @Test fun orNowIfTheRiderSaysSo() = run {
        val phone = phone(Net.METERED)
        val model = AppModel(phone, this)
        model.start()
        until { model.stage == Stage.LOOKING }
        model.fillNow()
        until { phone.logged.any { it.startsWith("whole-city") } }
    }

    /** Something new in the city: a story has another name, and a recording other words. */
    private fun renewed(some: String) {
        server.change(some, "read anew".encodeUtf8())
        server.change("library.json", File(content, "library.json").readText().replaceFirst("\"name\":{\"pl\":\"", "\"name\":{\"pl\":\"Nowe: ").encodeUtf8())
    }

    private val AppModel.isNew get() = library.stories.any { it.name.pl.startsWith("Nowe: ") }

    @Test fun aNewerCityTakesOverAsSoonAsNobodyRides() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        val some = "stories/${model.library.stories.first().id}/pl.m4a"
        model.store.bring(listOf(some))
        val old = File(model.store.place(some))
        assertTrue(old.isFile)
        val p = model.network.line("716").first()
        renewed(some)
        model.rehearse(p)
        model.store.tend(Net.METERED, Language.PL)
        repeat(5) { model.tick() }
        assertFalse(model.isNew, "a ride goes on with the city it began in")
        assertEquals(old, File(model.store.place(some)))
        model.stopRide()
        model.again()
        model.tick()
        assertTrue(model.isNew)
        assertFalse(model.store.waiting)
        assertFalse(model.store.has(some))
        assertEquals("read anew", model.store.bytes(some).decodeToString())
        until { !old.exists() }
        // A line looked at before, and the ride that can still be gone on with, belong to the old one. Both work.
        assertTrue(model.stories(p).isNotEmpty())
        model.goOn()
        repeat(5) { phone.clock += 1000; model.tick() }
        assertEquals(Stage.RIDING, model.stage)
        // And it is the city of the next start.
        server.up = false
        val second = AppModel(phone(Net.NONE), this)
        second.load()
        assertTrue(second.isNew)
    }

    @Test fun aLinePickedBeforeANewerCityCameIsRiddenInThatOne() = run {
        val phone = phone().apply { access.value = LocationAccess.NOT_ALLOWED }
        val model = AppModel(phone, this)
        model.load()
        model.begin(model.network.line("716").first())
        val headsign = model.network.line("716").first().headsign
        renewed("stories/${model.library.stories.first().id}/pl.m4a")
        model.store.tend(Net.METERED, Language.PL)
        model.tick()
        assertTrue(model.isNew)
        model.onScreen(true)
        assertEquals(Stage.RIDING, model.stage)
        assertEquals(headsign, model.ride!!.pattern.headsign)
        assertTrue(model.network.patterns.any { it === model.ride!!.pattern })
    }

    @Test fun aNewerCityThatCameLastTimeIsThereFromTheStart() = run {
        val first = AppModel(phone(), this)
        first.load()
        renewed("stories/${first.library.stories.first().id}/pl.m4a")
        first.store.tend(Net.METERED, Language.PL)
        val second = AppModel(phone(), this)
        second.load()
        assertTrue(second.isNew)
    }

    @Test fun oneFileThatCannotBeHadDoesNotKeepTheOthersAway() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        val files = model.library.stories.take(6).map { "stories/${it.id}/pl.m4a" }
        server.broken += files[1]
        assertTrue(runCatching { model.store.bring(files) }.isFailure)
        assertEquals(files - files[1], files.filter(model.store::has))
    }

    @Test fun whatHasComeSoFarCanBeRemoved() = run {
        val phone = phone()
        val model = AppModel(phone, this)
        model.load()
        assertFalse(model.store.spare)
        model.store.bring(listOf("stories/${model.library.stories.first().id}/pl.m4a"))
        assertTrue(model.store.spare)
        model.clearCity()
        until { kept.size == 3 }
        assertFalse(model.store.spare)
    }

    @Test fun aCityThatCannotBeReadIsNotLetIn() = run {
        AppModel(phone(), this).load()
        server.change("library.json", "{\"stories\": 12}".encodeUtf8())
        val phone = phone()
        val first = AppModel(phone, this)
        first.start()
        until { phone.logged.any { it.startsWith("no-download") } }
        val second = AppModel(phone(), this)
        second.load()
        assertEquals(Stage.LOOKING, second.stage)
        assertTrue(second.library.stories.size > 100)
    }

    @Test fun halfAFileIsNoFile() = run {
        val phone = phone()
        val store = Store(phone)
        store.open()
        val good = phone.server
        phone.server = { "Welcome to the hotel".encodeToByteArray() }
        assertTrue(runCatching { store.bring(listOf("map/warsaw.pmtiles")) }.isFailure)
        assertFalse(store.has("map/warsaw.pmtiles"))
        phone.server = good
        // Several at once ask for the same file, and it comes once.
        server.asked.clear()
        coroutineScope { repeat(5) { launch { assertNotNull(store.bytes("map/warsaw.pmtiles")) } } }
        assertEquals(1, server.asked.size)
        assertContentEquals(File(content, "map/warsaw.pmtiles").readBytes(), store.bytes("map/warsaw.pmtiles"))
        // What broke off in the middle is gone after the next start.
        File(folder, "abc.m4a.part").writeText("x")
        Store(phone).open()
        assertTrue(kept.none { it.endsWith(".part") })
    }

    @Test fun anAppWithItsCityInsideNeverAsks() = run {
        val phone = LaptopPhone(content).also { it.clock = 1_798_540_200_000; server.serve(it) }
        val model = AppModel(phone, this)
        model.start()
        until { model.stage == Stage.LOOKING }
        delay(50)
        assertFalse(model.store.downloads)
        assertTrue(server.asked.isEmpty())
        assertEquals("stories/x/pl.m4a", model.store.place("stories/x/pl.m4a"))
    }
}
