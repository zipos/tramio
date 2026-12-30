@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package app.tramio.ui

import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tramio.core.network.Service
import app.tramio.res.Res
import app.tramio.res.flex_medium
import app.tramio.res.flex_regular
import app.tramio.res.flex_round_bold
import app.tramio.res.flex_round_semibold
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.Font

/**
 * Android's way: Material 3 with the rounded letters of its expressive side, and none of its shapes
 * for their own sake. [colours] is where the scheme comes from, on most phones the rider's wallpaper.
 * Only the colours of the lines stay the city's own, whatever the wallpaper.
 */
class MaterialLook(private val colours: @Composable (dark: Boolean) -> ColorScheme) : Look {
    override val icons get() = MaterialSymbols
    override fun <T> spring() = spring<T>(dampingRatio = 1f, stiffness = 420f)
    override val sheetShape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    override val heroCorner = 20.dp
    override val floating: Shape = RoundedCornerShape(24.dp)
    override val floatingLift = 3.dp
    override val cardGap = 2.dp
    override val thumb: Shape = RoundedCornerShape(12.dp)
    override fun badge(size: BadgeSize): Shape = RoundedCornerShape(when (size) { BadgeSize.LARGE -> 14.dp; BadgeSize.NORMAL -> 10.dp; BadgeSize.SMALL -> 7.dp })

    @Composable
    override fun Theme(dark: Boolean, content: @Composable () -> Unit) {
        val s = colours(dark)
        val text = FontFamily(Font(Res.font.flex_regular, FontWeight.Normal), Font(Res.font.flex_medium, FontWeight.Medium))
        // Google Sans Flex with its corners fully rounded: for what should be read first.
        val round = FontFamily(Font(Res.font.flex_round_semibold, FontWeight.SemiBold), Font(Res.font.flex_round_bold, FontWeight.Bold))
        fun style(family: FontFamily, weight: FontWeight, size: Int, line: Int, tracking: Double = 0.0) = TextStyle(
            fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp,
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
        val type = Type(
            large = style(round, FontWeight.Bold, 32, 38, -0.4),
            title = style(round, FontWeight.Bold, 24, 30, -0.2),
            heading = style(round, FontWeight.Bold, 20, 26),
            strong = style(round, FontWeight.SemiBold, 16, 22, 0.05),
            body = style(text, FontWeight.Normal, 16, 24, 0.1),
            reading = style(text, FontWeight.Normal, 18, 28, 0.05),
            label = style(text, FontWeight.Medium, 14, 20, 0.05),
            small = style(text, FontWeight.Medium, 12, 16, 0.2),
        )
        val palette = Palette(
            dark = dark,
            sheet = s.surfaceContainerLow, page = s.surfaceContainer, card = s.surfaceBright, fill = s.surfaceContainerHighest,
            ink = s.onSurface, soft = s.onSurfaceVariant, faint = s.outline,
            me = if (dark) Color(0xFF7FB8FF) else Color(0xFF0B66E0), accent = s.primary, gone = s.outlineVariant,
        )
        val typography = remember(text, round) {
            // Google's sizes, in these two families.
            fun TextStyle.round() = copy(fontFamily = round, fontWeight = FontWeight.Bold)
            fun TextStyle.text() = copy(fontFamily = text)
            with(Typography()) {
                Typography(
                    displayLarge = displayLarge.round(), displayMedium = displayMedium.round(), displaySmall = displaySmall.round(),
                    headlineLarge = headlineLarge.round(), headlineMedium = headlineMedium.round(), headlineSmall = headlineSmall.round(),
                    titleLarge = type.heading, titleMedium = type.strong, titleSmall = titleSmall.round(),
                    bodyLarge = type.body, bodyMedium = bodyMedium.text(), bodySmall = bodySmall.text(),
                    labelLarge = type.label, labelMedium = type.small, labelSmall = labelSmall.text(),
                )
            }
        }
        MaterialTheme(s, typography = typography) { Furnish(palette, type, content) }
    }

    @Composable
    override fun pressed(modifier: Modifier, onClick: () -> Unit) =
        modifier.clickable(remember { MutableInteractionSource() }, ripple(), role = Role.Button, onClick = onClick)

    /** Google's clickable surfaces do not say to a screen reader what they are. */
    private fun Modifier.button() = semantics { role = Role.Button }

    @Composable
    override fun Handle(modifier: Modifier) = Box(modifier.padding(top = 9.dp).size(36.dp, 4.dp).background(Tramio.colors.soft.copy(alpha = 0.5f), CircleShape))

    @Composable
    override fun MainButton(text: String, purpose: Purpose, service: Service?, icon: ImageVector?, modifier: Modifier, onClick: () -> Unit) {
        val haptics = LocalHapticFeedback.current
        val click = { haptics.performHapticFeedback(HapticFeedbackType.Confirm); onClick() }
        val inside: @Composable () -> Unit = {
            if (icon != null) { Icon(icon, LocalContentColor.current, 24.dp); Spacer(Modifier.width(8.dp)) }
            Text(text, Tramio.type.strong, LocalContentColor.current, lines = 1)
        }
        if (purpose == Purpose.ASIDE) FilledTonalButton(click, modifier.heightIn(min = 56.dp), shape = CircleShape) { inside() }
        else Button(click, modifier.heightIn(min = 56.dp), shape = CircleShape) { inside() }
    }

    @Composable
    override fun ShortButton(text: String, purpose: Purpose, service: Service?, onClick: () -> Unit) {
        val room = PaddingValues(horizontal = 20.dp)
        val inside: @Composable () -> Unit = { Text(text, Tramio.type.strong, LocalContentColor.current, lines = 1) }
        if (purpose == Purpose.ASIDE) FilledTonalButton(onClick, Modifier.heightIn(min = 48.dp), shape = CircleShape, contentPadding = room) { inside() }
        else Button(onClick, Modifier.heightIn(min = 48.dp), shape = CircleShape, contentPadding = room) { inside() }
    }

    @Composable
    override fun RoundButton(icon: ImageVector, label: String, over: Boolean, onClick: () -> Unit) {
        val s = MaterialTheme.colorScheme
        // 40 dp to look at and 48 to hit, which Material's own button sees to.
        FilledTonalIconButton(
            onClick, Modifier.semantics { contentDescription = label },
            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = if (over) s.surfaceContainerLow else s.surfaceContainerHighest, contentColor = s.onSurface),
        ) { Icon(icon, LocalContentColor.current, 22.dp) }
    }

