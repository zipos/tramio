package app.tramio.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

enum class Detent {
    /** Put away. Only for a sheet that somebody can do without. */
    GONE,
    /** One row, and the map. */
    MINI,
    /** As tall as the main content needs. */
    FIT,
    /** Nearly the whole screen, scrolling. */
    TALL,
}

/** How high the sheet stands, in pixels, and where it may rest. */
@Stable
class SheetState(private val spring: AnimationSpec<Float>, initial: Detent = Detent.FIT) {
    internal val height = Animatable(0f)
    internal var stops by mutableStateOf<Map<Detent, Float>>(emptyMap())
    /** Where the rider has put it. */
    var detent by mutableStateOf(initial)
        private set
    /** Down for as long as something else needs the room. After that it stands again where the rider has put it. */
    var ducked by mutableStateOf(false)
        private set
    private val free = Animatable(1f)
    /** The list in it. Whoever fills the sheet hands it over. */
    var list by mutableStateOf<LazyListState?>(null)

    private val low get() = minOf(stops[Detent.MINI] ?: 0f, height.value)
    /** How much of it shows now. */
    val pixels get() = low + (height.value - low) * free.value
    /** How much shows once it has come to rest. */
    val rest get() = if (ducked) stops[Detent.MINI] ?: 0f else stop(detent)
    /** Where it is, as somebody sees it. */
    val standing get() = if (!ducked) detent else if (Detent.MINI in stops) Detent.MINI else Detent.GONE

    fun stop(d: Detent) = stops[d] ?: stops.values.maxOrNull() ?: 0f

    /** 0 at the lower of two rests, 1 at the higher. */
    fun progress(from: Detent, to: Detent): Float {
        val a = stops[from] ?: return 1f
        val b = stops[to] ?: return 1f
        return if (b - a < 1f) 1f else ((pixels - a) / (b - a)).coerceIn(0f, 1f)
    }

    /** Somebody wants it there. */
    suspend fun to(d: Detent) {
        take()
        settle(d)
    }

    suspend fun duck() {
        ducked = true
        free.animateTo(0f, spring)
    }

    suspend fun rise() {
        ducked = false
        free.animateTo(1f, spring)
    }

    internal suspend fun settle(d: Detent, velocity: Float = height.velocity) {
        detent = d
        height.animateTo(stop(d), spring, velocity)
    }

    /** Whoever moves it by hand begins where it shows. */
    private suspend fun take() {
        if (!ducked && free.value == 1f) return
        val shown = pixels
        detent = standing
        ducked = false
        height.snapTo(shown)
        free.snapTo(1f)
    }

    internal suspend fun drag(by: Float) {
        take()
        val low = stops.values.minOrNull() ?: 0f
        val high = stops.values.maxOrNull() ?: 0f
        val next = height.value + by
        // Beyond the ends it gives, but only a little.
        val soft = when {
            next > high -> height.value + by * 0.15f
            next < low -> height.value + by * 0.3f
            else -> next
        }
        height.snapTo(soft)
    }

    /**
     * A finger has let go at this speed, upwards being positive. A short pull or a flick is enough for
     * the next rest that way, and it takes a finger that has carried the sheet past that one to get any
     * further: nobody who scrolls back up in a hurry has said "away".
     */
    internal suspend fun release(velocity: Float, reach: Float, quick: Float) {
        val here = height.value
        val moved = here - stop(detent)
        val up = when {
            abs(velocity) > quick -> velocity > 0
            abs(moved) > reach -> moved > 0
            else -> return settle(detent, velocity)
        }
        val ahead = stops.filter { (d, at) -> (if (up) at > here - reach else at < here + reach) && (d != detent || up != moved > 0) }
        settle((if (up) ahead.minByOrNull { it.value } else ahead.maxByOrNull { it.value })?.key ?: detent, velocity)
    }
}

/** The part of a full sheet that does not scroll, so that it can always be pulled down there. */
private val Head = 56.dp

/** So much of a sheet lies below the screen. */
private val BEYOND = 80.dp

/** Free at the end of the list in a sheet, above [bottom], so that its last row can be scrolled into sight. */
internal fun SheetState.end(bottom: Dp) = bottom + BEYOND + if (Detent.TALL in stops) Head - 12.dp else 0.dp

