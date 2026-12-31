package app.tramio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tramio.core.network.Mode
import app.tramio.core.ride.RideState

/** What the banner says: two rows like in a timetable, a name and its time, and a line with the vehicle on it. */
internal class Signs(
    val first: String,
    val firstTime: String? = null,
    val second: String,
    val secondTime: String? = null,
    /** The second row is where the vehicle goes. */
    val towards: Boolean = false,
    /** How much of the route is behind, from 0 to 1. */
    val done: Float,
    val dot: Dot = Dot.NONE,
) {
    enum class Dot { NONE, SURE, GUESSED }
}

/** Every state has the same two rows, so that nothing under the banner moves. */
internal fun signs(ride: RideState, trial: Boolean, t: Strings): Signs {
    val p = ride.pattern
    val along = ride.along
    val next = ride.next
    fun time(seconds: Double) = (if (ride.guessing && seconds >= 45) "~" else "") + t.time(seconds)
    return when {
        ride.waiting -> Signs(if (p.mode == Mode.TRAM) t.waitingTram else t.waitingBus, second = p.headsign, towards = true, done = 0f)
        ride.offRoute -> Signs(t.offRoute, second = t.offRouteShort, done = 0f)
        along == null -> Signs(t.findingPlace, second = p.headsign, towards = true, done = 0f)
        next == null -> Signs(t.terminus, second = p.headsign, done = 1f, dot = Signs.Dot.SURE)
        else -> {
            val last = next.index == p.stops.lastIndex
            Signs(
                next.name, time(next.seconds),
                when { ride.guessing -> t.estimating; trial -> t.rehearsing; last -> t.lastStop; else -> p.headsign },
                // The way to the last stop is the rest of the way: it stands in the first row already.
                if (last) null else time(ride.secondsLeft),
                towards = !ride.guessing && !trial && !last,
                done = (along / p.length).toFloat().coerceIn(0f, 1f),
                dot = if (ride.guessing) Signs.Dot.GUESSED else Signs.Dot.SURE,
            )
        }
    }
}

/** Line, next stop and the rest of the way, floating over the map. A tap on it leads to the route. */
@Composable
fun Banner(ride: RideState, trial: Boolean, light: State<Float>, modifier: Modifier, onRoute: () -> Unit) {
    val c = Tramio.colors
    val look = Tramio.look
    val s = signs(ride, trial, Tramio.text)
    val service = ride.pattern.service
    val route = Tramio.text.showRoute
    BoxWithConstraints(
        modifier.fillMaxWidth().shadow(look.floatingLift, look.floating, ambientColor = Color(0x22000000), spotColor = Color(0x33000000))
            .clip(look.floating).background(c.sheet).semantics { onClick(label = route, action = null) }.press(onClick = onRoute),
    ) {
        // With large letters on a narrow phone the name of the stop needs the whole width.
        val narrow = maxWidth < 300.dp * LocalDensity.current.fontScale
        Column(Modifier.padding(bottom = 5.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 9.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Plate(ride.pattern.line, service)
                if (narrow) Box(Modifier.weight(1f).padding(start = 8.dp, end = 4.dp)) { Entry(s.second, s.secondTime, Tramio.type.label, c.soft, s.towards) }
                else Column(Modifier.weight(1f).padding(start = 8.dp, end = 4.dp)) {
                    Entry(s.first, s.firstTime, Tramio.type.strong, c.ink)
                    Entry(s.second, s.secondTime, Tramio.type.label, c.soft, s.towards)
                }
            }
            if (narrow) Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp, bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
                Text(s.first, Tramio.type.strong, modifier = Modifier.weight(1f), lines = 2)
                s.firstTime?.let { Time(it, Tramio.type.strong, c.ink) }
            }
            Line(s, c.of(service).ink, light)
        }
    }
}

/** The number alone, as on a sign at a stop. */
@Composable
internal fun Plate(line: String, service: app.tramio.core.network.Service, modifier: Modifier = Modifier) = Box(
    modifier.background(Tramio.colors.of(service).sign, Tramio.look.badge(BadgeSize.NORMAL)).heightIn(min = 32.dp).padding(horizontal = 10.dp), Alignment.Center,
) { Text(line, Tramio.type.strong, Tramio.colors.of(service).on, lines = 1) }

/** The time is never cut. A long name gets a little smaller first, and then an end. */
@Composable
private fun Entry(name: String, time: String?, style: TextStyle, color: Color, towards: Boolean = false) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(Modifier.weight(1f), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
        if (towards) Icon(Tramio.icons.right, color, 14.dp)
        BasicText(name, style = style.copy(color = color), maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 13.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp))
    }
    if (time != null) Time(time, style, color)
}

/** Digits of one width, so that the names beside them stand still while the minutes go by. */
@Composable
private fun Time(text: String, style: TextStyle, color: Color) = Text(text, style.copy(fontFeatureSettings = "tnum"), color, lines = 1)

/** The way from the first stop to the last. What lies behind is filled, and the arrow is where the vehicle is and where it goes. */
@Composable
private fun Line(s: Signs, colour: Color, light: State<Float>) {
    val c = Tramio.colors
    Canvas(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(20.dp)) {
        val thick = 6.dp.toPx()
        val y = center.y
        val r = 9.dp.toPx()
        val from = thick / 2
        val end = size.width - r
        val at = r + (end - r) * s.done
        drawLine(c.ahead(colour), Offset(from, y), Offset(end, y), thick, StrokeCap.Round)
        if (s.dot == Signs.Dot.NONE) return@Canvas
        if (light.value > 0f && end > at) {
            // It starts under the arrow and fades out in the last stop.
            val half = 34.dp.toPx()
            val x = at + (end - at) * light.value
            clipRect(left = at, right = end) { drawLine(Brush.horizontalGradient(0f to Color.Transparent, 0.75f to glow(colour, light.value), 1f to Color.Transparent, startX = x - half, endX = x + half), Offset(x - half, y), Offset(x + half, y), thick) }
        }
        drawLine(colour, Offset(from, y), Offset(at, y), thick, StrokeCap.Round)
        drawCircle(c.sheet, 7.dp.toPx(), Offset(end, y))
        drawCircle(colour, 5.dp.toPx(), Offset(end, y))
        drawArrow(Offset(at, y), r, down = false, if (s.dot == Signs.Dot.GUESSED) c.faint else c.me, c.sheet)
    }
}

/** The vehicle on its line, with an arrow in the direction it goes. */
internal fun DrawScope.drawArrow(at: Offset, r: Float, down: Boolean, fill: Color, ground: Color) {
    drawCircle(ground, r + 2.dp.toPx(), at)
    drawCircle(fill, r, at)
    val w = r * 0.25f
    val h = r * 0.4f
    fun p(x: Float, y: Float) = if (down) Offset(at.x + y, at.y + x) else Offset(at.x + x, at.y + y)
    val (a, b, c) = Triple(p(-w * 0.7f, -h), p(w * 1.1f, 0f), p(-w * 0.7f, h))
    drawPath(Path().apply { moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y) }, ground, style = Stroke(r * 0.25f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
