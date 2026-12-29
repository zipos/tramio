package app.tramio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import app.tramio.core.ride.Cue
import app.tramio.core.ride.RideState
import app.tramio.core.ride.Side
import app.tramio.core.ride.Slot
import app.tramio.core.story.Photo
import app.tramio.model.AppModel
import app.tramio.platform.Playback
import kotlin.math.roundToInt

private val Edge = 20.dp

@Composable
fun Riding(model: AppModel, ride: RideState, sheet: SheetState, measured: Modifier, screen: Dp, bottom: Dp, onDetent: (Detent) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val c = Tramio.colors
    val tint = c.of(ride.pattern.mode)
    val playback by model.phone.voice.playback.collectAsState()
    val cue = ride.speaking ?: ride.upcoming.firstOrNull()?.cue
    val open = sheet.progress(Detent.MINI, Detent.FIT)
    val pictured = cue?.story?.photo != null
    val hero = if (pictured) minOf((maxWidth - Edge * 2) * 0.62f, screen * 0.35f) else 0.dp
    val list = listFor(sheet)

    LazyColumn(Modifier.fillMaxSize().alpha(((open - 0.35f) / 0.65f).coerceIn(0f, 1f)), list, userScrollEnabled = sheet.detent == Detent.TALL || Detent.TALL !in sheet.stops, contentPadding = PaddingValues(bottom = bottom + 90.dp)) {
        item(key = "now") {
            Column(measured.fillMaxWidth().padding(top = if (pictured) 24.dp + hero else 8.dp, bottom = bottom + 14.dp)) {
                Now(model, ride, cue, playback, tint, pictured)
            }
        }
        ride.speaking?.let { s ->
            item(key = "text") {
                Text(s.story.text[model.language], Tramio.type.reading, modifier = Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 8.dp))
                s.story.photo?.let { PhotoCredit(it, model) }
            }
            s.story.then?.let { old -> item(key = "then") { OldPhoto(old, tint, model) } }
        }
        item(key = "end") { QuietButton(Tramio.text.endRide, Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 24.dp)) { model.stopRide() } }
        val coming = if (ride.speaking == null) ride.upcoming.drop(1) else ride.upcoming
        if (coming.isNotEmpty()) {
            item(key = "coming") { Section(Tramio.text.comingUp) }
            items(coming, key = { "u" + it.story.id }) { slot -> StoryRow(slot, ride, model, tint) }
        }
        if (ride.told.isNotEmpty()) {
            item(key = "told") { Section(Tramio.text.told) }
            items(ride.told.reversed(), key = { "t" + it.story.id }) { told -> ToldRow(told, model, tint) }
        }
    }

    // One picture for both heights: it grows out of the small row as the sheet is pulled up.
    if (cue != null) {
        Box(
            // It scrolls away together with the text under it.
            Modifier.offset { IntOffset(0, if (list.firstVisibleItemIndex == 0) -list.firstVisibleItemScrollOffset else -10_000) }
                .offset(lerp(14.dp, Edge, open), lerp(15.dp, 24.dp, open)).size(lerp(52.dp, if (pictured) maxWidth - Edge * 2 else 52.dp, open), lerp(52.dp, if (pictured) hero else 52.dp, open))
                .alpha(if (pictured) 1f else (1 - open * 2.5f).coerceAtLeast(0f))
                .clip(Smooth(lerp(13.dp, 24.dp, open)))
                .then(if (open < 0.5f) Modifier.press(cue.story.name[model.language]) { onDetent(Detent.FIT) } else Modifier),
        ) {
            Crossfade(cue.story, animationSpec = tween(500)) { Picture(it.photo, tint, Modifier.fillMaxSize()) }
            if (pictured && open > 0.6f) Row(Modifier.align(Alignment.BottomStart).padding(12.dp).alpha((open - 0.6f) / 0.4f), Arrangement.spacedBy(6.dp)) { Tag(cue, ride, null) }
        }
    }
    if (open < 0.6f) MiniRow(model, ride, cue, playback, (1 - open / 0.6f).coerceIn(0f, 1f), onDetent)
}

