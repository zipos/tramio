package app.tramio.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import app.tramio.core.Fix
import app.tramio.core.live.Vehicle
import app.tramio.core.live.Zbiorkom
import app.tramio.core.geo.Point
import app.tramio.core.geo.turn
import app.tramio.core.network.Network
import app.tramio.core.network.NetworkFile
import app.tramio.core.network.Pattern
import app.tramio.core.network.Service
import app.tramio.core.network.Station
import app.tramio.core.recognise.Guess
import app.tramio.core.recognise.Option
import app.tramio.core.recognise.Certainty
import app.tramio.core.recognise.Recogniser
import app.tramio.core.ride.Cue
import app.tramio.core.ride.Amount
import app.tramio.core.ride.Programme
import app.tramio.core.ride.Ride
import app.tramio.core.ride.RideEnd
import app.tramio.core.ride.RideState
import app.tramio.core.ride.Side
import app.tramio.core.ride.Slot
import app.tramio.core.ride.Taste
import app.tramio.core.ride.Tracker
import app.tramio.core.story.Language
import app.tramio.core.story.Story
import app.tramio.core.story.StoryLibrary
import app.tramio.core.story.Topic
import app.tramio.core.story.Video
import app.tramio.core.story.escaped
import app.tramio.platform.Card
import app.tramio.platform.Clip
import app.tramio.platform.LocationAccess
import app.tramio.platform.Net
import app.tramio.platform.Phone
import app.tramio.platform.Store
import app.tramio.platform.Watch
import app.tramio.ui.strings
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okio.Buffer

/** A route the rider could be on, with everything the card about it shows. */
data class Offer(
    val option: Option,
    val stories: List<Slot>,
    /** True if the city's own data shows this vehicle. */
    val live: Boolean,
) {
    val pattern get() = option.pattern
    /** Where it goes. On its last run of the day a vehicle turns off to its depot, and only it knows. */
    val headsign get() = option.vehicle?.headsign ?: pattern.headsign
}

/** A vehicle nearby that somebody wants to know more about. No [offer] if the timetable has no run to where it is going. */
data class Eyed(val vehicle: Vehicle, val offer: Offer?)

enum class Stage { LOADING, WELCOME, LOOKING, RIDING, ENDED }

/** Where the app is made. */
internal const val HOME = "https://github.com/zipos/tramio"

/** Places so many metres apart are at the same spot: no map parts them. */
internal const val SPOT = 30.0

/**
 * The app without its screen. Everything happens on the main thread, in small steps: a position, a
 * second gone by, a finished recording. One of these lives as long as the process, so a ride goes on
 * whether or not anybody is looking.
 */
@Stable
class AppModel(val phone: Phone, private val scope: CoroutineScope) {
    /** Everything the city is made of. */
    val store = Store(phone) { lines, stories -> come = read(lines, stories) }
    var stage by mutableStateOf(Stage.LOADING); private set
    var language by mutableStateOf(phone.read("language")?.let { code -> Language.entries.find { it.name == code } } ?: phone.language); private set
    var here by mutableStateOf<Fix?>(null); private set
    /** What the rider wants to hear. Kept as what they do not, so that a new topic is heard by all. */
    var taste by mutableStateOf(
        Taste(
            Topic.entries.toSet() - phone.read("topics-off").orEmpty().split(' ').flatMap { name -> FORMER[name] ?: Topic.entries.filter { it.name == name } }.toSet(),
            phone.read("amount")?.let { name -> Amount.entries.find { it.name == name } } ?: Amount.ALL,
        ),
    ); private set

    /** True if a woman is to read wherever there is a recording by her. A man reads everything. */
    var woman by mutableStateOf(phone.read("voice") == WOMAN); private set

    /** Trams and buses around, from the city's live data. Empty without a network. */
    var vehicles by mutableStateOf<List<Vehicle>>(emptyList()); private set
    var eyed by mutableStateOf<Eyed?>(null); private set
    var online by mutableStateOf(false); private set
    var offers by mutableStateOf<List<Offer>>(emptyList()); private set
    var certainty by mutableStateOf(Certainty.LOOKING); private set
    var moving by mutableStateOf(false); private set

    var ride by mutableStateOf<RideState?>(null); private set
    var held by mutableStateOf(false); private set
    private var heldAt = 0L
    var isDemo by mutableStateOf(false); private set
    /** The vehicle being ridden, if known. */
    var vehicle by mutableStateOf<Vehicle?>(null); private set
    /** A story told without a ride, because the rider picked it on the map or from the list. */
    var listening by mutableStateOf<Story?>(null); private set
    /** A story the rider wanted to hear, but its recording could not be had. */
    var lost by mutableStateOf<Story?>(null); private set
    /** The day on which each story was last told, by its id. The latest one comes last. */
    var heard by mutableStateOf(
        phone.read("heard").orEmpty().split('\n').filter { it.isNotEmpty() }.associate { it.substringBeforeLast(' ') to it.substringAfterLast(' ').toLong() },
        // Two maps are equal whatever their order, and here the order matters.
        referentialEqualityPolicy(),
    ); private set

