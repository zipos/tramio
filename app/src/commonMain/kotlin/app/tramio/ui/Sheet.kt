package app.tramio.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

enum class Detent {
    /** One row: what is playing, and the map. */
    MINI,
    /** As tall as the main content needs. */
    FIT,
    /** Nearly the whole screen, scrolling. */
    TALL,
}

/** How high the sheet stands, in pixels, and where it may rest. */
@Stable
class SheetState(initial: Detent = Detent.FIT) {
    internal val height = Animatable(0f)
    internal var stops by mutableStateOf<Map<Detent, Float>>(emptyMap())
    var detent by mutableStateOf(initial)
        private set
    val pixels get() = height.value

    fun stop(d: Detent) = stops[d] ?: stops.values.maxOrNull() ?: 0f

    /** 0 at the lower of two rests, 1 at the higher. */
    fun progress(from: Detent, to: Detent): Float {
        val a = stops[from] ?: return 1f
        val b = stops[to] ?: return 1f
        return if (b - a < 1f) 1f else ((height.value - a) / (b - a)).coerceIn(0f, 1f)
    }

    suspend fun to(d: Detent, velocity: Float = 0f) {
        detent = d
        height.animateTo(stop(d), Motion.settle(), velocity)
    }

    internal suspend fun drag(by: Float) {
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

    /** The rest that a finger let go here, at this speed, was aiming for. Upwards is positive. */
    internal suspend fun release(velocity: Float) {
        val aim = height.value + velocity * 0.18f
        val nearest = stops.minByOrNull { abs(it.value - aim) }?.key ?: return
        to(nearest, velocity)
    }
}

@Composable
fun Sheet(
    state: SheetState,
    mini: Dp?,
    fit: Dp,
    tall: Dp?,
    screen: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val stops = with(density) {
        buildMap {
            if (mini != null) put(Detent.MINI, mini.toPx())
            put(Detent.FIT, fit.toPx())
            if (tall != null && tall > fit) put(Detent.TALL, tall.toPx())
        }
    }
    var opened by remember { mutableStateOf(false) }
    LaunchedEffect(stops) {
        state.stops = stops
        if (fit.value <= 1f) return@LaunchedEffect
        val wanted = state.detent.takeIf { it in stops } ?: Detent.FIT
        if (!opened) {
            opened = true
            state.height.snapTo(state.stop(wanted) * 0.6f)
        }
        state.to(wanted)
    }
    LaunchedEffect(state.detent) { if (opened) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }

    // A little longer than it ever stands, so that nothing shows under it when it is pulled too far.
    val whole = minOf(with(density) { (stops.values.maxOrNull() ?: 0f).toDp() } + 80.dp, screen)
    val nested = remember(state) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val top = state.stops.values.maxOrNull() ?: return Offset.Zero
                if (available.y < 0 && state.height.value < top - 0.5f) {
                    val by = minOf(-available.y, top - state.height.value)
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
                if (state.height.value >= top - 0.5f) {
                    // Pulled up by its list, and the finger went on into the list.
                    if (state.detent != rest) state.to(rest)
                    return Velocity.Zero
                }
                state.release(-available.y)
                return available
            }
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(whole)
            .offset { IntOffset(0, (whole.toPx() - state.height.value).roundToInt()) }
            .shadow(28.dp, Smooth(34.dp, 0.dp), clip = false, ambientColor = Color(0x33000000), spotColor = Color(0x40000000))
            .clip(Smooth(34.dp, 0.dp))
            .background(Tramio.colors.sheet)
            .nestedScroll(nested)
            .draggable(
                rememberDraggableState { dy -> scope.launchNow { state.drag(-dy) } },
                Orientation.Vertical,
                enabled = stops.size > 1,
                onDragStopped = { v -> state.release(-v) },
            ),
    ) {
        content()
        if (stops.size > 1) {
            val up = state.detent != Detent.TALL
            Box(Modifier.align(Alignment.TopCenter).press(if (up) Tramio.text.unfold else Tramio.text.fold) {
                scope.launch { state.to(if (state.detent == Detent.FIT && Detent.TALL in state.stops) Detent.TALL else Detent.FIT) }
            }.size(110.dp, 20.dp), Alignment.TopCenter) {
                Box(Modifier.padding(top = 7.dp).size(38.dp, 5.dp).background(Tramio.colors.ink.copy(alpha = 0.16f), Smooth(3.dp)))
            }
        }
    }
}