/** Where to look, or how soon. On a picture it needs a ground of its own, so [tint] is null there. */
@Composable
private fun Tag(cue: Cue, ride: RideState, tint: Color?) {
    val t = Tramio.text
    val speaking = ride.speaking != null
    val text = if (speaking) t.side(cue.side) else t.inMinutes(minutesTo(ride, ride.upcoming.first()))
    val ink = tint ?: Color.White
    if (text != null) Pill(color = tint?.copy(alpha = 0.13f) ?: Color(0xCC101014), padding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)) {
        if (speaking && cue.side == Side.LEFT) Icon(Icons.ArrowLeft, ink, 14.dp)
        Text(text, Tramio.type.label, ink)
        if (speaking && cue.side == Side.RIGHT) Icon(Icons.ArrowRight, ink, 14.dp)
    }
}

private fun minutesTo(ride: RideState, slot: Slot): Int {
    val now = ride.along?.let(ride.pattern::timeAt) ?: 0.0
    return ((slot.start - now) / 60).roundToInt()
}

@Composable
private fun Now(model: AppModel, ride: RideState, cue: Cue?, playback: Playback, tint: Color, pictured: Boolean) {
    val t = Tramio.text
    val c = Tramio.colors
    val speaking = ride.speaking != null
    Column(Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 16.dp)) {
        AnimatedContent(cue, transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(200)) }, contentKey = { it?.story?.id to speaking }) { shown ->
            Column(Modifier.fillMaxWidth()) {
                Text(
                    when { speaking -> t.storyOf(ride.told.size + 1, ride.told.size + 1 + ride.upcoming.size); shown != null -> t.nextStory; ride.told.isNotEmpty() -> t.silence; else -> t.noStories },
                    Tramio.type.label, if (speaking) tint else c.soft, lines = 1,
                )
                Text(
                    shown?.story?.name?.get(model.language) ?: if (ride.told.isNotEmpty()) t.lastStory else t.noStoriesBody,
                    if (shown != null) Tramio.type.title else Tramio.type.body, if (shown != null) c.ink else c.soft, Modifier.padding(top = 3.dp), lines = if (shown != null) 2 else 3,
                )
            }
        }
    }
    if (cue != null && !pictured) Row(Modifier.padding(start = Edge, top = 12.dp)) { Tag(cue, ride, tint) }
    if (speaking || playback.busy) {
        Progress(playback, tint, Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 16.dp))
    }
    if (cue != null) Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        RoundButton(Icons.Back, t.back, size = 50.dp, color = c.fill, raised = false, tint = if (speaking) c.ink else c.faint) { if (speaking) model.back() }
        RoundButton(if (model.held) Icons.Play else Icons.Pause, if (model.held) t.resume else t.pause, size = 70.dp, color = tint, tint = if (c.dark) Color(0xFF141418) else Color.White, raised = false) { model.toggle() }
        RoundButton(Icons.Skip, t.nextStory, size = 50.dp, color = c.fill, raised = false) {
            if (speaking) model.skip() else ride.upcoming.firstOrNull()?.let { model.tell(it.story.id) }
        }
    }
}

@Composable
private fun Progress(p: Playback, tint: Color, modifier: Modifier) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    val f by animateFloatAsState(if (p.length > 0) (p.seconds / p.length).toFloat().coerceIn(0f, 1f) else 0f, tween(260))
    Box(Modifier.weight(1f).height(6.dp).clip(CircleShape).background(Tramio.colors.fill)) { Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(tint, CircleShape)) }
    Text(clock(p.length - p.seconds), Tramio.type.small.copy(fontFeatureSettings = "tnum"), Tramio.colors.soft)
}

