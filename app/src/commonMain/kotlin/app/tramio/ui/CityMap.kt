package app.tramio.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Point
import app.tramio.core.geo.Spread
import app.tramio.core.geo.toLatLon
import app.tramio.core.geo.toPoint
import app.tramio.core.geo.turn
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Network
import app.tramio.core.network.Pattern
import app.tramio.core.network.Service
import app.tramio.core.network.Station
import app.tramio.core.story.Story
import app.tramio.model.SPOT
import app.tramio.platform.Net
import app.tramio.platform.Phone
import app.tramio.platform.Store
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.compose.MaplibreComposable
import org.maplibre.compose.camera.CameraAnchor
import org.maplibre.compose.camera.CameraAnimation
import org.maplibre.compose.camera.CameraConstraints
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.camera.CubicBezier
import org.maplibre.compose.camera.PitchLimit
import org.maplibre.compose.expression.dsl.asString
import org.maplibre.compose.expression.dsl.branch
import org.maplibre.compose.expression.dsl.case
import org.maplibre.compose.expression.dsl.const
import org.maplibre.compose.expression.dsl.feature
import org.maplibre.compose.expression.dsl.interpolate
import org.maplibre.compose.expression.dsl.linear
import org.maplibre.compose.expression.dsl.textOffset
import org.maplibre.compose.expression.dsl.textVariableAnchorOffset
import org.maplibre.compose.expression.dsl.zoom
import org.maplibre.compose.expression.value.LineCap
import org.maplibre.compose.expression.value.LineJoin
import org.maplibre.compose.expression.value.SymbolAnchor
import org.maplibre.compose.expression.value.TextJustify
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layer.Anchor
import org.maplibre.compose.layer.CircleLayer
import org.maplibre.compose.layer.LineLayer
import org.maplibre.compose.layer.SymbolLayer
import org.maplibre.compose.layer.VectorLayerBuilder
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.RenderOptions
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.overlay.GeographicLayout
import org.maplibre.compose.source.GeoJsonData
import org.maplibre.compose.source.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position

/** Where the camera is to look. */
data class View(val at: Point, val zoom: Double, val bearing: Double = 0.0, val pitch: Double = 0.0)

/** What the camera is to do. */
sealed interface Aim {
    /** Show this, whatever it becomes: a rider who moves, a whole route, the whole city. */
    data class Look(val view: View) : Aim
    /** One place from close by. */
    data class Near(val at: Point) : Aim
    /** One place, moving the map by no more than it takes to see it. */
    data class Seen(val at: Point) : Aim
    /** The map lies where fingers have left it. */
    data object Rest : Aim
}

/** So much of the map is covered at the top and at the bottom. What it is about belongs in between. [low]: covered even when the sheet is put down. */
data class Clear(val top: Dp, val bottom: Dp, val low: Dp = bottom) {
    /** The middle of what is left, from 0 at the top of the map to 1 at the bottom. */
    fun middle(height: Dp) = ((top + (height - bottom)) / 2 / height).coerceIn(0.15f, 0.85f)
}

/** Everything drawn over the city. */
data class Scene(
    /** Its stops. Null: none are shown. */
    val network: Network? = null,
    val route: Pattern? = null,
    /** Metres of the route already behind. */
    val along: Double? = null,
    /** Every place there is something to hear about, in the order in which they get room for a photo. Those of the ride come first. */
    val places: List<Story> = emptyList(),
    /** Those that belong to this ride, by their ids. */
    val ours: Set<String> = emptySet(),
    val heard: Set<String> = emptySet(),
    /** Those about topics that are switched off. */
    val off: Set<String> = emptySet(),
    /** Being told now. */
    val current: Story? = null,
    /** The one whose card is open. */
    val chosen: Story? = null,
    /** The stop whose card is open. */
    val halt: Point? = null,
    /** Only the places of the ride get photos: a glance has to be enough. */
    val few: Boolean = false,
    val vehicles: List<Vehicle> = emptyList(),
    /** The vehicle taken for the rider's own. */
    val mine: String? = null,
    /** They are in it for certain. Then it is where they are, whatever the last report says. */
    val aboard: Boolean = false,
    /** The one that was tapped. */
    val eyed: String? = null,
    val me: Point? = null,
    val heading: Double? = null,
    val estimated: Boolean = false,
    /** The map turns with the vehicle, so the route ahead always leads up. */
    val turns: Boolean = false,
) {
    /** Those that may have a photo, in the same order. */
    internal val candidates get() = if (off.isEmpty()) places else places.filter { it.id !in off || it.id in ours }
}

/** Previews draw a still picture of the map in place of the live one. [pins] puts everything that lies over it where the still says. For [onSight] see [CityMap]. */
fun interface MapStandIn {
    @Composable fun Draw(scene: Scene, aim: Aim, clear: Clear, onSight: ((List<Story>) -> Unit)?, pins: @Composable (zoom: Double, bearing: Double, place: @Composable (Point) -> Modifier) -> Unit)

}

/** When whatever moves over the map is drawn anew. Every picture costs a whole screen, so there are no more than anybody can see. */
internal interface Beat {
    /** Waits for the next picture, [pause] milliseconds or a little more, and tells the time. */
    suspend fun next(pause: Long): Long
    /** Metres on the ground that are one dot of the screen. */
    fun dot(): Double
}

/** The same for a map that does not move by itself. */
internal class StillBeat(private val dot: () -> Double) : Beat {
    override suspend fun next(pause: Long): Long { delay(pause); return withFrameMillis { it } }
    override fun dot() = dot.invoke()
}
val LocalMapStandIn = staticCompositionLocalOf<MapStandIn?> { null }

