package app.tramio.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tramio.core.network.Mode
import app.tramio.core.story.Language
import app.tramio.res.Res
import app.tramio.res.display_bold
import app.tramio.res.display_semibold
import app.tramio.res.inter_medium
import app.tramio.res.inter_regular
import app.tramio.res.inter_semibold
import kotlin.math.min
import org.jetbrains.compose.resources.Font

class Palette(
    val dark: Boolean,
    /** The sheet and everything floating over the map. */
    val sheet: Color,
    /** A group or a control lying on the sheet. */
    val fill: Color,
    val hairline: Color,
    val ink: Color,
    val soft: Color,
    val faint: Color,
    val tram: Color,
    val bus: Color,
    val me: Color,
    val warn: Color,
) {
    /** The colour of a vehicle, and of a ride on it. */
    fun of(mode: Mode) = if (mode == Mode.TRAM) tram else bus
}

private val Light = Palette(
    dark = false,
    sheet = Color(0xFFFCFCFD),
    fill = Color(0xFFF0F0F4),
    hairline = Color(0x14000000),
    ink = Color(0xFF101014),
    soft = Color(0xFF66666F),
    faint = Color(0xFFA0A0AA),
    tram = Color(0xFFDB2B39),
    bus = Color(0xFF6B3FD4),
    me = Color(0xFF0A7AFF),
    warn = Color(0xFFB45309),
)

private val Dark = Palette(
    dark = true,
    sheet = Color(0xFF1B1C20),
    fill = Color(0xFF2A2B31),
    hairline = Color(0x1FFFFFFF),
    ink = Color(0xFFF5F5F7),
    soft = Color(0xFFA3A3AD),
    faint = Color(0xFF6D6D77),
    tram = Color(0xFFFF5A5F),
    bus = Color(0xFF9B7BFF),
    me = Color(0xFF3B95FF),
    warn = Color(0xFFFBBF60),
)

class Type(text: FontFamily, display: FontFamily) {
    private fun style(family: FontFamily, weight: FontWeight, size: Int, line: Int, tracking: Double) = TextStyle(
        fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
    val large = style(display, FontWeight.Bold, 34, 40, -0.6)
    val title = style(display, FontWeight.Bold, 26, 31, -0.4)
    val heading = style(display, FontWeight.SemiBold, 20, 25, -0.2)
    val strong = style(text, FontWeight.SemiBold, 16, 22, -0.2)
    val body = style(text, FontWeight.Normal, 16, 24, -0.15)
    val reading = style(text, FontWeight.Normal, 18, 28, -0.2)
    val label = style(text, FontWeight.Medium, 14, 19, -0.05)
    val small = style(text, FontWeight.Medium, 12, 16, 0.0)
}

private val LocalPalette = staticCompositionLocalOf { Light }
private val LocalType = staticCompositionLocalOf<Type> { error("no theme") }
private val LocalStrings = staticCompositionLocalOf { strings(Language.PL) }
private val LocalLanguage = staticCompositionLocalOf { Language.PL }

object Tramio {
    val colors: Palette @Composable @ReadOnlyComposable get() = LocalPalette.current
    val type: Type @Composable @ReadOnlyComposable get() = LocalType.current
    val text: Strings @Composable @ReadOnlyComposable get() = LocalStrings.current
    val language: Language @Composable @ReadOnlyComposable get() = LocalLanguage.current
}

@Composable
fun TramioTheme(language: Language, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val text = FontFamily(
        Font(Res.font.inter_regular, FontWeight.Normal),
        Font(Res.font.inter_medium, FontWeight.Medium),
        Font(Res.font.inter_semibold, FontWeight.SemiBold),
    )
    val display = FontFamily(Font(Res.font.display_semibold, FontWeight.SemiBold), Font(Res.font.display_bold, FontWeight.Bold))
    CompositionLocalProvider(
        LocalPalette provides if (dark) Dark else Light,
        LocalType provides Type(text, display),
        LocalStrings provides strings(language),
        LocalLanguage provides language,
        content = content,
    )
}

@Composable
fun Text(
    text: String,
    style: TextStyle = Tramio.type.body,
    color: Color = Tramio.colors.ink,
    modifier: Modifier = Modifier,
    lines: Int = Int.MAX_VALUE,
) = BasicText(text, modifier, style.copy(color = color), maxLines = lines, overflow = TextOverflow.Ellipsis)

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

object Motion {
    fun <T> settle() = spring<T>(dampingRatio = 0.86f, stiffness = 380f)
    fun <T> gentle() = spring<T>(dampingRatio = 1f, stiffness = Spring.StiffnessLow)
}
