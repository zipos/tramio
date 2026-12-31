package app.tramio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Service
import app.tramio.core.recognise.Certainty
import app.tramio.core.story.Story
import app.tramio.model.AppModel
import app.tramio.model.Eyed
import app.tramio.model.Offer
import app.tramio.platform.Arrival
import app.tramio.platform.LocationAccess
import kotlinx.coroutines.delay

/** The very first start of an app that carries no city. */
@Composable
fun Arriving(model: AppModel, room: Room, modifier: Modifier) {
    val t = Tramio.text
    val failed = model.store.arrival == Arrival.NO_ANSWER
    Column(modifier.background(Tramio.colors.sheet, Tramio.look.sheetShape).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 30.dp, bottom = room.bottom + 22.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(if (failed) t.noServer else t.fetching, Tramio.type.large)
        Text(if (failed) t.noServerBody else t.fetchingBody, Tramio.type.body, Tramio.colors.soft, Modifier.padding(top = 12.dp))
        if (failed) Tramio.look.MainButton(t.tryAgain, Purpose.ALLOW, null, null, Modifier.fillMaxWidth().padding(top = 22.dp)) { model.store.again() }
    }
}

/** Before the phone may say where it is. */
@Composable
fun Welcome(model: AppModel, layers: Layers, room: Room, onFit: (Dp) -> Unit) {
    val t = Tramio.text
    val density = LocalDensity.current
    val lines = { layers.page = Page.Lines() }
    val places = inSight(model, layers)
    Rise(layers.base, room, {
        Bar(room, if (places != null) howMany(places) else t.noLocation, if (places != null) names(places) else t.whyLocation, { layers.raise() }) {
            Tramio.look.RoundButton(Tramio.icons.search, t.chooseLine, false, lines)
            Tramio.look.ShortButton(t.allow, Purpose.ALLOW, null) { model.phone.askForLocation() }
        }
    }) {
        if (places != null) {
            item(key = "sight") {
                InSight(model, layers, places, t.allowLocation, lines, Modifier.onSizeChanged { onFit(with(density) { it.height.toDp() } + room.bottom) })
            }
            more(model, layers, places)
        } else item(key = "welcome") {
            Column(Modifier.onSizeChanged { onFit(with(density) { it.height.toDp() } + room.bottom) }.fillMaxWidth().padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 30.dp, bottom = 14.dp)) {
                Text(t.welcomeTitle, Tramio.type.large)
                Text(t.welcomeBody, Tramio.type.body, Tramio.colors.soft, Modifier.padding(top = 12.dp))
                Tramio.look.MainButton(t.allowLocation, Purpose.ALLOW, null, null, Modifier.fillMaxWidth().padding(top = 22.dp)) { model.phone.askForLocation() }
                Tramio.look.MainButton(t.lookAround, Purpose.ASIDE, null, null, Modifier.fillMaxWidth().padding(top = 10.dp)) { layers.city() }
                Text(t.allowNote, Tramio.type.label, Tramio.colors.soft, Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp))
            }
        }
    }
}

/** So many of the places on the map belong to the card, which leaves half of the map in sight. The others come when it is pulled up. */
internal const val FIRST = 4

/** What to show of the places on the map: the best ones first, and last those that were heard. Null while the sheet is about the rider. */
@Composable
private fun inSight(model: AppModel, layers: Layers): List<Story>? {
    val all = layers.free
    // What is heard from this list keeps its place in it, or nobody would find the row they came from.
    return remember(all, model.taste.topics) { all?.sortedWith(compareBy({ it.id in model.heard }, { !model.taste.wants(it) }, { -it.priority }, { it.id })) }
}

@Composable
private fun howMany(places: List<Story>) = Tramio.text.let { t -> if (places.isEmpty()) t.emptyMap else t.onMap(places.size) }

@Composable
private fun names(places: List<Story>) = Tramio.language.let { l -> if (places.isEmpty()) Tramio.text.emptyMapHint else places.take(2).joinToString("  ·  ") { it.name[l] } }

/** The places on the map. [allow] is what the button says that lets the app know where it is, if it does not. */
@Composable
private fun InSight(model: AppModel, layers: Layers, places: List<Story>, allow: String?, onLines: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().padding(top = 20.dp, bottom = if (allow != null || places.isEmpty()) 14.dp else 0.dp)) {
    val t = Tramio.text
    Unfinished(model)
    if (places.isNotEmpty()) Row(Modifier.padding(start = Edge + 2.dp, end = Edge - 6.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(howMany(places), Tramio.type.heading, modifier = Modifier.weight(1f), lines = 2)
        Tramio.look.RoundButton(Tramio.icons.search, t.chooseLine, false, onLines)
    } else Column(Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 6.dp)) {
        Text(t.emptyMap, Tramio.type.heading)
        Text(t.emptyMapHint, Tramio.type.label, Tramio.colors.soft, Modifier.padding(top = 2.dp))
    }
    for (s in places.take(FIRST)) PlaceRow(model, layers, s)
    if (allow != null) Tramio.look.MainButton(allow, Purpose.ALLOW, null, null, Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 14.dp)) { model.phone.askForLocation() }
    if (places.isEmpty()) Tramio.look.MainButton(t.chooseLine, Purpose.ASIDE, null, null, Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = if (allow != null) 10.dp else 20.dp), onLines)
}