    private class City(val network: Network, val library: StoryLibrary)
    private var city by mutableStateOf<City?>(null)
    val network get() = city!!.network
    val library get() = city!!.library
    /** The city that has just been downloaded, read already to see whether it can be. */
    private var come: City? = null
    private lateinit var recogniser: Recogniser
    private var active: Ride? = null
    private var demo: Demo? = null
    /** The ride that has just ended, for whoever ended it by mistake. */
    private var past: Past? = null
    /** The route of that ride, as long as the rider can still go on with it. */
    var unfinished by mutableStateOf<Pattern?>(null); private set
    /** A line picked by hand before the phone may say where it is, and when that was. */
    private var wanted: Pair<Pattern, Long>? = null
    private var begunAt = 0L
    private var endedAt = 0L
    private var onScreen = false
    private var hiddenAt: Long? = null
    /** Counts how often the phone has come back out of the pocket. */
    var returns by mutableIntStateOf(0); private set
    private var lastPoll = 0L
    private var lastSeen = 0L
    /** Requests in a row that brought nothing. */
    private var misses = 0
    /** When, and where, the phone was last seen to have got anywhere. */
    private var restingAt: Pair<Long, Point>? = null
    /** When the last position came that said anything. Under ground some come that do not. */
    private var cameAt = 0L

    fun start() {
        scope.launch {
            load()
            launch { phone.access.collect { 
                if (it == LocationAccess.ALLOWED && stage == Stage.WELCOME) stage = Stage.LOOKING
                // "Allow once" has run out, or it was taken back in the settings.
                if (it == LocationAccess.NOT_ALLOWED && stage == Stage.LOOKING) stage = Stage.WELCOME
                watch()
                beginWanted()
            } }
            launch { phone.fixes.collect(::onFix) }
            // Out of the tunnel: what had no answer there may have one now.
            launch { phone.net.collect { if (it != Net.NONE) misses = 0 } }
            tend()
            while (isActive) { tick(); delay(1000) }
        }
    }

    internal suspend fun load() {
        store.open()
        val city = come ?: run {
            val lines = store.bytes("network.bin")
            val stories = store.bytes("library.json")
            withContext(Dispatchers.Default) { read(lines, stories) }
        }
        come = null
        this.city = city
        recogniser = Recogniser(city.network).also { it.lag = phone.read("lag")?.toDoubleOrNull() ?: 0.0 }
        phone.voice.onEnd = ::spoken
        phone.voice.onHeld = ::onHeld
        phone.voice.onStopRide = ::stopRide
        stage = if (phone.access.value == LocationAccess.NOT_ALLOWED) Stage.WELCOME else Stage.LOOKING
        watch()
    }

    private var tending: Job? = null
    private var tendedAt = 0L

    /** Sees to it that the city is up to date and, if the rider wants that, all here. */
    private fun tend() {
        if (!store.downloads) return
        tendedAt = phone.now()
        tending?.cancel()
        tending = scope.launch { phone.net.collectLatest { store.tend(it, language) } }
    }

    fun fill(auto: Boolean) {
        store.choose(auto)
        tend()
    }

    /** All of the city now, also over mobile data. */
    fun fillNow() {
        store.urge()
        tend()
    }

    fun clearCity() {
        tending?.cancel()
        store.choose(false)
        scope.launch { store.clear(); active?.let(::provide) }
    }

    private fun read(lines: ByteArray, stories: ByteArray) = City(NetworkFile.read(Buffer().write(lines)), Json { ignoreUnknownKeys = true }.decodeFromString<StoryLibrary>(stories.decodeToString()))

    /**
     * A newer city has come. It takes over at once, or new stories would stay unknown for as long as the phone keeps the
     * app alive, which may be weeks. Only a ride or a story goes on with the city it began in.
     */
    private fun renew() {
        if (!store.waiting || listening != null || stage != Stage.LOOKING && stage != Stage.WELCOME) return
        val newer = come ?: return
        come = null
        store.change()
        city = newer
        recogniser.network = newer.network
        wanted = wanted?.let { (p, at) -> newer.network.line(p.line).filter { it.headsign == p.headsign }.maxByOrNull { q -> q.starts.values.maxOfOrNull { it.size } ?: 0 }?.let { it to at } }
        programmes.clear()
        kept.clear()
        eyed?.let { eye(it.vehicle) }
        refreshOffers()
        scope.launch { store.sweep() }
    }

