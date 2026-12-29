package app.tramio.ui

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
import app.tramio.res.display_bold
import app.tramio.res.display_semibold
import app.tramio.res.inter_medium
import app.tramio.res.inter_regular
import app.tramio.res.inter_semibold
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.Font

private val Light = Palette(
    dark = false,
    sheet = Color(0xFFFCFCFD), page = Color(0xFFFCFCFD), card = Color(0xFFF0F0F4), fill = Color(0xFFF0F0F4),
    ink = Color(0xFF101014), soft = Color(0xFF66666F), faint = Color(0xFFA0A0AA),
    me = Color(0xFF0A7AFF), tag = Color(0xCC101014), onTag = Color.White,
)

private val Dark = Palette(
    dark = true,
    sheet = Color(0xFF1B1C20), page = Color(0xFF1B1C20), card = Color(0xFF2A2B31), fill = Color(0xFF2A2B31),
    ink = Color(0xFFF5F5F7), soft = Color(0xFFA3A3AD), faint = Color(0xFF6D6D77),
    me = Color(0xFF3B95FF), tag = Color(0xCC101014), onTag = Color.White,
)

/** An iPhone's way: calm surfaces, corners that flow, things that shrink a little under the finger. */
object AppleLook : Look {
    override val icons get() = Phosphor
    override fun <T> spring() = spring<T>(dampingRatio = 0.86f, stiffness = 380f)
    override val sheetShape: Shape = Smooth(34.dp, 0.dp)
    override val heroCorner = 24.dp
    override val floating: Shape = Smooth(24.dp)
    override val floatingLift = 18.dp
    override val cardGap = 14.dp
    override val thumb: Shape = Smooth(13.dp)
    override fun badge(size: BadgeSize): Shape = Smooth(when (size) { BadgeSize.LARGE -> 15.dp; BadgeSize.NORMAL -> 10.dp; BadgeSize.SMALL -> 7.dp })
    @Composable override fun pin(current: Boolean): Shape = CircleShape

    @Composable
    override fun Theme(dark: Boolean, content: @Composable () -> Unit) {
        val text = FontFamily(Font(Res.font.inter_regular, FontWeight.Normal), Font(Res.font.inter_medium, FontWeight.Medium), Font(Res.font.inter_semibold, FontWeight.SemiBold))
        val display = FontFamily(Font(Res.font.display_semibold, FontWeight.SemiBold), Font(Res.font.display_bold, FontWeight.Bold))
        fun style(family: FontFamily, weight: FontWeight, size: Int, line: Int, tracking: Double) = TextStyle(
            fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking.sp,
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
        val type = Type(
            large = style(display, FontWeight.Bold, 34, 40, -0.6),
            title = style(display, FontWeight.Bold, 26, 31, -0.4),
            heading = style(display, FontWeight.SemiBold, 20, 25, -0.2),
            strong = style(text, FontWeight.SemiBold, 16, 22, -0.2),
            body = style(text, FontWeight.Normal, 16, 24, -0.15),
            reading = style(text, FontWeight.Normal, 18, 28, -0.2),
            label = style(text, FontWeight.Medium, 14, 19, -0.05),
            small = style(text, FontWeight.Medium, 12, 16, 0.0),
        )
        Furnish(if (dark) Dark else Light, type, content)
    }

    /** Shrinks a little under the finger, which says "pressed" better than a grey flash. */
    @Composable
    override fun pressed(modifier: Modifier, onClick: () -> Unit): Modifier {
        val source = remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring())
        return Modifier.scale(scale).alpha(if (pressed) 0.85f else 1f).then(modifier).clickable(source, null, role = Role.Button, onClick = onClick)
    }

    @Composable
    override fun Handle(modifier: Modifier) = Box(modifier.padding(top = 7.dp).size(38.dp, 5.dp).background(Tramio.colors.ink.copy(alpha = 0.16f), Smooth(3.dp)))

    @Composable
    private fun Big(text: String, color: Color, onColor: Color, icon: ImageVector?, modifier: Modifier, onClick: () -> Unit) {
        val haptics = LocalHapticFeedback.current
        Row(
            modifier.press { haptics.performHapticFeedback(HapticFeedbackType.Confirm); onClick() }.background(color, Smooth(18.dp)).heightIn(min = 56.dp).padding(horizontal = 20.dp),
            Arrangement.spacedBy(9.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, onColor, 18.dp)
            Text(text, Tramio.type.strong.copy(textAlign = TextAlign.Center), onColor, lines = 2)
        }
    }

