package app.tramio.core.ride

import app.tramio.core.Fix
import app.tramio.core.geo.Path
import app.tramio.core.geo.Point
import app.tramio.core.live.Vehicle
import app.tramio.core.network.Pattern

/**
 * Whether the rider is still on the vehicle. The phone alone cannot tell a walk along the street from a jam in it.
 * The city can: whoever has got off sees their bus drive on without them. So while the phone is not being driven, the
 * live positions are looked at, and without them a ride only ends after a good while. A ride that ends in a pocket by
 * mistake is worse than one that ends late.
 *
 * `beside` is always the moment since when positions have been beside the route, or null. [driven]: the phone has been
 * driven on this line already, before the ride began, so nobody has to wait for that.
 */
internal class Aboard(private val pattern: Pattern, known: Vehicle?, private var driven: Boolean) {
    /** The vehicle they are on, as last reported. One that was known from the start ends no ride before it has come along. */
    var vehicle: Vehicle? = known
        private set
    private var sure = false
    private val track = ArrayDeque<Fix>()
    /** When the phone was last driven, and since when and from where without a long break. */
    private var drivenAt = 0L
    private var drivenSince = 0L
    private var drivenFrom: Point? = null
    /** The moment after the last position beside the route. */
    private var besideAt: Long? = null
    /** True once the vehicle has driven: before that they are waiting, and nothing tells whether they have got off. */
    private var underWay = false
    /** The same for the whole ride, even if it was gone on with. */
    var hasDriven = false
        private set
    private var movedAt: Long? = null
    private var movedTo: Point? = null
    /** The last report that had our vehicle where the phone was, and how many in a row have had it elsewhere since. */
    private var metAt = 0L
    private var alone = 0
    private var judgedAt = 0L
    /** Where a vehicle of the line was last seen side by side with the phone, and how far the two have come together. */
    private class Met(val at: Point, val metres: Double)
    private val met = HashMap<String, Met>().apply { known?.let { put(it.id, Met(it.at, if (driven) BEFORE else 0.0)) } }
    /** The vehicles of the line in the last answer, until somebody knows where the phone was at that time. */
    private var news: List<Vehicle> = emptyList()
    private var askedAt = 0L
    /** How often somebody has asked to find out which vehicle is ours, with an answer and at all, and whether the last request was one of these. */
    private var answered = 0
    private var asked = 0
    private var searching = false

    fun onFix(fix: Fix, now: Long, beside: Long?) {
        if (fix.accuracy > ROUGH || track.isNotEmpty() && fix.time <= track.last().time) return
        if (beside != null) besideAt = fix.time + 1
        if (driven) { driven = false; underWay = true; hasDriven = true; drivenAt = now; drivenSince = now; drivenFrom = fix.at }
        drivenOver(fix)?.let { from ->
            // They may have come by metro, or on another line. The ride begins on its route, and at first it may only creep.
            val there = hasDriven || from.time >= (besideAt ?: 0)
            if (now - drivenAt > (if (underWay) GAP else CREEP) || !there) { drivenSince = now; drivenFrom = if (there) from.at else fix.at }
            drivenAt = now
            if (beside == null) alone = 0
        }
        // One position far off looks like a drive for ten seconds. But the next ones are back where it began. And the first
        // ones of all may be a street away from the truth.
        if (now - drivenAt < GAP && now - drivenSince > 12_000 && drivenFrom!!.distanceTo(fix.at) > (if (hasDriven) 100.0 else DRIVEN)) { underWay = true; hasDriven = true }
        if (movedTo.let { it == null || it.distanceTo(fix.at) > 150 }) { movedAt = now; movedTo = fix.at }
        track.addLast(fix)
        while (track.first().time < fix.time - MEMORY) track.removeFirst()
        judge()
    }

    /**
     * The position from which the phone has been driven here: 40 metres in ten seconds, and as far as people walk in any
     * further ones, as positions may come only every 20 seconds. The vaguer they are the farther it must be, and if they
     * are not good it takes a minute to tell.
     */
    private fun drivenOver(fix: Fix): Fix? {
        val good = fix.accuracy <= GOOD
        val from = track.lastOrNull { fix.time - it.time >= (if (good) 10_000 else 60_000) && (!good || it.accuracy <= GOOD) } ?: return null
        val enough = 30 + (from.accuracy + fix.accuracy) / 2 + WALKING * ((fix.time - from.time) / 1000.0 - 10)
        return from.takeIf { it.at.distanceTo(fix.at) >= enough }
    }

    fun onVehicles(all: List<Vehicle>, now: Long) {
        if (searching) answered++
        searching = false
        news = all.filter { it.line == pattern.line && it.mode == pattern.mode && it.time < now + CLOCKS }
        judge()
    }

    private fun judge() {
        val line = news
        if (line.isEmpty() || track.isEmpty() || line.maxOf { it.time } > track.last().time) return
        news = emptyList()
        if (!sure) line.forEach(::compare)
        if (vehicle == null) return
        // Two of a line may drive nose to tail, and nobody can say which of them is ours. The nearer one decides.
        val (ours, apart) = line.filter { it.id in met }.mapNotNull { v -> apart(v)?.let { v to it } }.minByOrNull { it.second } ?: return
        if (ours.time <= judgedAt) return
        vehicle = ours
        judgedAt = ours.time
        if (apart <= TOGETHER) metAt = ours.time
        alone = if (apart >= FAR) maxOf(alone + 1, 2) else if (apart >= ELSEWHERE) alone + 1 else 0
    }

