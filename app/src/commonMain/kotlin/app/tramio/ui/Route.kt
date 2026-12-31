package app.tramio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.geo.Point
import app.tramio.core.network.Mode
import app.tramio.core.network.Pattern
import app.tramio.core.network.Service
import app.tramio.core.network.Stop
import app.tramio.core.ride.Cue
import app.tramio.core.ride.Slot
import app.tramio.core.story.Story
import kotlin.math.roundToInt

/** A stop or a story on the way, in the order in which the vehicle gets there. */
internal sealed interface Leg {
    /** Metres from the first stop. */
    val along: Double

    data class Halt(val stop: Stop, override val along: Double, val second: Double, val last: Boolean) : Leg
    data class Tale(val cue: Cue, override val along: Double, val state: State, val start: Double = 0.0) : Leg
    enum class State { PLANNED, NOW, TOLD }
}

/** What is left of a route after [from] metres. A story that was told before its place is still on it. */
internal fun legs(p: Pattern, from: Double, planned: List<Slot>, now: Cue? = null, told: List<Cue> = emptyList()): List<Leg> {
    val end = p.stopAlong.last()
    // Whatever stands at the last stop is told before it.
    fun at(cue: Cue) = minOf(cue.along, end - 1)
    return buildList {
        for (i in p.stops.indices) if (p.stopAlong[i] > from + 15) add(Leg.Halt(p.stops[i], p.stopAlong[i], p.stopSeconds[i], i == p.stops.lastIndex))
        for (s in planned) add(Leg.Tale(s.cue, at(s.cue), Leg.State.PLANNED, s.start))
        if (now != null && now.along > from) add(Leg.Tale(now, at(now), Leg.State.NOW))
        for (c in told) if (c.along > from) add(Leg.Tale(c, at(c), Leg.State.TOLD))
    }.sortedBy { it.along }
}

/** "Bus 716", and the number that is painted on this one. */
@Composable
internal fun routeTitle(p: Pattern, number: String?): String = Tramio.text.let { t ->
    listOfNotNull(if (p.mode == Mode.TRAM) t.tram(p.line) else t.bus(p.line), number?.let(t.number)).joinToString("  ·  ")
}

