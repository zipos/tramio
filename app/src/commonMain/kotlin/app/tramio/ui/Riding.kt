package app.tramio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import app.tramio.core.network.Service
import app.tramio.core.ride.Cue
import app.tramio.core.ride.RideState
import app.tramio.core.ride.Side
import app.tramio.core.ride.Slot
import app.tramio.core.story.Article
import app.tramio.core.story.Photo
import app.tramio.core.story.Story
import app.tramio.core.story.link
import app.tramio.model.AppModel
import app.tramio.platform.Playback
import kotlin.math.roundToInt

private val Edge = 20.dp

@Composable
fun Riding(model: AppModel, ride: RideState, sheet: SheetState, measured: Modifier, screen: Dp, bottom: Dp, onDetent: (Detent) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val service = ride.pattern.service
    val tint = Tramio.colors.of(service).ink
    val playback by model.phone.voice.playback.collectAsState()
    val cue = ride.speaking ?: ride.upcoming.firstOrNull()?.cue
    val open = sheet.progress(Detent.MINI, Detent.FIT)
    val pictured = cue?.story?.photo != null
    val hero = if (pictured) minOf((maxWidth - Edge * 2) * 0.62f, screen * 0.35f) else 0.dp
    val list = listFor(sheet)

    LazyColumn(Modifier.fillMaxSize().alpha(((open - 0.35f) / 0.65f).coerceIn(0f, 1f)), list, userScrollEnabled = sheet.detent == Detent.TALL || Detent.TALL !in sheet.stops, contentPadding = PaddingValues(bottom = bottom + 90.dp)) {
        item(key = "now") {
            // Low, the sheet ends under this. Pulled up, the text follows at once.
            Column(Modifier.closing(bottom + 14.dp) { sheet.progress(Detent.FIT, Detent.TALL) }.then(measured).fillMaxWidth().padding(top = if (pictured) 24.dp + hero else 8.dp, bottom = bottom + 14.dp)) {
                Now(model, ride, cue, playback, pictured)
            }
        }
        ride.speaking?.let { s ->
            item(key = "text") {
                Text(s.story.text[model.language], Tramio.type.reading, modifier = Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 8.dp))
                s.story.photo?.let { PhotoCredit(it, model) }
                Further(s.story, model)
            }
            s.story.then?.let { old -> item(key = "then") { OldPhoto(old, tint, model) } }
        }
        item(key = "end") { Tramio.look.MainButton(Tramio.text.endRide, Purpose.ASIDE, null, null, Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 24.dp)) { model.stopRide() } }
        val coming = if (ride.speaking == null) ride.upcoming.drop(1) else ride.upcoming
        if (coming.isNotEmpty()) {
            item(key = "coming") { Section(Tramio.text.comingUp) }
            itemsIndexed(coming, key = { _, it -> "u" + it.story.id }) { i, slot ->
                val detail = listOfNotNull(Tramio.text.inMinutes(minutesTo(ride, slot)), Tramio.text.side(slot.cue.side)?.lowercase()).joinToString("  ·  ")
                Tramio.look.StoryRow(slot.story.photo, slot.story.name[model.language], detail, RowEnd.PLAY, null, null, service, Place(i, coming.size)) { model.tell(slot.story.id) }
            }
        }
        if (ride.told.isNotEmpty()) {
            item(key = "told") { Section(Tramio.text.told) }
            itemsIndexed(ride.told.reversed(), key = { _, it -> "t" + it.story.id }) { i, told -> ToldRow(told, model, service, Place(i, ride.told.size)) }
        }
    }

    // One picture for both heights: it grows out of the small row as the sheet is pulled up.
    if (cue != null) {
        Box(
            // It scrolls away together with the text under it.
            Modifier.offset { IntOffset(0, if (list.firstVisibleItemIndex == 0) -list.firstVisibleItemScrollOffset else -10_000) }
                .offset(lerp(14.dp, Edge, open), lerp(15.dp, 24.dp, open)).size(lerp(52.dp, if (pictured) maxWidth - Edge * 2 else 52.dp, open), lerp(52.dp, if (pictured) hero else 52.dp, open))
                .alpha(if (pictured) 1f else (1 - open * 2.5f).coerceAtLeast(0f))
                .clip(if (open == 0f) Tramio.look.thumb else Smooth(lerp(13.dp, Tramio.look.heroCorner, open)))
                .then(if (open < 0.5f) Modifier.press(cue.story.name[model.language]) { onDetent(Detent.FIT) } else Modifier),
        ) {
            Crossfade(cue.story, animationSpec = tween(500)) { Picture(it.photo, tint, Modifier.fillMaxSize()) }
            if (pictured && open > 0.6f) Row(Modifier.align(Alignment.BottomStart).padding(12.dp).alpha((open - 0.6f) / 0.4f), Arrangement.spacedBy(6.dp)) { Tag(cue, ride, null) }
        }
    }
    if (open < 0.6f) MiniRow(model, ride, cue, playback, (1 - open / 0.6f).coerceIn(0f, 1f), onDetent)
}

