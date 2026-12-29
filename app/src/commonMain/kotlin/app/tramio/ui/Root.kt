package app.tramio.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.tramio.core.geo.Point
import app.tramio.core.live.Zbiorkom
import app.tramio.core.network.Pattern
import app.tramio.core.ride.RideState
import app.tramio.model.AppModel
import app.tramio.model.Stage
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** What lies over the whole screen, if anything. */
private enum class Page { NONE, LINES, SETTINGS }

@Composable
fun Root(model: AppModel, look: Look, dark: Boolean? = null) = TramioTheme(model.language, look, dark ?: isSystemInDarkTheme()) {
    CompositionLocalProvider(LocalPictures provides remember(model) { Pictures(model.phone::content) }) { Screen(model) }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Screen(model: AppModel) = BoxWithConstraints(Modifier.fillMaxSize().background(Tramio.colors.sheet)) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val top = safe.calculateTopPadding()
    val bottom = safe.calculateBottomPadding()
    val screen = maxHeight
    var page by remember { mutableStateOf(Page.NONE) }
    var follow by remember { mutableStateOf(true) }
    val look = Tramio.look
    val sheet = remember(model.stage, look) { SheetState(look.spring()) }
    var fit by remember(model.stage) { mutableStateOf(0) }
    val fitHeight = with(density) { fit.toDp() }
    LaunchedEffect(model.stage) { follow = true }

    val standing by remember(sheet) { derivedStateOf { minOf(sheet.pixels, sheet.stop(Detent.FIT)) } }
    CityMap(
        model.phone,
        scene(model),
        view(model),
        follow,
        PaddingValues(top = top + 56.dp, bottom = with(density) { standing.toDp() }),
        onTouched = { follow = false },
        onStory = if (model.stage == Stage.RIDING) { s -> model.tell(s.id) } else null,
        Modifier.fillMaxSize(),
    )

    Column(Modifier.align(Alignment.TopCenter).padding(top = top + 8.dp, start = 14.dp, end = 14.dp).widthIn(max = 560.dp)) {
        AnimatedVisibility(model.stage == Stage.RIDING, enter = slideInVertically(look.spring()) { -it * 2 } + fadeIn(), exit = slideOutVertically { -it * 2 } + fadeOut()) {
            model.ride?.let { RideBanner(it, model.isDemo) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), Arrangement.End) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (model.stage != Stage.RIDING && model.stage != Stage.LOADING) look.MapButton(look.icons.settings, Tramio.text.settings, false) { page = Page.SETTINGS }
                AnimatedVisibility(!follow && model.here != null, enter = fadeIn(), exit = fadeOut()) { look.MapButton(look.icons.locate, Tramio.text.locate, true) { follow = true } }
            }
        }
    }

    // Credits stay beside the data they belong to, whatever the sheet does.
    FlowRow(
        Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 8.dp).offset { IntOffset(0, -minOf(sheet.pixels, sheet.stop(Detent.FIT)).roundToInt()) },
        Arrangement.spacedBy(6.dp), Arrangement.spacedBy(4.dp),
    ) {
        // The card goes on naming the delay for a while after the vehicles have left the map.
        if (model.showsLiveData && model.stage == Stage.LOOKING || model.vehicle != null && model.stage == Stage.RIDING) Credit(Tramio.text.dataFrom) { model.phone.open(Zbiorkom.HOME) }
        Credit("© OpenStreetMap") { model.phone.open("https://www.openstreetmap.org/copyright") }
    }

    val riding = model.stage == Stage.RIDING
    val lists = riding || model.stage == Stage.ENDED && model.ride?.told?.isNotEmpty() == true
    if (model.stage != Stage.LOADING) Sheet(
        sheet,
        mini = if (riding) 82.dp + bottom else null,
        // With the largest text on a small phone even the short sheet fills the screen, and scrolls.
        fit = minOf(fitHeight, screen - top - 12.dp),
        tall = if (lists) screen - top - 12.dp else null,
        screen,
        Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp),
    ) {
        // With large text the card scrolls and leaves room for the credits and the settings.
        val card = Modifier.heightIn(max = screen - top - 100.dp)
        AnimatedContent(model.stage, transitionSpec = { fadeIn() togetherWith fadeOut() }, contentKey = { it }) { stage ->
            // The screen that is leaving still gets measured, but must not say how high the sheet stands.
            val measured = if (stage == model.stage) Modifier.onSizeChanged { fit = it.height } else Modifier
            when (stage) {
                Stage.WELCOME -> Welcome(model, card.then(measured).padding(bottom = bottom)) { page = Page.LINES }
                Stage.LOOKING -> Looking(model, card.then(measured).padding(bottom = bottom)) { page = Page.LINES }
                Stage.RIDING -> model.ride?.let { Riding(model, it, sheet, measured, screen, bottom) { d -> scope.launch { sheet.to(d) } } }
                Stage.ENDED -> model.ride?.let { Ended(model, it, sheet, measured, bottom) }
                Stage.LOADING -> {}
            }
        }
    }

    BackHandler(sheet.detent == Detent.TALL) { scope.launch { sheet.to(Detent.FIT) } }
    BackHandler(page != Page.NONE) { page = Page.NONE }
    Cover(page == Page.LINES) { Lines(model, top, bottom) { page = Page.NONE } }
    Cover(page == Page.SETTINGS) { Settings(model, top, bottom) { page = Page.NONE } }
}