/** The route's name, where it goes, and on a ride the way out of it. */
@Composable
internal fun RouteHead(p: Pattern, number: String?, onEnd: (() -> Unit)? = null) = Row(Modifier.fillMaxWidth().padding(start = Edge + 2.dp, end = Edge - 6.dp, top = 22.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(routeTitle(p, number), Tramio.type.heading, lines = 2)
        Row(Modifier.padding(top = 1.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            Icon(Tramio.icons.right, Tramio.colors.soft, 14.dp)
            Text(p.headsign, Tramio.type.label, Tramio.colors.soft, lines = 2)
        }
    }
    if (onEnd != null) Tramio.look.WordButton(Tramio.text.end, Modifier, onEnd)
}

/** How far the vehicle has come from the last stop to whatever is next, from 0 to 1. */
internal fun step(legs: List<Leg>, p: Pattern, from: Double): Float {
    val before = p.stopAlong.lastOrNull { it <= from + 15 } ?: return 0f
    val next = legs.firstOrNull()?.along ?: return 1f
    return ((from - before) / (next - before)).toFloat().coerceIn(0f, 1f)
}

/**
 * The route as one line: the stops on it, and the stories where they belong. As in the bar above the map, what lies behind
 * is filled, what is ahead is pale, and an arrow moves towards the next stop. [clock] is how far a normal run would be, in seconds, or null as long as nobody knows where it is. */
internal fun LazyListScope.route(legs: List<Leg>, p: Pattern, from: Double?, clock: Double?, light: State<Float>? = null, onStop: (Stop, at: Point) -> Unit, onStory: (Story) -> Unit) {
    val behind = p.behind(from)
    if (behind > 0) item(key = "behind", contentType = "behind") {
        Here(p.service, if (from == null) 0f else step(legs, p, from), last = legs.isEmpty(), light) { Text(Tramio.text.stopsBehind(behind), Tramio.type.label, Tramio.colors.soft, Modifier.weight(1f)) }
    }
    itemsIndexed(legs, key = { _, it -> when (it) { is Leg.Halt -> "stop ${it.along}"; is Leg.Tale -> "tale ${it.cue.story.id}" } }, contentType = { _, it -> it is Leg.Halt }) { i, leg ->
        val first = i == 0 && behind == 0
        val order = if (behind > 0) i + 1 else i
        when (leg) {
            is Leg.Halt -> Halt(leg, p.service, first, next = from != null && legs.indexOfFirst { it is Leg.Halt } == i, clock, order, light) { onStop(leg.stop, p.path.at(leg.along)) }
            is Leg.Tale -> Tale(leg, p.service, first, last = i == legs.lastIndex, clock, order, light) { onStory(leg.cue.story) }
        }
    }
}

@Composable
private fun Halt(leg: Leg.Halt, service: Service, first: Boolean, next: Boolean, clock: Double?, order: Int, light: State<Float>?, onClick: () -> Unit) {
    val c = Tramio.colors
    val line = c.of(service).ink
    val says = Tramio.text.showOnMap
    LegRow(Modifier.semantics { onClick(says, null) }.press(onClick = onClick), service, first, leg.last, 48.dp, order, light, { if (leg.last) Spot(16.dp, line, line) else Spot(12.dp, c.sheet, line) }) {
        Text(leg.stop.name, if (leg.last || next) Tramio.type.strong else Tramio.type.label, if (leg.last || next) c.ink else c.soft, Modifier.weight(1f), lines = 2)
        if (clock != null) Text(Tramio.text.time(leg.second - clock), (if (next) Tramio.type.strong else Tramio.type.label).copy(fontFeatureSettings = "tnum"), if (next) c.ink else c.soft, lines = 1)
    }
}

@Composable
private fun Tale(leg: Leg.Tale, service: Service, first: Boolean, last: Boolean, clock: Double?, order: Int, light: State<Float>?, onClick: () -> Unit) {
    val c = Tramio.colors
    val t = Tramio.text
    val line = c.of(service).ink
    LegRow(Modifier.press(onClick = onClick), service, first, last, 64.dp, order, light, {
        Box(Modifier.size(40.dp).background(line, CircleShape).padding(3.dp)) { Picture(leg.cue.story, line, Modifier.fillMaxSize().clip(CircleShape), small = true) }
    }) {
        Column(Modifier.weight(1f)) {
            Text(leg.cue.story.name[Tramio.language], Tramio.type.strong, lines = 2)
            val at = when (leg.state) { Leg.State.PLANNED -> clock?.let { t.inMinutes(((leg.start - it) / 60).roundToInt()) }; Leg.State.NOW -> t.now; Leg.State.TOLD -> t.heardThis }
            val more = listOfNotNull(at, t.side(leg.cue.side)?.lowercase()?.takeIf { leg.state != Leg.State.TOLD })
            if (more.isNotEmpty()) Text(more.joinToString("  ·  "), Tramio.type.label, c.soft, lines = 1)
        }
    }
}

/** The middle of the line, from the edge of the sheet. */
private val Track = 40.dp

/** How many rows of the list the light runs through. */
private const val REACH = 6

/** The light on its way through the rows. They differ in height, and it takes the same time for each. */
private fun DrawScope.drawLight(line: Color, order: Int, light: Float, x: Float, from: Float, to: Float) {
    val at = light * (REACH + 1) - order
    if (light <= 0f || at < -1f || at > 2f) return
    val half = 30.dp.toPx()
    val y = size.height * at
    clipRect(top = from, bottom = to) { drawLine(Brush.verticalGradient(0f to Color.Transparent, 0.75f to glow(line, light), 1f to Color.Transparent, startY = y - half, endY = y + half), Offset(x, y - half), Offset(x, y + half), LINE.toPx()) }
}

private val LINE = 5.dp

/** Where the vehicle is: the arrow stands higher or lower in its row, [step] of the way to the next one. */
@Composable
private fun Here(service: Service, step: Float, last: Boolean, light: State<Float>?, content: @Composable RowScope.() -> Unit) {
    val c = Tramio.colors
    val line = c.of(service).ink
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).drawBehind {
            val x = Track.toPx()
            val r = 11.dp.toPx()
            val y = r + (size.height - r * 2) * step
            drawLine(Brush.verticalGradient(0f to line.copy(alpha = 0f), 0.35f to line, startY = -r, endY = size.height), Offset(x, 0f), Offset(x, y), LINE.toPx())
            if (!last) {
                drawLine(c.ahead(line), Offset(x, y), Offset(x, size.height), LINE.toPx())
                light?.let { drawLight(line, 0, it.value, x, y, size.height) }
            }
            drawArrow(Offset(x, y), r, down = true, c.me, c.sheet)
        }.padding(start = Track * 2 + 4.dp, end = Edge), verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

@Composable
private fun LegRow(modifier: Modifier, service: Service, first: Boolean, last: Boolean, height: Dp, order: Int, light: State<Float>?, mark: @Composable () -> Unit, content: @Composable RowScope.() -> Unit) {
    val line = Tramio.colors.of(service).ink
    val ahead = Tramio.colors.ahead(line)
    Row(
        modifier.fillMaxWidth().heightIn(min = height).drawBehind {
            val x = Track.toPx()
            val from = if (first) center.y else 0f
            val to = if (last) center.y else size.height
            drawLine(ahead, Offset(x, from), Offset(x, to), LINE.toPx())
            light?.let { drawLight(line, order, it.value, x, from, to) }
        }.padding(end = Edge), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(Track * 2 - 6.dp).padding(start = 6.dp), Alignment.Center) { mark() }
        content()
    }
}

@Composable
private fun Spot(size: Dp, fill: Color, edge: Color) = Box(Modifier.size(size).background(edge, CircleShape).padding(2.5.dp).background(fill, CircleShape))