/** The fingers on the map. */
@Stable
private class Fingers {
    var down by mutableStateOf(false)
    /** Counts movements of the map by hand. */
    var gestures = 0
    /** Pictures a second while nobody holds the map and it follows the rider. Null at any other time. */
    var gliding by mutableStateOf<Int?>(null)
}

/** [onLand]: a tap on nothing in particular. [onSight]: the map has come to rest and shows these places. Null: nobody wants to know. */
@Composable
fun CityMap(phone: Phone, store: Store, scene: Scene, aim: Aim, clear: Clear, onSight: ((List<Story>) -> Unit)?, onTouched: () -> Unit, onPlace: (Story) -> Unit, onStop: (Station, Point) -> Unit, onVehicle: (Vehicle) -> Unit, onLand: () -> Unit, modifier: Modifier = Modifier) {
    val candidates = remember(scene.places, scene.ours, scene.off) { scene.candidates }
    val spread = remember(candidates) { Scales.spread(candidates, candidates.count { it.id in scene.ours }) }
    fun pictured(scale: Int, seen: (Point) -> Boolean = { true }) = candidates.filterIndexed { i, s -> spread.shows(i, scale) && (!scene.few || s.id in scene.ours) && seen(s.at) }

    val density = LocalDensity.current
    LocalMapStandIn.current?.let { still ->
        Box(modifier.fillMaxSize()) {
            still.Draw(scene, aim, clear, onSight) { zoom, bearing, place ->
                val scale by rememberUpdatedState(zoom)
                val beat = remember(density) { StillBeat { metresPerDp(scale) / density.density } }
                Vehicles(scene, if (zoom >= VEHICLES) scene.vehicles else scene.vehicles.filter { it.id == scene.eyed }, { 0 }, onVehicle, beat, place)
                Photos(scene, pictured(Scales.at(zoom)), { 0 }, onPlace, place)
                Rider(scene, { bearing }, beat, place)
            }
        }
        return
    }
    val dark = Tramio.colors.dark
    // As long as single tiles come from the server, the engine does not notice by itself that they can be had again, or that the whole map has come.
    val whole by remember(store) { derivedStateOf { store.has(MAP) } }
    val net by phone.net.collectAsState()
    // A newer city may bring another map.
    val style by produceState<String?>(null, dark, store.place(MAP), whole, whole || net != Net.NONE) {
        // On a full phone the map cannot be unpacked. The ride and its stories need none.
        value = try { mapStyle(store, dark) } catch (e: CancellationException) { throw e } catch (e: Exception) { phone.log("map-error", e.toString()); null }
    }
    val json = style
    if (json == null) {
        Box(modifier.fillMaxSize().background(ground(dark)))
        return
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val focus = clear.middle(maxHeight)
        val scope = rememberCoroutineScope()
        val touched by rememberUpdatedState(onTouched)
        val picked by rememberUpdatedState(onPlace)
        val halted by rememberUpdatedState(onStop)
        val seen by rememberUpdatedState(onVehicle)
        val land by rememberUpdatedState(onLand)
        val places by rememberUpdatedState(scene.places)
        val marks = remember(scene.network, scene.route) { Marks(scene.network, scene.route) }
        val stops by rememberUpdatedState(marks)
        val fingers = remember { Fingers() }
        val paint = Paint.now(scene)
        lateinit var map: MapState
        map = rememberMapState(
            baseStyle = BaseStyle.Json(json),
            initialCameraPosition = ((aim as? Aim.Look)?.view ?: View(Point(0.0, 0.0), Limits.FAR)).let { CameraPosition(it.at.toPosition(), it.zoom, it.bearing, it.pitch, TransformOrigin(0.5f, focus)) },
        ) {
            // Whichever of them the finger has hit first, all are asked how far from it they are.
            val dots: OnDot = { finger, name ->
                val port = map.viewport
                fun <T> near(all: List<T>, at: (T) -> Point) = all.mapNotNull { one -> port?.screenLocationFromPosition(at(one).toPosition())?.let { one to hypot((it.x - finger.x).value, (it.y - finger.y).value) } }
                // Thousands of stops, of which the map need place only those that may be under the finger, however far it leans.
                val on = port?.positionFromScreenLocation(finger)?.toPoint()
                val about = (port?.metersPerDpAtCenter() ?: 0.0) * 80
                val halts = stops.at(map.cameraPosition.zoom).filter { on != null && it.at.distanceTo(on) < about }
                // A route may pass a stop twice, and then its name stands there twice.
                val named = near(stops.ours.filter { it.station.name == name }) { it.at }.minByOrNull { it.second }?.let { listOf(it.first to NAMED) }.orEmpty()
                when (val hit = hit(near(places) { it.at }, near(halts) { it.at } + named)) {
                    is Hit.One -> picked(hit.story)
                    is Hit.Stop -> halted(hit.mark.station, hit.mark.at)
                    // Too close together to tell which one was meant: come nearer, and they part.
                    Hit.Crowd -> {
                        fingers.gestures++
                        touched()
                        scope.launch { map.animateCameraAround(CameraAnchor.Screen(finger), zoom = (map.cameraPosition.zoom + 3).coerceAtMost(17.0), animation = CameraAnimation.Ease { duration = 450.milliseconds }) }
                    }
                    Hit.None -> land()
                }
            }
            StopLayers(marks, paint, dots)
            RouteLayers(scene, paint, dots)
            PlaceLayers(scene, paint, dots)
            ChosenStop(scene, paint)
        }
        Camera(map, aim, clear, focus, fingers) { rate(it, density.density) }
        Sight(map, scene.places, clear, fingers, onSight)

        val scale by produceState(Scales.at(map.cameraPosition.zoom), map) { snapshotFlow { map.cameraPosition.zoom }.collect { value = Scales.at(it, value) } }
        /** Whether a place is on the screen, or no more than [edge] dp beside it. */
        fun inSight(edge: Int): (Point) -> Boolean {
            val box = map.viewport?.visibleBounds() ?: return { false }
            val margin = edge * (map.viewport?.metersPerDpAtCenter() ?: 1.0)
            val low = LatLon(box.south, box.west).toPoint()
            val high = LatLon(box.north, box.east).toPoint()
            return { it.x > low.x - margin && it.x < high.x + margin && it.y > low.y - margin && it.y < high.y + margin }
        }
        val shown by remember(map, candidates, scene.ours, scene.few) { derivedStateOf { pictured(scale, inSight(60)) } }
        // Those that nobody can see would only cost pictures while they move.
        val vehicles by remember(map, scene.vehicles, scene.eyed) {
            derivedStateOf { val near = inSight(150); scene.vehicles.filter { it.id == scene.eyed || map.cameraPosition.zoom >= VEHICLES && near(it.at) } }
        }
        val beat = remember(map, density) {
            object : Beat {
                private val begun = TimeSource.Monotonic.markNow()
                override suspend fun next(pause: Long): Long {
                    val glide = fingers.gliding
                    // While the map glides too, both move in the same picture, or there would be twice as many.
                    if (glide != null) { val before = map.cameraPosition; withTimeoutOrNull(2500L / glide) { snapshotFlow { map.cameraPosition }.first { it != before } } }
                    else { delay(pause); withFrameMillis {} }
                    return begun.elapsedNow().inWholeMilliseconds
                }
                override fun dot() = (map.viewport?.metersPerDpAtCenter() ?: 1.0) / density.density
            }
        }
        MaplibreMap(
            // Only watches: what the fingers do is the map's business.
            Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) fingers.down = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed } } },
            map,
            cameraConstraints = remember(scene.route) { Limits.of(scene.route) },
            // Only under a finger does anybody notice more than sixty.
            renderOptions = remember(fingers.gliding, fingers.down) { RenderOptions { maximumFps = fingers.gliding ?: if (fingers.down) null else 60 } },
            interactions = remember { MapInteractions { onGestureStart { fingers.gestures++; touched() }; onUnhandledClick { land(); ClickResult.Consume } } },
            overlay = {
                // Whatever moves over the ground has a layer of its own, or it would have all photos measured again with every step.
                if (vehicles.isNotEmpty()) GeographicLayout(Modifier.fillMaxSize()) { Vehicles(scene, vehicles, { fingers.gestures }, seen, beat) { at -> Modifier.placedAt(at.toPosition()) } }
                Photos(scene, shown, { fingers.gestures }, picked) { at -> Modifier.placedAt(at.toPosition()) }
                GeographicLayout(Modifier.fillMaxSize()) { Rider(scene, { map.cameraPosition.bearing }, beat) { at -> Modifier.placedAt(at.toPosition()) } }
            },
        )
    }
}