    /** The screen came to the front or went away. */
    fun onScreen(on: Boolean) {
        val now = phone.now()
        if (on) hiddenAt?.let { if (now - it > POCKET) returns++ }
        // An iPhone says "away" once more on the way back.
        hiddenAt = if (on) null else hiddenAt ?: now
        onScreen = on
        expire(now)
        // The summary of this morning's ride is not what anybody opens the app for in the evening.
        if (on && stage == Stage.ENDED && now - endedAt > STALE && (listening == null || held)) again()
        if (stage != Stage.LOADING) watch()
        if (on && stage != Stage.LOADING && now - tendedAt > NEWS) tend()
        beginWanted()
    }

    /** Seconds from one position to the next that are asked for now. */
    private var every = 1

    private fun watch() {
        every = pace()
        phone.watch(what(), speaking = listening != null, every)
    }

    /** A ride knows best when it needs the next position. */
    private fun pace() = active?.takeIf { stage == Stage.RIDING && demo == null }?.rest(phone.now(), onScreen) ?: 1

    private fun what() =
        when {
            stage == Stage.RIDING -> if (demo == null) Watch.RIDING else Watch.TRIAL
            stage == Stage.LOOKING && onScreen && phone.access.value == LocationAccess.ALLOWED -> Watch.LOOKING
            else -> Watch.OFF
        }

    fun choose(language: Language) {
        this.language = language
        phone.write("language", language.name)
        retune()
        tend()
    }

    fun choose(taste: Taste) {
        this.taste = taste
        phone.write("topics-off", (Topic.entries - taste.topics).joinToString(" ") { it.name })
        phone.write("amount", taste.amount.name)
        retune()
    }

    private fun retune() {
        refreshOffers()
        active?.let { it.retune(language, taste, phone.now()); ride = it.state; provide(it) }
    }

    fun storiesAbout(topic: Topic) = library.stories.filter { topic in it.topics }.distinctBy { it.group }.size

    internal fun onFix(fix: Fix) {
        if (demo != null) return
        val now = phone.now()
        if (fix.accuracy <= Tracker.USELESS) cameAt = now
        // The ride gets it like the map does. At a red light GPS wanders, and the ride must not creep on with it.
        val held = fix.heldAt(here)
        here = held
        if (restingAt.let { it == null || it.second.distanceTo(fix.at) > ANYWHERE }) restingAt = now to fix.at
        when (stage) {
            Stage.LOOKING -> recogniser.onFix(fix)
            Stage.RIDING -> active?.let { if (!turnsRound(held, it)) step(it.onFix(held, now), it) }
            else -> {}
        }
    }

    /** Picked the wrong way round: it is on the street of its route, but against it, and the same line has a run that fits. */
    private fun turnsRound(fix: Fix, r: Ride): Boolean {
        val heading = fix.heading?.takeIf { r.state.offRoute && (fix.speed ?: 0.0) > DRIVING } ?: return false
        // Their own vehicle has gone on without them: they are on their way back on another one, and not on this ride.
        if (r.elsewhere) return false
        fun Pattern.runs(turned: ClosedFloatingPointRange<Double>) = path.passes(fix.at, STREET).any { it.along < path.length - ENDING && abs(turn(heading, path.headingAt(it.along))) in turned }
        // On a detour, or round a corner, it is only beside its route.
        if (!r.state.pattern.runs(135.0..180.0)) return false
        val back = network.line(r.state.pattern.line).filter { it.runs(0.0..45.0) }.maxByOrNull { p -> p.starts.values.maxOfOrNull { it.size } ?: 0 } ?: return false
        val quiet = held
        // Out with the story of the other direction, and with its pause: the voice would keep that to itself.
        phone.voice.stop()
        phone.voice.show(null)
        begin(back, r.vehicle, null, driven = true)
        if (quiet) phone.voice.pause()
        return true
    }

    internal fun tick() {
        val now = phone.now()
        expire(now)
        renew()
        // Put on hold and forgotten, it would keep the phone awake for nothing.
        if (listening != null && held && now - heldAt > FORGOTTEN) hush()
        when (stage) {
            Stage.LOOKING -> {
                if (onScreen && now - lastPoll > patience(now)) poll(now)
                // Without news the vehicles are somewhere else by now.
                if (online && now - lastSeen > OLD) { online = false; vehicles = emptyList(); eye(null) }
                // Nobody reads the answer in a pocket, and nothing is lost: the positions are kept.
                if (onScreen && now - guessedAt >= RETHINK) refreshOffers()
            }
            Stage.RIDING -> active?.let { r ->
                val d = demo
                if (d != null) {
                    val fix = d.fix(now)
                    here = fix
                    step(r.onFix(fix, now), r)
                } else if (now - cameAt > 1500) step(r.onTick(now), r) // A position has done the same already.
            }
            else -> {}
        }
    }