    @Composable
    override fun Choices(ride: String, onRide: () -> Unit, rehearse: String?, onRehearse: () -> Unit, service: Service, modifier: Modifier) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        val words = Tramio.type.strong.copy(textAlign = TextAlign.Center)
        val room = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        Button(onRide, Modifier.weight(1f).heightIn(min = 52.dp), shape = CircleShape, contentPadding = room) { Text(ride, words, LocalContentColor.current, lines = 2) }
        if (rehearse != null) FilledTonalButton(onRehearse, Modifier.weight(1f).heightIn(min = 52.dp), shape = CircleShape, contentPadding = room) { Text(rehearse, words, LocalContentColor.current, lines = 2) }
    }

    @Composable
    override fun MapButton(icon: ImageVector, label: String, accent: Boolean, onClick: () -> Unit) {
        val s = MaterialTheme.colorScheme
        Surface(
            onClick, Modifier.semantics { contentDescription = label; role = Role.Button }, shape = CircleShape, color = if (accent) s.primaryContainer else s.surfaceContainerHigh,
            contentColor = if (accent) s.onPrimaryContainer else s.onSurfaceVariant, shadowElevation = 3.dp,
        ) { Box(Modifier.size(48.dp), Alignment.Center) { Icon(icon, LocalContentColor.current, 24.dp) } }
    }

    @Composable
    override fun Player(held: Boolean, speaking: Boolean, service: Service, modifier: Modifier, onBack: () -> Unit, onToggle: () -> Unit, onSkip: () -> Unit) =
        Row(modifier.fillMaxWidth(), Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            val t = Tramio.text
            val side = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onBack, Modifier.size(56.dp).semantics { contentDescription = t.back }, speaking, colors = side) { Icon(icons.back, LocalContentColor.current, 28.dp) }
            FilledIconButton(onToggle, Modifier.size(64.dp).semantics { contentDescription = if (held) t.resume else t.pause }) { Icon(if (held) icons.play else icons.pause, LocalContentColor.current, 32.dp) }
            IconButton(onSkip, Modifier.size(56.dp).semantics { contentDescription = t.nextStory }, colors = side) { Icon(icons.skip, LocalContentColor.current, 28.dp) }
        }

    @Composable
    override fun SmallButton(icon: ImageVector, label: String, service: Service, onClick: () -> Unit) =
        FilledIconButton(onClick, Modifier.size(48.dp).semantics { contentDescription = label }) { Icon(icon, LocalContentColor.current, 24.dp) }

    @Composable
    override fun Track(told: Float, service: Service, modifier: Modifier) = LinearProgressIndicator({ told }, modifier, gapSize = 0.dp, drawStopIndicator = {})

    @Composable
    override fun Searching(on: Boolean) {
        val s = MaterialTheme.colorScheme
        Box(Modifier.size(48.dp).background(if (on) Color.Transparent else s.errorContainer, CircleShape), Alignment.Center) {
            if (on) CircularProgressIndicator(Modifier.size(34.dp), strokeWidth = 3.5.dp) else Icon(icons.pin, s.onErrorContainer, 26.dp)
        }
    }

    @Composable
    private fun Chip(onClick: () -> Unit, height: Dp, start: Dp, end: Dp, content: @Composable () -> Unit) {
        val s = MaterialTheme.colorScheme
        Surface(onClick, Modifier.button(), shape = CircleShape, color = s.secondaryContainer, contentColor = s.onSecondaryContainer) {
            Row(Modifier.heightIn(min = height).padding(start = start, end = end), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { content() }
        }
    }

    @Composable
    override fun LineChip(line: String, service: Service, headsign: String, small: Boolean, onClick: () -> Unit) = Chip(onClick, if (small) 38.dp else 46.dp, 7.dp, 14.dp) {
        Badge(line, service, size = if (small) BadgeSize.SMALL else BadgeSize.NORMAL)
        Text(headsign, Tramio.type.label, LocalContentColor.current, lines = 1)
    }

    @Composable
    override fun TextChip(text: String, onClick: () -> Unit) = Chip(onClick, 38.dp, 14.dp, 14.dp) { Text(text, Tramio.type.label, LocalContentColor.current, lines = 1) }

    @Composable
    override fun Page(title: String, top: Dp, back: (() -> Unit)?, onClose: () -> Unit, content: @Composable () -> Unit) {
        val page = Tramio.colors.page
        val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
        Column(Modifier.fillMaxSize().background(page).nestedScroll(scroll.nestedScrollConnection)) {
            LargeFlexibleTopAppBar(
                { androidx.compose.material3.Text(title, Modifier.padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = fitting(LocalTextStyle.current)) },
                navigationIcon = {
                    val label = Tramio.text.goBack
                    IconButton(back ?: onClose, Modifier.padding(horizontal = 4.dp).semantics { contentDescription = label }) { Icon(icons.left, Tramio.colors.ink, 24.dp) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = page, scrolledContainerColor = page, titleContentColor = Tramio.colors.ink),
                scrollBehavior = scroll,
            )
            content()
        }
    }

    @Composable
    override fun SearchField(label: String, query: String, onChange: (String) -> Unit) {
        val clear = Tramio.text.clear
        TextField(
        query, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
        textStyle = Tramio.type.body,
        // The words lie under the field, so the field itself has to say what it is for.
        placeholder = { Text(label, Tramio.type.body, Tramio.colors.soft, Modifier.clearAndSetSemantics {}) },
        leadingIcon = { Icon(icons.search, Tramio.colors.soft, 24.dp) },
        trailingIcon = if (query.isEmpty()) null else ({ IconButton({ onChange("") }, Modifier.semantics { contentDescription = clear }) { Icon(icons.close, Tramio.colors.soft, 24.dp) } }),
        singleLine = true, keyboardOptions = LineKeyboard, shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Tramio.colors.card, unfocusedContainerColor = Tramio.colors.card,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
        )
    }

    @Composable
    override fun LineTile(line: String, service: Service, stories: Boolean, onClick: () -> Unit) {
        val c = Tramio.colors
        val has = Tramio.text.hasStories
        Surface(
            onClick, Modifier.semantics { if (stories) stateDescription = has }.fillMaxWidth().button(), shape = RoundedCornerShape(12.dp),
            color = if (!stories) c.card else if (c.dark) c.of(service).ink.copy(alpha = 0.2f).compositeOver(c.page) else c.of(service).ink.copy(alpha = 0.16f).compositeOver(c.card), contentColor = c.of(service).ink,
        ) { Box(Modifier.heightIn(min = 52.dp), Alignment.Center) { Text(line, Tramio.type.strong, LocalContentColor.current, lines = 1) } }
    }

    /** Cards that belong together share one outline, with a thin gap where one ends. */
    private fun among(place: Place, outer: Dp = 24.dp, inner: Dp = 6.dp): Shape {
        val top = if (place.first) outer else inner
        val bottom = if (place.last) outer else inner
        return RoundedCornerShape(top, top, bottom, bottom)
    }

    @Composable
    override fun Card(place: Place, content: @Composable ColumnScope.() -> Unit) =
        Column(Modifier.fillMaxWidth().background(Tramio.colors.card, among(place)).padding(horizontal = 18.dp, vertical = 16.dp), content = content)

    @Composable
    override fun Door(title: String, detail: String?, place: Place, onClick: () -> Unit) = Surface(onClick, Modifier.fillMaxWidth().button(), shape = among(place), color = Tramio.colors.card) {
        Row(Modifier.heightIn(min = 64.dp).padding(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, Tramio.type.strong)
                if (detail != null) Text(detail, Tramio.type.label, Tramio.colors.soft)
            }
            Icon(icons.next, Tramio.colors.soft, 24.dp)
        }
    }

    @Composable
    override fun Toggle(icon: ImageVector, name: String, count: Int, on: Boolean, onChange: (Boolean) -> Unit) {
        val s = MaterialTheme.colorScheme
        Surface(
            on, onChange, Modifier.semantics { role = Role.Checkbox }, shape = RoundedCornerShape(12.dp), color = if (on) s.secondaryContainer else Color.Transparent,
            contentColor = if (on) s.onSecondaryContainer else s.onSurfaceVariant, border = BorderStroke(1.dp, if (on) Color.Transparent else s.outlineVariant),
        ) {
            Row(Modifier.heightIn(min = 44.dp).padding(start = 12.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(icon, LocalContentColor.current, 20.dp)
                Text(name, Tramio.type.label, LocalContentColor.current, Modifier.weight(1f, fill = false), lines = 2)
                Text("$count", Tramio.type.small, LocalContentColor.current.copy(alpha = 0.7f), lines = 1)
            }
        }
    }

    @Composable
    override fun Steps(what: String, at: Int, last: Int, name: String, onChange: (Int) -> Unit) =
        Slider(at.toFloat(), { v -> v.roundToInt().let { if (it != at) onChange(it) } }, Modifier.fillMaxWidth().semantics { contentDescription = what; stateDescription = name }, valueRange = 0f..last.toFloat(), steps = last - 1)

    @Composable
    override fun WordButton(text: String, modifier: Modifier, onClick: () -> Unit) = TextButton(onClick, modifier.heightIn(min = 48.dp), shape = CircleShape) { Text(text, Tramio.type.strong, LocalContentColor.current, lines = 2) }

    @Composable
    override fun OutLink(text: String, icon: ImageVector, onClick: () -> Unit) = FilledTonalButton(onClick, Modifier.heightIn(min = 44.dp), shape = CircleShape) {
        Text(text, Tramio.type.label, LocalContentColor.current, lines = 1)
        Spacer(Modifier.width(8.dp))
        Icon(icon, LocalContentColor.current, 18.dp)
    }

    @Composable
    override fun <T> Switch(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = SingleChoiceSegmentedButtonRow {
        options.forEachIndexed { i, (option, name) ->
            SegmentedButton(option == chosen, { onChoose(option) }, SegmentedButtonDefaults.itemShape(i, options.size), icon = {}) {
                // The row is as wide as its texts ask for, and by itself a text asks only for its longest word.
                Text(name, Tramio.type.label, LocalContentColor.current, Modifier.width(IntrinsicSize.Max), lines = 1)
            }
        }
    }
}