/** Moves the camera to what [aim] asks for. A finger on the map takes it away, and nothing here starts before it is up again. */
@Composable
private fun Camera(map: MapState, aim: Aim, clear: Clear, focus: Float, fingers: Fingers, rate: (Pair<View, View>) -> Int) {
    val now by rememberUpdatedState(aim)
    val free by rememberUpdatedState(clear)
    // Where fingers had left the map before it flew to something from a list, and how often they had moved it by then.
    var left by remember(map) { mutableStateOf<Pair<CameraPosition, Int>?>(null) }
    var rested by remember(map) { mutableStateOf(false) }
    // What is looked at may change all the time without this starting anew.
    LaunchedEffect(map, if (aim is Aim.Look) Aim.Look::class else aim) {
        if (aim is Aim.Near && rested) left = map.cameraPosition to fingers.gestures
        rested = aim == Aim.Rest
        when (aim) {
            is Aim.Look -> {
                fun view() = (now as? Aim.Look ?: aim).view
                var sent = map.cameraPosition.let { View(it.center.toPoint(), it.zoom) }
                fun far(v: View) = sent.at.distanceTo(v.at) > 1500 || abs(sent.zoom - v.zoom) > 1.5
                while (true) {
                    // A flight is flown to its end, wherever the rider has got to meanwhile.
                    if (far(view())) map.send(fingers, FLIGHT) { view().also { sent = it }.update() }
                    snapshotFlow { if (fingers.down) null else view() }.transformWhile { emit(it); it == null || !far(it) }.collectLatest { v ->
                        if (v != null && !far(v)) { fingers.gliding = rate(sent to v); sent = v; try { map.move(v.update(), GLIDE) } finally { fingers.gliding = null } }
                    }
                }
            }
            is Aim.Near -> map.send(fingers, FLIGHT) { CameraUpdate(aim.at.toPosition(), maxOf(map.cameraPosition.zoom, 15.0)) }
            is Aim.Seen -> {
                map.stopCameraMovement()
                // The card that covers the place has yet to say how tall it is.
                snapshotFlow { free.takeIf { !fingers.down } }.collectLatest { if (it != null) map.uncover(aim.at, it) }
            }
            Aim.Rest -> {
                // Whoever has seen enough of that goes on where the list was.
                left?.takeIf { (_, gestures) -> gestures == fingers.gestures }?.let { (at) -> map.move(CameraUpdate(at.center, at.zoom, at.bearing, at.pitch, at.focus), FLIGHT) }
                left = null
                // Turned, and then zoomed out by hand: a map of the whole city has north at the top.
                snapshotFlow { map.cameraMotion.inProgress }.collect { moving ->
                    if (!moving && map.cameraPosition.zoom < 12 && abs(turn(map.cameraPosition.bearing, 0.0)) > 0.5) map.move(CameraUpdate(bearing = 0.0), CameraAnimation.Ease { duration = 300.milliseconds })
                }
            }
        }
    }
    // The sheet has come to rest somewhere else: what matters moves to the middle of what is left. While
    // the map is in the rider's hands it stays put, or it would slide away under the finger.
    val led = aim is Aim.Look || aim is Aim.Near
    LaunchedEffect(map, focus, led) { if (led) map.send(fingers, CameraAnimation.Ease { duration = 350.milliseconds }) { CameraUpdate(focus = TransformOrigin(0.5f, focus)) } }
}