    @Composable
    override fun MainButton(text: String, purpose: Purpose, service: Service?, icon: ImageVector?, modifier: Modifier, onClick: () -> Unit) {
        val c = Tramio.colors
        when (purpose) {
            Purpose.GO -> c.of(service ?: Service.REGULAR).let { Big(text, it.sign, it.on, icon, modifier, onClick) }
            Purpose.ALLOW -> Big(text, c.me, Color.White, icon, modifier, onClick)
            Purpose.DONE -> Big(text, c.ink, c.sheet, icon, modifier, onClick)
            Purpose.ASIDE -> Big(text, c.fill, c.ink, icon, modifier, onClick)
        }
    }

    @Composable
    override fun Choices(ride: String, onRide: () -> Unit, rehearse: String?, onRehearse: () -> Unit, service: Service, modifier: Modifier) = Row(modifier, Arrangement.spacedBy(10.dp)) {
        val c = Tramio.colors
        Big(ride, c.of(service).sign, c.of(service).on, null, Modifier.weight(1f), onRide)
        if (rehearse != null) Big(rehearse, c.sheet, c.ink, null, Modifier.weight(1f), onRehearse)
    }

    @Composable
    private fun Round(icon: ImageVector, label: String, size: Dp, color: Color, tint: Color, raised: Boolean = false, onClick: () -> Unit) = Box(
        Modifier.press(label, onClick = onClick)
            .then(if (raised) Modifier.shadow(10.dp, CircleShape, ambientColor = Color(0x22000000), spotColor = Color(0x33000000)) else Modifier)
            .background(color, CircleShape).size(size),
        Alignment.Center,
    ) { Icon(icon, tint, size * 0.45f) }

    @Composable
    override fun MapButton(icon: ImageVector, label: String, accent: Boolean, onClick: () -> Unit) =
        Round(icon, label, 44.dp, Tramio.colors.sheet, if (accent) Tramio.colors.me else Tramio.colors.ink, raised = true, onClick)

    @Composable
    override fun Player(held: Boolean, speaking: Boolean, service: Service, modifier: Modifier, onBack: () -> Unit, onToggle: () -> Unit, onSkip: () -> Unit) =
        Row(modifier.fillMaxWidth(), Arrangement.spacedBy(26.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            val t = Tramio.text
            val c = Tramio.colors
            Round(icons.back, t.back, 50.dp, c.fill, if (speaking) c.ink else c.faint) { if (speaking) onBack() }
            Round(if (held) icons.play else icons.pause, if (held) t.resume else t.pause, 70.dp, c.of(service).sign, c.of(service).on, onClick = onToggle)
            Round(icons.skip, t.nextStory, 50.dp, c.fill, c.ink, onClick = onSkip)
        }

    @Composable
    override fun SmallToggle(held: Boolean, service: Service, onToggle: () -> Unit) =
        Round(if (held) icons.play else icons.pause, if (held) Tramio.text.resume else Tramio.text.pause, 46.dp, Tramio.colors.fill, Tramio.colors.ink, onClick = onToggle)

    @Composable
    override fun Track(told: Float, moving: Boolean, service: Service, modifier: Modifier) = Box(modifier.height(6.dp).clip(CircleShape).background(Tramio.colors.fill)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(told).background(Tramio.colors.of(service).ink, CircleShape))
    }

