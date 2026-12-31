package app.tramio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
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
import app.tramio.core.network.Mode
import app.tramio.core.network.Service
import app.tramio.core.story.Story
import app.tramio.model.AppModel
import app.tramio.model.Stage
import kotlin.math.roundToInt

/**
 * One place on the map: what it is, where, and one button to hear about it. Everything else comes
 * when the card is pulled up. In a ride the row of the ride stays in front of its lower edge, [under] high.
 */
@Composable
fun PlaceCard(model: AppModel, layers: Layers, story: Story, room: Room, under: Dp, onFit: (Dp) -> Unit) {
    val t = Tramio.text
    val c = Tramio.colors
    val look = Tramio.look
    val density = LocalDensity.current
    val ride = model.ride.takeIf { model.stage == Stage.RIDING }
    val telling = model.listening == story
    val playback by model.phone.voice.playback.collectAsState()
    val tint = if (ride != null && story.id in model.passes(ride.pattern)) c.of(ride.pattern.service).ink else c.soft
    val service = ride?.pattern?.service ?: Service.REGULAR
    val width = room.width - Edge * 2
    val tall = if (story.photo == null) 0.dp else minOf(width * 0.5f, room.height * 0.2f, 160.dp)
    val toggle: @Composable () -> Unit = { look.SmallButton(if (model.held) look.icons.play else look.icons.pause, if (model.held) t.resume else t.pause, service) { model.toggle() } }
    val close: @Composable (over: Boolean) -> Unit = { over -> look.RoundButton(look.icons.close, t.close, over) { layers.close() } }
    Rise(
        layers.card, room,
        bar = {
            Bar(room, story.name[model.language], if (model.held) t.paused else clock(playback.length - playback.seconds), { layers.open(story) }, { Spacer(Modifier.size(52.dp)) }) {
                toggle()
                close(false)
            }
        },
        photo = Growing(story, tint, width, tall, { layers.open(story) }) { if (story.photo != null) Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { close(true) } },
    ) {
        item(key = "place") {
            Column(Modifier.onSizeChanged { onFit(with(density) { it.height.toDp() } + under + room.bottom) }.fillMaxWidth().padding(start = Edge, end = Edge, top = Crest + tall + 12.dp, bottom = 14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(horizontal = 2.dp)) {
                        Text(story.name[model.language], Tramio.type.heading, lines = 2)
                        Text(about(model, story), Tramio.type.label, c.soft, Modifier.padding(top = 2.dp), lines = 2)
                    }
                    if (story.photo == null) close(false)
                }
                Box(Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 56.dp), Alignment.Center) {
                    if (telling) Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { toggle(); Progress(playback, service, Modifier.weight(1f)) }
                    else look.MainButton("${t.listen}  ·  ${clock(story.seconds[model.language])}", if (ride != null) Purpose.GO else Purpose.DONE, service, look.icons.play, Modifier.fillMaxWidth()) { layers.listen(story) }
                }
                if (model.lost == story || model.awaited == story) Text(if (model.lost == story) t.noRecording else t.recordingComes, Tramio.type.label, c.soft, Modifier.padding(top = 8.dp, start = 2.dp, end = 2.dp))
                val here = remember(story) { model.sameSpot(story) }
                if (here.isNotEmpty()) FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(t.sameSpot, Tramio.type.label, c.soft)
                    for (s in here) look.TextChip(s.name[model.language]) { layers.open(s) }
                }
                if (!model.taste.wants(story)) Column(Modifier.padding(top = 12.dp)) {
                    Text(t.topicsOff(story.topics.map(t.topic)), Tramio.type.label, c.soft, Modifier.padding(horizontal = 2.dp))
                    look.WordButton(if (story.topics.size == 1) t.switchOn else t.switchOnAll, Modifier) { model.choose(model.taste.copy(topics = model.taste.topics + story.topics)) }
                }
            }
        }
        reading(story, tint, model)
        item(key = "lines ${story.id}") { Plates(t.linesHere, remember(story, model.network) { model.linesPast(story) }) { line, of -> layers.page = Page.Lines(line to of) } }
        item(key = "under") { Spacer(Modifier.height(under)) }
    }
}

/** In a ride when it will be told and where to look; otherwise what it is about and how to get there. */
@Composable
private fun about(model: AppModel, story: Story): String {
    val t = Tramio.text
    val ride = model.ride.takeIf { model.stage == Stage.RIDING }
    val slot = ride?.upcoming?.find { it.story.id == story.id }
    if (slot != null) return listOfNotNull(t.inMinutes(((slot.start - ride.clock) / 60).roundToInt()).takeIf { ride.along != null }, t.side(slot.cue.side)?.lowercase()).joinToString("  ·  ")
    val far = model.here?.at?.distanceTo(story.at)
    val stop = remember(story) { model.stopBy(story) }
    return listOfNotNull(
        story.topics.firstOrNull()?.let(t.topic),
        // From the other end of the city a distance says nothing, a stop does.
        if (far != null && far < 1000) t.metres(far) else stop?.let(t.byStop),
        t.heardThis.takeIf { story.id in model.heard },
    ).joinToString("  ·  ")
}

/** Up to sixty lines pass a place in the centre: the first of them are enough at first. A tap leads to where one of them goes. */
@Composable
internal fun Plates(title: String, lines: List<Pair<String, Service>>, onLine: (String, Service) -> Unit) {
    val t = Tramio.text
    var all by remember(lines) { mutableStateOf(false) }
    if (lines.isEmpty()) return
    Section(title)
    FlowRow(Modifier.padding(horizontal = Edge), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        for ((line, service) in if (all) lines else lines.take(8))
            Plate(line, service, Modifier.press(if (service.mode == Mode.TRAM) t.tram(line) else t.bus(line)) { onLine(line, service) }.padding(vertical = 8.dp).widthIn(min = 48.dp))
        if (!all && lines.size > 8) Tramio.look.TextChip("+${lines.size - 8}") { all = true }
    }
}