private fun clock(seconds: Double): String { val s = seconds.coerceAtLeast(0.0).roundToInt(); return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

@Composable
private fun MiniRow(model: AppModel, ride: RideState, cue: Cue?, playback: Playback, shown: Float, onDetent: (Detent) -> Unit) = Row(
    Modifier.fillMaxWidth().height(82.dp).alpha(shown).padding(start = if (cue != null) 80.dp else 22.dp, end = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    val t = Tramio.text
    Column(Modifier.weight(1f).press { onDetent(Detent.FIT) }) {
        Text(cue?.story?.name?.get(model.language) ?: t.silence, Tramio.type.strong, lines = 1)
        val line = if (ride.speaking != null) listOfNotNull(t.side(ride.speaking?.side), clock(playback.length - playback.seconds)).joinToString("  ·  ")
        else ride.upcoming.firstOrNull()?.let { "${t.nextStory}  ·  ${t.inMinutes(minutesTo(ride, it))}" } ?: t.lastStory
        Text(line, Tramio.type.label, Tramio.colors.soft, lines = 1)
    }
    if (cue != null) RoundButton(if (model.held) Icons.Play else Icons.Pause, if (model.held) t.resume else t.pause, size = 46.dp, color = Tramio.colors.fill, raised = false) { model.toggle() }
}

@Composable
internal fun Section(title: String) = Text(title, Tramio.type.heading, modifier = Modifier.padding(start = Edge + 2.dp, end = Edge, top = 28.dp, bottom = 8.dp))

@Composable
private fun StoryRow(slot: Slot, ride: RideState, model: AppModel, tint: Color) = Row(
    Modifier.fillMaxWidth().press { model.tell(slot.story.id) }.padding(horizontal = Edge, vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Thumb(slot.story.photo, tint)
    Column(Modifier.weight(1f)) {
        Text(slot.story.name[model.language], Tramio.type.strong, lines = 1)
        Text(listOfNotNull(Tramio.text.inMinutes(minutesTo(ride, slot)), Tramio.text.side(slot.cue.side)?.lowercase()).joinToString("  ·  "), Tramio.type.label, Tramio.colors.soft, lines = 1)
    }
    Icon(Icons.Play, Tramio.colors.faint, 16.dp)
}

@Composable
internal fun ToldRow(cue: Cue, model: AppModel, tint: Color) = Row(
    Modifier.fillMaxWidth().padding(horizontal = Edge, vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Thumb(cue.story.photo, tint)
    Text(cue.story.name[model.language], Tramio.type.strong, modifier = Modifier.weight(1f), lines = 2)
    Icon(Icons.Check, tint, 16.dp)
}

@Composable
private fun PhotoCredit(p: Photo, model: AppModel) = Text(
    "${p.caption[model.language]}. ${Tramio.text.photo} ${p.author}, ${p.licence}", Tramio.type.small, Tramio.colors.soft,
    Modifier.press { model.phone.open(p.source) }.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 12.dp),
)

@Composable
private fun OldPhoto(p: Photo, tint: Color, model: AppModel) = Column(Modifier.padding(horizontal = Edge, vertical = 18.dp)) {
    BoxWithConstraints { Picture(p, tint, Modifier.fillMaxWidth().height(maxWidth * 0.66f).clip(Smooth(24.dp))) }
    PhotoCredit(p, model)
}

/** The list in the sheet. A sheet that is not pulled up shows the top of it. */
@Composable
private fun listFor(sheet: SheetState): LazyListState {
    val list = rememberLazyListState()
    LaunchedEffect(sheet.detent) { if (sheet.detent != Detent.TALL) list.animateScrollToItem(0) }
    return list
}

@Composable
fun Ended(model: AppModel, ride: RideState, sheet: SheetState, measured: Modifier, bottom: Dp) = LazyColumn(Modifier.fillMaxSize(), listFor(sheet), contentPadding = PaddingValues(bottom = bottom + 90.dp)) {
    item {
        Column(measured.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 30.dp, bottom = bottom + 16.dp)) {
            val t = Tramio.text
            Text(t.ended, Tramio.type.large)
            Text(if (ride.told.isEmpty()) t.endedNone else t.endedTold(ride.told.size), Tramio.type.body, Tramio.colors.soft, Modifier.padding(top = 6.dp))
            if (ride.told.isNotEmpty()) Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(8.dp)) {
                ride.told.takeLast(5).forEach { Thumb(it.story.photo, Tramio.colors.of(ride.pattern.mode), 56.dp) }
            }
            BigButton(t.again, Tramio.colors.ink, Tramio.colors.sheet, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) { model.again() }
        }
    }
    if (ride.told.isNotEmpty()) item { Section(Tramio.text.told) }
    items(ride.told, key = { it.story.id }) { ToldRow(it, model, Tramio.colors.of(ride.pattern.mode)) }
    item { Spacer(Modifier.height(20.dp)) }
}
