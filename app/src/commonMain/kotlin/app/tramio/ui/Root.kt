package app.tramio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.tramio.core.geo.Course
import app.tramio.core.geo.Point
import app.tramio.core.geo.moved
import app.tramio.core.live.Zbiorkom
import app.tramio.core.recognise.Certainty
import app.tramio.core.ride.RideState
import app.tramio.model.AppModel
import app.tramio.model.Stage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

@Composable
fun Root(model: AppModel, look: Look, dark: Boolean? = null) {
    val scope = rememberCoroutineScope()
    val layers = remember(model, look) { Layers(model, scope, look.spring()) }
    Screen(model, layers, look, dark ?: isSystemInDarkTheme())
}

@Composable
internal fun Screen(model: AppModel, layers: Layers, look: Look, dark: Boolean) = TramioTheme(model.language, look, dark) {
    CompositionLocalProvider(LocalPictures provides remember(model, if (model.stage == Stage.LOADING) null else model.library) { Pictures(model.store::bytes) }) { Everything(model, layers) }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Everything(model: AppModel, layers: Layers) = BoxWithConstraints(Modifier.fillMaxSize().background(Tramio.colors.sheet)) {
    val density = LocalDensity.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val top = safe.calculateTopPadding()
    val bottom = safe.calculateBottomPadding()
    val height = maxHeight
    val look = Tramio.look
    val stage = model.stage
    val riding = stage == Stage.RIDING
    val pose = course(model)
    // By the same measure as the map: at a red light neither of them moves.
    val light = rememberLight(pose?.along)
    val base = layers.base
    val card = layers.card
    val room = Room(minOf(maxWidth, WIDE), height, bottom, maxOf(80.dp, with(density) { 42.sp.toDp() } + 28.dp))
    val low = room.bar + bottom

    // These come before the sheets, which must not find a rest gone that is still being left.
    LaunchedEffect(stage) { layers.stage() }
    LaunchedEffect(model.listening) { if (model.listening == null) layers.told() }
    LaunchedEffect(card.detent) { if (card.detent == Detent.GONE) layers.left() else layers.kept() }
    LaunchedEffect(base.standing) { layers.raised() }
    val returns = remember { model.returns }
    LaunchedEffect(model.returns) { if (model.returns != returns) layers.returned() }

    // Until the content of a new stage has been measured, that of the last one will do.
    var fit by remember { mutableStateOf(0.dp) }
    var fitCard by remember { mutableStateOf(0.dp) }
    var more by remember { mutableStateOf(true) }
    var banner by remember { mutableStateOf(0.dp) }
    val ceiling = height - top - if (riding) banner + 16.dp else 56.dp

    val covered = with(density) { maxOf(minOf(base.rest, base.stop(Detent.FIT)), if (layers.isOpen) minOf(card.rest, card.stop(Detent.FIT)) else 0f).toDp() }
    // Follows the sheets up to their cards. In front of a full one there is no map left to press buttons for.
    val high = { maxOf(minOf(base.pixels, base.stop(Detent.FIT)), minOf(card.pixels, card.stop(Detent.FIT))) }
    val full = { maxOf(if (Detent.TALL in base.stops) base.progress(Detent.FIT, Detent.TALL) else 0f, if (Detent.TALL in card.stops) card.progress(Detent.FIT, Detent.TALL) else 0f) }

    val clear = Clear(top + if (riding) banner + 16.dp else 16.dp, covered, low)
    val hidden by remember(layers) { derivedStateOf { layers.page != null || full() > 0.98f } }
    val sight = held(Sight(scene(model, layers, pose), aim(model, layers, pose, clear, maxWidth, height), clear), hidden)
    CityMap(model.phone, model.store, sight.scene, sight.aim, sight.clear, if (layers.watches) layers::sees else null, layers::touched, { layers.open(it) }, { station, at -> layers.open(station, at) }, layers::eye, layers::land)

    if (stage != Stage.LOADING) Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().offset { IntOffset(0, -high().roundToInt()) }.graphicsLayer { alpha = (1 - full() * 3).coerceIn(0f, 1f) }.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.Bottom,
    ) {
        // Credits stay beside the data they belong to, whatever the sheet does.
        FlowRow(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            if (stage == Stage.LOOKING && model.showsLiveData || riding && model.vehicle != null) Credit(Tramio.text.dataFrom) { model.phone.open(Zbiorkom.HOME) }
            Credit("© OpenStreetMap") { model.phone.open("https://www.openstreetmap.org/copyright") }
        }
        val home = layers.away && (model.here != null || riding || stage == Stage.ENDED)
        AnimatedContent(home, transitionSpec = { fadeIn() togetherWith fadeOut() }) { away ->
            if (away) look.MapButton(look.icons.locate, Tramio.text.locate, true) { layers.home() } else look.MapButton(look.icons.everything, Tramio.text.wholeCity, false) { layers.city() }
        }
    }

    val back = layers.canGoBack
    BackHandler(back) { layers.back() }

    val free = layers.free
    // In a ride the row of the ride stays in front of the card of a place or a stop: it is what tells and pauses.
    Box(Modifier.matchParentSize()) {
        if (stage != Stage.LOADING) Sheet(
            base,
            mini = low.takeIf { stage != Stage.ENDED },
            // With the largest text on a small phone even the card fills the screen, and scrolls.
            fit = minOf(fit, ceiling - 60.dp),
            tall = ceiling.takeIf { fit > ceiling - 60.dp || riding || (if (free != null) free.size > FIRST else stage == Stage.LOOKING && hasMore(model)) || stage == Stage.ENDED && model.ride?.told?.isNotEmpty() == true },
            height, Modifier.align(Alignment.BottomCenter).widthIn(max = WIDE).zIndex(if (riding) 1f else 0f),
            title = when (stage) {
                Stage.RIDING, Stage.ENDED -> model.ride?.let { it.speaking?.story?.name?.get(model.language) ?: routeTitle(it.pattern) }
                else -> model.found?.let { routeTitle(it.pattern) } ?: free?.let { Tramio.text.onMap(it.size) }
            },
            onGone = if (stage == Stage.ENDED) model::again else null,
            edge = riding && layers.isOpen,
        ) {
            key(stage) {
                val shown = remember { Animatable(0f) }
                LaunchedEffect(Unit) { shown.animateTo(1f, tween(220)) }
                Box(Modifier.graphicsLayer { alpha = shown.value }) {
                    when (stage) {
                        Stage.WELCOME -> Welcome(model, layers, room) { fit = it }
                        Stage.LOOKING -> Looking(model, layers, room) { fit = it }
                        Stage.RIDING -> model.ride?.let { Riding(model, it, layers, room, light) { h -> fit = h } }
                        Stage.ENDED -> model.ride?.let { Ended(model, it, layers, room) { h -> fit = h } }
                        Stage.LOADING -> {}
                    }
                }
            }
        }

        layers.about?.let { about ->
            // The row it goes on in stays a rest until it has gone, or the large photo would flash up in it on the way out.
            val telling = model.listening != null && model.listening == layers.place || card.detent == Detent.MINI || card.detent == Detent.GONE && Detent.MINI in card.stops
            Sheet(
                card, mini = low.takeIf { !riding && telling }, fit = minOf(fitCard, ceiling - 60.dp), tall = ceiling.takeIf { more }, height,
                Modifier.align(Alignment.BottomCenter).widthIn(max = WIDE), title = when (about) { is About.Place -> about.story.name[model.language]; is About.Halt -> about.station.name }, onGone = layers::gone,
            ) {
                val under = if (riding) room.bar else 0.dp
                when (about) {
                    is About.Place -> PlaceCard(model, layers, about.story, room, under) { fitCard = it; more = true }
                    is About.Halt -> StopCard(model, layers, about, room, under) { fit, whole -> fitCard = fit; more = whole > fit }
                }
            }
        }
    }

    if (stage == Stage.LOADING && model.store.arrival != null) Arriving(model, room, Modifier.align(Alignment.BottomCenter).widthIn(max = WIDE))

    AnimatedVisibility(riding, Modifier.align(Alignment.TopCenter), enter = slideInVertically(look.spring()) { -it * 2 } + fadeIn(), exit = slideOutVertically { -it * 2 } + fadeOut()) {
        model.ride?.let { ride ->
            Banner(
                ride, model.isDemo, light, Modifier.padding(top = top + 8.dp, start = 12.dp, end = 12.dp).widthIn(max = WIDE).onSizeChanged { banner = with(density) { it.height.toDp() } }, layers::showRoute,
            )
        }
    }
    if (!riding && stage != Stage.LOADING) Box(Modifier.align(Alignment.TopStart).padding(top = top + 6.dp, start = 12.dp)) { look.MapButton(look.icons.settings, Tramio.text.settings, false) { layers.page = Page.Settings } }

    Cover(layers.page) { page ->
        when (page) {
            is Page.Lines -> Lines(model, top, bottom, page.line) { layers.page = null }
            Page.Settings -> Settings(model, top, bottom) { layers.page = null }
        }
    }
}

