package app.tramio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.tramio.core.live.Vehicle
import app.tramio.core.recognise.Certainty
import app.tramio.core.recognise.Option
import app.tramio.model.AppModel
import app.tramio.model.Offer
import app.tramio.platform.LocationAccess
import kotlin.math.roundToInt

private val Side = 22.dp

@Composable
fun Welcome(model: AppModel, modifier: Modifier, onLines: () -> Unit) = Column(modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(start = Side, end = Side, top = 30.dp, bottom = 16.dp)) {
    val t = Tramio.text
    Text(t.welcomeTitle, Tramio.type.large)
    Spacer(Modifier.height(12.dp))
    Text(t.welcomeBody, Tramio.type.body, Tramio.colors.soft)
    Spacer(Modifier.height(24.dp))
    BigButton(t.allowLocation, Tramio.colors.me, modifier = Modifier.fillMaxWidth()) { model.phone.askForLocation() }
    Spacer(Modifier.height(10.dp))
    QuietButton(t.lookAround, Modifier.fillMaxWidth(), onLines)
    Spacer(Modifier.height(14.dp))
    Text(t.allowNote, Tramio.type.label, Tramio.colors.soft, Modifier.align(Alignment.CenterHorizontally))
}

@Composable
fun Looking(model: AppModel, modifier: Modifier, onLines: () -> Unit) {
    val best = model.offers.firstOrNull()?.takeIf { model.certainty != Certainty.LOOKING }
    AnimatedContent(best, modifier, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(160)) }, contentKey = { it?.pattern?.line to it?.pattern?.headsign }) { offer ->
        if (offer == null) Searching(model, onLines) else Found(model, offer, onLines)
    }
}

@Composable
private fun Searching(model: AppModel, onLines: () -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(top = 26.dp, bottom = 16.dp)) {
    val t = Tramio.text
    val off = model.phone.access.value == LocationAccess.SWITCHED_OFF
    Row(Modifier.padding(horizontal = Side), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Radar(!off)
        Column(Modifier.weight(1f)) {
            Text(if (off) t.switchedOff else t.looking, Tramio.type.heading)
            Text(
                when { off -> t.switchedOffBody; model.here == null -> t.lookingNoSignal; model.moving -> t.lookingMoving; else -> t.lookingStill },
                Tramio.type.label, Tramio.colors.soft, Modifier.padding(top = 2.dp),
            )
        }
    }
    val me = model.here
    val near = if (me == null) emptyList() else model.vehicles.map { it to it.at.distanceTo(me.at) }.filter { it.second < 350 }.sortedBy { it.second }.take(8)
    if (near.isNotEmpty()) {
        Text(t.around, Tramio.type.label, Tramio.colors.soft, Modifier.padding(start = Side, top = 20.dp, bottom = 9.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Side), Arrangement.spacedBy(8.dp)) {
            for ((v, _) in near) Nearby(v) { model.ride(v) }
        }
    }
    QuietButton(t.chooseLine, Modifier.fillMaxWidth().padding(start = Side, end = Side, top = 20.dp), onLines)
}

@Composable
private fun Nearby(v: Vehicle, onClick: () -> Unit) = Pill(Modifier.press(onClick = onClick), padding = androidx.compose.foundation.layout.PaddingValues(start = 6.dp, end = 13.dp, top = 6.dp, bottom = 6.dp)) {
    Badge(v.line, v.mode, size = BadgeSize.NORMAL)
    Text(v.headsign.orEmpty(), Tramio.type.label, lines = 1)
}

/** Rings that go out and come back with nothing: looking, without a spinner. */
@Composable
private fun Radar(on: Boolean) {
    val c = Tramio.colors.me
    val phase by rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearOutSlowInEasing)))
    Box(Modifier.size(52.dp), Alignment.Center) {
        if (on) Canvas(Modifier.fillMaxSize()) {
            for (i in 0..1) {
                val p = (phase + i * 0.5f) % 1f
                drawCircle(c.copy(alpha = 0.32f * (1 - p)), size.minDimension / 2 * (0.3f + 0.7f * p))
            }
        }
        Canvas(Modifier.size(17.dp)) { drawCircle(Color.White); drawCircle(if (on) c else Color(0xFFB0B0B8), size.minDimension / 2 * 0.76f) }
    }
}

@Composable
private fun Found(model: AppModel, offer: Offer, onLines: () -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()).fillMaxWidth().padding(top = 24.dp, bottom = 16.dp)) {
    val t = Tramio.text
    val c = Tramio.colors
    val p = offer.pattern
    val how = if (model.certainty == Certainty.SURE) t.sure else t.likely
    // Read aloud by a screen reader as soon as the line is known.
    Text(how, Tramio.type.label, c.soft, Modifier.padding(horizontal = Side).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$how ${p.line}, ${p.headsign}" })
    Row(Modifier.padding(start = Side, end = Side, top = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Badge(p.line, p.mode, size = BadgeSize.LARGE)
        Column(Modifier.weight(1f)) {
            Text(p.headsign, Tramio.type.heading, lines = 1)
            Text(details(offer), Tramio.type.label, c.soft, lines = 1)
        }
    }
    if (offer.stories.isNotEmpty()) Row(
        Modifier.padding(start = Side, end = Side, top = 20.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        // Only real photos: a row of empty tiles promises nothing.
        val photos = offer.stories.filter { it.story.photo != null }.take(if (LocalDensity.current.fontScale > 1.3f) 2 else 4)
        if (photos.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy((-14).dp)) {
            photos.forEachIndexed { i, s ->
                Box(Modifier.rotate(if (i % 2 == 0) -3f else 3f).shadow(6.dp, Smooth(15.dp)).then(Modifier.clip(Smooth(15.dp)))) {
                    androidx.compose.foundation.layout.Box(Modifier.clip(Smooth(15.dp))) { Thumb(s.story.photo, c.of(p.mode), 58.dp) }
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(t.stories(offer.stories.size), Tramio.type.strong)
            Text(offer.stories.take(3).joinToString(", ") { it.story.name[model.language] }, Tramio.type.label, c.soft, lines = 2)
        }
    } else Text(t.noStoriesBody, Tramio.type.body, c.soft, Modifier.padding(start = Side, end = Side, top = 16.dp))
    BigButton(t.start, c.of(p.mode), if (c.dark) Color(0xFF141418) else Color.White, Icons.Play, Modifier.fillMaxWidth().padding(start = Side, end = Side, top = 22.dp)) { model.begin(offer) }
    // All in sight: whoever is on another line must not have to find out that a row scrolls.
    FlowRow(Modifier.fillMaxWidth().padding(start = Side, end = Side, top = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(t.notThis, Tramio.type.label, c.soft, Modifier.padding(end = 2.dp))
        for (o in model.offers.drop(1).take(3)) Pill(Modifier.press { model.begin(o) }, padding = androidx.compose.foundation.layout.PaddingValues(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp)) {
            Badge(o.pattern.line, o.pattern.mode, size = BadgeSize.SMALL)
            Text(o.pattern.headsign, Tramio.type.label, lines = 1)
        }
        Pill(Modifier.press(onClick = onLines)) { Text(t.chooseLine, Tramio.type.label) }
    }
}

@Composable
private fun details(o: Offer): String {
    val t = Tramio.text
    val left = t.minutes(((o.pattern.seconds - o.pattern.timeAt(o.option.along)) / 60).roundToInt())
    val v = o.option.vehicle ?: return left
    val late = (v.delaySeconds / 60.0).roundToInt()
    return "$left  ·  ${if (late in -1..1) t.onTime else t.late(late)}"
}
