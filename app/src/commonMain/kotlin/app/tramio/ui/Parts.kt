package app.tramio.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.network.Mode
import app.tramio.core.story.Photo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

/** Runs at once instead of on the next frame: a sheet must not trail the finger. */
fun CoroutineScope.launchNow(block: suspend () -> Unit) { launch(start = CoroutineStart.UNDISPATCHED) { block() } }

@Composable
fun Icon(icon: ImageVector, color: Color, size: Dp = 22.dp, modifier: Modifier = Modifier) =
    Image(icon, null, modifier.size(size), colorFilter = ColorFilter.tint(color))

/** Shrinks a little under the finger, which says "pressed" better than a grey flash. */
@Composable
fun Modifier.press(label: String? = null, role: Role = Role.Button, haptic: Boolean = false, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, Motion.settle())
    val haptics = LocalHapticFeedback.current
    return this.scale(scale).alpha(if (pressed) 0.85f else 1f)
        .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
        .clickable(source, null, role = role) {
            if (haptic) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            onClick()
        }
}

/** The number on the front of the vehicle. */
@Composable
fun Badge(line: String, mode: Mode, modifier: Modifier = Modifier, size: BadgeSize = BadgeSize.NORMAL) {
    val c = Tramio.colors
    val t = Tramio.type
    Row(
        modifier.background(c.of(mode), Smooth(size.corner)).heightIn(min = size.height).padding(horizontal = size.side),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(size.gap),
    ) {
        if (size.icon > 0.dp) Icon(if (mode == Mode.TRAM) Icons.Tram else Icons.Bus, Color.White, size.icon)
        Text(line, when (size) { BadgeSize.LARGE -> t.title; BadgeSize.NORMAL -> t.strong; BadgeSize.SMALL -> t.small }, Color.White, lines = 1)
    }
}

enum class BadgeSize(val height: Dp, val side: Dp, val corner: Dp, val icon: Dp, val gap: Dp) {
    LARGE(48.dp, 14.dp, 15.dp, 24.dp, 7.dp),
    NORMAL(32.dp, 9.dp, 10.dp, 16.dp, 5.dp),
    SMALL(22.dp, 7.dp, 7.dp, 0.dp, 0.dp),
}

@Composable
fun BigButton(text: String, color: Color, onColor: Color = Color.White, icon: ImageVector? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.press(haptic = true, onClick = onClick).background(color, Smooth(18.dp)).heightIn(min = 56.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally),
    ) {
        if (icon != null) Icon(icon, onColor, 18.dp)
        Text(text, Tramio.type.strong, onColor, lines = 1)
    }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    BigButton(text, Tramio.colors.fill, Tramio.colors.ink, null, modifier, onClick)

@Composable
fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Dp = 44.dp, color: Color = Tramio.colors.sheet, tint: Color = Tramio.colors.ink, raised: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.press(label, onClick = onClick)
            .then(if (raised) Modifier.shadow(10.dp, CircleShape, ambientColor = Color(0x22000000), spotColor = Color(0x33000000)) else Modifier)
            .background(color, CircleShape).size(size),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, tint, size * 0.45f) }
}

@Composable
fun Pill(modifier: Modifier = Modifier, color: Color = Tramio.colors.fill, padding: PaddingValues = PaddingValues(horizontal = 11.dp, vertical = 6.dp), content: @Composable RowScope.() -> Unit) =
    Row(modifier.background(color, CircleShape).padding(padding), Arrangement.spacedBy(6.dp), Alignment.CenterVertically, content)

/** Reads a picture of the app's content. Given from outside, so previews can hand in their own. */
val LocalPictures = staticCompositionLocalOf<Pictures> { error("no pictures") }

class Pictures(private val read: suspend (String) -> ByteArray) {
    private val kept = LinkedHashMap<String, ImageBitmap>()

    fun ready(file: String) = kept[file]

    suspend fun load(file: String): ImageBitmap? = kept[file] ?: try {
        withContext(Dispatchers.Default) { read("stories/$file").decodeToImageBitmap() }.also {
            kept[file] = it
            while (kept.size > 14) kept.remove(kept.keys.first())
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    }
}

/** A photo of a place, or its quiet stand-in. */
@Composable
fun Picture(photo: Photo?, tint: Color, modifier: Modifier = Modifier) {
    val pictures = LocalPictures.current
    val image by produceState(photo?.let { pictures.ready(it.file) }, photo) { value = photo?.let { pictures.load(it.file) } }
    Crossfade(image, modifier.background(tint.copy(alpha = 0.12f).compositeOver(Tramio.colors.sheet)), tween(260)) { bitmap ->
        if (bitmap != null && photo != null) {
            val (x, y) = photo.focus.map { (it * 2 - 1).toFloat() }
            Image(bitmap, null, Modifier.fillMaxSize(), BiasAlignment(x, y), ContentScale.Crop)
        } else Box(Modifier.fillMaxSize(), Alignment.Center) { Icon(Icons.Pin, tint.copy(alpha = 0.45f), 24.dp) }
    }
}

@Composable
fun Thumb(photo: Photo?, tint: Color, size: Dp = 52.dp, modifier: Modifier = Modifier) =
    Picture(photo, tint, modifier.size(size).clip(Smooth(size * 0.24f)))
