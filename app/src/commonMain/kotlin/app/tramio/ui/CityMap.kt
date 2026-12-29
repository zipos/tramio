package app.tramio.ui

import androidx.compose.animation.core.Animatable
import kotlinx.coroutines.CancellationException
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Point
import app.tramio.core.geo.toLatLon
import app.tramio.core.geo.toPoint
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Service
import app.tramio.core.network.Pattern
import app.tramio.core.story.Story
import app.tramio.platform.Phone
import kotlin.time.Duration.Companion.milliseconds
import org.maplibre.compose.MaplibreComposable
import org.maplibre.compose.camera.CameraAnimation
import org.maplibre.compose.camera.CameraConstraints
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.camera.CubicBezier
import org.maplibre.compose.expression.dsl.const
import org.maplibre.compose.expression.value.LineCap
import org.maplibre.compose.expression.value.LineJoin
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layer.Anchor
import org.maplibre.compose.layer.LineLayer
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.overlay.MapOverlayScope
import org.maplibre.compose.source.GeoJsonData
import org.maplibre.compose.source.rememberGeoJsonSource
import org.maplibre.compose.style.BaseStyle
import org.maplibre.spatialk.geojson.BoundingBox
import org.maplibre.spatialk.geojson.Position

/** Where the camera should look. */
data class View(val at: Point, val zoom: Double, val bearing: Double = 0.0, val pitch: Double = 0.0)

/** Everything drawn over the city. */
class Scene(
    val route: Pattern? = null,
    /** Metres of the route already behind. */
    val along: Double? = null,
    val stories: List<Story> = emptyList(),
    val current: Story? = null,
    val vehicles: List<Vehicle> = emptyList(),
    /** The vehicle taken for the rider's own. */
    val mine: String? = null,
    val me: Point? = null,
    val heading: Double? = null,
    val estimated: Boolean = false,
)

/** Previews draw a still picture of the map in place of the live one. */
fun interface MapStandIn { @Composable fun Draw(scene: Scene, view: View, insets: PaddingValues, pins: @Composable (place: @Composable (Point) -> Modifier) -> Unit) }
val LocalMapStandIn = staticCompositionLocalOf<MapStandIn?> { null }

@Composable
fun CityMap(phone: Phone, scene: Scene, view: View, follow: Boolean, insets: PaddingValues, onTouched: () -> Unit, onStory: ((Story) -> Unit)?, modifier: Modifier = Modifier) {
    LocalMapStandIn.current?.let { still ->
        Box(modifier) { still.Draw(scene, view, insets) { place -> Pins(scene, onStory, view.bearing, place) } }
        return
    }
    val dark = Tramio.colors.dark
    val style by produceState<String?>(null, dark) {
        // On a full phone the map cannot be unpacked. The ride and its stories need none.
        value = try { mapStyle(phone, dark) } catch (e: CancellationException) { throw e } catch (e: Exception) { phone.log("map-error", e.toString()); null }
    }
    val json = style
    if (json == null) {
        Box(modifier.fillMaxSize().background(if (dark) Color(0xFF17191E) else Color(0xFFF4F2EC)))
        return
    }
    val line = scene.route?.let { Tramio.colors.of(it.service).sign } ?: Color.Transparent
    val map = rememberMapState(
        baseStyle = BaseStyle.Json(json),
        initialCameraPosition = CameraPosition(view.at.toPosition(), view.zoom, view.bearing, view.pitch),
    ) {
        RouteLayers(scene, line, dark)
    }
    // One glide a second, exactly as long as a second, looks like one movement.
    LaunchedEffect(view, follow) {
        if (!follow) return@LaunchedEffect
        val far = map.cameraPosition.center.toPoint().distanceTo(view.at) > 1500
        val update = CameraUpdate(view.at.toPosition(), view.zoom, view.bearing, view.pitch)
        map.animateCamera(update, if (far) CameraAnimation.Fly.Standard else CameraAnimation.Ease { duration = 1050.milliseconds; easing = CubicBezier(0.0, 0.0, 1.0, 1.0) })
    }
    MaplibreMap(
        modifier,
        map,
        viewportInsets = insets,
        cameraConstraints = Tiles,
        interactions = remember(onTouched) { MapInteractions { onGestureStart(onTouched) } },
        overlay = { Pins(scene, onStory, map.cameraPosition.bearing) { at -> Modifier.placedAt(at.toPosition()) } },
    )
}

@Composable
@MaplibreComposable
internal fun RouteLayers(scene: Scene, line: Color, dark: Boolean) {
    val route = scene.route ?: return
    Anchor.Below("labels-start") {
        val whole = rememberGeoJsonSource(remember(route) { GeoJsonData.JsonString(geoJson(route, 0.0, route.length)) })
        val done = rememberGeoJsonSource(remember(route, scene.along?.let { (it / 5).toInt() }) { GeoJsonData.JsonString(geoJson(route, 0.0, scene.along ?: 0.0)) })
        LineLayer("route-casing", whole) { color = const(if (dark) Color(0xFF17191E) else Color.White); width = const(11.dp); cap = const(LineCap.Round); join = const(LineJoin.Round) }
        LineLayer("route", whole) { color = const(line); width = const(6.5.dp); cap = const(LineCap.Round); join = const(LineJoin.Round) }
        LineLayer("route-done", done) { color = const(if (dark) Color(0xFF4A4B54) else Color(0xFFC9C7D1)); width = const(6.5.dp); cap = const(LineCap.Round); join = const(LineJoin.Round) }
    }
}