@Composable
private fun Cover(shown: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(shown, enter = slideInVertically(Tramio.look.spring()) { it } + fadeIn(), exit = slideOutVertically(Tramio.look.spring()) { it } + fadeOut()) {
        Box(Modifier.fillMaxSize().background(Tramio.colors.page)) { content() }
    }

@Composable
private fun Credit(text: String, onClick: () -> Unit) =
    Text(text, Tramio.type.small, Tramio.colors.soft, Modifier.press(onClick = onClick).background(Tramio.colors.sheet.copy(alpha = 0.78f), Smooth(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp))

/** Line, destination and next stop, floating over the map. */
@Composable
private fun RideBanner(ride: RideState, demo: Boolean) {
    val t = Tramio.text
    val c = Tramio.colors
    Row(
        Modifier.fillMaxWidth().shadow(Tramio.look.floatingLift, Tramio.look.floating, ambientColor = Color(0x22000000), spotColor = Color(0x33000000)).background(c.sheet, Tramio.look.floating).padding(10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Badge(ride.pattern.line, ride.pattern.service, size = BadgeSize.LARGE)
        Column(Modifier.weight(1f)) {
            val next = ride.next
            val headline = when {
                ride.offRoute -> t.offRoute
                ride.along == null -> t.findingPlace
                next == null -> t.terminus
                else -> next.name
            }
            val line = when {
                ride.offRoute -> t.offRouteBody
                ride.guessing -> t.estimated
                next == null -> "${t.towards} ${ride.pattern.headsign}"
                else -> "${t.inMinutes((next.seconds / 60).roundToInt())}  ·  → ${ride.pattern.headsign}"
            }
            Text(headline, Tramio.type.strong, lines = 1)
            Text(if (demo) "${t.rehearsing}  ·  → ${ride.pattern.headsign}" else line, Tramio.type.label, c.soft, lines = if (ride.offRoute || ride.guessing) 2 else 1)
        }
        if (!ride.offRoute) Tramio.look.MinutesLeft((ride.secondsLeft / 60).roundToInt())
    }
}

@Composable
private fun scene(model: AppModel): Scene {
    val me = model.here
    val ride = model.ride
    return when (model.stage) {
        Stage.RIDING -> ride?.let { r ->
            val on = r.along?.let(r.pattern.path::at)
            Scene(
                route = r.pattern, along = r.along,
                stories = remember(r.speaking, r.upcoming.size, r.pattern) { listOfNotNull(r.speaking?.story) + r.upcoming.take(9).map { it.story } },
                current = r.speaking?.story,
                // On the route the dot rides on the line, not beside it where GPS puts it.
                me = if (r.offRoute || on == null) me?.at else on,
                heading = r.along?.let { r.pattern.path.headingAt(it + 8) },
                estimated = r.guessing,
            )
        } ?: Scene()
        Stage.LOOKING -> {
            val best = model.offers.firstOrNull()
            Scene(
                route = best?.pattern, along = best?.option?.along,
                vehicles = me?.let { at -> model.vehicles.sortedBy { it.at.distanceTo(at.at) }.take(28) }.orEmpty(),
                mine = best?.option?.vehicle?.id,
                stories = best?.stories?.take(6)?.map { it.story }.orEmpty(),
                me = me?.at, heading = me?.heading?.takeIf { (me.speed ?: 0.0) > 1.5 },
            )
        }
        Stage.ENDED -> Scene(route = ride?.pattern, along = ride?.pattern?.length, stories = ride?.told?.map { it.story }.orEmpty())
        else -> Scene(me = me?.at)
    }
}

private val Centre = Point(0.0, 150.0)

@Composable
private fun view(model: AppModel): View {
    val ride = model.ride
    return when (model.stage) {
        Stage.RIDING -> {
            val along = ride?.along
            if (ride == null || along == null) View(model.here?.at ?: ride?.pattern?.path?.at(0.0) ?: Centre, 14.6)
            else {
                val heading = ride.pattern.path.headingAt(along + 70, 120.0)
                // The city turns only when the road really does.
                var held by remember(ride.pattern) { mutableStateOf(heading) }
                if (abs(app.tramio.core.geo.turn(held, heading)) > 9) held = heading
                View(ride.pattern.path.at(along + 90), 15.6, held, 42.0)
            }
        }
        Stage.ENDED -> ride?.pattern?.let { whole(it) } ?: View(Centre, 12.0)
        Stage.LOOKING -> View(model.here?.at ?: Centre, if (model.here != null) 15.2 else 12.4)
        else -> View(model.here?.at ?: Centre, 12.9)
    }
}

/** The whole route on the part of the map that the sheet leaves free, about 340 by 400 dp. */
private fun whole(p: Pattern): View {
    val points = (0 until p.path.size).map(p.path::point)
    val west = points.minOf { it.x }; val east = points.maxOf { it.x }
    val south = points.minOf { it.y }; val north = points.maxOf { it.y }
    val metresPerDp = maxOf((east - west) / 320, (north - south) / 380, 2.0)
    // 512 dp hold the world at zoom 0; at Warsaw's latitude it is 24,520 km round.
    return View(Point((west + east) / 2, (south + north) / 2), log2(24_520_000 / 512 / metresPerDp))
}