    /**
     * How long to wait before the city is asked again. A line that is found, or a phone that lies on a table, needs less
     * news. And a service that does not answer is not helped by more questions.
     */
    private fun patience(now: Long) = when {
        misses > 1 -> if (stage == Stage.RIDING) (POLL shl misses.coerceAtMost(4)).coerceAtMost(60_000) else 3 * POLL
        certainty == Certainty.SURE || restingAt?.let { now - it.first > RESTING } == true -> SELDOM
        else -> POLL
    }

    private var polling: Job? = null

    private fun poll(now: Long) {
        val at = here ?: return
        // On a slow network one question is enough.
        if (polling?.isActive == true) return
        lastPoll = now
        polling = scope.launch {
            try {
                val found = around(at.at)
                val then = phone.now()
                recogniser.onVehicles(found, then)
                lastSeen = then
                misses = 0
                // Without a destination it carries nobody. A report is ten or twenty seconds old: each is shown where it should be by now.
                vehicles = found.filter { it.headsign != null }.map { it.copy(at = recogniser.now(it, then)) }
                online = true
                eyed?.let { old -> vehicles.find { it.id == old.vehicle.id }?.let(::eye) }
                refreshOffers()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // No signal, or the service is away. The road and the timetable still work.
                misses++
            }
        }
    }

    /** The vehicles near [at], each with the second in which it was there. */
    private suspend fun around(at: Point): List<Vehicle> = withContext(Dispatchers.Default) {
        val asked = phone.now()
        val answer = phone.fetch(Zbiorkom.url(at))
        val got = phone.now()
        // Who is where at which second only means something by one and the same clock. The
        // answer was written while the phone waited: a slow network is not a wrong clock.
        val fast = answer.time?.let { if (it > got + 3000) got - it else if (it < asked - 3000) asked - it else 0L } ?: 0L
        Zbiorkom.parse(answer.text).map { if (fast == 0L) it else it.copy(time = it.time + fast) }
    }

    private var guess = Guess(emptyList(), Certainty.LOOKING, false)
    private var guessedAt = 0L

    private fun refreshOffers() {
        if (stage != Stage.LOOKING || !::recogniser.isInitialized) return
        guessedAt = phone.now()
        guess = recogniser.guess(guessedAt)
        certainty = guess.certainty
        moving = guess.moving
        offers = offersFrom(guess)
    }

    /** One offer for each line and destination, the likeliest first. */
    private fun offersFrom(guess: Guess): List<Offer> {
        val out = mutableListOf<Offer>()
        for (o in guess.options) {
            if (out.any { it.pattern.line == o.pattern.line && it.pattern.headsign == o.pattern.headsign && it.option.vehicle?.id == o.vehicle?.id }) continue
            out += offer(o)
        }
        return out
    }

    /** The offers made last. What there is to hear on the way takes a while to work out, and a hundred metres do not change it. */
    private val kept = LinkedHashMap<Any, Offer>()

    private fun offer(o: Option): Offer {
        val key = listOf(o.pattern, o.vehicle?.id, language, heard.size, taste)
        kept[key]?.let { old -> if (abs(old.option.along - o.along) < 100) return old }
        while (kept.size > 12) kept.remove(kept.keys.first())
        return Offer(o, stories(o.pattern, o.along), o.vehicle != null).also { kept[key] = it }
    }

    private var programmes = LinkedHashMap<List<Any>, Programme>()

    private fun programme(pattern: Pattern, taste: Taste = this.taste): Programme {
        val p = programmes.getOrPut(listOf(pattern, language, heard.size, taste)) { Programme(pattern, library, language, heardLately(), taste) }
        while (programmes.size > 24) programmes.remove(programmes.keys.first())
        return p
    }

    /** What a route has to tell from a point on. */
    fun stories(pattern: Pattern, along: Double = 0.0, taste: Taste = this.taste): List<Slot> = programme(pattern, taste).plan(pattern.timeAt(along))

    /** The ids of all stories a route passes, whether there is time for them or not. The same during a whole ride. */
    fun passes(pattern: Pattern): Set<String> = active?.takeIf { it.pattern === pattern }?.passes ?: programme(pattern).cues.map { it.story.id }.toSet()

    /** True while anything on the screen that looks for the line comes from the city's live data. */
    val showsLiveData get() = vehicles.isNotEmpty() || offers.any { it.live }

    /** True if there would be something to tell from here on, only not about the topics that are switched on. */
    fun hiddenByTaste(pattern: Pattern, along: Double = 0.0) =
        taste.topics.size < Topic.entries.size && stories(pattern, along).isEmpty() && stories(pattern, along, taste.copy(topics = Topic.entries.toSet())).isNotEmpty()

