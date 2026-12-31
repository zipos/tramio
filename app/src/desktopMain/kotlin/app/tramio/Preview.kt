package app.tramio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.expressiveLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.tramio.core.Fix
import app.tramio.core.geo.Point
import app.tramio.core.geo.toLatLon
import app.tramio.core.network.Pattern
import app.tramio.core.ride.Amount
import app.tramio.core.ride.Taste
import app.tramio.core.story.Language
import app.tramio.core.story.Story
import app.tramio.core.story.Topic
import app.tramio.model.AppModel
import app.tramio.model.Stage
import app.tramio.platform.Answer
import app.tramio.platform.LocationAccess
import app.tramio.platform.Net
import app.tramio.platform.Source
import app.tramio.platform.Store
import app.tramio.ui.Aim
import app.tramio.ui.AppleLook
import app.tramio.ui.ChosenStop
import app.tramio.ui.Clear
import app.tramio.ui.LocalMapStandIn
import app.tramio.ui.MapStandIn
import app.tramio.ui.Marks
import app.tramio.ui.MaterialLook
import app.tramio.ui.Paint
import app.tramio.ui.PlaceLayers
import app.tramio.ui.Root
import app.tramio.ui.RouteLayers
import app.tramio.ui.StopLayers
import app.tramio.ui.behind
import app.tramio.ui.Scene
import app.tramio.ui.Tramio
import app.tramio.ui.View
import app.tramio.ui.ground
import app.tramio.ui.mapStyle
import app.tramio.ui.toPosition
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.hct.Hct
import com.materialkolor.scheme.SchemeTonalSpot
import com.materialkolor.scheme.SchemeVibrant
import java.io.File
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skiko.MainUIDispatcher
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.map.MapRuntime
import org.maplibre.compose.map.createMapRuntime
import org.maplibre.compose.style.BaseStyle

private const val WIDTH = 412
private const val HEIGHT = 915
private const val DENSITY = 2f

/** One picture: how to get the app into a state, then what to press. */
private class Shot(val name: String, val server: Boolean = false, val dark: Boolean = false, val language: Language = Language.PL, val small: Boolean = false, val wide: Int = if (small) 360 else WIDTH, val font: Float = if (small) 1.6f else 1f, val press: suspend Stage3.() -> Unit = {}, val setUp: suspend Stage3.() -> Unit)

/** The app on the bench: a model, a phone wound by hand and a scene to draw. */
private class Stage3(val phone: LaptopPhone, val model: AppModel) {
    lateinit var scene: ImageComposeScene
    var nanos = 0L

    suspend fun frames(n: Int, millis: Int = 16) = repeat(n) { nanos += millis * 1_000_000L; scene.render(nanos); yield() }

    /** Lets loading and springs finish. Nobody sees these frames, so there are few of them. */
    suspend fun settle() { repeat(6) { frames(4, 48); delay(40) } ; frames(10, 48) }

    suspend fun tap(x: Float, y: Float) {
        scene.sendPointerEvent(PointerEventType.Press, Offset(x * DENSITY, y * DENSITY)); frames(3)
        scene.sendPointerEvent(PointerEventType.Release, Offset(x * DENSITY, y * DENSITY)); settle()
    }

    suspend fun drag(fromY: Float, toY: Float, x: Float = 200f) {
        // A finger: lists do not follow a mouse.
        fun send(what: PointerEventType, y: Float) = scene.sendPointerEvent(what, Offset(x, y) * DENSITY, timeMillis = nanos / 1_000_000, type = PointerType.Touch)
        send(PointerEventType.Press, fromY); frames(1)
        repeat(12) { i -> send(PointerEventType.Move, fromY + (toY - fromY) * (i + 1) / 12); frames(1) }
        repeat(4) { send(PointerEventType.Move, toY); frames(2) }
        send(PointerEventType.Release, toY); settle()
    }

    fun second() { phone.clock += 1000; phone.voice.pass(1.0); model.tick() }

    fun route(line: String, headsign: String): Pattern =
        model.network.line(line).filter { it.headsign.contains(headsign, true) }.maxBy { p -> p.starts.values.maxOf { it.size } }

    /** Drives a pattern in front of the recogniser, with or without the city's live data. */
    suspend fun drive(p: Pattern, from: Double, seconds: Int, live: Boolean) {
        model.onScreen(true)
        val begin = p.timeAt(from)
        if (live) phone.network = { Answer(traffic(p, begin + (phone.clock - start) / 1000.0)) }
        repeat(seconds) { i ->
            val along = p.alongAt(begin + i)
            model.onFix(Fix(p.path.at(along), phone.clock, 6.0, 8.0, p.path.headingAt(along)))
            second(); yield(); if (i % 8 == 1) delay(25)
        }
    }