/** All that the map is told. */
private class Sight(val scene: Scene, val aim: Aim, val clear: Clear)

/** Under a page or a full sheet nobody sees the map. It stays as it was, or it would go on drawing whole screens for nobody. */
@Composable
private fun held(sight: Sight, hidden: Boolean): Sight {
    val last = remember { arrayOf(sight) }
    if (!hidden) last[0] = sight
    return last[0]
}

/** On a tablet the sheets stay as wide as a large phone. */
private val WIDE = 560.dp

@Composable
private fun Cover(page: Page?, content: @Composable (Page) -> Unit) {
    // What slides out is still the page it was.
    var last by remember { mutableStateOf(page) }
    if (page != null) last = page
    AnimatedVisibility(page != null, enter = slideInVertically(Tramio.look.spring()) { it } + fadeIn(), exit = slideOutVertically(Tramio.look.spring()) { it } + fadeOut()) {
        // What lies under it must not feel the finger.
        Box(Modifier.fillMaxSize().background(Tramio.colors.page).pointerInput(Unit) {}) { last?.let { content(it) } }
    }
}

/** It has to be there, but on a small phone with large letters it must not lie over the rider. */
@Composable
private fun Credit(text: String, onClick: () -> Unit) = LocalDensity.current.let { d ->
    CompositionLocalProvider(LocalDensity provides Density(d.density, minOf(d.fontScale, 1f))) {
        // The ground to press on is larger than what is seen.
        Text(text, Tramio.type.small.copy(fontSize = 10.sp, lineHeight = 13.sp), Tramio.colors.soft, Modifier.press(onClick = onClick).padding(top = 14.dp).background(Tramio.colors.sheet.copy(alpha = 0.6f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
    }
}

@Composable
private fun scene(model: AppModel, layers: Layers, pose: Course.Pose?): Scene {
    if (model.stage == Stage.LOADING) return Scene()
    val network = model.network
    val me = model.here
    val ride = model.ride
    val eyed = model.eyed
    val best = if (eyed != null) eyed.offer else model.offers.firstOrNull()
    val pattern = if (model.stage == Stage.LOOKING) best?.pattern else ride?.pattern
    val ours = remember(pattern, model.stage, model.heard.size, model.taste) {
        if (model.stage == Stage.ENDED) ride?.told?.map { it.story.id }?.toSet().orEmpty() else pattern?.let(model::passes).orEmpty()
    }
    // Always the same order, or all photos would be dealt out anew with every story that is told.
    val places = remember(ours, model.library) { model.library.stories.sortedWith(compareByDescending<app.tramio.core.story.Story> { it.id in ours }.thenByDescending { it.priority }.thenBy { it.id }) }
    val off = remember(model.taste.topics, model.library) { model.library.stories.filterNot(model.taste::wants).map { it.id }.toSet() }
    val chosen = layers.place.takeIf { layers.isOpen }
    val halt = (layers.about as? About.Halt)?.at?.takeIf { layers.isOpen }
    val heard = model.heard.keys
    return when (model.stage) {
        Stage.RIDING -> ride?.let { r ->
            val along = pose?.along
            val on = along?.let(r.pattern.path::at)
            Scene(
                network, route = r.pattern, along = along, places = places, ours = ours, heard = heard, off = off, current = r.speaking?.story, chosen = chosen, halt = halt,
                // Around a stop on the way somebody may want to get off.
                few = !layers.away && halt == null,
                // On the route the dot rides on the line, not beside it where GPS puts it.
                me = if (r.offRoute || on == null) me?.at else on,
                heading = along?.let { r.pattern.path.headingAt(it + 8) },
                estimated = r.guessing, turns = true,
            )
        } ?: Scene()
        Stage.LOOKING -> Scene(
            network, route = best?.pattern, along = best?.option?.along, places = places, ours = ours, heard = heard, off = off, current = model.listening, chosen = chosen, halt = halt,
            vehicles = me?.let { at -> model.vehicles.sortedBy { if (it.id == eyed?.vehicle?.id) 0.0 else it.at.distanceTo(at.at) }.take(28) }.orEmpty(), mine = best?.option?.vehicle?.id?.takeIf { eyed == null }, aboard = model.certainty == Certainty.SURE, eyed = eyed?.vehicle?.id,
            me = me?.at, heading = me?.heading?.takeIf { (me.speed ?: 0.0) > 1.5 },
        )
        // Told on this ride is what this map is about, and no reason to fade.
        Stage.ENDED -> Scene(network, route = ride?.pattern, along = ride?.pattern?.length, places = places, ours = ours, heard = heard - ours, off = off, current = model.listening, chosen = chosen, halt = halt, few = !layers.away && halt == null)
        else -> Scene(network, places = places, heard = heard, off = off, current = model.listening, chosen = chosen, halt = halt, me = me?.at)
    }
}

/** Where the map is on its way through the ride, and which way is up. One step for every position, and some more until it lies still. */
@Composable
private fun course(model: AppModel): Course.Pose? {
    val pattern = model.ride?.pattern.takeIf { model.stage == Stage.RIDING }
    // Up to date from the first picture on, or a preview would have none.
    val course = remember(pattern) { pattern?.let { Course(it.path) }?.also { c -> model.ride?.along?.let { c.step(it, true, 1.0) } } }
    var pose by remember(course) { mutableStateOf(course?.pose) }
    LaunchedEffect(course) {
        if (course == null) return@LaunchedEffect
        var stepped = model.phone.now()
        snapshotFlow { model.ride?.let { it.along to it.stands } }.collectLatest { ride ->
            val (along, stands) = ride ?: return@collectLatest
            if (along == null) return@collectLatest
            while (true) {
                val now = model.phone.now()
                pose = course.step(along, stands, ((now - stepped) / 1000.0).coerceIn(0.2, 2.0))
                stepped = now
                if (course.rests) break
                // As long as positions come, they set the pace.
                delay(1500)
            }
        }
    }
    return pose
}

private val Centre = Point(0.0, 150.0)

/** What the camera is to do: see [Wish]. */
@Composable
private fun aim(model: AppModel, layers: Layers, pose: Course.Pose?, clear: Clear, width: Dp, height: Dp): Aim {
    val own = own(model, pose, clear, width, height)
    return when (val w = layers.wish) {
        Wish.Rider -> Aim.Look(own)
        Wish.City -> Aim.Look(remember(model.library, clear, width, height) { framing(model.library.stories.map { it.at }, width, height, clear) })
        is Wish.Near -> Aim.Near(w.at)
        is Wish.Seen -> Aim.Seen(w.at)
        Wish.Way -> {
            // Where it is when it is tapped, and all the way from there: following it would keep the map moving.
            val e = remember(model.eyed?.vehicle?.id, model.eyed?.offer?.pattern) { model.eyed }
            val points = remember(e) { e?.offer?.let { o -> o.pattern.path.let { p -> (0 until p.size).map(p::point).filter { p.project(it).along >= o.option.along } } }.orEmpty() + listOfNotNull(e?.vehicle?.at) }
            Aim.Look(if (points.isEmpty()) own else remember(points, clear, width, height) { framing(points, width, height, clear) })
        }
        Wish.Fingers -> Aim.Rest
    }
}

/** What each stage wants to show by itself. */
@Composable
private fun own(model: AppModel, pose: Course.Pose?, clear: Clear, width: Dp, height: Dp): View {
    val ride: RideState? = model.ride
    return when (model.stage) {
        Stage.RIDING -> {
            if (ride == null || pose == null) View(model.here?.at?.takeIf { Limits.reach(ride?.pattern, it) } ?: ride?.pattern?.path?.at(0.0) ?: Centre, 14.6)
            else {
                // Looks a little ahead, as long as that leaves the vehicle itself in sight above the sheet. Straight ahead and not
                // along the route, so the vehicle stays where it is on the screen while the city turns around it.
                val half = (height - clear.top - clear.bottom) / 2 - 40.dp
                View(ride.pattern.path.at(pose.along).moved(pose.bearing, (half.value * metresPerDp(15.6) / cos(42 * PI / 180)).coerceIn(0.0, 90.0)), 15.6, pose.bearing, 42.0)
            }
        }
        Stage.ENDED -> ride?.pattern?.let { p -> remember(p, clear, width, height) { framing((0 until p.path.size).map(p.path::point), width, height, clear) } } ?: View(Centre, 12.0)
        // The map ends with the city. Of whoever is somewhere else it shows no empty corner, but the centre.
        else -> model.here?.at?.takeIf { Limits.reach(model.offers.firstOrNull()?.pattern, it) }.let { at -> View(at ?: Centre, if (at != null && model.stage == Stage.LOOKING) 15.2 else 12.4) }
    }
}
