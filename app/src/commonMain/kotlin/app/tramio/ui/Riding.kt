package app.tramio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tramio.core.ride.RideState
import app.tramio.core.ride.Side
import app.tramio.model.AppModel
import kotlin.math.roundToInt

/**
 * The ride. While a story is told: its photo, the voice and the text. In between: what comes next, and
 * the route. The sheet is as high in both, so that the map does not jump with every story.
 */
@Composable
fun Riding(model: AppModel, ride: RideState, layers: Layers, room: Room, light: State<Float>, onFit: (Dp) -> Unit) {
    val t = Tramio.text
    val c = Tramio.colors
    val density = LocalDensity.current
    val service = ride.pattern.service
    val tint = c.of(service).ink
    val playback by model.phone.voice.playback.collectAsState()
    val cue = ride.speaking
    val next = ride.upcoming.firstOrNull()
    val width = room.width - Edge * 2
    val tall = minOf(width * 0.5f, room.height * 0.24f)
    // Photo, one line of the title, the buttons and the beginning of the text; [told] is that much with a long title.
    val usual = Crest + tall + with(density) { 66.sp.toDp() } + 156.dp + room.bottom
    var told by remember { mutableStateOf(0.dp) }
    LaunchedEffect(usual, told, cue == null) { onFit(if (cue == null) usual else maxOf(usual, told)) }

    val raise = { layers.raise() }
    val toggle: @Composable () -> Unit = { Tramio.look.SmallButton(if (model.held) Tramio.icons.play else Tramio.icons.pause, if (model.held) t.resume else t.pause, service) { model.toggle() } }
    val bar: @Composable () -> Unit = {
        if (cue != null) Bar(
            room, cue.story.name[model.language], if (model.held) t.paused else listOfNotNull(t.side(cue.side), clock(playback.length - playback.seconds)).joinToString("  ·  "),
            raise, { Spacer(Modifier.size(52.dp)) },
        ) {
            toggle()
            Tramio.look.RoundButton(Tramio.icons.skip, t.nextStory, false) { model.skip() }
        } else if (next != null) Bar(
            room, next.story.name[model.language], if (model.held) t.paused else if (ride.along == null) t.nextStory else "${t.inMinutes(((next.start - ride.clock) / 60).roundToInt())}  ·  ${t.nextStory.lowercase()}",
            { if (layers.base.standing == Detent.MINI) layers.raise() else layers.open(next.story, listed = true) }, { Thumb(next.story, tint) },
        ) { toggle() }
        else {
            val hidden = ride.told.isEmpty() && model.hiddenByTaste(ride.pattern, ride.along ?: 0.0)
            // They are on the way, only their recordings are not here. Silence without a word looked as if there were none.
            if (ride.missing > 0) Bar(room, t.stories(ride.missing), t.recordingsToCome, raise)
            else Bar(room, if (ride.told.isEmpty() && !hidden) t.noStories else t.silence, if (ride.told.isNotEmpty()) t.lastStory else if (hidden) t.noneOfYours else t.noStoriesShort, raise)
        }
    }
    Rise(layers.base, room, bar, same = cue == null, photo = cue?.let { Growing(it.story, tint, width, tall, raise) }) {
        if (cue == null) item(key = "bar") { bar() }
        else {
            item(key = "now") {
                Column(Modifier.onSizeChanged { told = with(density) { it.height.toDp() } + room.bottom }.fillMaxWidth().padding(start = Edge + 2.dp, end = Edge + 2.dp, top = Crest + (if (cue.story.photo != null) tall else 0.dp) + 12.dp, bottom = 8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Where to look comes first: it is only true for a few seconds.
                        cue.side?.let { side ->
                            Icon(if (side == Side.LEFT) Tramio.icons.left else Tramio.icons.right, c.ink, 14.dp)
                            Text(t.side(side).orEmpty(), Tramio.type.label, modifier = Modifier.padding(end = 6.dp), lines = 1)
                        }
                        Text(t.storyOf(ride.told.size + 1, ride.told.size + 1 + ride.upcoming.size), Tramio.type.label, c.soft, lines = 1)
                    }
                    Text(cue.story.name[model.language], Tramio.type.title, modifier = Modifier.padding(top = 1.dp), lines = 2)
                    Progress(playback, service, Modifier.padding(top = 10.dp))
                    Tramio.look.Player(model.held, true, service, Modifier.padding(top = 6.dp), { model.back() }, { model.toggle() }, { model.skip() })
                }
            }
            reading(cue.story, tint, model)
        }
        item(key = "route") { RouteHead(ride.pattern, model::stopRide) }
        route(legs(ride.pattern, ride.along ?: 0.0, ride.upcoming, cue, ride.told), ride.pattern, ride.along, ride.clock.takeIf { ride.along != null }, light, { stop, at -> layers.open(model.network.station(stop), at, listed = true) }) { layers.open(it, listed = true) }
        if (ride.told.isNotEmpty()) {
            item(key = "told") { Section(t.told) }
            items(ride.told.reversed(), key = { "told ${it.story.id}" }) { StoryRow(it.story, it.story.topics.firstOrNull()?.let(t.topic), tint) { layers.open(it.story, listed = true) } }
        }
    }
    // Somebody pressed the banner: down to the route.
    val before = remember { layers.route }
    LaunchedEffect(layers.route) { if (layers.route != before) layers.base.list?.animateScrollToItem(if (cue == null) 1 else 2 + if (cue.story.then != null) 1 else 0) }
}

/** What the ride was like. */
@Composable
fun Ended(model: AppModel, ride: RideState, layers: Layers, room: Room, onFit: (Dp) -> Unit) {
    val t = Tramio.text
    val density = LocalDensity.current
    val tint = Tramio.colors.of(ride.pattern.service).ink
    Rise(layers.base, room, {}) {
        item(key = "end") {
            Column(Modifier.onSizeChanged { onFit(with(density) { it.height.toDp() } + room.bottom) }.fillMaxWidth().padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 26.dp, bottom = 14.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(t.ended, Tramio.type.title)
                        Text(if (ride.told.isEmpty()) t.endedNone else t.endedTold(ride.told.size), Tramio.type.body, Tramio.colors.soft, Modifier.padding(top = 2.dp))
                    }
                    Tramio.look.RoundButton(Tramio.icons.close, t.close, false) { model.again() }
                }
                if (ride.told.isNotEmpty()) FlowRow(Modifier.padding(top = 16.dp), Arrangement.spacedBy(8.dp), maxLines = 1) {
                    ride.told.takeLast(5).forEach { Box(Modifier.press(it.story.name[model.language]) { layers.open(it.story, listed = true) }) { Thumb(it.story, tint, 56.dp) } }
                }
                Tramio.look.MainButton(t.again, Purpose.DONE, null, null, Modifier.fillMaxWidth().padding(top = 18.dp)) { model.again() }
                model.unfinished?.let { p -> Tramio.look.WordButton(t.goOnWith(p.line), Modifier.fillMaxWidth().padding(top = 4.dp)) { model.goOn() } }
                Tramio.look.WordButton(t.somethingOff, Modifier.fillMaxWidth().padding(top = 4.dp)) { model.report() }
            }
        }
        if (ride.told.isNotEmpty()) {
            item(key = "told") { Section(t.told) }
            items(ride.told, key = { it.story.id }) { StoryRow(it.story, it.story.topics.firstOrNull()?.let(t.topic), tint) { layers.open(it.story, listed = true) } }
        }
    }
}
