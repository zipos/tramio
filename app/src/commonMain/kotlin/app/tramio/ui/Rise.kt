package app.tramio.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.tramio.core.story.Article
import app.tramio.core.story.Photo
import app.tramio.core.story.Story
import app.tramio.core.story.link
import app.tramio.model.AppModel
import app.tramio.platform.Playback
import kotlin.math.roundToInt

/** Free on both sides of whatever lies in a sheet. */
internal val Edge = 20.dp

/** What the content of a sheet has to work with. */
class Room(
    /** Of the sheet. */
    val width: Dp,
    /** Of the screen. */
    val height: Dp,
    /** Taken by the phone at the lower edge. */
    val bottom: Dp,
    /** The row that is left of a low sheet, above [bottom]. */
    val bar: Dp,
)

/** What is left of a low sheet: one row, the same in every stage. */
@Composable
fun Bar(room: Room, first: String, second: String?, onClick: () -> Unit, lead: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().height(room.bar).padding(start = 14.dp, end = 12.dp, top = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
) {
    Row(Modifier.weight(1f).press(onClick = onClick).padding(end = 6.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        lead?.invoke()
        Column(Modifier.weight(1f).padding(start = if (lead == null) 8.dp else 0.dp)) {
            Text(first, Tramio.type.strong, lines = 1)
            if (second != null) Text(second, Tramio.type.label, Tramio.colors.soft, lines = 1)
        }
    }
    actions()
}

private val Small = 52.dp
/** Where the photo at the top of a list begins. */
internal val Crest = 24.dp

/** A photo that is small in the low row and grows into the one at the top of the list. [over] lies on the large one. */
class Growing(val story: Story, val tint: Color, val width: Dp, val height: Dp, val onLow: () -> Unit, val over: @Composable BoxScope.() -> Unit = {})

/**
 * What a sheet shows, from one row to the full screen. Low there is only the [bar]. On the way up it
 * gives way to a list, and the photo in it to a large one. [same] says that the list begins with that
 * very row: then there is nothing to give way.
 */
@Composable
fun Rise(sheet: SheetState, room: Room, bar: @Composable () -> Unit, same: Boolean = false, photo: Growing? = null, content: LazyListScope.() -> Unit) = Box(Modifier.fillMaxSize()) {
    val list = rememberLazyListState()
    SideEffect { sheet.list = list }
    val open = { sheet.progress(Detent.MINI, Detent.FIT) }
    val low by remember(sheet) { derivedStateOf { open() < 0.6f } }
    val top by remember(list) { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 } }
    val still = same && top
    LazyColumn(
        Modifier.fillMaxSize().graphicsLayer { alpha = if (still) 1f else ((open() - 0.35f) / 0.65f).coerceIn(0f, 1f) }, list,
        userScrollEnabled = sheet.standing == Detent.TALL || Detent.TALL !in sheet.stops, contentPadding = PaddingValues(bottom = sheet.end(room.bottom)), content = content,
    )
    // It takes every tap that lands on it: under it lies whatever the list has scrolled to.
    if (low && !still) Box(Modifier.fillMaxWidth().graphicsLayer { alpha = (1 - open() / 0.6f).coerceIn(0f, 1f) }.pointerInput(Unit) {}) { bar() }
    if (photo != null) Grown(photo, room, list, open, low)
}

@Composable
private fun Grown(p: Growing, room: Room, list: LazyListState, open: () -> Float, low: Boolean) {
    // The sign of a story without a photo stays small and goes.
    val sign = p.story.photo == null
    val corner = Tramio.look.heroCorner
    Box(
        Modifier.layout { m, c ->
            val o = if (sign) 0f else open()
            // It scrolls away together with the text under it. In the low row it is there wherever the list stands.
            val up = if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else 2000.dp.toPx()
            val placed = m.measure(Constraints.fixed(lerp(Small, p.width, o).roundToPx(), lerp(Small, p.height, o).roundToPx()))
            layout(c.maxWidth, c.maxHeight) { placed.place(lerp(14.dp, Edge, o).roundToPx(), (lerp((room.bar + 8.dp - Small) / 2, Crest, o).toPx() - up * o).roundToInt()) }
        }.graphicsLayer {
            alpha = if (sign) (1 - open() * 2.5f).coerceAtLeast(0f) else 1f
            clip = true
            shape = RoundedCornerShape(lerp(12.dp, corner, open()))
        }
            // The row beside it says the same and does the same: a screen reader needs only one of them.
            .then(if (low) Modifier.clearAndSetSemantics {}.press(onClick = p.onLow) else Modifier),
    ) {
        Crossfade(p.story, animationSpec = tween(400)) { Picture(it, p.tint, Modifier.fillMaxSize()) }
        if (!low) Box(Modifier.matchParentSize().graphicsLayer { alpha = ((open() - 0.6f) / 0.4f).coerceIn(0f, 1f) }, content = p.over)
    }
}

@Composable
internal fun Section(title: String, modifier: Modifier = Modifier) = Text(title, Tramio.type.heading, modifier = modifier.padding(start = Edge + 2.dp, end = Edge, top = 26.dp, bottom = 8.dp))

/** A place in a list. It leads to its card. */
@Composable
internal fun StoryRow(story: Story, detail: String?, tint: Color, modifier: Modifier = Modifier, onClick: () -> Unit) = Row(
    modifier.fillMaxWidth().press(onClick = onClick).padding(horizontal = Edge, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
) {
    Thumb(story, tint)
    Column(Modifier.weight(1f)) {
        Text(story.name[Tramio.language], Tramio.type.strong, lines = 2)
        if (detail != null) Text(detail, Tramio.type.label, Tramio.colors.soft, lines = 1)
    }
}

/** How far the voice has got, and how much is left. Without a story the line stays empty, so that nothing jumps when one begins. */
@Composable
internal fun Progress(playback: Playback, service: app.tramio.core.network.Service, modifier: Modifier = Modifier) = Row(modifier, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    val told by animateFloatAsState(if (playback.length > 0) (playback.seconds / playback.length).toFloat().coerceIn(0f, 1f) else 0f, tween(260))
    Tramio.look.Track(told, service, Modifier.weight(1f))
    Text(clock(playback.length - playback.seconds), Tramio.type.small.copy(fontFeatureSettings = "tnum"), Tramio.colors.soft)
}

internal fun clock(seconds: Double): String { val s = seconds.coerceAtLeast(0.0).roundToInt(); return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

/** Everything there is to read about a place. */
internal fun LazyListScope.reading(story: Story, tint: Color, model: AppModel) {
    item(key = "text ${story.id}") {
        Column(Modifier.padding(horizontal = Edge + 2.dp)) {
            Text(story.text[Tramio.language], Tramio.type.reading, modifier = Modifier.padding(top = 4.dp))
            story.photo?.let { PhotoCredit(it, model) }
            Further(story, model)
        }
    }
    story.then?.let { old ->
        item(key = "then ${story.id}") {
            Column(Modifier.padding(start = Edge, end = Edge, top = 20.dp)) {
                Picture(old, tint, Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(Tramio.look.heroCorner)))
                PhotoCredit(old, model)
            }
        }
    }
}

/** For whoever wants to know more than fits between two stops. */
@Composable
private fun Further(story: Story, model: AppModel) {
    val article = story.wiki?.link(model.language)
    if (article != null || story.video != null) FlowRow(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        story.video?.let { Tramio.look.OutLink(Tramio.text.video(it.by), Tramio.icons.video) { model.watch(it) } }
        if (article != null) Tramio.look.OutLink(named(article, model), Tramio.icons.out) { model.phone.open(article.url) }
    }
}

@Composable
private fun named(article: Article, model: AppModel) = if (article.language == model.language) Tramio.text.wikipedia else Tramio.text.wikipediaOther

@Composable
private fun PhotoCredit(p: Photo, model: AppModel) = Text(
    "${p.caption[model.language]}. ${Tramio.text.photo} ${p.author}, ${p.licence}", Tramio.type.small, Tramio.colors.soft,
    Modifier.press { model.phone.open(p.source) }.padding(top = 12.dp),
)