/** Tells which places can be seen, each time the map has come to rest and no finger holds it. */
@Composable
private fun Sight(map: MapState, places: List<Story>, clear: Clear, fingers: Fingers, onSight: ((List<Story>) -> Unit)?) {
    val tell by rememberUpdatedState(onSight)
    LaunchedEffect(map, places, clear.top, clear.low, onSight != null) {
        if (onSight != null) snapshotFlow { fingers.down || map.cameraMotion.inProgress || map.viewport == null }.collectLatest { busy ->
            if (busy) return@collectLatest
            // Between two pulls of a finger, and before a flight, it only seems to rest.
            delay(250)
            val port = map.viewport ?: return@collectLatest
            val (width, height) = port.size.width to port.size.height - clear.low
            tell?.invoke(places.filter { s -> port.screenLocationFromPosition(s.at.toPosition())?.let { it.x > 0.dp && it.x < width && it.y > clear.top && it.y < height } == true })
        }
    }
}

private val FLIGHT = CameraAnimation.Fly { speed = 2.4 }
/** One a second, and as long as a second, looks like one movement. */
private val GLIDE = CameraAnimation.Ease { duration = 1050.milliseconds; easing = CubicBezier(0.0, 0.0, 1.0, 1.0) }

/** Pictures a second for a glide of one second: one for every dot that anything on the screen moves, as far as an eye can follow. */
internal fun rate(way: Pair<View, View>, density: Float): Int {
    val (from, to) = way
    val slid = from.at.distanceTo(to.at) / metresPerDp(to.zoom) * density
    // Where the screen ends, some 300 dp from its middle, a turn moves the map the most.
    val turned = abs(turn(from.bearing, to.bearing)) * PI / 180 * 300 * density
    return RATES.firstOrNull { it >= slid + turned } ?: RATES.last()
}

/** A few steps only: every other number would have the map set up anew. */
private val RATES = listOf(10, 15, 20, 30)

private fun View.update() = CameraUpdate(at.toPosition(), zoom, bearing, pitch)

/** False if a finger has stopped it on the way. */
private suspend fun MapState.move(update: CameraUpdate, how: CameraAnimation): Boolean = try {
    animateCamera(update, how)
    true
} catch (_: CancellationException) {
    currentCoroutineContext().ensureActive()
    false
}

/** The same as often as it takes: a mere tap stops the camera too. */
private suspend fun MapState.send(fingers: Fingers, how: CameraAnimation, update: () -> CameraUpdate) {
    do snapshotFlow { fingers.down }.first { !it } while (!move(update(), how))
}

/** Moves the map by no more than it takes to see the place between what lies over it. */
private suspend fun MapState.uncover(place: Point, clear: Clear) {
    val port = viewport ?: return
    val at = port.screenLocationFromPosition(place.toPosition()) ?: return
    val bottom = port.size.height - clear.bottom - 40.dp
    val wanted = DpOffset(at.x.coerceIn(32.dp, port.size.width - 32.dp), at.y.coerceIn(minOf(clear.top + 40.dp, bottom), bottom))
    if (wanted == at) return
    val there = port.positionFromScreenLocation(wanted)?.toPoint() ?: return
    val centre = port.cameraPosition.center.toPoint()
    move(CameraUpdate(Point(centre.x + place.x - there.x, centre.y + place.y - there.y).toPosition()), CameraAnimation.Ease { duration = 350.milliseconds })
}

/** Live vehicles are of use to somebody at a stop, not on a map of the city. The one that was tapped shows on both. */
private const val VEHICLES = 13.5

/** The scales at which places get room for a photo: half a zoom level apart. */
internal object Scales {
    private const val STEP = 0.5
    /** Below this the whole city is on the screen, and photos would only hide it. A ride has fewer places. */
    private const val PHOTOS = 11.5
    private val zooms = List(17) { Limits.FAR + it * STEP }
    /** Metres from the middle of one photo to the next. The farther away the map, the more of the dots between them must stay in sight. */
    private val room = zooms.map { z -> (if (z <= 11) 88 else if (z <= 12.5) 72 else if (z <= 14) 60 else 48) * metresPerDp(z) }

    /** Whoever rests a finger where one scale ends and another begins does not see photos come and go: it takes a little more to get back to the scale [before]. */
    fun at(zoom: Double, before: Int = 0): Int {
        val now = floor((zoom - Limits.FAR) / STEP + 1e-6).toInt().coerceIn(0, zooms.lastIndex)
        return if (now == before - 1 && zoom > zooms[before] - 0.1) before else now
    }