    /** Ours is the one that comes along: next to the phone here, and there, a good way on. */
    private fun compare(v: Vehicle) {
        val apart = apart(v) ?: return
        if (apart > ELSEWHERE) {
            met.remove(v.id)
            if (vehicle?.id == v.id) vehicle = null
        }
        if (apart > SIDE) return
        val metres = met[v.id]?.let { it.metres + it.at.distanceTo(v.at) } ?: 0.0
        met[v.id] = Met(v.at, metres)
        if (metres < ALONG) return
        vehicle = v
        sure = true
    }

    /**
     * Metres between a report and the way of the phone around that second, as clocks differ and reports are late. Null
     * if nobody knows where the phone was.
     */
    private fun apart(v: Vehicle): Double? {
        val from = v.time - CLOCKS
        val to = v.time + CLOCKS
        val around = track.filter { it.time in from..to }
        val way = (listOfNotNull(at(from)) + around.map { it.at } + listOfNotNull(at(to))).distinct()
        if (way.isEmpty()) return null
        val apart = if (way.size == 1) way.single().distanceTo(v.at) else Path(way).project(v.at).distance
        return apart - ((around.maxOfOrNull { it.accuracy } ?: 0.0) - GOOD).coerceAtLeast(0.0)
    }

    /** Where the phone was between two positions, unless they are too far apart to tell. */
    private fun at(time: Long): Point? {
        val i = track.indexOfFirst { it.time >= time }
        if (i < 1) return null
        val a = track[i - 1]
        val b = track[i]
        if (b.time - a.time > GAP) return null
        val f = (time - a.time).toDouble() / (b.time - a.time)
        return Point(a.at.x + (b.at.x - a.at.x) * f, a.at.y + (b.at.y - a.at.y) * f)
    }

    /** Since when it does not look like a ride along the route any more. Null before the vehicle has driven at all. */
    private fun doubt(beside: Long?) = if (underWay) minOf(drivenAt, beside ?: drivenAt) else null

    /** True while it is still to be found out which vehicle is ours. */
    val searches get() = underWay && !sure && answered < SEARCHES && asked < TRIES

    /** True if live positions are worth a request now. It counts as made. */
    fun asks(now: Long, beside: Long?): Boolean {
        val doubted = now - (doubt(beside) ?: return false)
        val search = searches && now - drivenAt < 30_000
        val pace = if (search) 30_000 else if (vehicle == null || doubted < DOUBT) return false else if (doubted < 4 * 60_000) 15_000 else 60_000
        if (now - askedAt < pace) return false
        askedAt = now
        searching = search
        if (search) asked++
        return true
    }

    /** True if they have got off, or if nobody could tell any more. */
    fun over(now: Long, beside: Long?): Boolean {
        if (now - (movedAt ?: now.also { movedAt = it }) > STANDSTILL) return true
        val doubted = now - (doubt(beside) ?: return false)
        return sure && alone >= 2 && doubted > DOUBT ||
            beside != null && now - maxOf(beside, drivenAt) > GOT_OFF && now - metAt > COMPANY ||
            now - maxOf(drivenAt, metAt) > NOT_DRIVEN && !(beside == null && isElsewhere)
    }

    /** Answers have come, and none had a vehicle of the line at the phone: they were driven here on another one, and wait. */
    private val isElsewhere get() = !sure && answered >= 3 && met.isEmpty()

    /** True if our vehicle is known and nobody has seen it with the phone since that left the route, or at the last look. */
    fun elsewhere(beside: Long?) = sure && (alone > 0 || beside != null && metAt < beside)

    /** The rider says they are still aboard: what made it look otherwise must happen anew. If it was our vehicle, it is not ours. */
    fun again() {
        if (alone >= 2) { vehicle = null; sure = false; answered = 0; asked = 0; met.clear() }
        alone = 0
        underWay = false
        drivenAt = 0
        movedAt = null
        movedTo = null
    }

    private companion object {
        /** Metres of accuracy: a position that is good, and one that says at least roughly where the phone was. */
        const val GOOD = 40.0
        const val ROUGH = 100.0
        /** Metres a second. */
        const val WALKING = 1.7
        /** Milliseconds. */
        const val MEMORY = 4 * 60_000L
        const val CLOCKS = 20_000L
        /** Two positions farther apart than this do not say where the phone was in between. */
        const val GAP = 45_000L
        /** A stop between its first metres may last so long. */
        const val CREEP = 3 * GAP
        /** Metres from the way of the phone at which a vehicle may be ours, is with it, is elsewhere, and has certainly left. */
        const val SIDE = 40.0
        const val TOGETHER = 60.0
        const val ELSEWHERE = 120.0
        const val FAR = 250.0
        /** Metres that it has to come along. */
        const val ALONG = 300.0
        /** As much of that as it has done already if it was known when the ride began. */
        const val BEFORE = 150.0
        const val SEARCHES = 6
        const val TRIES = 10
        /** Metres on wheels that nobody runs, and no first position is off by. */
        const val DRIVEN = 200.0
        /** Milliseconds without being driven, or beside the route, before anybody asks where the vehicle is. */
        const val DOUBT = 60_000L
        /** Not driven beside the route. A detour is driven. */
        const val GOT_OFF = 90_000L
        /** For how long a report that had the two together holds, when the next ones may go missing. */
        const val COMPANY = 3 * 60_000L
        /** Not driven, and no word of the vehicle: a house, the metro, a walk along the street. */
        const val NOT_DRIVEN = 10 * 60_000L
        /** Whatever anybody says: no use listening for hours. */
        const val STANDSTILL = 30 * 60_000L
    }
}