/** Low, a part ends with [extra] room under it, which goes as [gone] nears 1. What is measured inside keeps its full height. */
private fun Modifier.closing(extra: Dp, gone: () -> Float) = layout { m, c ->
    val p = m.measure(c)
    layout(p.width, (p.height - extra.toPx() * gone()).roundToInt().coerceAtLeast(0)) { p.place(0, 0) }
}

/** Where to look, or how soon. On a picture it needs a ground of its own, so [tint] is null there. */
@Composable
private fun Tag(cue: Cue, ride: RideState, tint: Color?) {
    val t = Tramio.text
    val c = Tramio.colors
    val speaking = ride.speaking != null
    val text = if (speaking) t.side(cue.side) else t.inMinutes(minutesTo(ride, ride.upcoming.first()))
    val ink = tint ?: c.onTag
    if (text != null) Pill(color = tint?.copy(alpha = 0.13f) ?: c.tag, padding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)) {
        if (speaking && cue.side == Side.LEFT) Icon(Tramio.icons.left, ink, 14.dp)
        Text(text, Tramio.type.label, ink)
        if (speaking && cue.side == Side.RIGHT) Icon(Tramio.icons.right, ink, 14.dp)
    }
}

private fun minutesTo(ride: RideState, slot: Slot): Int = ((slot.start - ride.clock) / 60).roundToInt()

@Composable
private fun Now(model: AppModel, ride: RideState, cue: Cue?, playback: Playback, pictured: Boolean) {
    val t = Tramio.text
    val c = Tramio.colors
    val service = ride.pattern.service
    val tint = c.of(service).ink
    val speaking = ride.speaking != null
    val hidden = cue == null && ride.told.isEmpty() && model.hiddenByTaste(ride.pattern, ride.along ?: 0.0)
    Column(Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 16.dp)) {
        AnimatedContent(cue, transitionSpec = { fadeIn(tween(400)) togetherWith fadeOut(tween(200)) }, contentKey = { it?.story?.id to speaking }) { shown ->
            Column(Modifier.fillMaxWidth()) {
                Text(
                    when { speaking -> listOfNotNull(t.storyOf(ride.told.size + 1, ride.told.size + 1 + ride.upcoming.size), shown?.story?.topics?.firstOrNull()?.let(t.topic)).joinToString("  ·  "); shown != null -> t.nextStory; ride.told.isNotEmpty() || hidden -> t.silence; else -> t.noStories },
                    Tramio.type.label, if (speaking) tint else c.soft, lines = 1,
                )
                Text(
                    shown?.story?.name?.get(model.language) ?: if (ride.told.isNotEmpty()) t.lastStory else if (hidden) t.noneOfYours else t.noStoriesBody,
                    if (shown != null) Tramio.type.title else Tramio.type.body, if (shown != null) c.ink else c.soft, Modifier.padding(top = 3.dp), lines = if (shown != null) 2 else 3,
                )
            }
        }
    }
    if (cue != null && !pictured) Row(Modifier.padding(start = Edge, top = 12.dp)) { Tag(cue, ride, tint) }
    if (speaking || playback.busy) Row(Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val told by animateFloatAsState(if (playback.length > 0) (playback.seconds / playback.length).toFloat().coerceIn(0f, 1f) else 0f, tween(260))
        Tramio.look.Track(told, playback.playing, service, Modifier.weight(1f))
        Text(clock(playback.length - playback.seconds), Tramio.type.small.copy(fontFeatureSettings = "tnum"), c.soft)
    }
    if (cue != null) Tramio.look.Player(
        model.held, speaking, service, Modifier.padding(top = 12.dp),
        onBack = { if (speaking) model.back() },
        onToggle = { model.toggle() },
        onSkip = { if (speaking) model.skip() else ride.upcoming.firstOrNull()?.let { model.tell(it.story.id) } },
    )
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
    if (cue != null) Tramio.look.SmallToggle(model.held, ride.pattern.service) { model.toggle() }
}