    /** Lines that pass a place with a story this rider wants to hear: a quick look, not a plan. */
    fun linesWithStories(): Set<String> = buildSet {
        for (s in library.stories.filter(taste::wants)) {
            for (p in network.near(s.at)) if (p.line !in this && passes(p, s)) add(p.line)
        }
    }

    private fun passes(p: Pattern, s: Story) = (s.modes == null || p.mode in s.modes!!) && p.path.passes(s.at, s.reachM).isNotEmpty()

    private fun heardLately(): Set<String> {
        val since = phone.now() / DAY - 45
        return heard.filterValues { it >= since }.keys.toSet()
    }

    fun begin(offer: Offer) {
        // The rider says that it is this one. So the clocks differ by as much as it looked, and the next time it is known at once.
        if (certainty == Certainty.SURE && offer == offers.firstOrNull()) guess.lag?.let { late ->
            recogniser.lag = (recogniser.lag + (late - recogniser.lag) * 0.3).coerceIn(-15.0, 15.0)
            phone.write("lag", recogniser.lag.toString())
        }
        begin(offer.pattern, offer.option.vehicle, null, isSure(offer.pattern))
    }

    /** True if the phone has been driven on this line and there is hardly a doubt about it. */
    private fun isSure(p: Pattern) = stage == Stage.LOOKING && certainty == Certainty.SURE && guess.best?.pattern?.let { it.line == p.line && it.headsign == p.headsign } == true

    /** Rides [pattern] from [along] without a vehicle, to see and hear what it is like. */
    fun rehearse(pattern: Pattern, along: Double = 0.0, pace: Double = 1.0) = begin(pattern, null, Demo(pattern, along, phone.now(), pace))

    /** Looks at a vehicle nearby: where it goes, and what there is to hear on the way. */
    fun eye(v: Vehicle?) { eyed = v?.let { Eyed(it, recogniser.run(it)?.let(::offer)) } }

    /** Rides [pattern] for real, picked by hand. */
    fun begin(pattern: Pattern) {
        if (phone.access.value == LocationAccess.ALLOWED) return begin(pattern, null, null, isSure(pattern))
        // Without positions there is nothing to go by. It begins as soon as they are allowed.
        wanted = pattern to phone.now()
        phone.askForLocation()
    }

    /** Only with the app in front: from behind another one Android would not let positions in. */
    private fun beginWanted() {
        val (pattern, at) = wanted ?: return
        if (!onScreen || phone.access.value != LocationAccess.ALLOWED) return
        wanted = null
        if (phone.now() - at < PATIENCE && (stage == Stage.LOOKING || stage == Stage.WELCOME)) begin(pattern, null, null)
    }

    private fun begin(pattern: Pattern, vehicle: Vehicle?, demo: Demo?, driven: Boolean = false) {
        interrupt()
        forget()
        eye(null)
        wanted = null
        begunAt = phone.now()
        this.demo = demo
        isDemo = demo != null
        this.vehicle = vehicle
        held = false
        val r = Ride(pattern, library, language, heardLately(), taste, ::ready, vehicle, driven)
        active = r
        ride = r.state
        stage = Stage.RIDING
        phone.log("ride", "${pattern.id} ${pattern.line} ${pattern.headsign}" + if (isDemo) " trial" else "")
        watch()
        showCard()
        provide(r)
        if (demo == null) here?.takeIf { phone.now() - it.time < Recogniser.RECENT }?.let { step(r.onFix(it, phone.now()), r) }
    }

    private var providing: Job? = null

    /**
     * Recordings are small, and later on there may be no network: whatever this ride may tell is
     * fetched as soon as it begins, first of all what it means to tell. After that the radio can sleep.
     */
    private fun provide(r: Ride) {
        providing?.cancel()
        // The ride itself only plans what is here already.
        val planned = stories(r.pattern, r.state.along ?: 0.0).map { it.story }
        val files = (planned + programme(r.pattern).cues.map { it.story }).distinct().map(::file) + planned.mapNotNull(::photo)
        if (files.all(store::has)) return
        providing = scope.launch {
            var wait = AGAIN
            while (active === r) {
                try {
                    store.bring(files)
                    phone.log("provided", "${files.size} files")
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    phone.log("no-recordings", e.toString())
                }
                networkComes(wait)
                wait = (wait * 2).coerceAtMost(if (r.state.missing > 0) 120_000 else 300_000)
            }
        }
    }

    /**
     * Waits for another network, or for the same one to come back, which is worth a try soon, but not each time if it only
     * flickers. Or for [wait] by the clock on the wall: any other stands still while the phone sleeps between two positions.
     */
    private suspend fun networkComes(wait: Long) {
        val from = phone.now()
        var net = phone.net.value
        var came = false
        while (phone.now() - from < if (came && net != Net.NONE) maxOf(SOON, wait / 4) else wait) {
            delay(1000)
            if (phone.net.value != net && phone.net.value != Net.NONE) came = true
            net = phone.net.value
        }
    }