/** Where content/map has tiles. Beyond it there is only empty land. */
private val Tiles = CameraConstraints {
    minZoom = 9.0
    maxZoom = 18.0
    boundingBox = BoundingBox(west = 20.80, south = 52.08, east = 21.30, north = 52.38)
}

internal suspend fun mapStyle(phone: Phone, dark: Boolean): String {
    val tiles = phone.contentUrl("map/warsaw.pmtiles")
    val fonts = phone.contentUrl("map/fonts")
    return phone.content("map/style-${if (dark) "dark" else "light"}.json").decodeToString()
        .replace("{{tiles}}", "pmtiles://$tiles").replace("{{glyphs}}", fonts)
}

internal fun Point.toPosition() = toLatLon().let { Position(it.lon, it.lat) }
private fun Position.toPoint() = LatLon(latitude, longitude).toPoint()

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
    return points.joinToString(",", """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""", "]}}") {
        val at = it.toLatLon()
        "[${at.lon},${at.lat}]"
    }
}

/** Vehicles, stories and the rider, as ordinary Compose content pinned to the ground. */
@Composable
internal fun Pins(scene: Scene, onStory: ((Story) -> Unit)?, bearing: Double, place: @Composable (Point) -> Modifier) {
    val c = Tramio.colors
    for (v in scene.vehicles) key(v.id) {
        val at = gliding(v.at)
        Box(place(at)) { VehiclePin(v.line, v.service, v.id == scene.mine) }
    }
    val tint = c.of(scene.route?.service ?: Service.REGULAR).sign
    for (s in scene.stories) key(s.id) {
        val at = remember(s) { LatLon(s.place.lat, s.place.lon).toPoint() }
        val current = s.id == scene.current?.id
        Box(place(at)) { StoryPin(s, tint, current, onStory?.let { { it(s) } }) }
    }
    scene.me?.let { me -> Box(place(gliding(me, 1050))) { Me(scene.heading?.let { it - bearing }, scene.estimated) } }
}

@Composable
private fun gliding(at: Point, millis: Int = 1800): Point {
    val moving = remember { Animatable(Offset(at.x.toFloat(), at.y.toFloat()), Offset.VectorConverter) }
    LaunchedEffect(at) {
        val to = Offset(at.x.toFloat(), at.y.toFloat())
        if ((moving.value - to).getDistance() > 900) moving.snapTo(to) else moving.animateTo(to, tween(millis, easing = LinearEasing))
    }
    return Point(moving.value.x.toDouble(), moving.value.y.toDouble())
}

@Composable
private fun VehiclePin(line: String, service: Service, mine: Boolean) {
    val c = Tramio.colors
    Box(
        Modifier.shadow(if (mine) 10.dp else 3.dp, CircleShape).background(c.sheet, CircleShape).padding(if (mine) 2.5.dp else 1.5.dp)
            .background(c.of(service).sign, CircleShape).padding(horizontal = if (mine) 10.dp else 7.dp, vertical = if (mine) 5.dp else 2.5.dp),
    ) { Text(line, if (mine) Tramio.type.strong else Tramio.type.small, c.of(service).on, lines = 1) }
}

@Composable
private fun StoryPin(story: Story, tint: Color, current: Boolean, onClick: (() -> Unit)?) {
    val size: Dp = if (current) 58.dp else 34.dp
    val shape = Tramio.look.pin(current)
    // The shadow of a circle whatever the shape: that of a scalloped edge is slow to draw, every frame anew.
    Box(
        (if (onClick != null) Modifier.press(story.name[Tramio.language], onClick = onClick) else Modifier).shadow(if (current) 14.dp else 5.dp, CircleShape)
            .background(if (current) tint else Tramio.colors.sheet, shape).padding(if (current) 3.5.dp else 2.5.dp),
    ) { Picture(story.photo, tint, Modifier.size(size - 6.dp).clip(shape)) }
}

@Composable
private fun Me(heading: Double?, estimated: Boolean) {
    val c = Tramio.colors
    val breathe by rememberInfiniteTransition().animateFloat(0.85f, 1.15f, infiniteRepeatable(tween(1600), RepeatMode.Reverse))
    Box(Modifier.size(64.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(c.me.copy(alpha = 0.16f), radius = 22.dp.toPx() * breathe)
            if (heading != null) rotate(heading.toFloat()) {
                val w = 9.dp.toPx()
                val top = center.y - 24.dp.toPx()
                val base = center.y - 11.dp.toPx()
                drawPath(Path().apply { moveTo(center.x, top); lineTo(center.x + w, base); quadraticTo(center.x, base - 4.dp.toPx(), center.x - w, base); close() }, c.me)
            }
        }
        Box(Modifier.shadow(5.dp, CircleShape).background(Color.White, CircleShape).padding(3.dp).size(15.dp).background(if (estimated) c.faint else c.me, CircleShape))
    }
}