    val start = phone.clock

    private fun traffic(mine: Pattern, second: Double): String {
        val others = model.network.near(mine.path.at(mine.alongAt(second))).filter { it.starts.values.maxOf { s -> s.size } > 40 }.distinctBy { it.line }.take(14)
        fun one(p: Pattern, along: Double, id: String): String {
            val at = p.path.at(along).toLatLon()
            val next = p.stopAlong.indexOfFirst { it > along }.coerceAtLeast(0)
            val calls = (next until minOf(next + 3, p.stops.size)).joinToString(",") { """{"sequence":$it,"name":"${p.stops[it].name}"}""" }
            return """{"vehicle":{"id":"$id","type":"${if (p.mode == app.tramio.core.network.Mode.TRAM) 0 else 3}","agency":"0"},"routeName":"${p.line}","location":[${at.lon},${at.lat}],"timestamp":${phone.clock},"bearing":${p.path.headingAt(along)},"delay":120000,"headsign":"${p.headsign}","upcomingStops":[$calls]}"""
        }
        val rest = others.filter { it.line != mine.line }.mapIndexed { i, p ->
            val pass = p.path.project(mine.path.at(mine.alongAt(start.let { second }))).along
            one(p, (pass + (i * 397) % 1500 - 700).coerceIn(0.0, p.length), "4${i}21")
        }
        return """{"positions":[${(rest + one(mine, mine.alongAt(second), "9415")).joinToString(",")}]}"""
    }
}

