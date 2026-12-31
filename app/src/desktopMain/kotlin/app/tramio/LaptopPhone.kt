package app.tramio

import app.tramio.core.Fix
import app.tramio.core.pack.Pack
import app.tramio.core.pack.PackFile
import app.tramio.core.story.Language
import app.tramio.platform.Answer
import app.tramio.platform.Card
import app.tramio.platform.Clip
import app.tramio.platform.LocationAccess
import app.tramio.platform.Net
import app.tramio.platform.Phone
import app.tramio.platform.Playback
import app.tramio.platform.Source
import app.tramio.platform.Voice
import app.tramio.platform.Watch
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.Path

/** A phone made of a folder and a clock that is wound by hand. For previews and tests. */
class LaptopPhone(private val content: File, override val language: Language = Language.PL, override val source: Source? = null) : Phone {
    var clock = 0L
    val notes = mutableMapOf<String, String>()
    val opened = mutableListOf<String>()
    val logged = mutableListOf<String>()
    var watching = Watch.OFF
    var every = 1
    var speaking = false
    /** Answers a request, or throws like a phone without a network. */
    var network: (String) -> Answer = { throw java.io.IOException("no network") }

    /** Hands out a file, or throws like [network]. */
    var server: suspend (String) -> ByteArray = { throw java.io.IOException("no network") }

    override val net = MutableStateFlow(Net.FREE)
    override val access = MutableStateFlow(LocationAccess.ALLOWED)
    override val fixes = MutableSharedFlow<Fix>(extraBufferCapacity = 8)
    override val voice = SilentVoice(content)
    override val version = "preview"
    override val device = "Laptop"

    override fun askForLocation() { access.value = LocationAccess.ALLOWED }
    override fun watch(what: Watch, speaking: Boolean, every: Int) { watching = what; this.speaking = speaking; this.every = every }
    override suspend fun content(path: String): ByteArray = File(content, path).readBytes()
    override suspend fun contentUrl(path: String): String = "file://" + File(content, path).absolutePath
    override suspend fun fetch(url: String): Answer = network(url)
    override suspend fun download(url: String, to: Path, onBytes: (Long) -> Unit) { val got = server(url); onBytes(got.size.toLong()); to.toFile().writeBytes(got) }
    override fun read(key: String): String? = notes[key]
    override fun write(key: String, value: String?) { if (value == null) notes.remove(key) else notes[key] = value }
    override fun open(url: String) { opened += url }
    override fun now(): Long = clock
    override fun log(event: String, detail: String) { logged += "$event $detail".trim() }
}

/** Hands out the files of a folder as a city's server would. */
class LaptopServer(private val content: File) {
    var up = true
    /** What was asked for, by its name in the content. */
    val asked = mutableListOf<String>()
    /** These cannot be had, though the rest can. */
    val broken = mutableSetOf<String>()
    private val changed = mutableMapOf<String, ByteString>()
    private val listed = mutableMapOf<String, PackFile>()

    /** From now on [path] has something else in it. */
    fun change(path: String, to: ByteString) { changed[path] = to }

    fun serve(phone: LaptopPhone) {
        phone.network = { check(up && it.endsWith(Pack.LIST)) { "no network" }; Answer(Json.encodeToString(pack())) }
        phone.server = { url ->
            yield()
            check(up) { "no network" }
            val f = listed.getValue(url.substringAfterLast('/'))
            asked += f.path
            check(f.path !in broken) { "HTTP 404" }
            (changed[f.path] ?: File(content, f.path).readBytes().toByteString()).toByteArray()
        }
    }

    private fun pack(): Pack {
        val files = content.walk().filter { it.isFile }.map { it.relativeTo(content).path }.filter { it == "network.bin" || it == "library.json" || it.startsWith("stories/") || it.endsWith(".pmtiles") }
            .map { path -> changed[path]?.let { PackFile.of(path, it) } ?: known.getOrPut(File(content, path).path) { PackFile.of(path, File(content, path).readBytes().toByteString()) } }.sortedBy { it.path }.toList()
        files.associateByTo(listed) { it.name }
        return Pack("warsaw", files.joinToString { it.name }.encodeUtf8().sha256().hex(), files)
    }

    private companion object { val known = mutableMapOf<String, PackFile>() }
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
        for (c in clips) check((if (c.file.startsWith('/')) File(c.file) else File(content, c.file)).isFile) { "no recording ${c.file}" }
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