    private fun step(cue: Cue?, r: Ride) {
        if (cue != null) speak(cue)
        ride = r.state
        vehicle = r.vehicle
        if (r.state.ended != null) return finish()
        if (demo != null) return
        if (pace() != every) watch()
        follow(r)
    }

    /**
     * Asks the city about the vehicles around, but only when the ride wants to know: which of them is the rider's own, and
     * later, while the phone is not being driven, whether that one has gone on without them.
     */
    private fun follow(r: Ride) {
        val now = phone.now()
        val at = here ?: return
        if (polling?.isActive == true || misses > 1 && now - lastPoll < patience(now) || !r.asks(now)) return
        lastPoll = now
        polling = scope.launch {
            try {
                val found = around(at.at)
                misses = 0
                if (active !== r) return@launch
                r.onVehicles(found, phone.now())
                step(null, r)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                misses++
            }
        }
    }

    private fun speak(cue: Cue) {
        val l = language.name.lowercase()
        val side = when (cue.side) { Side.LEFT -> "left"; Side.RIGHT -> "right"; null -> null }
        phone.log("tell", "${cue.story.id} $l ${side ?: "around"}")
        showCard(cue)
        phone.voice.play(listOfNotNull(side?.let { Clip("voice/$it-$l.m4a", library.sideSeconds[language]) }) + recording(cue.story))
        remember(cue.story.id)
        // Its photo is for the lock screen, and may come a little later than its voice.
        val photo = photo(cue.story) ?: return
        if (!store.has(photo)) whenHere(listOf(photo)) { if (it && active?.state?.speaking == cue) showCard(cue) }
    }

    private fun spoken() {
        listening?.let { phone.log("told", it.id); return silent() }
        val r = active ?: return
        phone.log("told", r.state.speaking?.story?.id.orEmpty())
        r.onSpoken(phone.now())
        ride = r.state
        showCard()
        if (pace() != every) watch()
    }

    private fun onHeld(on: Boolean) {
        held = on
        heldAt = phone.now()
        val r = active ?: return
        r.pause(on, phone.now())
        phone.log(if (on) "held" else "goes-on")
        if (pace() != every) watch()
        val p = phone.voice.playback.value
        if (!on && p.busy && p.length - p.seconds > 8 && r.outlived()) {
            phone.log("dropped", r.state.speaking?.story?.id.orEmpty())
            skip()
        }
    }

    fun toggle() = if (held) phone.voice.resume() else phone.voice.pause()

    fun skip() {
        phone.voice.stop()
        spoken()
    }

    /** A film and a story at the same time are one too many. The rest of the ride goes on. */
    fun watch(film: Video) {
        if (listening != null || ride?.speaking != null) skip()
        phone.open(film.url)
    }

    /** The rider wants to hear this now, wherever it is: in the middle of a ride, or on the sofa. */
    fun listen(story: Story) {
        if (active != null) return tell(story.id)
        phone.voice.stop()
        listening = story
        held = false
        lost = null
        phone.log("listen", story.id)
        watch()
        phone.voice.show(Card(story.name[language], "Tramio", picture(story), strings(language).stop))
        whenReady(story) { if (listening == story) { phone.voice.play(listOf(recording(story))); remember(story.id) } }
    }

    /** At once if the recording is here, or else when it has come. */
    private fun whenReady(story: Story, tell: () -> Unit) {
        if (ready(story)) return tell()
        whenHere(listOf(file(story))) { came ->
            if (came) return@whenHere tell()
            if (awaited == story) awaited = null
            lost = story
            if (listening == story) silent()
        }
    }

    private fun whenHere(files: List<String>, then: (Boolean) -> Unit) {
        scope.launch {
            then(try { store.bring(files); true } catch (e: CancellationException) { throw e } catch (e: Exception) { phone.log("no-file", e.toString()); false })
        }
    }

    private fun photo(story: Story) = story.photo?.let { "stories/${it.file}" }

    private fun picture(story: Story) = photo(story)?.takeIf(store::has)?.let(store::place)

    /** Ends a story that is told without a ride. */
    fun hush() {
        if (listening == null) return
        phone.voice.stop()
        silent()
    }

    /** The same for a ride that begins: it takes over the sound at once. */
    private fun interrupt() {
        if (listening == null) return
        phone.voice.stop()
        // On hold the voice would stay so, and with it the ride.
        phone.voice.show(null)
        listening = null
    }

    private fun silent() {
        listening = null
        held = false
        phone.voice.show(null)
        watch()
    }

    private fun recording(story: Story) = Clip(store.place(file(story)), hers(story)?.seconds ?: story.seconds[language])

