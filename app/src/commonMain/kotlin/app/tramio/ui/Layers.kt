package app.tramio.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tramio.core.geo.Point
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Service
import app.tramio.core.network.Station
import app.tramio.core.story.Story
import app.tramio.model.AppModel
import app.tramio.model.Stage
import kotlinx.coroutines.CoroutineScope

/** A whole screen over the map. */
sealed interface Page {
    /** All lines, or at once the directions of one [line]. */
    data class Lines(val line: Pair<String, Service>? = null) : Page
    data object Settings : Page
}

/** What the map is to show. */
sealed interface Wish {
    /** The rider, or whatever the stage is about. */
    data object Rider : Wish
    /** Every place at once. */
    data object City : Wish
    /** One place from close by. */
    data class Near(val at: Point) : Wish
    /** One place, moving the map no more than it takes to see it. */
    data class Seen(val at: Point) : Wish
    /** The way that the vehicle somebody has tapped still has to go. */
    data object Way : Wish
    /** Whatever fingers have left there. */
    data object Fingers : Wish
}

/** What the card over the map is about. */
sealed interface About {
    data class Place(val story: Story) : About
    /** A stop, and where it is on the map: on the line of a route, or in the middle of its posts. */
    data class Halt(val station: Station, val at: Point) : About
}

/**
 * What lies over the map, and how to be rid of it. Two rules hold everywhere: a step back takes away
 * one thing at a time, and none of these steps ends a ride. Pulling a sheet down does the same as a
 * step back, as long as there is a sheet to pull.
 */
@Stable
class Layers(private val model: AppModel, private val scope: CoroutineScope, spring: AnimationSpec<Float>) {
    /** The sheet of the stage: what to ride, the ride, or what it was like. */
    val base = SheetState(spring)
    /** The card of a place or a stop, in front of it. */
    val card = SheetState(spring, Detent.GONE)
    var page by mutableStateOf<Page?>(null)
    /** What the card is about, as long as any of it shows. */
    var about by mutableStateOf<About?>(null); private set
    val place get() = (about as? About.Place)?.story
    /** True until somebody puts the card away. */
    var isOpen by mutableStateOf(false); private set
    var wish by mutableStateOf<Wish>(Wish.Rider); private set
    /** True once the map is not with the rider any more: moved by a finger, or showing the whole city. */
    var away by mutableStateOf(false); private set
    /** The places that the map showed when fingers last left it. Null as long as it is with the rider. */
    private var sight by mutableStateOf<List<Story>?>(null)
    /** Counts how often somebody wanted to see the route in the sheet of the ride. */
    var route by mutableIntStateOf(0); private set
    /** What the map showed before the card, and whether the sheet was out of the way then. */
    private var before: Pair<Wish, Boolean> = Wish.Rider to false

    /** True while somebody looks around on the map, without a ride. A card that shows a place on it leaves the list as it was. */
    val watches get() = (wish == Wish.Fingers || wish == Wish.City) && (model.stage == Stage.LOOKING || model.stage == Stage.WELCOME)

    /** The map has come to rest and shows these. */
    fun sees(places: List<Story>) { if (watches) sight = places }

    /** What the sheet is about while somebody looks around: the places on the map. The rider's own line and a vehicle that was tapped come before that. */
    val free get() = sight.takeIf { away && (model.stage == Stage.LOOKING || model.stage == Stage.WELCOME) && model.eyed == null && model.found == null }

    /** A finger moves the map. It gets all the room there is, and nobody else moves it any more. */
    fun touched() = leaveRider(Wish.Fingers)

    fun city() = leaveRider(Wish.City)

    private fun leaveRider(to: Wish) {
        wish = to
        away = true
        // Whatever is put away from now on leaves the map as it is. The summary of a ride has no lower rest and comes back.
        before = to to (model.stage != Stage.ENDED)
        if (isOpen) aside()
        makeRoom()
    }

    /** Back to the rider, with the sheet as high as it was. A story that is being told goes on. */
    fun home() {
        if (isOpen) aside()
        model.eye(null)
        wish = Wish.Rider
        away = false
        sight = null
        if (isOpen) before = Wish.Rider to false else scope.launchNow { base.rise() }
    }

    /** Opens the card of a place. [listed]: it was picked from a list, so the map has yet to go there. */
    fun open(story: Story, listed: Boolean = false) {
        if (model.stage == Stage.RIDING && model.ride?.speaking?.story?.id == story.id) {
            // It has a sheet already, with all the buttons.
            close()
            scope.launchNow { base.to(Detent.FIT) }
            return
        }
        if (model.listening != null && model.listening != story) model.hush()
        show(About.Place(story), story.at, listed)
    }