    fun spread(places: List<Story>, ours: Int) = Spread(places.map { it.at }, room, ours, zooms.indexOf(PHOTOS))
}

/** 512 dp hold the world at zoom 0; at Warsaw's latitude it is 24,520 km round. */
internal fun metresPerDp(zoom: Double) = 24_520_000 / 512 / 2.0.pow(zoom)

/** All of [points] on the part of a map of this size that is left free, with north at the top. */
internal fun framing(points: List<Point>, width: Dp, height: Dp, clear: Clear, edge: Dp = 30.dp): View {
    val west = points.minOf { it.x }; val east = points.maxOf { it.x }
    val south = points.minOf { it.y }; val north = points.maxOf { it.y }
    val across = (width - edge * 2).coerceAtLeast(120.dp)
    val down = (height - clear.top - clear.bottom - edge * 2).coerceAtLeast(120.dp)
    val scale = maxOf((east - west) / across.value, (north - south) / down.value, metresPerDp(15.0))
    return View(Point((west + east) / 2, (south + north) / 2), log2(24_520_000 / 512 / scale))
}

/** What a finger on the dots has hit. */
internal sealed interface Hit {
    data class One(val story: Story) : Hit
    data class Stop(val mark: Mark) : Hit
    data object Crowd : Hit
    data object None : Hit
}

/** [near] and [stops]: places and stops, and how many dp from the finger. */
internal fun hit(near: List<Pair<Story, Float>>, stops: List<Pair<Mark, Float>> = emptyList()): Hit {
    val (first, next) = near.filter { it.second < 28 }.sortedBy { it.second }.let { it.firstOrNull() to it.getOrNull(1) }
    // Many places stand right beside a stop, and more people are after the place.
    val stop = stops.filter { it.second < 20 }.minByOrNull { it.second }
    if (stop != null && (first == null || first.second - stop.second >= 6)) return Hit.Stop(stop.first)
    if (first == null) return Hit.None
    // Clearly nearer than all others, or at the same spot as its neighbour, where coming closer is no help.
    return if (next == null || next.second - first.second > 9 || first.first.at.distanceTo(next.first.at) < SPOT) Hit.One(first.first) else Hit.Crowd
}

internal fun ground(dark: Boolean) = if (dark) Color(0xFF17191E) else Color(0xFFF4F2EC)

/** The colours of what the map engine draws. It does not live in the theme, so they are handed over. */
internal class Paint(val line: Color, val ground: Color, val gone: Color, val fresh: Color, val heard: Color, val ink: Color) {
    companion object {
        @Composable
        fun now(scene: Scene): Paint {
            val c = Tramio.colors
            return Paint(
                line = scene.route?.let { c.of(it.service).ink } ?: Color.Transparent,
                ground = if (c.dark) Color(0xFF17191E) else Color.White,
                gone = c.gone, fresh = c.accent, heard = c.faint, ink = c.ink,
            )
        }
    }
}

/** From this scale on the stops of a route are more than beads on a string, and from the next there is room for their names. */
private const val HALTS = 12.5f
private const val NAMES = 13.5f
/** In the centre the stops are a finger's width apart by now, with a dozen of them in sight. */
private const val STOPS = 14f

/** A finger on the name of a stop is as good as one so many dp from the stop. */
private const val NAMED = 8f

/** A stop on the map. */
internal data class Mark(val station: Station, val at: Point)

/** All stops, each of them once. Those of the route lie on its line, all others in the middle of their posts. */
internal class Marks(network: Network?, route: Pattern?) {
    val ours: List<Mark> = if (network == null || route == null) emptyList() else route.stops.mapIndexed { i, s -> Mark(network.station(s), route.stopAt(i)) }
    val others: List<Mark> = ours.map { it.station }.toSet().let { on -> network?.stations.orEmpty().filter { it !in on } }.map { Mark(it, it.at) }

    /** Those that show at this scale. */
    fun at(zoom: Double) = if (zoom >= STOPS) ours + others else if (zoom >= HALTS) ours else emptyList()
}

/** Told the finger, and the name if it has hit that. */
internal typealias OnDot = (finger: DpOffset, name: String?) -> Unit

/** How many stops of a route are behind whoever has got so far. A few metres before it, one is reached. */
internal fun Pattern.behind(along: Double?): Int = if (along == null) 0 else stopAlong.count { it <= along + 15 }

private fun Pattern.stopAt(i: Int) = path.at(stopAlong[i])

/** Every stop that is not on the route. */
@Composable
@MaplibreComposable
internal fun StopLayers(marks: Marks, paint: Paint, onDot: OnDot) {
    Anchor.Below("labels-start") {
        val source = rememberGeoJsonSource(remember(marks) { GeoJsonData.JsonString(geoJson(marks.others.map { it.at })) })
        CircleLayer("stops", source) { minZoom = STOPS; color = const(paint.ground); radius = const(2.6.dp); strokeColor = const(paint.heard); strokeWidth = const(1.6.dp); taps(20.dp, onDot) }
    }
}

/** The stop that the card is about, on top of whatever else is there. */
@Composable
@MaplibreComposable
internal fun ChosenStop(scene: Scene, paint: Paint) {
    val at = scene.halt ?: return
    Anchor.Below("labels-start") {
        val source = rememberGeoJsonSource(remember(at) { GeoJsonData.JsonString(geoJson(listOf(at))) })
        CircleLayer("stop-chosen", source) { color = const(paint.ground); radius = const(6.dp); strokeColor = const(paint.fresh); strokeWidth = const(3.5.dp) }
    }
}

