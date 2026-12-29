package app.tramio.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        ride.offRoute -> Signs(t.offRoute, second = t.offRouteShort, done = 1f)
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
        Column(Modifier.padding(bottom = 7.dp)) {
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

@Composable
private fun Line(s: Signs, ahead: Color) {
    val c = Tramio.colors
    val done by animateFloatAsState(s.done, tween(1000, easing = LinearEasing))
    Canvas(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(14.dp)) {
        val thick = 4.dp.toPx()
        val at = size.width * done
        drawLine(ahead, Offset(0f, center.y), Offset(size.width, center.y), thick, StrokeCap.Round)
        if (done > 0f) drawLine(c.gone, Offset(0f, center.y), Offset(at, center.y), thick, StrokeCap.Round)
        if (s.dot != Signs.Dot.NONE) {
            drawCircle(c.sheet, 7.dp.toPx(), Offset(at, center.y))
            drawCircle(if (s.dot == Signs.Dot.GUESSED) c.faint else c.me, 5.dp.toPx(), Offset(at, center.y))
        }
    }
}