/** The rest of them. Nobody reads a list of the whole city: that is what the map is for. */
private fun LazyListScope.more(model: AppModel, layers: Layers, places: List<Story>) = items(places.take(20).drop(FIRST), key = { "sight ${it.id}" }) { PlaceRow(model, layers, it) }

@Composable
private fun PlaceRow(model: AppModel, layers: Layers, s: Story) = Tramio.text.let { t ->
    StoryRow(s, listOfNotNull(s.topics.firstOrNull()?.let(t.topic), t.heardThis.takeIf { s.id in model.heard }).joinToString("  ·  "), Tramio.colors.soft) { layers.open(s, listed = true) }
}

/** The line that the rider seems to be on, or that of the vehicle that was tapped. */
internal val AppModel.found: Offer? get() = eyed.let { e -> if (e != null) e.offer else offers.firstOrNull()?.takeIf { certainty != Certainty.LOOKING } }

/** Which line it is. Pulled up: its route, or while there is none yet, places to read and hear about. */
@Composable
fun Looking(model: AppModel, layers: Layers, room: Room, onFit: (Dp) -> Unit) {
    val t = Tramio.text
    val density = LocalDensity.current
    val eyed = model.eyed
    val best = model.found
    val places = inSight(model, layers)
    val which = best?.pattern?.let { it.line to it.headsign }

    // Low, the sheet does not rise when a line is found: the phone says so.
    val haptics = LocalHapticFeedback.current
    var known by remember { mutableStateOf(which != null) }
    LaunchedEffect(which != null) {
        if (which != null && !known && layers.base.standing == Detent.MINI) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        known = which != null
    }
    val steady = steady(which)
    val begin = { o: Offer -> if (steady()) model.begin(o) }
    val lines = { layers.page = Page.Lines() }
    val off = model.phone.access.value == LocationAccess.SWITCHED_OFF
    val near = nearby(model)
    val last = remember(model.heard, model.library) { model.heardLast().take(20) }

    Rise(layers.base, room, {
        val go = model.unfinished
        when {
            eyed != null && best == null -> Bar(room, eyed.vehicle.headsign.orEmpty(), nearby(eyed.vehicle), { layers.raise() }, { Plate(eyed.vehicle.line, eyed.vehicle.service, Modifier.padding(start = 6.dp)) }) {
                Tramio.look.RoundButton(Tramio.icons.close, t.close, false) { layers.blink() }
            }
            best != null -> Bar(room, best.headsign, promise(model, best), { layers.raise() }, { Plate(best.pattern.line, best.pattern.service, Modifier.padding(start = 6.dp)) }) {
                Tramio.look.SmallButton(Tramio.icons.play, t.start, best.pattern.service) { begin(best) }
            }
            go != null -> Bar(room, t.goOnWith(go.line), if (off) t.switchedOff else waiting(model, off), { layers.raise() }, { Plate(go.line, go.service, Modifier.padding(start = 6.dp)) }) {
                Tramio.look.SmallButton(Tramio.icons.play, t.goOnWith(go.line), go.service) { model.goOn() }
            }
            else -> Bar(room, if (places != null) howMany(places) else if (off) t.switchedOff else t.looking, if (places != null) names(places) else waiting(model, off), { layers.raise() }) {
                Tramio.look.RoundButton(Tramio.icons.search, t.chooseLine, false, lines)
            }
        }
    }) {
        item(key = "card") {
            AnimatedContent(
                Triple(eyed, best, places), Modifier.onSizeChanged { onFit(with(density) { it.height.toDp() } + room.bottom) },
                // The sheet moves by itself: the content under it is as tall as it will be, at once.
                transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(160)) using SizeTransform(clip = false) { _, _ -> snap() } },
                contentKey = { (eyed, offer, places) -> listOf(eyed?.vehicle?.id, offer?.pattern?.line, offer?.headsign, places != null) },
            ) { (eyed, offer, places) ->
                if (eyed != null) Passing(model, eyed, begin) { layers.blink() }
                else if (offer != null) Found(model, offer, begin, lines)
                else if (places != null) InSight(model, layers, places, t.switchOnLocation.takeIf { off }, lines)
                else Nothing(model, off, { layers.eye(it) }, lines)
            }
        }
        if (best != null) {
            val p = best.pattern
            val along = best.option.along
            item(key = "route") { RouteHead(p, best.option.vehicle?.number) }
            route(legs(p, along, best.stories), p, along, p.timeAt(along), onStop = { stop, at -> layers.open(model.network.station(stop), at, listed = true) }) { layers.open(it, listed = true) }
        } else if (eyed != null) {
            items(eyed.vehicle.calls, key = { "call ${it.sequence}" }) { Text(it.stop, Tramio.type.body, modifier = Modifier.padding(horizontal = Edge + 2.dp, vertical = 7.dp)) }
        } else if (places != null) more(model, layers, places)
        else {
            val open = { s: Story -> layers.open(s, listed = true) }
            if (near.isNotEmpty()) {
                item(key = "near") { Section(t.near) }
                items(near, key = { "near ${it.first.id}" }) { (s, far) -> StoryRow(s, listOfNotNull(s.topics.firstOrNull()?.let(t.topic), t.metres(far)).joinToString("  ·  "), Tramio.colors.soft) { open(s) } }
            }
            if (last.isNotEmpty()) {
                item(key = "recently") { Section(t.recently) }
                items(last, key = { "last ${it.id}" }) { s -> StoryRow(s, s.topics.firstOrNull()?.let(t.topic), Tramio.colors.soft) { open(s) } }
            }
        }
    }
}