    /** Opens the card of a stop, which is at that point of the map. A story that is being told goes on. */
    fun open(station: Station, at: Point, listed: Boolean = false) = show(About.Halt(station, at), at, listed)

    private fun show(what: About, at: Point, listed: Boolean) {
        if (!isOpen) before = wish to base.ducked
        isOpen = true
        about = what
        wish = if (listed) Wish.Near(at) else Wish.Seen(at)
        scope.launchNow { base.duck() }
        scope.launchNow { card.to(Detent.FIT) }
    }

    /** Shows where a vehicle nearby is going, on the map and in the sheet. */
    fun eye(v: Vehicle) {
        model.hush()
        close()
        model.eye(v)
        wish = Wish.Way
        away = true
        sight = null
        raise()
    }

    /** The rider has seen enough of that vehicle. */
    fun blink() {
        model.eye(null)
        if (wish == Wish.Way) home()
    }

    /** Puts the card away. Whoever does that has heard enough. */
    fun close() {
        if (!isOpen) return
        scope.launchNow { card.to(Detent.GONE) }
        left()
    }

    /** The card is on its way out, by [close] or by a finger. What it had pushed aside comes back. */
    fun left() {
        if (!isOpen) return
        if (wish is Wish.Near || wish is Wish.Seen) wish = before.first
        // A story told on the sofa has gone on behind the card of a stop, and gets its row back.
        model.listening?.takeIf { about is About.Halt }?.let { story ->
            about = About.Place(story)
            scope.launchNow { card.to(Detent.MINI) }
            return
        }
        isOpen = false
        model.hush()
        if (!before.second) scope.launchNow { base.rise() }
    }

    /** A finger has caught the card on its way out: then it is still open. */
    fun kept() {
        if (isOpen || about == null) return
        before = wish to base.ducked
        isOpen = true
        if (card.detent == Detent.MINI && model.listening == null) close() else scope.launchNow { base.duck() }
    }

    /** Nothing of the card shows any more, unless another one is on its way up already. */
    fun gone() {
        if (card.detent != Detent.GONE) return
        left()
        if (!isOpen) about = null
    }

    /** A story told without a ride is over. A row that says so is of no use to anybody; an open card may still be read. */
    fun told() { if (isOpen && card.detent == Detent.MINI) close() }

    /** A tap on the map, on nothing in particular: away with whatever lies over it. */
    fun land() { if (isOpen) aside() else if (model.eyed != null) blink() else makeRoom() }

    /** A story that is being told goes on in a row at the bottom. */
    private fun aside() {
        if (model.listening != null && model.listening == place) scope.launchNow { card.to(Detent.MINI) } else close()
    }

    /** The summary of a ride has no lower rest, and the map under it nothing to look for. */
    private fun makeRoom() { if (model.stage != Stage.ENDED) scope.launchNow { base.duck() } }

    /** The story is told now. In a ride it goes on in the sheet of the ride. */
    fun listen(story: Story) {
        model.listen(story)
        if (model.stage != Stage.RIDING) return
        // Its recording is still on the way, or cannot be had, and only the card says so.
        if (model.ride?.speaking?.story?.id != story.id) return
        close()
        scope.launchNow { base.to(Detent.FIT) }
    }

    /** From the low row to the card. */
    fun raise() { scope.launchNow { base.to(Detent.FIT) } }

    fun showRoute() {
        close()
        route++
        scope.launchNow { base.to(Detent.TALL) }
    }

    /** The rider has pulled up the sheet of the ride from under the card. */
    fun raised() { if (isOpen && model.stage == Stage.RIDING && base.standing != Detent.MINI) close() }

    /** Another stage has begun. The map goes where it wants it; a sheet that the rider had put down stays down. */
    fun stage() {
        model.hush()
        close()
        page = null
        wish = Wish.Rider
        away = false
        sight = null
        scope.launchNow { if (base.detent == Detent.TALL) base.to(Detent.FIT) else base.rise() }
    }

    /** The phone comes out of the pocket: whatever a thumb did to the map on the way in counts no more. */
    fun returned() { if (model.stage == Stage.RIDING) home() }

    /** False if a step back leaves the app. */
    val canGoBack get() = page != null || isOpen || away || model.eyed != null || model.stage == Stage.ENDED ||
        base.standing == Detent.TALL || base.standing == Detent.FIT && Detent.MINI in base.stops

    fun back() {
        when {
            page != null -> page = null
            isOpen -> if (card.detent == Detent.TALL) scope.launchNow { card.to(Detent.FIT) } else close()
            base.standing == Detent.TALL -> scope.launchNow { base.to(Detent.FIT) }
            away || model.eyed != null -> home()
            model.stage == Stage.ENDED -> model.again()
            else -> scope.launchNow { base.to(Detent.MINI) }
        }
    }
}