/** Most of the city is dots: zooming with one thumb has to work on them too. */
private fun VectorLayerBuilder.taps(room: Dp, onDot: OnDot) = interactions {
    hitPadding = room
    onClick(secondTapGestures = true) { e -> onDot(e.screenOffset, null); ClickResult.Consume }
}

@Composable
@MaplibreComposable
internal fun RouteLayers(scene: Scene, paint: Paint, onDot: OnDot) {
    val route = scene.route ?: return
    Anchor.Below("labels-start") {
        val whole = rememberGeoJsonSource(remember(route) { GeoJsonData.JsonString(geoJson(route, 0.0, route.length)) })
        // The rider's dot covers where it ends.
        val done = rememberGeoJsonSource(remember(route, scene.along?.let { (it / 12).toInt() }) { GeoJsonData.JsonString(geoJson(route, 0.0, scene.along ?: 0.0)) })
        LineLayer("route-casing", whole) { color = const(paint.ground); width = const(11.dp); cap = const(LineCap.Round); join = const(LineJoin.Round) }
        LineLayer("route", whole) { color = const(paint.line); width = const(6.5.dp); cap = const(LineCap.Round); join = const(LineJoin.Round) }
        LineLayer("route-done", done) { color = const(paint.gone); width = const(6.5.dp); cap = const(LineCap.Round); join = const(LineJoin.Round) }
    }
    // These change once per stop, not with every metre.
    val behind = route.behind(scene.along)
    val passed = rememberGeoJsonSource(remember(route, behind) { GeoJsonData.JsonString(geoJson(List(behind) { route.stopAt(it) })) })
    val ahead = rememberGeoJsonSource(remember(route, behind, scene.along != null, scene.turns) { GeoJsonData.JsonString(ahead(route, behind, scene.along != null, scene.turns)) })
    Anchor.Below("labels-start") {
        CircleLayer("route-stops", passed) { minZoom = HALTS; color = const(paint.ground); radius = const(2.3.dp); taps(20.dp, onDot) }
        CircleLayer("route-stops-ahead", ahead) {
            minZoom = HALTS
            color = const(paint.ground)
            radius = case(branch(feature.has("large"), const(5.dp)), fallback = const(3.4.dp))
            strokeColor = const(paint.line)
            strokeWidth = case(branch(feature.has("large"), const(3.dp)), fallback = const(2.2.dp))
            taps(20.dp, onDot)
        }
    }
    // Over all labels of the map, which make room for them: where to get off matters more than what a side street is called.
    // The largest letters would leave no room for the map itself.
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, 1.4f))) { Anchor.Top {
        SymbolLayer("route-stop-names", ahead) {
            minZoom = NAMES
            sortKey = case(branch(feature.has("large"), const(0f)), fallback = const(1f))
            textField = feature["name"].asString().cast()
            textFont = const(listOf("Inter-SemiBold"))
            textSize = const(12.sp)
            textColor = const(paint.ink)
            textHaloColor = const(paint.ground)
            textHaloWidth = const(1.6.dp)
            // On whichever side of the line there is room, but never on the line itself.
            textVariableAnchorOffset = case(
                branch(feature.has("across"), textVariableAnchorOffset(SymbolAnchor.Bottom to textOffset(0.em, (-0.8).em), SymbolAnchor.Top to textOffset(0.em, 0.8.em))),
                fallback = textVariableAnchorOffset(SymbolAnchor.Left to textOffset(0.9.em, 0.em), SymbolAnchor.Right to textOffset((-0.9).em, 0.em)),
            )
            textJustify = const(TextJustify.Auto)
            textMaxWidth = const(9.em)
            interactions { onClick(secondTapGestures = true) { e -> onDot(e.screenOffset, e.hits.first().feature.properties?.get("name")?.jsonPrimitive?.content); ClickResult.Consume } }
        }
    } }
}

/** A dot for every place there is, from any height. Those that have room get their photo on top of it, see [Photos]. */
@Composable
@MaplibreComposable
internal fun PlaceLayers(scene: Scene, paint: Paint, onDot: OnDot) {
    val groups = remember(scene.places, scene.ours, scene.off, scene.heard) {
        val (ours, others) = scene.places.partition { it.id in scene.ours }
        val (off, on) = others.partition { it.id in scene.off }
        val (heard, fresh) = on.partition { it.id in scene.heard }
        listOf(off, heard, fresh, ours)
    }
    Anchor.Below("labels-start") {
        Dots("places-off", groups[0], paint.heard, 0.6f, paint, onDot)
        Dots("places-heard", groups[1], paint.heard, 1f, paint, onDot)
        Dots("places-fresh", groups[2], paint.fresh, 1f, paint, onDot)
        Dots("places-ours", groups[3], paint.line, 1.25f, paint, onDot)
    }
}

@Composable
@MaplibreComposable
private fun Dots(id: String, places: List<Story>, fill: Color, size: Float, paint: Paint, onDot: OnDot) {
    val source = rememberGeoJsonSource(remember(places) { GeoJsonData.JsonString(geoJson(places.map { it.at })) })
    CircleLayer(id, source) {
        color = const(fill)
        radius = interpolate(linear(), zoom(), 10 to const(2.5.dp * size), 12 to const(4.dp * size), 14 to const(5.dp * size))
        strokeColor = const(paint.ground)
        // Far out the edge of one dot would cover the next.
        strokeWidth = interpolate(linear(), zoom(), 10 to const(0.5.dp), 13 to const(1.5.dp))
        taps(24.dp, onDot)
    }
}