/** False for a moment after [what] has changed: no button may turn into another one under a finger that is already on its way. */
@Composable
private fun steady(what: Any?): () -> Boolean {
    var last by remember { mutableStateOf(what) }
    var moved by remember { mutableStateOf(false) }
    LaunchedEffect(what) {
        // The first of its kind takes nobody's place.
        moved = last != null && what != null && last != what
        last = what
        if (moved) { delay(600); moved = false }
    }
    return { !moved }
}

/** True if there is something under the card to pull the sheet up for. */
fun hasMore(model: AppModel) = model.eyed != null || model.found != null || model.heard.isNotEmpty() || model.here?.at.let { me -> me != null && model.library.stories.any { it.at.distanceTo(me) < NEARBY } }

/** Farther than a walk there is nothing "nearby". */
private const val NEARBY = 2000.0

/** The closest places, with their distances. A few steps change nothing about them. */
@Composable
private fun nearby(model: AppModel): List<Pair<Story, Double>> {
    val me = model.here?.at
    var at by remember { mutableStateOf(me) }
    if (me == null || at.let { it == null || it.distanceTo(me) > 40 }) at = me
    return remember(at, model.library) { at?.let { model.library.near(it, NEARBY).take(10) }.orEmpty() }
}

@Composable
private fun waiting(model: AppModel, off: Boolean) = Tramio.text.let { t -> when { off -> t.switchedOffBody; model.here == null -> t.lookingNoSignal; model.moving -> t.lookingMoving; else -> t.lookingStill } }

@Composable
private fun promise(model: AppModel, o: Offer) = Tramio.text.let { t -> if (o.stories.isNotEmpty()) t.stories(o.stories.size) else if (model.hiddenByTaste(o.pattern, o.option.along)) t.noneOfYoursShort else t.noStories }

@Composable
private fun Unfinished(model: AppModel) = model.unfinished?.let { p ->
    Row(Modifier.padding(start = Edge, end = Edge - 6.dp, bottom = 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Tramio.look.MainButton(Tramio.text.goOnWith(p.line), Purpose.ASIDE, null, null, Modifier.weight(1f)) { model.goOn() }
        Tramio.look.RoundButton(Tramio.icons.close, Tramio.text.close, false) { model.forget() }
    }
}

@Composable
private fun Nothing(model: AppModel, off: Boolean, onVehicle: (Vehicle) -> Unit, onLines: () -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 14.dp)) {
    val t = Tramio.text
    Unfinished(model)
    Text(if (off) t.switchedOff else t.looking, Tramio.type.heading, modifier = Modifier.padding(horizontal = Edge + 2.dp))
    Text(waiting(model, off), Tramio.type.label, Tramio.colors.soft, Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 2.dp))
    val me = model.here
    val near = if (me == null) emptyList() else model.vehicles.map { it to it.at.distanceTo(me.at) }.filter { it.second < 350 }.sortedBy { it.second }.map { it.first }
    if (near.isNotEmpty()) {
        var all by remember { mutableStateOf(false) }
        Text(t.around, Tramio.type.label, Tramio.colors.soft, Modifier.padding(start = Edge + 2.dp, top = 20.dp, bottom = 9.dp))
        // They wrap: a finger that starts at the edge to push a row aside goes back a step on Android.
        // The nearest ones, but in the order of their numbers: who is nearest changes all the time.
        val chips = near.take(if (all) 12 else 4).sortedWith(compareBy({ it.line.padStart(4) }, { it.id }))
        val steady = steady(chips.map { it.id })
        FlowRow(Modifier.padding(horizontal = Edge), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            for (v in chips) Tramio.look.LineChip(v.line, v.service, v.headsign.orEmpty(), small = true) { if (steady()) onVehicle(v) }
            if (!all && near.size > 4) Tramio.look.TextChip("+${minOf(near.size, 12) - 4}") { all = true }
        }
    }
    if (off) Tramio.look.MainButton(t.switchOnLocation, Purpose.ALLOW, null, null, Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 20.dp)) { model.phone.askForLocation() }
    Tramio.look.MainButton(t.chooseLine, Purpose.ASIDE, null, null, Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = if (off) 10.dp else 20.dp), onLines)
}