    /** Rings that go out and come back with nothing: looking, without a spinner. */
    @Composable
    override fun Searching(on: Boolean) {
        val c = Tramio.colors.me
        val phase by rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearOutSlowInEasing)))
        Box(Modifier.size(52.dp), Alignment.Center) {
            if (on) Canvas(Modifier.fillMaxSize()) {
                for (i in 0..1) {
                    val p = (phase + i * 0.5f) % 1f
                    drawCircle(c.copy(alpha = 0.32f * (1 - p)), size.minDimension / 2 * (0.3f + 0.7f * p))
                }
            }
            Canvas(Modifier.size(17.dp)) { drawCircle(Color.White); drawCircle(if (on) c else Color(0xFFB0B0B8), size.minDimension / 2 * 0.76f) }
        }
    }

    @Composable
    override fun LineChip(line: String, service: Service, headsign: String, small: Boolean, onClick: () -> Unit) =
        Pill(Modifier.press(onClick = onClick), padding = if (small) PaddingValues(5.dp, 5.dp, 12.dp, 5.dp) else PaddingValues(6.dp, 6.dp, 13.dp, 6.dp)) {
            Badge(line, service, size = if (small) BadgeSize.SMALL else BadgeSize.NORMAL)
            Text(headsign, Tramio.type.label, lines = 1)
        }

    @Composable
    override fun TextChip(text: String, onClick: () -> Unit) = Pill(Modifier.press(onClick = onClick)) { Text(text, Tramio.type.label) }

    @Composable
    override fun Photos(photos: List<Photo?>, service: Service, size: Dp) = Row(horizontalArrangement = Arrangement.spacedBy((-14).dp)) {
        photos.forEachIndexed { i, photo ->
            Box(Modifier.rotate(if (i % 2 == 0) -3f else 3f).shadow(6.dp, Smooth(15.dp)).clip(Smooth(15.dp))) { Picture(photo, Tramio.colors.of(service).ink, Modifier.size(size).clip(Tramio.look.thumb)) }
        }
    }

    @Composable
    override fun MinutesLeft(minutes: Int) = Column(Modifier.padding(end = 6.dp), horizontalAlignment = Alignment.End) {
        Text("$minutes", Tramio.type.heading, lines = 1)
        Text("min", Tramio.type.small, Tramio.colors.soft)
    }

    @Composable
    override fun Page(title: String, top: Dp, back: (() -> Unit)?, onClose: () -> Unit, content: @Composable () -> Unit) = Column(Modifier.fillMaxSize().background(Tramio.colors.page)) {
        val c = Tramio.colors
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = top + 14.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (back != null) Round(icons.left, Tramio.text.goBack, 40.dp, c.fill, c.ink, onClick = back)
            BasicText(title, Modifier.weight(1f), Tramio.type.title.copy(color = c.ink), maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = fitting(Tramio.type.title))
            Round(icons.close, Tramio.text.done, 40.dp, c.fill, c.ink, onClick = onClose)
        }
        content()
    }

    @Composable
    override fun SearchField(label: String, query: String, onChange: (String) -> Unit) = Row(
        Modifier.fillMaxWidth().background(Tramio.colors.fill, Smooth(15.dp)).heightIn(min = 48.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        Icon(icons.search, Tramio.colors.soft, 18.dp)
        Box(Modifier.weight(1f)) {
            // The words lie under the field, so the field itself has to say what it is for.
            if (query.isEmpty()) Text(label, color = Tramio.colors.soft, modifier = Modifier.clearAndSetSemantics {})
            @Suppress("DEPRECATION")
            BasicTextField(
                query, onChange, Modifier.fillMaxWidth().semantics { contentDescription = label },
                textStyle = Tramio.type.body.copy(color = Tramio.colors.ink), singleLine = true, cursorBrush = SolidColor(Tramio.colors.me), keyboardOptions = LineKeyboard,
            )
        }
    }

    @Composable
    override fun LineTile(line: String, service: Service, stories: Boolean, onClick: () -> Unit) {
        val c = Tramio.colors
        Box(Modifier.press(onClick = onClick).background(if (stories) c.of(service).ink.copy(alpha = if (c.dark) 0.22f else 0.1f) else c.fill, Smooth(14.dp)).heightIn(min = 50.dp).fillMaxWidth(), Alignment.Center) {
            Text(line, Tramio.type.strong, c.of(service).ink, lines = 1)
        }
    }

    @Composable
    override fun Card(place: Place, content: @Composable ColumnScope.() -> Unit) =
        Column(Modifier.fillMaxWidth().background(Tramio.colors.card, Smooth(24.dp)).padding(18.dp), content = content)

    @Composable
    override fun Door(title: String, detail: String?, place: Place, onClick: () -> Unit) = Row(
        Modifier.press(onClick = onClick).fillMaxWidth().background(Tramio.colors.card, Smooth(24.dp)).padding(18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, Tramio.type.strong)
            if (detail != null) Text(detail, Tramio.type.label, Tramio.colors.soft, Modifier.padding(top = 2.dp))
        }
        Icon(icons.next, Tramio.colors.faint, 16.dp)
    }

    @Composable
    override fun Toggle(icon: ImageVector, name: String, count: Int, on: Boolean, onChange: (Boolean) -> Unit) {
        val c = Tramio.colors
        val ink = if (on) c.sheet else c.ink
        Row(
            Modifier.semantics { role = Role.Checkbox; toggleableState = ToggleableState(on) }.press { onChange(!on) }.background(if (on) c.ink else c.sheet, CircleShape).heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 6.dp),
            Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
        ) {
            Icon(icon, ink, 16.dp)
            Text(name, Tramio.type.label, ink, Modifier.weight(1f, fill = false), lines = 2)
            Text("$count", Tramio.type.small, ink.copy(alpha = 0.6f), lines = 1)
        }
    }

    @Composable
    override fun Steps(what: String, at: Int, last: Int, name: String, onChange: (Int) -> Unit) {
        val c = Tramio.colors
        val where by animateFloatAsState(at.toFloat() / last, spring())
        val now by rememberUpdatedState(onChange)
        val old by rememberUpdatedState(at)
        fun PointerInputScope.set(x: Float) {
            val inset = 14.dp.toPx()
            val step = ((x - inset) / (size.width - 2 * inset) * last).roundToInt().coerceIn(0, last)
            if (step != old) now(step)
        }
        BoxWithConstraints(
            Modifier.fillMaxWidth().height(44.dp).semantics {
                contentDescription = what
                stateDescription = name
                progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..last.toFloat(), last - 1)
                setProgress { now(it.roundToInt().coerceIn(0, last)); true }
            // Only a tap or a sideways pull: a finger that scrolls the page may begin here too.
            }.pointerInput(last) { detectTapGestures { set(it.x) } }.pointerInput(last) { detectHorizontalDragGestures { change, _ -> set(change.position.x) } },
            Alignment.CenterStart,
        ) {
            val room = maxWidth - 28.dp
            Box(Modifier.padding(horizontal = 11.dp).fillMaxWidth().height(6.dp).background(c.ink.copy(alpha = 0.12f), CircleShape))
            Box(Modifier.padding(start = 11.dp).size(room * where + 6.dp, 6.dp).background(c.ink, CircleShape))
            for (i in 0..last) Box(Modifier.offset(12.dp + room * i / last).size(4.dp).background(if (i <= at) c.sheet else c.faint, CircleShape))
            Box(Modifier.offset(room * where).shadow(5.dp, CircleShape).size(28.dp).background(Color.White, CircleShape))
        }
    }

    @Composable
    override fun OutLink(text: String, icon: ImageVector, onClick: () -> Unit) = Pill(Modifier.press(onClick = onClick), padding = PaddingValues(horizontal = 15.dp, vertical = 11.dp)) {
        Text(text, Tramio.type.label, lines = 1)
        Icon(icon, Tramio.colors.soft, if (icon === icons.out) 13.dp else 17.dp)
    }

    @Composable
    override fun <T> Switch(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) = Row(Modifier.background(Tramio.colors.sheet, Smooth(13.dp)).padding(3.dp)) {
        for ((option, name) in options) {
            val on = option == chosen
            Text(name, Tramio.type.label, if (on) Tramio.colors.sheet else Tramio.colors.ink, Modifier.semantics { selected = on; role = Role.RadioButton }.press { onChoose(option) }.background(if (on) Tramio.colors.ink else Color.Transparent, Smooth(10.dp)).padding(horizontal = 14.dp, vertical = 9.dp))
        }
    }

    @Composable
    override fun StoryRow(story: Story, name: String, detail: String?, end: RowEnd, says: String?, also: Also?, service: Service, place: Place, onClick: (() -> Unit)?) = Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.press(onClick = onClick) else Modifier).padding(horizontal = 20.dp, vertical = 7.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        Thumb(story, Tramio.colors.of(service).ink)
        Column(Modifier.weight(1f)) {
            Text(name, Tramio.type.strong, lines = if (detail == null) 2 else 1)
            if (detail != null) Text(detail, Tramio.type.label, Tramio.colors.soft, lines = 1)
        }
        if (also != null) Box(Modifier.press(also.says, also.onClick).size(44.dp), Alignment.Center) { Icon(also.icon, Tramio.colors.soft, 20.dp) }
        when (end) {
            RowEnd.PLAY -> Icon(icons.play, Tramio.colors.faint, 16.dp)
            RowEnd.READ -> Icon(icons.out, Tramio.colors.faint, 16.dp, says = says)
            RowEnd.DONE -> Icon(icons.check, Tramio.colors.of(service).ink, 16.dp)
        }
    }
}

internal val LineKeyboard = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search)