    private fun hers(story: Story) = if (woman) story.readings.find { it.language == language && it.voice == WOMAN } else null
    private fun file(story: Story) = "stories/${story.id}/${language.name.lowercase()}${if (hers(story) == null) "" else "-$WOMAN"}.m4a"
    /** True if the story can be told without waiting for a download. */
    private fun ready(story: Story) = store.has(file(story))

    fun choose(woman: Boolean) {
        this.woman = woman
        phone.write("voice", if (woman) WOMAN else null)
        active?.let(::provide)
    }

    fun back() {
        val p = phone.voice.playback.value
        val to = (p.seconds - 10).coerceAtLeast(0.0)
        phone.voice.seek(to)
        active?.onSeek(p.length - to, phone.now())
    }

    /** A story picked in a ride whose recording is on its way. If there are two, it is the one that was tapped last. */
    var awaited by mutableStateOf<Story?>(null); private set

    fun tell(storyId: String) {
        val r = active ?: return
        val story = library.stories.find { it.id == storyId } ?: return
        if (awaited == story) return
        awaited = story.takeIf { r.state.speaking?.story?.id != storyId } ?: return
        lost = null
        whenReady(story) {
            if (active !== r || awaited != story) return@whenReady
            awaited = null
            phone.voice.stop()
            held = false
            r.pause(false, phone.now())
            r.tell(storyId, phone.now())?.let(::speak)
            ride = r.state
        }
    }

    /** Ends whatever is going on: a ride, or a story told without one. */
    fun stopRide() {
        hush()
        active?.let { it.stop(phone.now()); ride = it.state; finish() }
    }

    private fun finish() {
        val r = active ?: return
        phone.log("end", r.state.ended?.name.orEmpty())
        phone.voice.stop()
        phone.voice.show(null)
        past = Past(r, demo, vehicle)
        last = r.state to (demo != null)
        // At the terminus a ride is over. Any other end may have been a mistake.
        unfinished = r.pattern.takeIf { r.state.ended != RideEnd.TERMINUS }
        endedAt = phone.now()
        active = null
        awaited = null
        // The position of a trial ride was made up.
        if (demo != null) here = null
        demo = null
        held = false
        stage = Stage.ENDED
        watch()
        // Ended by hand before anything was told: the wrong line, most likely. Back to the choice at once.
        if (r.state.ended == RideEnd.STOPPED && r.state.told.isEmpty()) again()
    }

    /** The last ride as it ended, and whether it was a trial. Nobody notices a fault before they look at the phone again. */
    private var last: Pair<RideState, Boolean>? = null

    /**
     * Begins a report on GitHub with what helps to look into it. Everybody can read it there, so it holds no position and no
     * time of day, and the rider sees all of it before they send it.
     */
    fun report() {
        val (state, trial) = ride?.let { it to isDemo } ?: last ?: (null to false)
        val about = listOfNotNull(
            "Tramio ${phone.version}, ${phone.device}",
            "Warszawa ${listOfNotNull(network.version.take(10), store.version).joinToString(" ")}, ${library.stories.size}",
            state?.let { listOfNotNull("${it.pattern.line} → ${it.pattern.headsign}", "trial".takeIf { trial }, it.ended?.name?.lowercase()).joinToString() },
            state?.told?.takeLast(3)?.joinToString { it.story.id }?.ifEmpty { null },
        )
        phone.open("$HOME/issues/new?body=" + escaped(strings(language).report + about.joinToString("\n")))
    }

    private class Past(val ride: Ride, val demo: Demo?, val vehicle: Vehicle?)

    /** The rider does not want that ride back. */
    fun forget() {
        past = null
        unfinished = null
    }

    /** After a while nobody is still on that vehicle. */
    private fun expire(now: Long) { if (past != null && now - endedAt > GO_ON) forget() }

    /** Takes back the end of the ride, from its summary or from the start. */
    fun goOn() {
        val p = past?.takeIf { unfinished != null } ?: return
        val r = p.ride
        interrupt()
        // They may have been to the settings in between.
        r.retune(language, taste, phone.now())
        r.goOn(phone.now())
        active = r
        demo = p.demo
        isDemo = demo != null
        vehicle = p.vehicle
        forget()
        ride = r.state
        held = false
        stage = Stage.RIDING
        phone.log("goes-on-riding")
        watch()
        showCard()
        provide(r)
    }

    /** From the summary back to looking for a vehicle. The ride can still be taken up again for a while. */
    fun again() {
        hush()
        // What it saw of the streets before a ride of a minute is still true.
        if (phone.now() - begunAt > FRESH) recogniser.reset()
        offers = emptyList()
        certainty = Certainty.LOOKING
        vehicle = null
        ride = null
        isDemo = false
        stage = if (phone.access.value == LocationAccess.NOT_ALLOWED) Stage.WELCOME else Stage.LOOKING
        lastPoll = 0
        watch()
        refreshOffers()
    }