@Composable
private fun nearby(v: Vehicle) = "${Tramio.text.around}  ·  ${Tramio.text.number(v.number)}"

/** A vehicle nearby that was tapped: where it goes. */
@Composable
private fun Passing(model: AppModel, eyed: Eyed, begin: (Offer) -> Unit, onClose: () -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 14.dp)) {
    val t = Tramio.text
    val v = eyed.vehicle
    Row(Modifier.padding(start = Edge + 2.dp, end = Edge - 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(nearby(v), Tramio.type.label, Tramio.colors.soft, Modifier.weight(1f))
        Tramio.look.RoundButton(Tramio.icons.close, t.close, false, onClose)
    }
    val offer = eyed.offer
    if (offer != null) {
        Way(model, offer)
        Tramio.look.MainButton(t.ride, Purpose.GO, v.service, Tramio.icons.play, Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 20.dp)) { begin(offer) }
    } else {
        Heading(v.line, v.service, v.headsign.orEmpty(), t.offTimetable)
        if (v.calls.isNotEmpty()) Text(t.nextStops, Tramio.type.strong, modifier = Modifier.padding(start = Edge + 2.dp, top = 18.dp))
    }
}

@Composable
private fun Heading(line: String, service: Service, to: String, detail: String) = Row(Modifier.padding(start = Edge, end = Edge, top = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Badge(line, service, size = BadgeSize.LARGE)
    Column(Modifier.weight(1f)) {
        Text(to, Tramio.type.heading, lines = 2)
        Text(detail, Tramio.type.label, Tramio.colors.soft, lines = 2)
    }
}

/** Line, destination, and what there is to hear until then. */
@Composable
private fun Way(model: AppModel, offer: Offer) {
    val t = Tramio.text
    val p = offer.pattern
    Heading(p.line, p.service, offer.headsign, t.time(p.seconds - p.timeAt(offer.option.along)))
    if (offer.stories.isNotEmpty()) Row(Modifier.padding(start = Edge, end = Edge, top = 18.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        // Only real photos: a row of empty tiles promises nothing.
        val photos = offer.stories.filter { it.story.photo != null }.take(if (LocalDensity.current.fontScale > 1.3f) 2 else 3)
        for (s in photos) Thumb(s.story, Tramio.colors.of(p.service).ink, 56.dp)
        Text(t.stories(offer.stories.size), Tramio.type.strong, modifier = Modifier.weight(1f).padding(start = 6.dp), lines = 2)
    } else Text(if (model.hiddenByTaste(p, offer.option.along)) "${t.noneOfYours} ${t.changeTopics}" else t.noStoriesBody, Tramio.type.body, Tramio.colors.soft, Modifier.padding(start = Edge + 2.dp, end = Edge + 2.dp, top = 16.dp))
}

@Composable
private fun Found(model: AppModel, offer: Offer, begin: (Offer) -> Unit, onLines: () -> Unit) = Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 14.dp)) {
    val t = Tramio.text
    val c = Tramio.colors
    val p = offer.pattern
    val how = if (model.certainty == Certainty.SURE) t.sure else t.likely
    Unfinished(model)
    // Read aloud by a screen reader as soon as the line is known.
    Text(how, Tramio.type.label, c.soft, Modifier.padding(horizontal = Edge + 2.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$how ${p.line}, ${offer.headsign}" })
    Way(model, offer)
    Tramio.look.MainButton(t.start, Purpose.GO, p.service, Tramio.icons.play, Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 20.dp)) { begin(offer) }
    // All in sight: whoever is on another line must not have to find out that a row scrolls. And in the
    // order of their numbers, or they would change places while somebody aims at one.
    FlowRow(Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 14.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(t.notThis, Tramio.type.label, c.soft, Modifier.padding(start = 2.dp, end = 2.dp))
        for (o in model.offers.drop(1).take(3).sortedBy { it.pattern.line.padStart(4) }) Tramio.look.LineChip(o.pattern.line, o.pattern.service, o.pattern.headsign, small = true) { begin(o) }
        Tramio.look.TextChip(t.chooseLine, onLines)
    }
}
