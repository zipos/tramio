package app.tramio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.tramio.core.recognise.Certainty
import app.tramio.core.recognise.Option
import app.tramio.core.story.Topic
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
    Tramio.look.MainButton(t.allowLocation, Purpose.ALLOW, null, null, Modifier.fillMaxWidth()) { model.phone.askForLocation() }
    Spacer(Modifier.height(10.dp))
    Tramio.look.MainButton(t.lookAround, Purpose.ASIDE, null, null, Modifier.fillMaxWidth(), onLines)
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
        Tramio.look.Searching(!off)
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
            for ((v, _) in near) Tramio.look.LineChip(v.line, v.service, v.headsign.orEmpty(), small = false) { model.ride(v) }
        }
    }
    Tramio.look.MainButton(t.chooseLine, Purpose.ASIDE, null, null, Modifier.fillMaxWidth().padding(start = Side, end = Side, top = 20.dp), onLines)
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
        Badge(p.line, p.service, size = BadgeSize.LARGE)
        Column(Modifier.weight(1f)) {
            Text(p.headsign, Tramio.type.heading, lines = 2)
            Text(details(offer), Tramio.type.label, c.soft, lines = 1)
        }
    }
    if (offer.stories.isNotEmpty()) Row(
        Modifier.padding(start = Side, end = Side, top = 20.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        // Only real photos: a row of empty tiles promises nothing.
        val photos = offer.stories.filter { it.story.photo != null }.take(if (LocalDensity.current.fontScale > 1.3f) 2 else 4)
        if (photos.isNotEmpty()) Tramio.look.Photos(photos.map { it.story.photo }, p.service, 58.dp)
        Column(Modifier.weight(1f)) {
            Text(t.stories(offer.stories.size), Tramio.type.strong)
            Text(offer.stories.take(3).joinToString(", ") { it.story.name[model.language] }, Tramio.type.label, c.soft, lines = 2)
        }
    } else Text(if (model.hiddenByTaste(p, offer.option.along)) "${t.noneOfYours} ${t.changeTopics}" else t.noStoriesBody, Tramio.type.body, c.soft, Modifier.padding(start = Side, end = Side, top = 16.dp))
    Tramio.look.MainButton(t.start, Purpose.GO, p.service, Tramio.icons.play, Modifier.fillMaxWidth().padding(start = Side, end = Side, top = 22.dp)) { model.begin(offer) }
    // All in sight: whoever is on another line must not have to find out that a row scrolls.
    FlowRow(Modifier.fillMaxWidth().padding(start = Side, end = Side, top = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(t.notThis, Tramio.type.label, c.soft, Modifier.padding(end = 2.dp))
        for (o in model.offers.drop(1).take(3)) Tramio.look.LineChip(o.pattern.line, o.pattern.service, o.pattern.headsign, small = true) { model.begin(o) }
        Tramio.look.TextChip(t.chooseLine, onLines)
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