@Composable
fun Sheet(
    state: SheetState,
    mini: Dp?,
    fit: Dp,
    tall: Dp?,
    screen: Dp,
    modifier: Modifier = Modifier,
    /** What the full sheet is about. It says so once its list has scrolled past the place where that stood. */
    title: String? = null,
    /** Called when it has been pulled or sent away. Null: it cannot be. */
    onGone: (() -> Unit)? = null,
    /** It lies on another sheet, and a shadow alone does not part white from white. */
    edge: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val stops = with(density) {
        buildMap {
            if (onGone != null) put(Detent.GONE, 0f)
            if (mini != null) put(Detent.MINI, mini.toPx())
            put(Detent.FIT, fit.toPx())
            if (tall != null && tall > fit) put(Detent.TALL, tall.toPx())
        }
    }
    val reach = with(density) { 64.dp.toPx() }
    val quick = with(density) { 500.dp.toPx() }
    val beyond = with(density) { 160.dp.toPx() }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(stops) {
        state.stops = stops
        if (fit.value <= 1f) return@LaunchedEffect
        val wanted = state.detent.takeIf { it in stops } ?: Detent.FIT
        if (!opened) {
            opened = true
            if (state.height.value < 1f) state.height.snapTo(state.stop(wanted) * if (onGone == null) 0.6f else 0f)
        }
        state.settle(wanted)
    }
    LaunchedEffect(state.detent) {
        if (opened) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        // Only a full sheet scrolls. Any other shows the top of its list.
        if (state.detent != Detent.TALL) state.list?.animateScrollToItem(0)
    }
    val gone by rememberUpdatedState(onGone)
    // Out of sight is enough: the spring takes a while longer to come to rest.
    LaunchedEffect(state) { snapshotFlow { state.detent == Detent.GONE && state.height.value < 2f }.collect { if (it && opened) gone?.invoke() } }

    // A little longer than it ever stands, so that nothing shows under it when it is pulled too far.
    val whole = minOf(with(density) { (stops.values.maxOrNull() ?: 0f).toDp() } + BEYOND, screen)
    // And no shorter than it stands, when what comes next is lower and it is still on its way down.
    val more by remember(whole) { derivedStateOf { (state.pixels - with(density) { whole.toPx() }).coerceAtLeast(0f) } }
    val nested = remember(state, reach) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val top = state.stops.values.maxOrNull() ?: return Offset.Zero
                if (available.y < 0 && state.pixels < top - 0.5f) {
                    val by = minOf(-available.y, top - state.pixels)
                    scope.launchNow { state.drag(by) }
                    return Offset(0f, -by)
                }
                return Offset.Zero
            }
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // A card with one height only scrolls: there is nowhere to pull it to.
                if (available.y > 0 && source == NestedScrollSource.UserInput && state.stops.size > 1) {
                    scope.launchNow { state.drag(-available.y) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }
            override suspend fun onPreFling(available: Velocity): Velocity {
                val (rest, top) = state.stops.maxByOrNull { it.value } ?: return Velocity.Zero
                if (state.pixels >= top - 0.5f) {
                    // Pulled up by its list, and the finger went on into the list.
                    if (state.detent != rest) state.settle(rest)
                    return Velocity.Zero
                }
                state.release(-available.y, reach, quick)
                return available
            }
        }
    }
    val full = if (Detent.TALL in state.stops) state.progress(Detent.FIT, Detent.TALL) else 0f
    Box(
        modifier
            .fillMaxWidth()
            .height(whole + with(density) { more.toDp() })
            .offset { IntOffset(0, (whole.toPx() + more - state.pixels).roundToInt()) }
            .shadow(28.dp, Tramio.look.sheetShape, clip = false, ambientColor = Color(0x33000000), spotColor = Color(0x40000000))
            .clip(Tramio.look.sheetShape)
            .background(Tramio.colors.sheet)
            .then(if (edge) Modifier.border(1.dp, Tramio.colors.gone, Tramio.look.sheetShape) else Modifier)
            .nestedScroll(nested)
            .draggable(
                rememberDraggableState { dy -> scope.launchNow { state.drag(-dy) } },
                Orientation.Vertical,
                enabled = stops.size > 1,
                onDragStopped = { v -> state.release(-v, reach, quick) },
            ),
    ) {
        // The room for the handle is part of the content; the rest of the head pushes it down.
        Box(Modifier.fillMaxSize().offset { IntOffset(0, ((Head - 20.dp).toPx() * full).roundToInt()) }, content = content)
        if (full > 0f) {
            val passed by remember(state) { derivedStateOf { state.list?.let { it.firstVisibleItemIndex > 0 || it.firstVisibleItemScrollOffset > beyond } == true } }
            val named by animateFloatAsState(if (title != null && passed) 1f else 0f)
            // Under its lower edge lies the list, which must not get what is meant for the head.
            Row(Modifier.fillMaxWidth().alpha(full).background(Tramio.colors.sheet).pointerInput(Unit) {}.height(Head).padding(start = 22.dp, end = 8.dp, top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Text(title.orEmpty(), Tramio.type.strong, modifier = Modifier.weight(1f).alpha(named), lines = 1)
                Tramio.look.RoundButton(Tramio.icons.down, Tramio.text.fold, false) { scope.launch { state.to(Detent.FIT) } }
            }
        }
        if (stops.size > 1) {
            // One rest up, or where there is none, down: a grip that does nothing is worse than none.
            val here = state.standing
            val goal = if (here != Detent.FIT) Detent.FIT else if (Detent.TALL in state.stops) Detent.TALL else if (Detent.MINI in state.stops) Detent.MINI else null
            Box(
                Modifier.align(Alignment.TopCenter)
                    // For whoever cannot pull: a screen reader offers these by name.
                    .semantics {
                        if (state.standing == Detent.FIT && Detent.MINI in state.stops) collapse { scope.launch { state.to(Detent.MINI) }; true }
                        if (Detent.GONE in state.stops) dismiss { scope.launch { state.to(Detent.GONE) }; true }
                    }
                    .then(if (goal == null) Modifier else Modifier.press(if (state.stop(goal) > state.stop(here)) Tramio.text.unfold else Tramio.text.fold) { scope.launch { state.to(goal) } })
                    .size(140.dp, 22.dp),
                Alignment.TopCenter,
            ) { Tramio.look.Handle(Modifier) }
        }
    }
}