/** How far the camera may go. The engine keeps all of its view inside the box, also what lies under the sheet. */
internal object Limits {
    /** The whole city, and the smallest scale with the names of its districts on it. */
    const val FAR = 10.0
    private const val NEAR = 18.0
    /** A line that goes farther south than this has left town, though the box below goes on. */
    private const val OUT = 52.03
    /** In the south there is more than the map has: the sheet covers it, and what lies there has to come up from under it. */
    private val city = BoundingBox(west = 20.78, south = 51.95, east = 21.32, north = 52.41)

    private fun BoundingBox.holds(p: LatLon) = p.lon in west..east && p.lat in south..north

    private fun ends(route: Pattern?) = route?.let { r -> (0 until r.path.size).map { r.path.point(it).toLatLon() } }.orEmpty()

    private fun box(ends: List<LatLon>) = if (ends.isEmpty()) city else BoundingBox(
        west = minOf(city.west, ends.minOf { it.lon } - 0.08), south = minOf(city.south, ends.minOf { it.lat } - 0.3),
        east = maxOf(city.east, ends.maxOf { it.lon } + 0.08), north = maxOf(city.north, ends.maxOf { it.lat } + 0.08),
    )

    /** True if the camera can get to [place] with this route on the map. */
    fun reach(route: Pattern?, place: Point) = box(ends(route)).holds(place.toLatLon())

    fun of(route: Pattern?): CameraConstraints {
        val ends = ends(route)
        return CameraConstraints {
            // A quarter of the lines runs out of town, where there is no map any more, but still a road to follow.
            minZoom = if (ends.all { city.holds(it) && it.lat > OUT }) FAR else FAR - 1
            maxZoom = NEAR
            boundingBox = box(ends)
            // Flat before the far side of a tilted map shows where the city ends.
            maxPitch = PitchLimit.Curve { lowZoom = 12.0; highZoom = 15.0; lowPitch = 0.0; highPitch = 60.0 }
        }
    }
}

private const val MAP = "map/warsaw.pmtiles"

internal suspend fun mapStyle(store: Store, dark: Boolean): String {
    val tiles = store.url(MAP)
    val fonts = store.url("map/fonts")
    return store.bytes("map/style-${if (dark) "dark" else "light"}.json").decodeToString()
        .replace("{{tiles}}", "pmtiles://$tiles").replace("{{glyphs}}", fonts)
}

internal fun Point.toPosition() = toLatLon().let { Position(it.lon, it.lat) }
private fun Position.toPoint() = LatLon(latitude, longitude).toPoint()

private fun Point.json() = toLatLon().let { "[${short(it.lon)},${short(it.lat)}]" }

/** Ten centimetres are close enough. Whole numbers are quicker to write than fractions, and there are thousands of them. No degree is negative here. */
private fun short(degrees: Double) = (degrees * 1e6).roundToInt().let { "${it / 1_000_000}.${(it % 1_000_000).toString().padStart(6, '0')}" }

internal fun geoJson(places: List<Point>): String = places.joinToString(",", """{"type":"Feature","properties":{},"geometry":{"type":"MultiPoint","coordinates":[""", "]}}") { it.json() }

/**
 * The stops ahead of a route, with their names. The last one is large, and so is the first if it is the [next]. A route that
 * crosses the screen from side to side says so, unless the map [turns] with it.
 */
internal fun ahead(p: Pattern, behind: Int, next: Boolean, turns: Boolean): String = (behind until p.stops.size).joinToString(",", """{"type":"FeatureCollection","features":[""", "]}") { i ->
    val large = if (i == p.stops.lastIndex || next && i == behind) ""","large":true""" else ""
    val across = if (!turns && abs(turn(p.path.headingAt(p.stopAlong[i], 120.0), 90.0)).let { minOf(it, 180 - it) } < 45) ""","across":true""" else ""
    """{"type":"Feature","properties":{"name":${JsonPrimitive(p.stops[i].name)}$large$across},"geometry":{"type":"Point","coordinates":${p.stopAt(i).json()}}}"""
}

internal fun geoJson(p: Pattern, from: Double, to: Double): String {
    val points = buildList {
        add(p.path.at(from))
        var s = 0.0
        for (i in 0 until p.path.size) {
            if (i > 0) s += p.path.point(i - 1).distanceTo(p.path.point(i))
            if (s > from && s < to) add(p.path.point(i))
        }
        add(p.path.at(to))
    }
    return points.joinToString(",", """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""", "]}}") { it.json() }
}

/** Photos of the places that have room for one. What is told or looked at is larger and lies over the rest. */
@Composable
internal fun Photos(scene: Scene, shown: List<Story>, gestures: () -> Int, onPlace: (Story) -> Unit, place: @Composable (Point) -> Modifier) {
    val c = Tramio.colors
    val line = c.of(scene.route?.service ?: Service.REGULAR).ink
    val large = listOfNotNull(scene.current, scene.chosen).distinct()
    // The first ones matter most, so they are drawn last.
    for (s in shown.asReversed().filter { it !in large } + large) key(s.id) {
        val ring = if (s.id in scene.ours) line else if (s in large) c.accent else null
        Box(place(s.at)) { StoryPin(s, s in large, s.id in scene.heard && s !in large, ring, gestures) { onPlace(s) } }
    }
}

