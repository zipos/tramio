@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package app.tramio.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.ripple
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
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
import app.tramio.core.story.Photo
import app.tramio.core.story.Story
import app.tramio.res.Res
import app.tramio.res.flex_medium
import app.tramio.res.flex_regular
import app.tramio.res.flex_round_bold
import app.tramio.res.flex_round_semibold
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.Font

/**
 * Android's way: Material 3 Expressive. [colours] is where the scheme comes from, on most phones the
 * rider's wallpaper. Only the colours of the lines stay the city's own,
 * whatever the wallpaper.
 */
class MaterialLook(private val colours: @Composable (dark: Boolean) -> ColorScheme) : Look {
    override val icons get() = MaterialSymbols
    /** The spatial spring of the expressive motion scheme. */
    override fun <T> spring() = spring<T>(dampingRatio = 0.8f, stiffness = 380f)
    override val sheetShape: Shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    override val heroCorner = 28.dp
    override val floating: Shape = RoundedCornerShape(28.dp)
    override val floatingLift = 3.dp
    override val cardGap = 2.dp
    override val thumb: Shape = RoundedCornerShape(14.dp)
    override fun badge(size: BadgeSize): Shape = RoundedCornerShape(when (size) { BadgeSize.LARGE -> 16.dp; BadgeSize.NORMAL -> 11.dp; BadgeSize.SMALL -> 8.dp })
    @Composable override fun pin(current: Boolean): Shape = if (current) MaterialShapes.Cookie9Sided.toShape() else CircleShape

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
            large = style(round, FontWeight.Bold, 38, 44, -0.4),
            title = style(round, FontWeight.Bold, 28, 34, -0.2),
            heading = style(round, FontWeight.Bold, 22, 28),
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
            me = if (dark) Color(0xFF7FB8FF) else Color(0xFF0B66E0), tag = s.surfaceBright, onTag = s.onSurface,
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
        MaterialExpressiveTheme(s, MotionScheme.expressive(), typography = typography) { Furnish(palette, type, content) }
    }

    @Composable
    override fun pressed(modifier: Modifier, onClick: () -> Unit) =
        modifier.clickable(remember { MutableInteractionSource() }, ripple(), role = Role.Button, onClick = onClick)

    /** Google's clickable surfaces do not say to a screen reader what they are. */
    private fun Modifier.button() = semantics { role = Role.Button }

    /** Rounder at rest and squarer under the finger, or the other way round: how every button answers here. */
    @Composable
    private fun morph(source: InteractionSource, rest: Dp, down: Dp): RoundedCornerShape {
        val pressed by source.collectIsPressedAsState()
        val corner by animateDpAsState(if (pressed) down else rest, MaterialTheme.motionScheme.fastSpatialSpec())
        return RoundedCornerShape(corner.coerceAtLeast(0.dp))
    }

    @Composable
    override fun Handle(modifier: Modifier) = Box(modifier.padding(top = 9.dp).size(36.dp, 4.dp).background(Tramio.colors.soft.copy(alpha = 0.5f), CircleShape))

    @Composable
    override fun MainButton(text: String, purpose: Purpose, service: Service?, icon: ImageVector?, modifier: Modifier, onClick: () -> Unit) {
        val haptics = LocalHapticFeedback.current
        val click = { haptics.performHapticFeedback(HapticFeedbackType.Confirm); onClick() }
        // The one thing to do gets the large size, unless large words need the room.
        val large = purpose == Purpose.GO && LocalDensity.current.fontScale <= 1.3f
        val height = if (large) 80.dp else ButtonDefaults.MediumContainerHeight
        val inside: @Composable () -> Unit = {
            if (icon != null) { Icon(icon, LocalContentColor.current, if (large) 32.dp else 24.dp); Spacer(Modifier.width(if (large) 10.dp else 8.dp)) }
            Text(text, if (large) Tramio.type.heading else Tramio.type.strong, LocalContentColor.current, lines = 1)
        }
        val shapes = ButtonDefaults.shapes(CircleShape, RoundedCornerShape(if (large) 24.dp else 16.dp))
        if (purpose == Purpose.ASIDE) FilledTonalButton(click, shapes, modifier.heightIn(min = height)) { inside() }
        else Button(click, shapes, modifier.heightIn(min = height)) { inside() }
    }

    @Composable
    override fun Choices(ride: String, onRide: () -> Unit, rehearse: String?, onRehearse: () -> Unit, service: Service, modifier: Modifier) {
        val sources = remember { List(2) { MutableInteractionSource() } }
        val words = Tramio.type.strong.copy(textAlign = TextAlign.Center)
        ButtonGroup({}, modifier.fillMaxWidth()) {
            customItem({
                Button(onRide, Modifier.weight(1f).animateWidth(sources[0]).heightIn(min = 56.dp), shape = morph(sources[0], 28.dp, 14.dp), contentPadding = PaddingValues(8.dp), interactionSource = sources[0]) { Text(ride, words, LocalContentColor.current, lines = 2) }
            }, {})
            if (rehearse != null) customItem({
                FilledTonalButton(onRehearse, Modifier.weight(1f).animateWidth(sources[1]).heightIn(min = 56.dp), shape = morph(sources[1], 28.dp, 14.dp), contentPadding = PaddingValues(8.dp), interactionSource = sources[1]) { Text(rehearse, words, LocalContentColor.current, lines = 2) }
            }, {})
        }
    }

    @Composable
    override fun MapButton(icon: ImageVector, label: String, accent: Boolean, onClick: () -> Unit) {
        val s = MaterialTheme.colorScheme
        val source = remember { MutableInteractionSource() }
        val shape = morph(source, 24.dp, 14.dp)
        Surface(
            onClick, Modifier.semantics { contentDescription = label; role = Role.Button }, shape = shape, color = if (accent) s.primaryContainer else s.surfaceContainerHigh,
            contentColor = if (accent) s.onPrimaryContainer else s.onSurfaceVariant, shadowElevation = 3.dp, interactionSource = source,
        ) { Box(Modifier.size(48.dp), Alignment.Center) { Icon(icon, LocalContentColor.current, 24.dp) } }
    }

    @Composable
    override fun Player(held: Boolean, speaking: Boolean, service: Service, modifier: Modifier, onBack: () -> Unit, onToggle: () -> Unit, onSkip: () -> Unit) {
        val sources = remember { List(3) { MutableInteractionSource() } }
        val t = Tramio.text
        // The pressed one grows and its neighbours make room.
        ButtonGroup({}, modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            customItem({
                FilledTonalIconButton(onBack, Modifier.weight(1f).animateWidth(sources[0]).height(72.dp).semantics { contentDescription = t.back }, speaking, morph(sources[0], 36.dp, 16.dp), interactionSource = sources[0]) {
                    Icon(icons.back, LocalContentColor.current, 28.dp)
                }
            }, {})
            customItem({
                // A square while there is something to hear, a circle when it waits: seen before it is read.
                FilledIconButton(onToggle, Modifier.weight(1.7f).animateWidth(sources[1]).height(72.dp).semantics { contentDescription = if (held) t.resume else t.pause }, shape = morph(sources[1], if (held) 36.dp else 24.dp, 14.dp), interactionSource = sources[1]) {
                    Icon(if (held) icons.play else icons.pause, LocalContentColor.current, 36.dp)
                }
            }, {})
            customItem({
                FilledTonalIconButton(onSkip, Modifier.weight(1f).animateWidth(sources[2]).height(72.dp).semantics { contentDescription = t.nextStory }, shape = morph(sources[2], 36.dp, 16.dp), interactionSource = sources[2]) {
                    Icon(icons.skip, LocalContentColor.current, 28.dp)
                }
            }, {})
        }
    }

    @Composable
    override fun SmallToggle(held: Boolean, service: Service, onToggle: () -> Unit) {
        val source = remember { MutableInteractionSource() }
        val label = if (held) Tramio.text.resume else Tramio.text.pause
        FilledIconButton(onToggle, Modifier.size(52.dp).semantics { contentDescription = label }, shape = morph(source, if (held) 26.dp else 18.dp, 12.dp), interactionSource = source) {
            Icon(if (held) icons.play else icons.pause, LocalContentColor.current, 26.dp)
        }
    }

    /** A wave while the story is being told, a straight line while it waits. */
    @Composable
    override fun Track(told: Float, moving: Boolean, service: Service, modifier: Modifier) =
        LinearWavyProgressIndicator({ told }, modifier, amplitude = { if (moving && it in 0.03f..0.97f) 1f else 0f })

    @Composable
    override fun Searching(on: Boolean) {
        val s = MaterialTheme.colorScheme
        if (on) ContainedLoadingIndicator(Modifier.size(60.dp))
        else Box(Modifier.size(60.dp).background(s.errorContainer, MaterialShapes.Cookie9Sided.toShape()), Alignment.Center) { Icon(icons.pin, s.onErrorContainer, 28.dp) }
    }

    @Composable
    private fun Chip(onClick: () -> Unit, height: Dp, start: Dp, end: Dp, content: @Composable () -> Unit) {
        val source = remember { MutableInteractionSource() }
        val s = MaterialTheme.colorScheme
        Surface(onClick, Modifier.button(), shape = morph(source, height / 2, 10.dp), color = s.secondaryContainer, contentColor = s.onSecondaryContainer, interactionSource = source) {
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
    override fun Photos(photos: List<Photo?>, service: Service, size: Dp) = BoxWithConstraints {
        val shapes = listOf(MaterialShapes.Cookie9Sided, MaterialShapes.Clover4Leaf, MaterialShapes.Sunny, MaterialShapes.Cookie4Sided, MaterialShapes.Cookie12Sided)
        // On a narrow phone the words beside them need the room of the fourth.
        val some = if (maxWidth < 350.dp * LocalDensity.current.fontScale) photos.take(3) else photos
        Row(horizontalArrangement = Arrangement.spacedBy((-9).dp)) {
            some.forEachIndexed { i, photo ->
                val shape = shapes[i % shapes.size].toShape()
                Box(Modifier.background(Tramio.colors.sheet, shape).padding(2.5.dp)) { Picture(photo, Tramio.colors.of(service).ink, Modifier.size(size + 4.dp).clip(shape)) }
            }
        }
    }

    @Composable
    override fun MinutesLeft(minutes: Int) {
        val s = MaterialTheme.colorScheme
        Column(Modifier.size(58.dp).background(s.tertiaryContainer, MaterialShapes.Cookie9Sided.toShape()), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("$minutes", Tramio.type.heading.copy(lineHeight = 22.sp), s.onTertiaryContainer, lines = 1)
            Text("min", Tramio.type.small.copy(lineHeight = 12.sp), s.onTertiaryContainer, lines = 1)
        }
    }

    @Composable
    override fun Page(title: String, top: Dp, back: (() -> Unit)?, onClose: () -> Unit, content: @Composable () -> Unit) {
        val page = Tramio.colors.page
        val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
        Column(Modifier.fillMaxSize().background(page).nestedScroll(scroll.nestedScrollConnection)) {
            LargeFlexibleTopAppBar(
                { androidx.compose.material3.Text(title, Modifier.padding(start = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = fitting(LocalTextStyle.current)) },
                navigationIcon = {
                    val label = Tramio.text.goBack
                    val source = remember { MutableInteractionSource() }
                    FilledTonalIconButton(back ?: onClose, Modifier.padding(horizontal = 8.dp).semantics { contentDescription = label }, shape = morph(source, 20.dp, 12.dp), interactionSource = source) { Icon(icons.left, LocalContentColor.current, 24.dp) }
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
        val source = remember { MutableInteractionSource() }
        Surface(
            onClick, Modifier.fillMaxWidth().button(), shape = morph(source, if (stories) 26.dp else 14.dp, if (stories) 12.dp else 26.dp),
            color = if (!stories) c.card else if (c.dark) c.of(service).ink.copy(alpha = 0.2f).compositeOver(c.page) else c.of(service).ink.copy(alpha = 0.16f).compositeOver(c.card), contentColor = c.of(service).ink, interactionSource = source,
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
    override fun Toggle(icon: ImageVector, name: String, count: Int, on: Boolean, onChange: (Boolean) -> Unit) = ToggleButton(
        on, onChange, icon = { Icon(icon, LocalContentColor.current, 20.dp) },
    ) {
        Text(name, Tramio.type.label, LocalContentColor.current, Modifier.weight(1f, fill = false), lines = 2)
        Text("  $count", Tramio.type.small, LocalContentColor.current.copy(alpha = 0.7f), lines = 1)
    }

    @Composable
    override fun Steps(what: String, at: Int, last: Int, name: String, onChange: (Int) -> Unit) =
        Slider(at.toFloat(), { v -> v.roundToInt().let { if (it != at) onChange(it) } }, Modifier.fillMaxWidth().semantics { contentDescription = what; stateDescription = name }, valueRange = 0f..last.toFloat(), steps = last - 1)

    @Composable
    override fun OutLink(text: String, icon: ImageVector, onClick: () -> Unit) = FilledTonalButton(onClick, ButtonDefaults.shapes(), Modifier.heightIn(min = 44.dp)) {
        Text(text, Tramio.type.label, LocalContentColor.current, lines = 1)
        Spacer(Modifier.width(8.dp))
        Icon(icon, LocalContentColor.current, 18.dp)
    }

    @Composable
    override fun <T> Switch(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, (option, name) ->
            ToggleButton(
                option == chosen, { onChoose(option) }, Modifier.semantics { role = Role.RadioButton },
                shapes = when (i) { 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes(); options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes(); else -> ButtonGroupDefaults.connectedMiddleButtonShapes() },
            ) { Text(name, Tramio.type.label, LocalContentColor.current, lines = 1) }
        }
    }

    @Composable
    override fun StoryRow(story: Story, name: String, detail: String?, end: RowEnd, says: String?, also: Also?, service: Service, place: Place, onClick: (() -> Unit)?) {
        val inside: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().padding(10.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Thumb(story, Tramio.colors.of(service).ink)
                Column(Modifier.weight(1f)) {
                    Text(name, Tramio.type.strong, lines = if (detail == null) 2 else 1)
                    if (detail != null) Text(detail, Tramio.type.label, Tramio.colors.soft, lines = 1)
                }
                if (also != null) IconButton(also.onClick, Modifier.semantics { contentDescription = also.says }) { Icon(also.icon, Tramio.colors.soft, 24.dp) }
                val icon = when (end) { RowEnd.PLAY -> icons.play; RowEnd.READ -> icons.out; RowEnd.DONE -> icons.check }
                Icon(icon, if (end == RowEnd.DONE) MaterialTheme.colorScheme.primary else Tramio.colors.soft, 24.dp, Modifier.padding(end = 6.dp), says)
            }
        }
        val outside = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 2.dp)
        val color = MaterialTheme.colorScheme.surfaceContainerHigh
        if (onClick != null) Surface(onClick, outside.button(), shape = among(place), color = color) { inside() } else Surface(outside, among(place), color) { inside() }
    }
}
