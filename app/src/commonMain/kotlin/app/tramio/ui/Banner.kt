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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tramio.core.ride.RideState
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay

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

/** Line, next stop and the rest of the way, floating over the map. [onEnd] is null while something else has the only X. */
@Composable
fun Banner(ride: RideState, trial: Boolean, modifier: Modifier, onRoute: () -> Unit, onEnd: (() -> Unit)?) {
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
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 7.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                Plate(ride.pattern.line, service)
                if (narrow) Box(Modifier.weight(1f).padding(start = 8.dp, end = 4.dp)) { Entry(s.second, s.secondTime, Tramio.type.label, c.soft, s.towards) }
                else Column(Modifier.weight(1f).padding(start = 8.dp, end = 4.dp)) {
                    Entry(s.first, s.firstTime, Tramio.type.strong, c.ink)
                    Entry(s.second, s.secondTime, Tramio.type.label, c.soft, s.towards)
                }
                Box(Modifier.size(48.dp), Alignment.Center) { if (onEnd != null) look.RoundButton(look.icons.close, Tramio.text.endRide, false, onEnd) }
            }
            if (narrow) Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 16.dp, bottom = 4.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
                Text(s.first, Tramio.type.strong, modifier = Modifier.weight(1f), lines = 2)
                s.firstTime?.let { Time(it, Tramio.type.strong, c.ink) }
            }
            Line(s, c.of(service).ink)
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

/**
 * The way from the first stop to the last. What lies behind is filled, the last stop waits at the right,
 * and the arrow is where the vehicle is and where it goes. While it drives, a light runs ahead of it now
 * and then: that needs a second of drawing out of five, and none at all at a stop.
 */
@Composable
private fun Line(s: Signs, colour: Color) {
    val c = Tramio.colors
    val done by rememberUpdatedState(s.done)
    var light by remember { mutableFloatStateOf(0f) }
    if (s.dot != Signs.Dot.NONE) LaunchedEffect(Unit) {
        // Whoever has switched animations off on the phone gets none here.
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var before = done
        while (true) {
            delay(3600)
            if (done == before) continue
            before = done
            // A frame is also what the loop has to wait for as long as nobody sees the screen.
            val start = withFrameMillis { it }
            do { delay(25); light = withFrameMillis { (it - start) / 1300f }.coerceAtMost(1f) } while (light < 1f)
            light = 0f
        }
    }
    Canvas(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(20.dp)) {
        val thick = 6.dp.toPx()
        val y = center.y
        val r = 9.dp.toPx()
        val from = thick / 2
        val end = size.width - r
        val at = r + (end - r) * done
        val rest = colour.copy(alpha = if (c.dark) 0.34f else 0.22f)
        drawLine(rest, Offset(from, y), Offset(end, y), thick, StrokeCap.Round)
        if (light > 0f && end > at) {
            // It starts under the arrow and fades out in the last stop.
            val half = 34.dp.toPx()
            val x = at + (end - at) * light
            val glow = colour.copy(alpha = 0.75f * sin(PI.toFloat() * light))
            clipRect(left = at, right = end) { drawLine(Brush.horizontalGradient(0f to Color.Transparent, 0.75f to glow, 1f to Color.Transparent, startX = x - half, endX = x + half), Offset(x - half, y), Offset(x + half, y), thick) }
        }
        if (s.dot == Signs.Dot.NONE) return@Canvas
        drawLine(colour, Offset(from, y), Offset(at, y), thick, StrokeCap.Round)
        drawCircle(c.sheet, 7.dp.toPx(), Offset(end, y))
        drawCircle(colour, 5.dp.toPx(), Offset(end, y))
        drawCircle(c.sheet, r + 2.dp.toPx(), Offset(at, y))
        drawCircle(if (s.dot == Signs.Dot.GUESSED) c.faint else c.me, r, Offset(at, y))
        val w = 2.2.dp.toPx()
        val h = 3.6.dp.toPx()
        drawPath(Path().apply { moveTo(at - w * 0.7f, y - h); lineTo(at + w * 1.1f, y); lineTo(at - w * 0.7f, y + h) }, c.sheet, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
