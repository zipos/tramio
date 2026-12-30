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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.network.Mode
import app.tramio.core.network.Pattern
import app.tramio.core.network.Service
import app.tramio.core.ride.Cue
import app.tramio.core.ride.Slot
import app.tramio.core.story.Story
import kotlin.math.roundToInt

/** A stop or a story on the way, in the order in which the vehicle gets there. */
internal sealed interface Leg {
    /** Metres from the first stop. */
    val along: Double

    data class Halt(val name: String, override val along: Double, val second: Double, val last: Boolean) : Leg
    data class Tale(val cue: Cue, override val along: Double, val state: State, val start: Double = 0.0) : Leg
    enum class State { PLANNED, NOW, TOLD }
}

/** What is left of a route after [from] metres. A story that was told before its place is still on it. */
internal fun legs(p: Pattern, from: Double, planned: List<Slot>, now: Cue? = null, told: List<Cue> = emptyList()): List<Leg> {
    val end = p.stopAlong.last()
    // Whatever stands at the last stop is told before it.
    fun at(cue: Cue) = minOf(cue.along, end - 1)
    return buildList {
        for (i in p.stops.indices) if (p.stopAlong[i] > from + 15) add(Leg.Halt(p.stops[i].name, p.stopAlong[i], p.stopSeconds[i], i == p.stops.lastIndex))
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

/** The route as one line: the stops on it, and the stories where they belong. [clock] is how far a normal run would be, in seconds, or null as long as nobody knows where it is. */
internal fun LazyListScope.route(legs: List<Leg>, p: Pattern, from: Double?, clock: Double?, onStory: (Story) -> Unit) {
    val behind = if (from == null) 0 else p.stopAlong.count { it <= from + 15 }
    if (behind > 0) item(key = "behind", contentType = "behind") {
        LegRow(null, p.service, first = true, last = legs.isEmpty(), gone = true, 40.dp, { Spot(12.dp, Tramio.colors.me, Tramio.colors.sheet) }) { Text(Tramio.text.stopsBehind(behind), Tramio.type.label, Tramio.colors.soft, Modifier.weight(1f)) }
    }
    itemsIndexed(legs, key = { _, it -> when (it) { is Leg.Halt -> "stop ${it.along}"; is Leg.Tale -> "tale ${it.cue.story.id}" } }, contentType = { _, it -> it is Leg.Halt }) { i, leg ->
        val first = i == 0 && behind == 0
        when (leg) {
            is Leg.Halt -> Halt(leg, p.service, first, clock)
            is Leg.Tale -> Tale(leg, p.service, first, last = i == legs.lastIndex, clock) { onStory(leg.cue.story) }
        }
    }
}

@Composable
private fun Halt(leg: Leg.Halt, service: Service, first: Boolean, clock: Double?) {
    val c = Tramio.colors
    val line = c.of(service).ink
    LegRow(null, service, first, leg.last, gone = false, 40.dp, { if (leg.last) Spot(14.dp, line, line) else Spot(11.dp, c.sheet, line) }) {
        Text(leg.name, if (leg.last) Tramio.type.strong else Tramio.type.label, if (leg.last) c.ink else c.soft, Modifier.weight(1f), lines = 2)
        if (clock != null) Text(Tramio.text.time(leg.second - clock), Tramio.type.label.copy(fontFeatureSettings = "tnum"), c.soft, lines = 1)
    }
}

@Composable
private fun Tale(leg: Leg.Tale, service: Service, first: Boolean, last: Boolean, clock: Double?, onClick: () -> Unit) {
    val c = Tramio.colors
    val t = Tramio.text
    val line = c.of(service).ink
    LegRow(onClick, service, first, last, gone = false, 64.dp, {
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

@Composable
private fun LegRow(onClick: (() -> Unit)?, service: Service, first: Boolean, last: Boolean, gone: Boolean, height: Dp, mark: @Composable () -> Unit, content: @Composable RowScope.() -> Unit) {
    val above = if (gone) Tramio.colors.gone else Tramio.colors.of(service).ink
    val below = Tramio.colors.of(service).ink
    Row(
        (if (onClick != null) Modifier.press(onClick = onClick) else Modifier).fillMaxWidth().heightIn(min = height).drawBehind {
            val x = Track.toPx()
            if (!first || gone) drawLine(above, Offset(x, 0f), Offset(x, center.y), 4.dp.toPx())
            if (!last) drawLine(below, Offset(x, center.y), Offset(x, size.height), 4.dp.toPx())
        }.padding(end = Edge), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.width(Track * 2 - 6.dp).padding(start = 6.dp), Alignment.Center) { mark() }
        content()
    }
}

@Composable
private fun Spot(size: Dp, fill: Color, edge: Color) = Box(Modifier.size(size).background(edge, CircleShape).padding(2.5.dp).background(fill, CircleShape))
