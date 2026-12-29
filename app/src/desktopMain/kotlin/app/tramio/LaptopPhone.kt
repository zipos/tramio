package app.tramio

import app.tramio.core.Fix
import app.tramio.core.story.Language
import app.tramio.platform.Answer
import app.tramio.platform.Card
import app.tramio.platform.Clip
import app.tramio.platform.LocationAccess
import app.tramio.platform.Phone
import app.tramio.platform.Playback
import app.tramio.platform.Voice
import app.tramio.platform.Watch
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** A phone made of a folder and a clock that is wound by hand. For previews and tests. */
class LaptopPhone(private val content: File, override val language: Language = Language.PL) : Phone {
    var clock = 0L
    val notes = mutableMapOf<String, String>()
    val opened = mutableListOf<String>()
    val logged = mutableListOf<String>()
    var watching = Watch.OFF
    var speaking = false
    /** Answers a request, or throws like a phone without a network. */
    var network: (String) -> Answer = { throw java.io.IOException("no network") }

    override val access = MutableStateFlow(LocationAccess.ALLOWED)
    override val fixes = MutableSharedFlow<Fix>(extraBufferCapacity = 8)
    override val voice = SilentVoice(content)
    override val version = "preview"

    override fun askForLocation() { access.value = LocationAccess.ALLOWED }
    override fun watch(what: Watch, speaking: Boolean) { watching = what; this.speaking = speaking }
    override suspend fun content(path: String): ByteArray = File(content, path).readBytes()
    override suspend fun contentUrl(path: String): String = "file://" + File(content, path).absolutePath
    override suspend fun fetch(url: String): Answer = network(url)
    override fun read(key: String): String? = notes[key]
    override fun write(key: String, value: String?) { if (value == null) notes.remove(key) else notes[key] = value }
    override fun open(url: String) { opened += url }
    override fun now(): Long = clock
    override fun log(event: String, detail: String) { logged += "$event $detail".trim() }
}

/** Plays nothing, but takes as long over it as the recordings do. */
class SilentVoice(private val content: File) : Voice {
    override val playback = MutableStateFlow(Playback())
    override var onEnd: () -> Unit = {}
    override var onHeld: (Boolean) -> Unit = {}
    override var onStopRide: () -> Unit = {}
    val played = mutableListOf<List<String>>()
    var card: Card? = null
    /** Like the real ones it says so only when it changes, and a new story or no card at all ends it. */
    private var held = false

    override fun play(clips: List<Clip>) {
        for (c in clips) check(File(content, c.file).isFile) { "no recording ${c.file}" }
        played += clips.map { it.file }
        held = false
        playback.value = Playback(playing = true, busy = true, length = clips.sumOf { it.seconds })
    }

    /** Time goes by. */
    fun pass(seconds: Double) {
        val p = playback.value
        if (!p.playing) return
        if (p.seconds + seconds < p.length) playback.value = p.copy(seconds = p.seconds + seconds)
        else { playback.value = Playback(); onEnd() }
    }

    override fun pause() { if (held) return; held = true; playback.value = playback.value.copy(playing = false); onHeld(true) }
    override fun resume() { if (!held) return; held = false; onHeld(false); playback.value = playback.value.copy(playing = playback.value.busy) }
    override fun seek(seconds: Double) { playback.value = playback.value.copy(seconds = seconds) }
    override fun stop() { playback.value = Playback() }
    override fun show(card: Card?) { this.card = card; if (card == null) held = false }
}