@Composable
internal fun Section(title: String) = Text(title, Tramio.type.heading, modifier = Modifier.padding(start = Edge + 2.dp, end = Edge, top = 28.dp, bottom = 8.dp))

@Composable
internal fun ToldRow(cue: Cue, model: AppModel, service: Service, place: Place) {
    val article = cue.story.wiki?.link(model.language)
    val watch = cue.story.video?.let { Also(Tramio.icons.video, Tramio.text.video(it.by)) { model.phone.open(it.url) } }
    Tramio.look.StoryRow(cue.story.photo, cue.story.name[model.language], null, if (article != null) RowEnd.READ else RowEnd.DONE, article?.let { toArticle(it, model) }, watch, service, place, article?.let { { model.phone.open(it.url) } })
}

@Composable
private fun toArticle(article: Article, model: AppModel) = if (article.language == model.language) Tramio.text.wikipedia else Tramio.text.wikipediaOther

/** For whoever wants to know more than fits between two stops. */
@Composable
private fun Further(story: Story, model: AppModel) {
    val article = story.wiki?.link(model.language)
    if (article != null || story.video != null) FlowRow(Modifier.padding(start = Edge, end = Edge, top = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        story.video?.let { Tramio.look.OutLink(Tramio.text.video(it.by), Tramio.icons.video) { model.phone.open(it.url) } }
        if (article != null) Tramio.look.OutLink(toArticle(article, model), Tramio.icons.out) { model.phone.open(article.url) }
    }
}

@Composable
private fun PhotoCredit(p: Photo, model: AppModel) = Text(
    "${p.caption[model.language]}. ${Tramio.text.photo} ${p.author}, ${p.licence}", Tramio.type.small, Tramio.colors.soft,
    Modifier.press { model.phone.open(p.source) }.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 12.dp),
)

@Composable
private fun OldPhoto(p: Photo, tint: Color, model: AppModel) = Column(Modifier.padding(horizontal = Edge, vertical = 18.dp)) {
    BoxWithConstraints { Picture(p, tint, Modifier.fillMaxWidth().height(maxWidth * 0.66f).clip(Smooth(Tramio.look.heroCorner))) }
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
    val service = ride.pattern.service
    item {
        Column(measured.fillMaxWidth().padding(start = 22.dp, end = 22.dp, top = 30.dp, bottom = bottom + 16.dp)) {
            val t = Tramio.text
            Text(t.ended, Tramio.type.large)
            Text(if (ride.told.isEmpty()) t.endedNone else t.endedTold(ride.told.size), Tramio.type.body, Tramio.colors.soft, Modifier.padding(top = 6.dp))
            if (ride.told.isNotEmpty()) Row(Modifier.padding(top = 18.dp), Arrangement.spacedBy(8.dp)) {
                ride.told.takeLast(5).forEach { Thumb(it.story.photo, Tramio.colors.of(service).ink, 56.dp) }
            }
            Tramio.look.MainButton(t.again, Purpose.DONE, null, null, Modifier.fillMaxWidth().padding(top = 24.dp)) { model.again() }
        }
    }
    if (ride.told.isNotEmpty()) item { Section(Tramio.text.told) }
    itemsIndexed(ride.told, key = { _, it -> it.story.id }) { i, it -> ToldRow(it, model, service, Place(i, ride.told.size)) }
    item { Spacer(Modifier.height(20.dp)) }
}
