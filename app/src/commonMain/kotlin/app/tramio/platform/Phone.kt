package app.tramio.platform

import app.tramio.core.Fix
import app.tramio.core.story.Language
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import okio.Path

enum class LocationAccess {
    /** Not asked yet, or refused. */
    NOT_ALLOWED,
    /** Allowed, but location is switched off for the whole phone. */
    SWITCHED_OFF,
    ALLOWED,
}

enum class Watch {
    OFF,
    /** While the app is on the screen. */
    LOOKING,
    /** For a trial ride: it goes on with the screen off, but by the clock, and needs no position. */
    TRIAL,
    /** For a whole ride, also with the screen off. */
    RIDING,
}

/** What the lock screen, the notification and the headphones' display show. */
data class Card(
    val title: String,
    val subtitle: String,
    /** A picture, if there is one, named like the file of a [Clip]. */
    val picture: String?,
    val stopLabel: String,
)

data class Playback(
    val playing: Boolean = false,
    /** True between a call to play and the end of the last recording, also while paused. */
    val busy: Boolean = false,
    val seconds: Double = 0.0,
    val length: Double = 0.0,
)

/** A recording and its length. [file] is a path inside the app's content or, if it begins with a slash, one on the phone. */
data class Clip(val file: String, val seconds: Double)

/** Plays recordings one after another as a single piece. */
interface Voice {
    val playback: StateFlow<Playback>
    /** Called when the last recording has ended by itself, or was skipped from the lock screen. */
    var onEnd: () -> Unit
    /**
     * Called when speaking is put on hold or goes on: by a call, the headphones, the lock screen or
     * [pause] and [resume]. Before it goes on, so that a story whose place is long gone can be
     * stopped instead.
     */
    var onHeld: (held: Boolean) -> Unit
    /** Called when the rider ends the ride from the notification. */
    var onStopRide: () -> Unit
    fun play(clips: List<Clip>)
    /** Works in silence too: then no new story starts. */
    fun pause()
    fun resume()
    fun seek(seconds: Double)
    fun stop()
    fun show(card: Card?)
}

/** What a server said, and what time it had when it said so, if it told. */
class Answer(val text: String, val time: Long? = null)

/** Everything the app needs from the phone it runs on. Android, iOS and the laptop each have one. */
interface Phone {
    val access: StateFlow<LocationAccess>
    val fixes: Flow<Fix>
    val voice: Voice
    val language: Language
    val version: String
    /** What kind of phone it is, and the version of its system. */
    val device: String

    fun askForLocation()
    /**
     * Which positions are wanted. One in [every] seconds is enough: between two of them the receiver and, in a pocket, the
     * whole phone may sleep. [speaking]: a story is told without a ride, and has to go on when the phone is locked.
     */
    fun watch(what: Watch, speaking: Boolean = false, every: Int = 1)

    /** Where the city comes from. Null if the app carries it, as it does unless it was built for a server. */
    val source: Source?
    val net: StateFlow<Net>
    /** Writes what is behind an address to a file, and says from time to time how much has come. Throws if it breaks off. */
    suspend fun download(url: String, to: Path, onBytes: (Long) -> Unit)

    /** A file from the app's own content, whole. Everybody but the [Store] asks the store instead. */
    suspend fun content(path: String): ByteArray
    /** The same file as a URL that the map engine can read directly, copied out of the app if need be. */
    suspend fun contentUrl(path: String): String
    /** The text behind an https address. Throws if there is no network. */
    suspend fun fetch(url: String): Answer

    fun read(key: String): String?
    fun write(key: String, value: String?)
    fun open(url: String)
    fun now(): Long
    /** For the developer and the test that rides on an emulator. */
    fun log(event: String, detail: String = "")
}
