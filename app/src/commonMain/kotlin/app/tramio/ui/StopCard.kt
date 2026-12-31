package app.tramio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.geo.Point
import app.tramio.core.network.Pattern
import app.tramio.core.network.Station
import app.tramio.model.AppModel
import app.tramio.model.Stage
import kotlin.math.roundToInt

/** As far as anybody walks from a stop to see something, in metres. */
private const val WALK = 600.0

/**
 * A stop: what there is to see around it, and where one can go from there. It starts nothing, so in a ride too anybody
 * may look at any stop. In [onFit] it says how high it is to stand, and how high it would have to be to show everything.
 */
@Composable
fun StopCard(model: AppModel, layers: Layers, halt: About.Halt, room: Room, under: Dp, onFit: (Dp, whole: Dp) -> Unit) {
    val t = Tramio.text
    val density = LocalDensity.current
    val near = remember(halt, model.library) { model.library.near(halt.at, WALK).take(5) }
    val lines = remember(halt.station, model.network, model.library) { model.linesFrom(halt.station) }
    Rise(layers.card, room, {}) {
        item(key = "stop") {
            Column(
                // Half of the screen is for the map, or nobody could see where the stop is.
                Modifier.onSizeChanged { (with(density) { it.height.toDp() } + under + room.bottom).let { whole -> onFit(minOf(whole, room.height / 2), whole) } }
                    .fillMaxWidth().padding(top = 20.dp, bottom = 14.dp),
            ) {
                Row(Modifier.padding(start = Edge + 2.dp, end = Edge - 6.dp), Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f).padding(top = 4.dp)) {
                        Text(halt.station.name, Tramio.type.heading, lines = 2)
                        When(model, halt)
                    }
                    Tramio.look.RoundButton(Tramio.icons.close, t.close, false) { layers.close() }
                }
                if (near.isNotEmpty()) Section(t.onFoot)
                for ((s, far) in near) StoryRow(s, listOfNotNull(s.topics.firstOrNull()?.let(t.topic), t.metres(far)).joinToString("  ·  "), Tramio.colors.soft) { layers.open(s, listed = true) }
                Plates(t.linesFrom, lines) { line, of -> layers.page = Page.Lines(line to of) }
            }
        }
        item(key = "under") { Spacer(Modifier.height(under)) }
    }
}

/** Which of its stops from [first] on is at [station]. Some routes call there twice, and then it is the one at [at]. */
internal fun Pattern.callAt(station: Station, at: Point, first: Int): Int? =
    (first until stops.size).filter { i -> station.stops.any { it.id == stops[i].id } }.minByOrNull { path.at(stopAlong[it]).distanceTo(at) }

/** When the ride gets there, or else how far away it is. A line of its own: in a ride it is looked at every second. */
@Composable
private fun When(model: AppModel, halt: About.Halt) {
    val t = Tramio.text
    val ride = model.ride.takeIf { model.stage == Stage.RIDING }
    val p = ride?.pattern
    val stop = p?.callAt(halt.station, halt.at, p.behind(ride.along))
    val far = model.here?.at?.takeIf { Limits.reach(null, it) }?.distanceTo(halt.at)
    Text(
        listOfNotNull(
            if (stop != null && stop == p?.stops?.lastIndex) t.lastStop else t.halt,
            if (stop != null && ride?.along != null) t.inMinutes(((p!!.stopSeconds[stop] - ride.clock) / 60).roundToInt()) else far?.let(t.metres),
        ).joinToString("  ·  "),
        Tramio.type.label, Tramio.colors.soft, Modifier.padding(top = 2.dp), lines = 1,
    )
}
