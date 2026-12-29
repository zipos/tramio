package app.tramio.ui

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import app.tramio.core.network.Service
import app.tramio.core.story.Photo
import app.tramio.core.story.Story

/** What a big button is for. What that looks like is the look's business. */
enum class Purpose {
    /** The one thing to do here: start the ride. */
    GO,
    /** Let the app do its work. */
    ALLOW,
    /** Read and finished. */
    DONE,
    /** Possible, but not the point. */
    ASIDE,
}

/** What a row leads to when pressed: the story at once, an article about it, or nothing more. */
enum class RowEnd { PLAY, READ, DONE }

/** A second thing a row leads to, behind a pictogram of its own. [says] is for those who cannot see it. */
class Also(val icon: ImageVector, val says: String, val onClick: () -> Unit)

/** Where a row stands among those that belong together. */
data class Place(val index: Int, val count: Int) {
    val first get() = index == 0
    val last get() = index == count - 1
}

/**
 * How the app looks, moves and answers a finger. The screens, their order and their words are the
 * same everywhere; this is the part that has to feel at home on the phone: [AppleLook] on an iPhone,
 * [MaterialLook] on Android.
 */
@Stable
interface Look {
    val icons: IconSet
    /** For everything that moves across the screen. */
    fun <T> spring(): FiniteAnimationSpec<T>

    val sheetShape: Shape
    val heroCorner: Dp
    /** Things floating over the map, and how high above it. */
    val floating: Shape
    val floatingLift: Dp
    /** Between cards that belong together. */
    val cardGap: Dp

    /** Hands out [Palette] and [Type], and whatever the parts below need. */
    @Composable fun Theme(dark: Boolean, content: @Composable () -> Unit)

    /** What a press on something without a button's body looks like. */
    @Composable fun pressed(modifier: Modifier, onClick: () -> Unit): Modifier
    @Composable fun Handle(modifier: Modifier)

    @Composable fun MainButton(text: String, purpose: Purpose, service: Service?, icon: ImageVector?, modifier: Modifier, onClick: () -> Unit)
    /** Ride now, or only try it out. */
    @Composable fun Choices(ride: String, onRide: () -> Unit, rehearse: String?, onRehearse: () -> Unit, service: Service, modifier: Modifier)
    @Composable fun MapButton(icon: ImageVector, label: String, accent: Boolean, onClick: () -> Unit)
    /** Ten seconds back, hold or go on, and the next story. */
    @Composable fun Player(held: Boolean, speaking: Boolean, service: Service, modifier: Modifier, onBack: () -> Unit, onToggle: () -> Unit, onSkip: () -> Unit)
    /** The same button in the low sheet. */
    @Composable fun SmallToggle(held: Boolean, service: Service, onToggle: () -> Unit)
    /** How much of the story has been told. */
    @Composable fun Track(told: Float, moving: Boolean, service: Service, modifier: Modifier)

    /** Still looking for the line, or unable to. */
    @Composable fun Searching(on: Boolean)
    /** Another line it could be: number and destination. */
    @Composable fun LineChip(line: String, service: Service, headsign: String, small: Boolean, onClick: () -> Unit)
    @Composable fun TextChip(text: String, onClick: () -> Unit)
    /** A taste of what there is to hear. */
    @Composable fun Photos(photos: List<Photo?>, service: Service, size: Dp)
    val thumb: Shape
    fun badge(size: BadgeSize): Shape
    @Composable fun pin(current: Boolean): Shape
    /** Minutes left, in the banner. */
    @Composable fun MinutesLeft(minutes: Int)

    /** A whole screen over the map. [back] is one step back inside it, [onClose] leaves it. */
    @Composable fun Page(title: String, top: Dp, back: (() -> Unit)?, onClose: () -> Unit, content: @Composable () -> Unit)
    @Composable fun SearchField(label: String, query: String, onChange: (String) -> Unit)
    @Composable fun LineTile(line: String, service: Service, stories: Boolean, onClick: () -> Unit)
    @Composable fun Card(place: Place, content: @Composable ColumnScope.() -> Unit)
    /** Leads to a page further in. */
    @Composable fun Door(title: String, detail: String?, place: Place, onClick: () -> Unit)
    /** Something to have or not to have. */
    @Composable fun Toggle(icon: ImageVector, name: String, count: Int, on: Boolean, onChange: (Boolean) -> Unit)
    /** A slider for [what] that rests only at whole steps, from 0 to [last]. [name] says where it stands. */
    @Composable fun Steps(what: String, at: Int, last: Int, name: String, onChange: (Int) -> Unit)
    /** Goes on somewhere outside the app, to read or to watch. */
    @Composable fun OutLink(text: String, icon: ImageVector, onClick: () -> Unit)
    @Composable fun <T> Switch(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit)
    /** A place in a list, told or still to come. [says]: what a press does, for those who cannot see [end]. */
    @Composable fun StoryRow(story: Story, name: String, detail: String?, end: RowEnd, says: String?, also: Also?, service: Service, place: Place, onClick: (() -> Unit)?)
}