@Composable
internal fun Vehicles(scene: Scene, shown: List<Vehicle>, gestures: () -> Int, onVehicle: (Vehicle) -> Unit, beat: Beat, place: @Composable (Point) -> Modifier) {
    // The one that was tapped comes last, on top of the others.
    for (v in shown.sortedBy { it.id == scene.eyed }) if (v.id != scene.mine) key(v.id) {
        val name = "${v.line} → ${v.headsign}"
        val now by rememberUpdatedState(v)
        Box(place(gliding(v.at, beat)).tap(name, gestures) { onVehicle(now) }.defaultMinSize(48.dp, 48.dp), Alignment.Center) { VehiclePin(v.line, v.service, v.id == scene.eyed) }
    }
}

/** The rider, and the vehicle under them. */
@Composable
internal fun Rider(scene: Scene, bearing: () -> Double, beat: Beat, place: @Composable (Point) -> Modifier) {
    // The number stands over the ground the vehicle is on, or the rider's own dot would lie on it. Once it is certain that
    // they are in it, it goes where they go: the city's own report of it is a hundred metres late.
    scene.vehicles.find { it.id == scene.mine }?.let { v ->
        val with = scene.me.takeIf { scene.aboard }
        key(v.id) { Box(place(gliding(with ?: v.at, beat, if (with == null) 1800 else 1050)).padding(bottom = 60.dp)) { VehiclePin(v.line, v.service, true) } }
    }
    scene.me?.let { me -> Box(place(gliding(me, beat, 1050))) { Me(scene.heading, bearing, scene.estimated) } }
}

/**
 * [at], on its way there from where it was. Seen from far above a vehicle moves by one dot of the screen in a second, from
 * close by in a thirtieth of one, and more pictures than that would only warm the phone.
 */
@Composable
private fun gliding(at: Point, beat: Beat, millis: Int = 1800): Point {
    var shown by remember { mutableStateOf(at) }
    LaunchedEffect(at) {
        val from = shown
        val way = from.distanceTo(at)
        val pause = pause(way, beat.dot(), millis)
        if (way <= 900 && pause < millis) {
            val start = beat.next(0)
            while (true) {
                val part = (beat.next(pause) - start).toDouble() / millis
                if (part >= 1) break
                shown = Point(from.x + (at.x - from.x) * part, from.y + (at.y - from.y) * part)
            }
        }
        shown = at
    }
    return shown
}

/** Milliseconds between two pictures of something that takes [millis] for [way] metres, where one dot of the screen is [dot] metres. */
internal fun pause(way: Double, dot: Double, millis: Int): Long = (millis * dot / way.coerceAtLeast(0.01)).toLong().coerceIn(1000L / 30 - 8, millis.toLong())

@Composable
private fun VehiclePin(line: String, service: Service, large: Boolean) {
    val c = Tramio.colors
    Box(
        Modifier.shadow(if (large) 8.dp else 2.dp, CircleShape).background(c.sheet, CircleShape).padding(if (large) 2.5.dp else 1.5.dp)
            .background(c.of(service).sign, CircleShape).padding(horizontal = if (large) 10.dp else 7.dp, vertical = if (large) 5.dp else 2.5.dp),
    ) { Text(line, if (large) Tramio.type.strong else Tramio.type.small, c.of(service).on, lines = 1) }
}

/** The photo of a place, on the ground it belongs to. Those of the ride wear the colour of the line. */
@Composable
private fun StoryPin(story: Story, large: Boolean, heard: Boolean, ring: Color?, gestures: () -> Int, onClick: () -> Unit) {
    val c = Tramio.colors
    val size by animateDpAsState(if (large) 56.dp else 36.dp)
    val pick by rememberUpdatedState(onClick)
    val grown = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) { grown.animateTo(1f, tween(180)) }
    Box(Modifier.tap(story.name[Tramio.language], gestures) { pick() }.size(maxOf(48.dp, size)), Alignment.Center) {
        Box(
            Modifier.graphicsLayer { scaleX = grown.value; scaleY = grown.value; alpha = ((grown.value - 0.4f) / 0.6f).coerceIn(0f, 1f) }
                .size(size).shadow(if (large) 6.dp else 3.dp, CircleShape).background(ring ?: c.sheet, CircleShape).padding(if (large) 3.5.dp else 2.5.dp).background(c.sheet, CircleShape),
        ) { Picture(story, ring ?: c.soft, Modifier.fillMaxSize().alpha(if (heard) 0.45f else 1f).clip(CircleShape), small = true) }
    }
}

/**
 * A tap, and nothing but a tap: the map ignores a finger that something over it has taken, so a pin
 * takes only the end of it. Whoever pulls or pinches on a pin moves the map, and [gestures] tells.
 */
private fun Modifier.tap(name: String, gestures: () -> Int, onTap: () -> Unit): Modifier = this
    .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = name; onClick { onTap(); true } }
    .pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            val before = gestures()
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            if (gestures() == before) { up.consume(); onTap() }
        }
    }

@Composable
private fun Me(heading: Double?, bearing: () -> Double, estimated: Boolean) {
    val c = Tramio.colors
    Box(Modifier.size(64.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(c.me.copy(alpha = 0.16f), radius = 22.dp.toPx())
            if (heading != null) rotate((heading - bearing()).toFloat()) {
                val w = 9.dp.toPx()
                val top = center.y - 24.dp.toPx()
                val base = center.y - 11.dp.toPx()
                drawPath(Path().apply { moveTo(center.x, top); lineTo(center.x + w, base); quadraticTo(center.x, base - 4.dp.toPx(), center.x - w, base); close() }, c.me)
            }
        }
        Box(Modifier.shadow(5.dp, CircleShape).background(Color.White, CircleShape).padding(3.dp).size(15.dp).background(if (estimated) c.faint else c.me, CircleShape))
    }
}
