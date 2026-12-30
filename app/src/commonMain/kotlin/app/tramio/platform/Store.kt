package app.tramio.platform

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.tramio.core.pack.Kind
import app.tramio.core.pack.Pack
import app.tramio.core.pack.PackFile
import app.tramio.core.story.Language
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.HashingSink
import okio.Path
import okio.blackholeSink
import okio.buffer
import okio.use

enum class Net {
    NONE,
    /** Mobile data: every megabyte may cost something. */
    METERED,
    FREE,
}

/** Where an app that carries no city gets one, and the folder on the phone for what has come from there. */
class Source(val server: String, val files: FileSystem, val folder: Path)

/** What the very first start is waiting for. */
enum class Arrival { COMING, NO_ANSWER }

/**
 * The content of the app, wherever it is: inside the app, on the phone since it was downloaded, or
 * still on the server. Whoever needs a file asks here and does not have to know.
 *
 * Without a [Source] everything is inside the app and nothing is ever downloaded. All calls come from
 * the main thread.
 */
@Stable
class Store(
    private val phone: Phone,
    /** Throws if this app cannot read a city's network.bin and library.json. Such a city is not let in: with it the app would never start again. */
    private val read: (network: ByteArray, library: ByteArray) -> Unit = { _, _ -> },
) {
    private val source = phone.source
    private var pack: Pack? = null
    private var paths = emptyMap<String, PackFile>()
    /** A newer city that is on its way in. The app changes over to it at its next start. */
    private var next: Pack? = null
    private val opened = CompletableDeferred<Unit>()
    /** The names of the files on the phone. */
    private var here by mutableStateOf(emptySet<String>())
    private val coming = mutableMapOf<String, Job>()
    private val gate = Semaphore(6)
    private val pressed = Channel<Unit>(Channel.CONFLATED)

    /** Not null while the app has no city to begin with. */
    var arrival by mutableStateOf<Arrival?>(null); private set
    /** True while the whole city is being fetched. */
    var filling by mutableStateOf(false); private set
    /** How much of the file that takes longest has come. */
    private var partly by mutableLongStateOf(0)
    /** Whether all of the city comes by itself where that costs nothing. */
    var auto by mutableStateOf(phone.read("fill") != "off"); private set
    /** Set when the rider wants all of it now, over any network. */
    private var urged = false

    val downloads get() = source != null

    private fun Source.at(f: PackFile) = folder / f.name
    private fun Source.url(f: PackFile) = "$server/f/${f.name}"

    /** True if [path] can be used at once and without a network. */
    fun has(path: String) = paths[path]?.let { it.name in here } ?: true

    /** Where [path] lies on the phone if it was downloaded, and [path] itself if it is inside the app. */
    fun place(path: String) = paths[path]?.let { source!!.at(it).toString() } ?: path

    suspend fun bytes(path: String): ByteArray {
        val f = paths[path] ?: return phone.content(path)
        gate.withPermit { bring(f) }
        return withContext(Dispatchers.Default) { source!!.run { files.read(at(f)) { readByteArray() } } }
    }

    /** An address for the map engine. It takes single tiles from the server until the whole map is here. */
    suspend fun url(path: String): String {
        opened.await()
        val f = paths[path] ?: return phone.contentUrl(path)
        return if (f.name in here) "file://${place(path)}" else source!!.url(f)
    }

    /** Fetches what is not here yet, the first ones first. Throws if some of it cannot be had. */
    suspend fun bring(paths: List<String>) = all(paths.mapNotNull { this.paths[it] }, 3)

    /** Megabytes of the city on the phone, and all there are for one who listens in [language]. */
    fun share(language: Language): Pair<Long, Long> {
        val whole = (next ?: pack)?.whole(language).orEmpty()
        return whole.filter { it.name in here }.sumOf { it.size } + partly to whole.sumOf { it.size }
    }

    /** Returns when the app can begin. The first time that takes a network, and as long as it takes to have one. */
    suspend fun open() {
        if (source != null) {
            withContext(Dispatchers.Default) { source.tidy() }?.let(::use)
            if (pack == null) source.first()
        }
        opened.complete(Unit)
    }

    /** Changes over to a newer city if one has come, and throws away what no longer belongs to any. */
    private fun Source.tidy(): Pack? {
        files.createDirectories(folder)
        val names = files.list(folder).map { it.name }.toSet()
        fun list(list: String) = try { Json.decodeFromString<Pack>(files.read(folder / list) { readUtf8() }) } catch (_: Exception) { null }?.takeIf { p -> p.base.all { it.name in names } }
        val newer = list(NEXT)
        if (newer != null) files.atomicMove(folder / NEXT, folder / NOW)
        val pack = newer ?: list(NOW) ?: return null
        val ours = pack.files.map { it.name }.toSet()
        for (name in names - ours - NOW) files.deleteRecursively(folder / name)
        here = names intersect ours
        return pack
    }

    private fun use(pack: Pack) {
        this.pack = pack
        paths = pack.files.associateBy { it.path }
    }

    private suspend fun Source.first() {
        arrival = Arrival.COMING
        while (true) {
            try {
                val pack = ask()
                use(pack)
                opened.complete(Unit)
                begin(pack)
                keep(pack, NOW)
                phone.log("city", pack.version)
                arrival = null
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                phone.log("no-city", e.toString())
                arrival = Arrival.NO_ANSWER
                // The network may come back by itself.
                if (withTimeoutOrNull(5_000) { pressed.receive() } != null) arrival = Arrival.COMING
            }
        }
    }

    /** The rider has seen to the network. */
    fun again() { pressed.trySend(Unit) }

    private suspend fun Source.ask() = Json.decodeFromString<Pack>(phone.fetch("$server/${Pack.LIST}").text)

    /** Fetches what the app needs to begin with [pack], and tries whether it can. */
    private suspend fun Source.begin(pack: Pack) {
        all(pack.base, 2)
        withContext(Dispatchers.Default) {
            fun file(path: String) = files.read(at(pack.base.first { it.path == path })) { readByteArray() }
            read(file("network.bin"), file("library.json"))
        }
    }

    private suspend fun Source.keep(pack: Pack, list: String) = withContext(Dispatchers.Default) {
        val part = folder / "$list$PART"
        files.write(part) { writeUtf8(Json.encodeToString(pack)) }
        files.atomicMove(part, folder / list)
    }

    /** Looks for a newer city, and fetches all of this one if that is wanted and [net] allows it. Tries again until it is done. */
    suspend fun tend(net: Net, language: Language) {
        if (source == null || net == Net.NONE) return
        while (true) {
            try {
                source.look()
                if (net == Net.FREE && auto || urged) fill(language)
                urged = false
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                phone.log("no-download", e.toString())
                delay(60_000)
            }
        }
    }

    private suspend fun Source.look() {
        val newest = ask()
        if (newest.version == (next ?: pack)?.version) return
        begin(newest)
        keep(newest, NEXT)
        next = newest
        phone.log("newer-city", newest.version)
    }

    private suspend fun fill(language: Language) {
        val whole = (next ?: pack)?.whole(language).orEmpty()
        if (whole.all { it.name in here }) return
        filling = true
        try { all(whole, 4) } finally { filling = false }
        phone.log("whole-city", "${whole.size} files")
    }

    fun choose(auto: Boolean) {
        this.auto = auto
        phone.write("fill", if (auto) null else "off")
    }

    fun urge() { urged = true }

    /** Leaves only what the app cannot do without. */
    suspend fun clear() {
        val s = source ?: return
        val base = (pack?.base.orEmpty() + next?.base.orEmpty()).map { it.name }.toSet()
        val gone = here - base
        here = here intersect base
        withContext(Dispatchers.Default) { for (name in gone) s.files.delete(s.folder / name) }
    }

    private suspend fun all(files: List<PackFile>, lanes: Int) = coroutineScope {
        val queue = files.filter { it.name !in here }.iterator()
        repeat(lanes) { launch { while (queue.hasNext()) bring(queue.next()) } }
    }

    private suspend fun bring(f: PackFile) {
        while (f.name !in here) {
            val other = coming[f.name]
            // Somebody else is fetching it. If they fail, it is tried here once more.
            if (other != null) { other.join(); continue }
            val mine = Job()
            coming[f.name] = mine
            try {
                source!!.download(f)
                here = here + f.name
            } finally {
                coming -= f.name
                if (f.kind == Kind.MAP) partly = 0
                mine.complete()
            }
        }
    }

    private suspend fun Source.download(f: PackFile) {
        val part = folder / "${f.name}$PART"
        phone.download(url(f), part) { if (f.kind == Kind.MAP) partly = it }
        withContext(Dispatchers.Default) {
            // A hotel's Wi-Fi answers everything with its own page, and says that all is well.
            val hash = HashingSink.sha256(blackholeSink())
            files.source(part).use { from -> hash.buffer().use { it.writeAll(from) } }
            check(hash.hash.hex().startsWith(f.name.substringBefore('.'))) { "${f.path} came damaged" }
            files.atomicMove(part, at(f))
        }
    }

    private companion object {
        const val NOW = "pack.json"
        const val NEXT = "next.json"
        const val PART = ".part"
    }
}
