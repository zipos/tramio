package app.tramio.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tramio.core.network.Service
import app.tramio.core.story.Language
import kotlin.math.min

class Palette(
    val dark: Boolean,
    /** The sheet, and what floats over the map. */
    val sheet: Color,
    /** The ground of a whole screen, and the cards on it. */
    val page: Color,
    val card: Color,
    /** A control lying on the sheet. */
    val fill: Color,
    val ink: Color,
    val soft: Color,
    val faint: Color,
    val me: Color,
    /** What can be pressed or is new, where no line lends its colour. */
    val accent: Color,
    /** The part of a route that is behind. */
    val gone: Color,
) {
    fun of(service: Service) = (if (dark) NightSigns else DaySigns).getValue(service)
}

/** The colour of a line, on its vehicles and on a ride with it. */
class Livery(
    /** A plate with the number, and what is written on it. */
    val sign: Color,
    val on: Color = Color.White,
    /** Letters and thin lines on the sheet. */
    val ink: Color = sign,
)

/** The city's own colours, as in its timetable data. */
private val DaySigns = mapOf(
    Service.TRAM to Livery(Color(0xFFB60000)), Service.FAST to Livery(Color(0xFFB60000)), Service.REGULAR to Livery(Color(0xFF880077)),
    Service.SUBURBAN to Livery(Color(0xFF006800)), Service.LOCAL to Livery(Color(0xFF000088)), Service.NIGHT to Livery(Color(0xFF000000)),
)

/** The same ones in the dark theme: as bright as white letters allow, and brighter where they are the letters. */
private val NightSigns = mapOf(
    Service.TRAM to Livery(Color(0xFFD22F26), ink = Color(0xFFFF8374)), Service.FAST to Livery(Color(0xFFD22F26), ink = Color(0xFFFF8374)),
    Service.REGULAR to Livery(Color(0xFFAE3A9A), ink = Color(0xFFEB85D6)), Service.SUBURBAN to Livery(Color(0xFF1D811A), ink = Color(0xFF6CCB65)),
    Service.LOCAL to Livery(Color(0xFF3D62D6), ink = Color(0xFF8EB2FF)), Service.NIGHT to Livery(Color(0xFFF1F1F4), Color(0xFF101014)),
)

class Type(
    val large: TextStyle,
    val title: TextStyle,
    val heading: TextStyle,
    val strong: TextStyle,
    val body: TextStyle,
    /** The text of a story: longer, and read in a moving bus. */
    val reading: TextStyle,
    val label: TextStyle,
    val small: TextStyle,
)

private val LocalPalette = staticCompositionLocalOf<Palette> { error("no theme") }
private val LocalType = staticCompositionLocalOf<Type> { error("no theme") }
private val LocalStrings = staticCompositionLocalOf { strings(Language.PL) }
private val LocalLook = staticCompositionLocalOf<Look> { AppleLook }
private val LocalLanguage = staticCompositionLocalOf { Language.PL }

object Tramio {
    val colors: Palette @Composable @ReadOnlyComposable get() = LocalPalette.current
    val type: Type @Composable @ReadOnlyComposable get() = LocalType.current
    val text: Strings @Composable @ReadOnlyComposable get() = LocalStrings.current
    val look: Look @Composable @ReadOnlyComposable get() = LocalLook.current
    val icons: IconSet @Composable @ReadOnlyComposable get() = LocalLook.current.icons
    val language: Language @Composable @ReadOnlyComposable get() = LocalLanguage.current
}

@Composable
fun TramioTheme(language: Language, look: Look, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLook provides look, LocalStrings provides strings(language), LocalLanguage provides language) { look.Theme(dark, content) }

/** For a [Look] to hand out its colours and letters. */
@Composable
internal fun Furnish(palette: Palette, type: Type, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalPalette provides palette, LocalType provides type, content = content)

@Composable
fun Text(
    text: String,
    style: TextStyle = Tramio.type.body,
    color: Color = Tramio.colors.ink,
    modifier: Modifier = Modifier,
    lines: Int = Int.MAX_VALUE,
) = BasicText(text, modifier, style.copy(color = color), maxLines = lines, overflow = TextOverflow.Ellipsis)

/** For a title on one line: as large as [style] asks for, and smaller only where that would not fit. */
fun fitting(style: TextStyle): TextAutoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp)

/**
 * A rectangle whose corners flow into the sides instead of meeting them where a circle ends.
 * Large round corners look bent without it.
 */
class Smooth(private val top: Dp, private val bottom: Dp = top) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val limit = min(size.width, size.height) / 2
        val t = min(top.toPx(), limit)
        val b = min(bottom.toPx(), limit)
        val path = Path()
        val w = size.width
        val h = size.height
        // One cubic per corner that starts 1.28 radii out: close to a superellipse of power 5.
        val tx = min(t * REACH, w / 2); val ty = min(t * REACH, h / 2)
        val bx = min(b * REACH, w / 2); val by = min(b * REACH, h / 2)
        path.moveTo(tx, 0f)
        path.lineTo(w - tx, 0f)
        path.cubicTo(w - tx * PULL, 0f, w, ty * PULL, w, ty)
        path.lineTo(w, h - by)
        path.cubicTo(w, h - by * PULL, w - bx * PULL, h, w - bx, h)
        path.lineTo(bx, h)
        path.cubicTo(bx * PULL, h, 0f, h - by * PULL, 0f, h - by)
        path.lineTo(0f, ty)
        path.cubicTo(0f, ty * PULL, tx * PULL, 0f, tx, 0f)
        path.close()
        Outline.Generic(path)
    }
    private companion object {
        const val REACH = 1.28f
        const val PULL = 0.32f
    }
}