    private fun remember(id: String) {
        heard = heard - id + (id to phone.now() / DAY)
        phone.write("heard", heard.entries.joinToString("\n") { "${it.key} ${it.value}" })
    }

    val heardCount get() = heard.size

    fun forgetHeard() {
        heard = emptyMap()
        phone.write("heard", null)
    }

    /** What was told last comes first. */
    fun heardLast(): List<Story> = heard.keys.reversed().mapNotNull { id -> library.stories.find { it.id == id } }

    /** The lines from which a story can be told. Those that run most often come first. */
    fun linesPast(story: Story): List<Pair<String, Service>> = lines(network.near(story.at).filter { passes(it, story) })

    /** The lines to take from a stop. Those with something to hear on the way come first. */
    fun linesFrom(station: Station): List<Pair<String, Service>> {
        val ways = network.from(station)
        val telling = buildSet {
            for (s in library.stories.filter(taste::wants)) for (p in network.near(s.at)) {
                val from = ways[p]
                if (from != null && p.line !in this && (s.modes == null || p.mode in s.modes!!) && p.path.passes(s.at, s.reachM).any { it.along > from }) add(p.line)
            }
        }
        return lines(ways.keys).sortedByDescending { it.first in telling }
    }

    private fun lines(ways: Collection<Pattern>) = ways.groupBy { it.line to it.service }.entries
        .sortedByDescending { (_, runs) -> runs.sumOf { p -> p.starts.values.maxOfOrNull { it.size } ?: 0 } }.map { it.key }

    /** Other stories at the same spot. */
    fun sameSpot(story: Story): List<Story> = library.stories.filter { it.id != story.id && it.at.distanceTo(story.at) < SPOT }

    /** The stop somebody would get off at for this place, if one is within a walk. */
    fun stopBy(story: Story): String? = network.stops.minByOrNull { it.at.distanceTo(story.at) }?.takeIf { it.at.distanceTo(story.at) < WALK }?.name

    private fun showCard(cue: Cue? = null) {
        val p = active?.pattern ?: return
        val t = strings(language)
        val towards = "${p.line} → ${p.headsign}"
        phone.voice.show(
            if (cue != null) Card(cue.story.name[language], towards, picture(cue.story), t.endRide)
            else Card(towards, t.silence, null, t.endRide),
        )
    }

    private companion object {
        /** Milliseconds from one look at the live data to the next, and when there is less need of it. */
        const val POLL = 8_000L
        const val SELDOM = 20_000L
        /** News that is older than this says nothing about where anybody is. One answer may go missing. */
        const val OLD = 45_000L
        /** A phone that has not got [ANYWHERE], in metres, for so long is not in a vehicle that moves. */
        const val RESTING = 2 * 60_000L
        const val ANYWHERE = 80.0
        /** Milliseconds between two guesses at the line. */
        const val RETHINK = 2_000L
        const val WOMAN = "woman"
        /** Metres from the middle of the street that are still on it, for a position that is not quite right. */
        const val STREET = 45.0
        /** Metres a second from which the direction of movement can be trusted. */
        const val DRIVING = 2.5
        /** Metres before the terminus where no ride needs to begin any more. */
        const val ENDING = 300
        const val DAY = 86_400_000L
        /** How often to look for a newer city. */
        const val NEWS = 3 * 3_600_000L
        /** Between two attempts to fetch what a ride needs. */
        const val AGAIN = 15_000L
        /** The same when the network has come back in between. */
        const val SOON = 8_000L
        /** How long the summary of a ride waits to be read. */
        const val STALE = 30 * 60_000L
        /** How long a ride that was ended can still be gone on with. */
        const val GO_ON = 10 * 60_000L
        /** Out of sight for so long, the phone was in a pocket. */
        const val POCKET = 30_000L
        const val FRESH = 2 * 60_000L
        /** A story without a ride that has been on hold for so long is not wanted any more. */
        const val FORGOTTEN = 10 * 60_000L
        /** How long the way through the phone's settings may take. */
        const val PATIENCE = 3 * 60_000L
        /** As far as anybody walks from a stop, in metres. */
        const val WALK = 800.0
        /** The first seven topics, as an older version may have left them in the phone, and what became of them. */
        val FORMER = mapOf(
            "ARCHITECTURE" to listOf(Topic.TOWERS), "TRANSPORT" to listOf(Topic.RAILS, Topic.HOW), "PEOPLE" to listOf(Topic.NAMES),
            "CULTURE" to listOf(Topic.SCREEN, Topic.WALLS), "NATURE" to listOf(Topic.WILD), "CITY" to listOf(Topic.GLITCHES, Topic.FOOD, Topic.WORK, Topic.SOON),
        )
    }
}
