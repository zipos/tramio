package app.tramio.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.tramio.core.network.Mode
import app.tramio.core.network.Service
import app.tramio.core.story.Photo
import app.tramio.core.story.Story
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

/** Runs at once instead of on the next frame: a sheet must not trail the finger. */
fun CoroutineScope.launchNow(block: suspend () -> Unit) { launch(start = CoroutineStart.UNDISPATCHED) { block() } }

@Composable
fun Icon(icon: ImageVector, color: Color, size: Dp = 22.dp, modifier: Modifier = Modifier, says: String? = null) =
    Image(icon, says, modifier.size(size), colorFilter = ColorFilter.tint(color))

/** Something to press that is not a button: [label] is for screen readers, where the words on it do not say enough. */
@Composable
fun Modifier.press(label: String? = null, onClick: () -> Unit): Modifier =
    then(Tramio.look.pressed(if (label != null) Modifier.semantics { contentDescription = label } else Modifier, onClick))

/** The number on the front of the vehicle. */
@Composable
fun Badge(line: String, service: Service, modifier: Modifier = Modifier, size: BadgeSize = BadgeSize.NORMAL) {
    val c = Tramio.colors
    val t = Tramio.type
    Row(
        modifier.background(c.of(service).sign, Tramio.look.badge(size)).heightIn(min = size.height).padding(horizontal = size.side),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(size.gap),
    ) {
        if (size.icon > 0.dp) Icon(if (service.mode == Mode.TRAM) Tramio.icons.tram else Tramio.icons.bus, c.of(service).on, size.icon)
        Text(line, when (size) { BadgeSize.LARGE -> t.title; BadgeSize.NORMAL -> t.strong; BadgeSize.SMALL -> t.small }, c.of(service).on, lines = 1)
    }
}

enum class BadgeSize(val height: Dp, val side: Dp, val icon: Dp, val gap: Dp) {
    LARGE(48.dp, 14.dp, 24.dp, 7.dp),
    NORMAL(32.dp, 9.dp, 16.dp, 5.dp),
    SMALL(22.dp, 7.dp, 0.dp, 0.dp),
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

/** The photo of a story, or the sign of what it is about. */
@Composable
fun Picture(story: Story, tint: Color, modifier: Modifier = Modifier) = Picture(story.photo, tint, modifier, story.topics.firstOrNull()?.let(Tramio.icons.topics::get) ?: Tramio.icons.pin)

/** A photo of a place, or its quiet stand-in. */
@Composable
fun Picture(photo: Photo?, tint: Color, modifier: Modifier = Modifier, standIn: ImageVector = Tramio.icons.pin) {
    val pictures = LocalPictures.current
    val image by produceState(photo?.let { pictures.ready(it.file) }, photo) { value = photo?.let { pictures.load(it.file) } }
    Crossfade(image, modifier.background(tint.copy(alpha = 0.12f).compositeOver(Tramio.colors.sheet)), tween(260)) { bitmap ->
        if (bitmap != null && photo != null) {
            val (x, y) = photo.focus.map { (it * 2 - 1).toFloat() }
            Image(bitmap, null, Modifier.fillMaxSize(), BiasAlignment(x, y), ContentScale.Crop)
        } else Box(Modifier.fillMaxSize(), Alignment.Center) { Icon(standIn, tint.copy(alpha = 0.45f), 24.dp) }
    }
}

@Composable
fun Thumb(story: Story, tint: Color, size: Dp = 52.dp) = Picture(story, tint, Modifier.size(size).clip(Tramio.look.thumb))
