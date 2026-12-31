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
    private var paths by mutableStateOf(emptyMap<String, PackFile>())
    /** A newer city that has come. The app changes over to it when it suits, or else at its next start. */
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
    /** When the server was last asked whether there is a newer city, and answered. */
    private var lookedAt = 0L

    val downloads get() = source != null
    /** Tells one state of the city from another, if it was downloaded. */
    val version get() = pack?.version?.take(8)
    /** True if a newer city is here and waits to take over, see [change]. */
    val waiting get() = next != null
    /** True if there is anything on the phone that the app could do without. */
    val spare get() = here.any { it !in base }
    private val base get() = (pack?.base.orEmpty() + next?.base.orEmpty()).map { it.name }.toSet()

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

    /** Changes over to the newer city, at once and without a word to anybody. What is left of the old one goes with [sweep]. */
    fun change() {
        use(next ?: return)
        next = null
        here = here intersect paths.values.map { it.name }.toSet()
        phone.log("changed-over", pack!!.version)
    }

    /** Writes down that the city has changed, and throws away what no longer belongs to it. */
    suspend fun sweep() {
        val now = pack ?: return
        val ours = now.files.map { it.name }.toSet()
        withContext(Dispatchers.Default) {
            source?.run {
                files.atomicMove(folder / NEXT, folder / NOW)
                // The map engine may still be reading the old map, and what is coming in is not here yet: that waits for the next start.
                for (f in files.list(folder)) if (f.name !in ours && f.name != NOW && !f.name.endsWith(".pmtiles") && !f.name.endsWith(PART)) files.delete(f)
            }
        }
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
        var wait = 60_000L
        while (true) {
            try {
                // Every hole in the network ends up here, and the list is not a new one after each of them.
                if (phone.now() - lookedAt > HOUR) { source.look(); lookedAt = phone.now() }
                if (net == Net.FREE && auto || urged) fill(language)
                urged = false
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                phone.log("no-download", e.toString())
                delay(wait)
                wait = (wait * 2).coerceAtMost(HOUR / 4)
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
        val gone = here - base
        here = here intersect base
        withContext(Dispatchers.Default) { for (name in gone) s.files.delete(s.folder / name) }
    }

    /** One that cannot be had does not keep the others from coming. Throws at the end if any is missing. */
    private suspend fun all(files: List<PackFile>, lanes: Int) {
        var failed: Exception? = null
        coroutineScope {
            val queue = files.filter { it.name !in here }.iterator()
            repeat(lanes) {
                launch {
                    var failures = 0
                    // Several in a row, and it is the network and not the file.
                    while (queue.hasNext() && failures < 2) try { bring(queue.next()); failures = 0 } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = e; failures++ }
                }
            }
        }
        failed?.let { throw it }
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
        const val HOUR = 60 * 60 * 1000L
    }
}