private val shots = listOf(
    Shot("welcome") { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    Shot("looking") { model.load(); drive(route("716", "Piastów"), 40.0, 12, live = true) },
    // Nothing recognised yet: the lines nearby wait in a row.
    Shot("looking-nothing") { model.load(); drive(route("716", "Piastów"), 40.0, 3, live = true) },
    // A finger on a vehicle on the map: where it goes. Then one that has turned off to its depot, and another line than the one recognised.
    Shot("vehicle-map", press = { tap(201f, 418f) }) { model.load(); drive(route("716", "Piastów"), 40.0, 12, live = true) },
    Shot("vehicle-row", press = { tap(200f, 822f) }) { model.load(); drive(route("716", "Piastów"), 40.0, 12, live = true) },
    Shot("vehicle-depot", press = { tap(201f, 418f); model.eyed?.let { model.eye(it.vehicle.copy(headsign = "Zjazd do zajezdni Ostrobramska")) }; settle() }) { model.load(); drive(route("716", "Piastów"), 40.0, 12, live = true) },
    Shot("looking-offline") { model.load(); model.onScreen(true); model.tick() },
    Shot("switched-off") { phone.access.value = LocationAccess.SWITCHED_OFF; model.load(); model.onScreen(true); model.tick() },
    Shot("found") { model.load(); drive(route("716", "Piastów"), 900.0, 90, live = true) },
    Shot("found-fast") { model.load(); drive(route("523", ""), 900.0, 90, live = true) },
    Shot("found-dark", dark = true) { model.load(); drive(route("13", "Kawęczyńska"), 900.0, 90, live = true) },
    // At the terminus several lines are as likely: every one of them must be in sight.
    Shot("found-many") { model.load(); drive(route("716", "Piastów"), 40.0, 45, live = false) },
    Shot("small-many", small = true) { model.load(); drive(route("716", "Piastów"), 40.0, 45, live = false) },
    // The round button at the lower right of the map: everything there is to hear about.
    Shot("city", press = { tap(374f, 553f) }) { model.load(); drive(route("716", "Piastów"), 900.0, 90, live = true) },
    Shot("city-dark", dark = true, press = { tap(374f, 553f) }) { model.load(); drive(route("716", "Piastów"), 900.0, 90, live = true) },
    // Nothing recognised, and somebody looks around: the sheet is about what the map shows.
    Shot("free-city", press = { tap(374f, 565f) }) { model.load(); drive(route("716", "Piastów"), 40.0, 3, live = true) },
    Shot("free", press = { tap(374f, 565f); drag(850f, 560f) }) { model.load(); drive(route("716", "Piastów"), 40.0, 3, live = true) },
    Shot("free-tall", dark = true, language = Language.EN, press = { tap(374f, 565f); drag(850f, 560f); drag(560f, 160f); drag(700f, 500f) }) { model.load(); drive(route("716", "Piastów"), 40.0, 3, live = true) },
    Shot("free-welcome", language = Language.EN, press = { tap(206f, 807f); drag(850f, 560f) }) { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    Shot("free-welcome-low", language = Language.EN, press = { tap(206f, 807f) }) { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    Shot("small-free", small = true, press = { tap(323f, 386f); drag(610f, 300f) }) { model.load(); drive(route("716", "Piastów"), 40.0, 3, live = false) },
    Shot("small-free-low", small = true, press = { tap(323f, 386f) }) { model.load(); drive(route("716", "Piastów"), 40.0, 3, live = false) },
    Shot("small-free-welcome", small = true, press = { tap(180f, 550f) }) { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    // A photo on the map leads to the card of the place.
    Shot("place", press = { tap(215f, 199f) }) { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    Shot("place-tall", press = { tap(215f, 199f); drag(640f, 160f) }) { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    Shot("place-lines", press = { tap(215f, 199f); drag(640f, 160f); drag(800f, 200f); drag(800f, 200f) }) { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    // Told without a ride, with the card out of the way.
    Shot("place-told", press = { tap(215f, 199f); tap(206f, 850f); drag(560f, 780f); repeat(4) { second() }; settle() }) { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    Shot("looking-tall", press = { drag(800f, 160f) }) { model.load(); model.heardLast(); drive(route("716", "Piastów"), 40.0, 3, live = false) },
    Shot("found-tall", press = { drag(700f, 160f) }) { model.load(); drive(route("716", "Piastów"), 900.0, 90, live = true) },
    Shot("found-low", press = { drag(620f, 900f) }) { model.load(); drive(route("716", "Piastów"), 900.0, 90, live = true) },
    // Ended by a slip of the finger, and closed as well.
    Shot("unfinished") { ride("716", "Piastów", 400); model.stopRide(); model.again() },
    Shot("riding-none") { model.load(); model.rehearse(route("523", ""), 900.0); repeat(4) { second() } },
    Shot("riding") { ride("716", "Piastów", 150) },
    Shot("riding-city", press = { tap(374f, 449f) }) { ride("716", "Piastów", 150) },
    // A row of the route leads to the card of a place, and a second one pulls that up.
    Shot("riding-place", press = { tap(200f, 840f) }) { ride("716", "Piastów", 150, quiet = true) },
    Shot("riding-place-tall", press = { tap(200f, 840f); drag(560f, 160f) }) { ride("716", "Piastów", 150, quiet = true) },
    Shot("riding-dark", dark = true) { ride("13", "Kawęczyńska", 420) },
    Shot("riding-mini", press = { drag(560f, 880f) }) { ride("716", "Piastów", 150) },
    Shot("riding-tall", press = { drag(720f, 160f) }) { ride("716", "Piastów", 150) },
    Shot("riding-tall-scrolled", press = { drag(720f, 160f); drag(700f, 500f) }) { ride("180", "Wilanów", 700) },
    Shot("riding-tall-back", press = { drag(720f, 160f); drag(700f, 300f); tap(206f, 18f) }) { ride("180", "Wilanów", 700) },
    // Straight from the card: the sheet must grow to what the ride needs.
    Shot("riding-begun", press = { tap(206f, 826f); repeat(90) { second() }; settle() }) { model.load(); drive(route("180", "Wilanów"), 11_000.0, 90, live = true) },
    // The smallest phone with the largest text.
    Shot("small-welcome", small = true) { phone.access.value = LocationAccess.NOT_ALLOWED; model.load() },
    Shot("small-found", small = true) { model.load(); drive(route("13", "Kawęczyńska"), 900.0, 90, live = true) },
    Shot("small-riding", small = true) { ride("180", "Wilanów", 700) },
    Shot("huge-riding", small = true, font = 2.6f, press = { drag(500f, 200f); drag(500f, 200f) }) { ride("180", "Wilanów", 700) },
    // Stops of the route with their names, and the others around them.
    Shot("stops") { model.load(); drive(route("520", ""), 9000.0, 60, live = false) },
    Shot("stops-dark", dark = true) { model.load(); drive(route("4", ""), 9000.0, 60, live = false) },
    Shot("riding-centre") { ride("4", "", 900, quiet = true) },
    // A tap on a stop in the list of the route: where it is, what is around it, and what else calls there.
    Shot("riding-stop", press = { drag(720f, 160f); tap(200f, 685f) }) { ride("4", "", 900, quiet = true) },
    Shot("riding-stop-tall", dark = true, language = Language.EN, press = { drag(720f, 160f); tap(200f, 685f); drag(560f, 160f) }) { ride("4", "", 900, quiet = true) },
    Shot("riding-stop-line", dark = true, language = Language.EN, press = { drag(720f, 160f); tap(200f, 685f); drag(560f, 160f); tap(43f, 679f) }) { ride("4", "", 900, quiet = true) },
    Shot("stop", language = Language.EN, press = { drag(700f, 160f); tap(200f, 714f) }) { model.load(); drive(route("520", ""), 9000.0, 60, live = false) },
    Shot("small-riding-stop", small = true, press = { drag(500f, 60f); tap(180f, 584f) }) { ride("4", "", 900, quiet = true) },
    Shot("riding-long-name", press = { drag(720f, 160f) }) { ride("197", "Gwiaździsta", 130) },
    Shot("riding-video", press = { drag(720f, 160f) }) { ride("175", "Lotnisko", 0, story = "okecie") },
    Shot("ended-video", press = { drag(700f, 160f); repeat(3) { drag(800f, 100f) } }) { ride("175", "Lotnisko", 0, story = "okecie"); model.stopRide() },
    Shot("riding-quiet") { ride("716", "Piastów", 150, quiet = true) },
    Shot("riding-en", language = Language.EN) { ride("180", "Wilanów", 700) },
    Shot("ended") { ride("716", "Piastów", 600); model.stopRide() },
    Shot("ended-back", small = true, press = { drag(500f, 60f); drag(600f, 200f); drag(600f, 200f); tap(180f, 26f) }) { ride("180", "Wilanów", 2400); model.stopRide() },
    Shot("lines", press = { tap(206f, 880f) }) { model.load(); model.onScreen(true); model.tick() },
    Shot("directions", press = { tap(206f, 880f); tap(140f, 300f) }) { model.load(); model.onScreen(true); model.tick() },
    Shot("lines-down", press = { tap(206f, 880f); repeat(4) { drag(800f, 180f) } }) { model.load(); model.onScreen(true); model.tick() },
    // An app that carries no city, at its first start and later.
    Shot("arriving", server = true) { LaptopServer(File("build/content")).also { it.serve(phone) }; phone.server = { awaitCancellation() }; model.start() },
    Shot("no-server", server = true) { model.start() },
    Shot("small-no-server", server = true, small = true) { model.start() },
    Shot("settings-city", server = true, press = { tap(36f, 30f) }) { LaptopServer(File("build/content")).serve(phone); phone.net.value = Net.METERED; model.load(); model.onScreen(true); model.tick() },
    Shot("settings-voice", press = { tap(36f, 30f) }) { model.load(); model.onScreen(true); model.tick(); model.choose(woman = true) },
    Shot("settings", press = { tap(36f, 30f) }) { model.load(); model.onScreen(true); model.tick() },
    Shot("topics", press = { tap(36f, 30f); tap(200f, 140f) }) { model.load(); model.onScreen(true); model.tick(); model.choose(Taste(Topic.entries.toSet() - Topic.HISTORY - Topic.WORK, Amount.MANY)) },
    Shot("topics-en", language = Language.EN, press = { tap(36f, 30f); tap(200f, 140f) }) { model.load(); model.onScreen(true); model.tick() },
    // Letters twice as large, on a narrow phone.
    Shot("large-settings", wide = 360, font = 2f, press = { tap(36f, 30f) }) { model.load(); model.onScreen(true); model.tick() },
    Shot("large-topics", language = Language.EN, wide = 360, font = 2f, press = { tap(36f, 30f); tap(180f, 230f) }) { model.load(); model.onScreen(true); model.tick() },
    Shot("sources", press = { tap(36f, 30f); tap(200f, 466f) }) { model.load(); model.onScreen(true); model.tick() },
    Shot("licences", press = { tap(36f, 30f); tap(200f, 466f); tap(200f, 372f); settle() }) { model.load(); model.onScreen(true); model.tick() },
    Shot("narrow", language = Language.EN, wide = 360) { model.load(); drive(route("13", "Kawęczyńska"), 900.0, 90, live = true) },
    Shot("narrow-lines", language = Language.EN, wide = 360, dark = true, press = { tap(180f, 880f); tap(140f, 300f) }) { model.load(); model.choose(Taste(setOf(Topic.WILD), Amount.ALL)); model.onScreen(true); model.tick() },
    Shot("hidden") { model.load(); model.choose(Taste(setOf(Topic.WILD), Amount.ALL)); drive(route("523", ""), 900.0, 90, live = true) },
)

/** Android's schemes for a few wallpapers, made the way the phone makes them. */
private fun wallpaper(seed: Long, vivid: Boolean = false) = MaterialLook { dark ->
    remember(dark) {
        val from = listOf(Hct.fromInt(seed.toInt()))
        val s = if (vivid) SchemeVibrant(from, dark, 0.0, ColorSpec.SpecVersion.SPEC_2025) else SchemeTonalSpot(from, dark, 0.0, ColorSpec.SpecVersion.SPEC_2025)
        (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = Color(s.primary), onPrimary = Color(s.onPrimary), primaryContainer = Color(s.primaryContainer), onPrimaryContainer = Color(s.onPrimaryContainer),
            secondary = Color(s.secondary), onSecondary = Color(s.onSecondary), secondaryContainer = Color(s.secondaryContainer), onSecondaryContainer = Color(s.onSecondaryContainer),
            tertiary = Color(s.tertiary), onTertiary = Color(s.onTertiary), tertiaryContainer = Color(s.tertiaryContainer), onTertiaryContainer = Color(s.onTertiaryContainer),
            background = Color(s.background), onBackground = Color(s.onBackground), surface = Color(s.surface), onSurface = Color(s.onSurface), surfaceVariant = Color(s.surfaceVariant), onSurfaceVariant = Color(s.onSurfaceVariant),
            error = Color(s.error), onError = Color(s.onError), errorContainer = Color(s.errorContainer), onErrorContainer = Color(s.onErrorContainer), outline = Color(s.outline), outlineVariant = Color(s.outlineVariant),
            surfaceDim = Color(s.surfaceDim), surfaceBright = Color(s.surfaceBright), surfaceContainerLowest = Color(s.surfaceContainerLowest), surfaceContainerLow = Color(s.surfaceContainerLow),
            surfaceContainer = Color(s.surfaceContainer), surfaceContainerHigh = Color(s.surfaceContainerHigh), surfaceContainerHighest = Color(s.surfaceContainerHighest),
        )
    }
}

private val looks = mapOf(
    "apple" to AppleLook,
    "android" to wallpaper(0xFF3A6EA5),
    "android-forest" to wallpaper(0xFF4E7A3A),
    "android-sunset" to wallpaper(0xFFD9622B, vivid = true),
    "android-old" to MaterialLook { dark -> if (dark) darkColorScheme() else expressiveLightColorScheme() },
)

/** Rides for so many [seconds], and on until something is told, or nothing if [quiet], or that very [story]. */
private suspend fun Stage3.ride(line: String, headsign: String, seconds: Int, quiet: Boolean = false, story: String? = null) {
    model.load()
    val p = route(line, headsign)
    model.rehearse(p)
    var i = 0
    while (i < seconds || (model.ride?.speaking == null) != quiet || !quiet && phone.voice.playback.value.seconds < 7 || story != null && model.ride?.speaking?.story?.id != story) { second(); if (++i > 3000) break }
}

// Compose tidies up after itself on the thread of Swing: drawing on any other one collides with it.
fun main(args: Array<String>): Unit = runBlocking(MainUIDispatcher) {
    val out = File(args.getOrElse(0) { "build/preview" }).also { it.mkdirs() }
    val filter = args.getOrNull(1)?.let(::Regex)
    val look = looks.getValue(args.getOrElse(2) { "apple" })
    val content = File("build/content")
    val maps = createMapRuntime { mainDispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher }
    for (shot in shots.filter { filter == null || filter.containsMatchIn(it.name) }) {
        val kept = File("build/preview-city").also { it.deleteRecursively() }
        val phone = LaptopPhone(content, shot.language, if (shot.server) Source("https://example.org/warsaw", FileSystem.SYSTEM, kept.absoluteFile.toOkioPath()) else null).apply { clock = 1798540200_000L } // Tuesday 29 December 2026, 11:30
        val bench = Stage3(phone, AppModel(phone, this))
        shot.setUp(bench)
        val still = Still(phone, bench.model.store, maps)
        bench.scene = ImageComposeScene((shot.wide * DENSITY).roundToInt(), ((if (shot.small) 640 else HEIGHT) * DENSITY).roundToInt(), Density(DENSITY, shot.font), coroutineContext) {
            CompositionLocalProvider(LocalMapStandIn provides still) { Root(bench.model, look, shot.dark) }
        }
        bench.settle()
        shot.press(bench)
        var wait = 0
        while (still.drawing && wait++ < 200) { delay(50); bench.frames(1) }
        bench.settle()
        bench.nanos += 16_000_000
        File(out, "${shot.name}.png").writeBytes(bench.scene.render(bench.nanos).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        bench.scene.close()
        println(shot.name)
    }
    maps.close()
    maps.awaitClosed()
    kotlin.system.exitProcess(0)
}

/** A still picture of the real map, with the pins put where the camera would show them. */
private class Still(private val phone: LaptopPhone, private val store: Store, private val maps: MapRuntime) : MapStandIn {
    var drawing = true
    private var kept: ImageBitmap? = null
    /** No finger moves this map: it stays where it has been told to look last. */
    private var last = View(Point(0.0, 150.0), 12.4)

    @Composable
    override fun Draw(scene: Scene, aim: Aim, clear: Clear, onSight: ((List<Story>) -> Unit)?, pins: @Composable (zoom: Double, bearing: Double, place: @Composable (Point) -> Modifier) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
        val view = when (aim) { is Aim.Look -> aim.view; is Aim.Near -> last.copy(at = aim.at, zoom = maxOf(last.zoom, 15.0)); is Aim.Seen, Aim.Rest -> last }
        SideEffect { last = view }
        val focus = clear.middle(maxHeight)
        LaunchedEffect(onSight != null, view, focus, scene.places) {
            onSight?.invoke(scene.places.filter { s -> onScreen(s.at, view, focus, maxWidth.value, maxHeight.value).let { (x, y) -> x > 0 && x < maxWidth.value && y > clear.top.value && y < (maxHeight - clear.low).value } })
        }
        val dark = Tramio.colors.dark
        val paint = Paint.now(scene)
        var image by remember { mutableStateOf(kept) }
        val density = LocalDensity.current
        val key = listOf(view, focus, scene.route?.id, scene.route?.behind(scene.along), scene.ours, scene.heard, scene.off, scene.halt, dark)
        LaunchedEffect(key) {
            drawing = true
            delay(120)
            // The map engine gives up now and then when several of these run side by side.
            for (attempt in 1..4) {
                val shooter = maps.createSnapshotter(BaseStyle.Json(mapStyle(store, dark))) {
                    val none = { _: DpOffset, _: String? -> }
                    StopLayers(Marks(scene.network, scene.route), paint, none); RouteLayers(scene, paint, none); PlaceLayers(scene, paint, none); ChosenStop(scene, paint)
                }
                val taken = try {
                    shooter.capture(DpSize(maxWidth, maxHeight)) {
                        this.density = density
                        cameraPosition = CameraPosition(view.at.toPosition(), view.zoom, view.bearing, view.pitch, TransformOrigin(0.5f, focus))
                    }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { println("map, attempt $attempt: $e"); null }
                shooter.close()
                shooter.awaitClosed()
                if (taken != null) { image = taken; kept = taken; break }
                delay(300)
            }
            drawing = false
        }
        Box(Modifier.fillMaxSize().background(ground(dark))) { image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillWidth) } }
        pins(view.zoom, view.bearing) { at ->
            val (x, y) = onScreen(at, view, focus, maxWidth.value, maxHeight.value)
            Modifier.layout { m, c ->
                val p = m.measure(c.copy(minWidth = 0, minHeight = 0))
                layout(p.width, p.height) { p.place((x * DENSITY).roundToInt() - p.width / 2, (y * DENSITY).roundToInt() - p.height / 2) }
            }
        }
    }

    /** MapLibre's camera: a field of view of 36.87 degrees, tilted around a point so far down the picture. */
    private fun onScreen(at: Point, view: View, focus: Float, width: Float, height: Float): Pair<Float, Float> {
        val lat = view.at.toLatLon().lat * PI / 180
        val metresPerDp = 40_075_016.686 * cos(lat) / (512 * 2.0.pow(view.zoom))
        val turn = view.bearing * PI / 180
        val dx = (at.x - view.at.x) / metresPerDp
        val dy = (at.y - view.at.y) / metresPerDp
        val right = dx * cos(turn) - dy * sin(turn)
        val ahead = dx * sin(turn) + dy * cos(turn)
        val far = height / 2 / tan(0.6435011087932844 / 2)
        val tilt = view.pitch * PI / 180
        val depth = far + ahead * sin(tilt)
        return Pair((width / 2 + right * far / depth).toFloat(), (height * focus - ahead * cos(tilt) * far / depth).toFloat())
    }
}
