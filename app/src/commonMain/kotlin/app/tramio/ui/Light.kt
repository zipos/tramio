package app.tramio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay

/**
 * While the vehicle drives, a light runs ahead of it now and then: from 0, where it is, to 1, far ahead, and
 * 0 in between. That needs a second of drawing out of five, and none at all at a stop. To be read only
 * where something is drawn. [along] is where the vehicle is, or null as long as nobody knows.
 */
@Composable
internal fun rememberLight(along: Double?): State<Float> {
    val light = remember { mutableFloatStateOf(0f) }
    val here by rememberUpdatedState(along)
    if (along != null) LaunchedEffect(Unit) {
        try {
            // Whoever has switched animations off on the phone gets none here.
            if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
            var before = here
            while (true) {
                delay(3600)
                if (here == before) continue
                before = here
                // A frame is also what the loop has to wait for as long as nobody sees the screen.
                val start = withFrameMillis { it }
                do { delay(25); light.floatValue = withFrameMillis { (it - start) / 1300f }.coerceAtMost(1f) } while (light.floatValue < 1f)
                light.floatValue = 0f
            }
        } finally { light.floatValue = 0f }
    }
    return light
}

/** Brightest in the middle of its way. */
internal fun glow(colour: Color, light: Float) = colour.copy(alpha = 0.75f * sin(PI.toFloat() * light))

/** The part of a route that is still ahead: the colour of the line, but pale. */
internal fun Palette.ahead(line: Color) = line.copy(alpha = if (dark) 0.34f else 0.22f)
