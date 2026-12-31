package app.tramio.core.ride

import app.tramio.core.Fix
import app.tramio.core.geo.Point
import app.tramio.core.geo.turn
import app.tramio.core.network.Pattern
import kotlin.math.abs

/**
 * Follows the vehicle along its route. The only unknown is one number, the metres travelled, so a
 * position is read as "how far along", never as "where on the map". Between positions, and in
 * tunnels, it goes on at the pace of the timetable for a while.
 */
class Tracker(private val pattern: Pattern) {
    /** Metres along the route, or null before the first believable position. */
    var along: Double? = null
        private set
    var lastFix: Long = 0
        private set
    /** Since when positions have been away from the route. */
    var awaySince: Long? = null
        private set
    /** Metres a second, smoothed. */
    var speed: Double = 0.0
        private set
    /** Since when it has been standing. A speed that flickers does not change that back and forth. */
    var stoodSince: Long? = null
        private set
    /** The last position that was on the route. */
    var lastAt: Point? = null
        private set
    private var fixAlong = 0.0
    private var doubted: Pair<Double, Long>? = null
    /** The first of the positions beside the route that nothing has explained yet. */
    var strayAt: Long? = null
        private set
    private var lastStray = 0L
    /** Since when it has been moving against the route. */
    private var contraryAt: Long? = null
    /** Seen moving against the route. Standing still proves nothing until it moves the right way. */
    private var against = false
    /** Seconds until the next position, as somebody has asked for it, and since when they have wanted it that soon. */
    private var rest = 1
    private var askedAt = 0L

    /** The next position will not come before [seconds] have gone by: until then its silence says nothing. */
    fun expect(seconds: Int, now: Long) {
        if (seconds < rest) askedAt = now
        rest = seconds
    }

    /** Seconds of silence that are nothing unusual. After a longer rest the receiver has to find itself first. */
    private val usual get() = if (rest < 5) SILENT else rest + WARM

    fun onFix(fix: Fix) {
        if (fix.accuracy > USELESS || (lastFix != 0L && fix.time <= lastFix)) return
        val beside = NEAR + fix.accuracy.coerceAtMost(40.0)
        val known = along
        if (known == null) {
            val hit = entry(fix, beside)
            if (hit == null) away(fix.time) else settle(hit, fix)
            return
        }
        val gap = (fix.time - lastFix) / 1000.0
        val hit = pattern.path.project(fix.at, fixAlong - BACK, fixAlong + 60 + TOP_SPEED * gap)
        val moving = fix.heading?.takeIf { (fix.speed ?: 0.0) > MOVING }
        val contrary = moving != null && abs(turn(moving, pattern.path.headingAt(hit.along))) > 110
        // Where a route turns back on itself, one position while braking falls on the wrong leg of it.
        if (moving != null && contrary && hit.distance <= beside && !runs(fix.at, moving, beside)) {
            val since = contraryAt ?: fix.time.also { contraryAt = it }
            if (fix.time - since >= CONFIRMED) against = true
        }
        val unsure = against && moving == null
        if (hit.distance <= beside && !contrary && !unsure) {
            // One stray position far ahead is an echo between houses. Two that agree are real.
            val pace = (hit.along - fixAlong) / gap.coerceAtLeast(1.0)
            val stray = doubted
            if (pace > PLAUSIBLE && gap < 20 && (stray == null || abs(stray.first - hit.along) > 150)) {
                doubted = hit.along to fix.time
                return
            }
            settle(hit.along, fix)
            return
        }
        // After a tunnel it may be further on. After a while beside the route anything goes: a street that
        // the route uses twice may have been taken for the wrong time.
        val lost = awaySince?.let { fix.time - it > ASTRAY } == true
        val again = if (!unsure && (gap > maxOf(20.0, usual) || strayAt != null)) entry(fix, beside)?.takeIf { lost || it > fixAlong - BACK } else null
        if (again != null) settle(again, fix) else away(fix.time)
        if (awaySince != null) goes(fix.speed ?: speed, fix.time)
    }

    /** True if any part of the route near [at] runs the way [heading] points. */
    private fun runs(at: Point, heading: Double, beside: Double) =
        pattern.path.passes(at, beside, apart = 0.0).any { abs(turn(heading, pattern.path.headingAt(it.along))) < 70 }

    /** Where to join the route: a pass that runs the way the phone is moving, the first of equals. */
    private fun entry(fix: Fix, beside: Double): Double? {
        val heading = fix.heading?.takeIf { (fix.speed ?: 0.0) > MOVING }
        val passes = pattern.path.passes(fix.at, beside)
            .filter { heading == null || abs(turn(heading, pattern.path.headingAt(it.along))) < 70 }
        val nearest = passes.minOfOrNull { it.distance } ?: return null
        return passes.first { it.distance < nearest + SAME }.along
    }

    private fun settle(s: Double, fix: Fix) {
        lastAt = fix.at
        val gap = (fix.time - lastFix) / 1000.0
        if (lastFix != 0L && gap > 0) {
            val v = fix.speed ?: ((s - fixAlong) / gap).coerceIn(0.0, TOP_SPEED)
            goes(speed + (v - speed) * (gap / 2.5).coerceAtMost(1.0), fix.time)
        } else goes(fix.speed ?: 0.0, fix.time)
        // Standing still, positions wander a few metres back and forth; the vehicle does not.
        val wanders = s - fixAlong > -BACK && s - fixAlong < if (stoodSince == null) 0.0 else fix.accuracy.coerceIn(15.0, 25.0)
        if (!wanders || lastFix == 0L) fixAlong = s
        along = fixAlong
        lastFix = fix.time
        awaySince = null
        strayAt = null
        contraryAt = null
        against = false
        doubted = null
    }

    private fun goes(now: Double, time: Long) {
        speed = now
        if (speed < STILL) stoodSince = stoodSince ?: time else if (speed > GOES) stoodSince = null
    }

    /** One bad position at the mouth of a tunnel is no reason to be off the route, nor is one at each end. */
    private fun away(time: Long) {
        val since = strayAt.takeIf { awaySince != null || time - lastStray < TOGETHER }
        lastStray = time
        if (since == null) strayAt = time
        else if (awaySince == null && time - since >= CONFIRMED) awaySince = since
    }

    /** Moves on by the timetable when positions stop coming. */
    fun onTick(now: Long) {
        if (awaySince != null || !drivesOn(now)) return
        val blind = ((now - lastFix) / 1000.0).coerceAtMost(SILENT + LOST)
        along = pattern.alongAt(pattern.timeAt(fixAlong) + blind * 0.9).coerceAtLeast(fixAlong)
    }

    /** True while the position is an estimate. */
    fun isGuessing(now: Long) = along != null && now - maxOf(lastFix, askedAt) > usual * 1000

    /** It was moving when they stopped. Otherwise it is more likely that somebody has got off and gone down to the metro. */
    fun drivesOn(now: Long) = isGuessing(now) && speed >= MOVING

    companion object {
        private const val NEAR = 45.0
        private const val BACK = 60.0
        private const val TOP_SPEED = 25.0
        private const val PLAUSIBLE = 32.0
        /** Metres of accuracy from which a position is as good as none. */
        const val USELESS = 150.0
        /** Metres by which two passes must differ before the nearer one is the better one. */
        private const val SAME = 25.0
        /** Milliseconds beside the route after which its place on the route is open again. */
        private const val ASTRAY = 8_000L
        /** Milliseconds over which positions beside the route must agree to be believed. */
        private const val CONFIRMED = 5_000L
        /** Milliseconds between two positions beside the route that can still speak for each other. */
        private const val TOGETHER = 60_000L
        /** Metres a second from which the direction of movement can be trusted, and that nobody walks. */
        private const val MOVING = 2.5
        /** Metres a second below which it stands, and above which it goes again. */
        private const val STILL = 0.5
        private const val GOES = 1.2
        /** Seconds without a position before the timetable takes over, and until it gives up. */
        private const val SILENT = 8.0
        private const val LOST = 150.0
        /** Seconds that the first position after a rest may be late. */
        private const val WARM = 15.0
    }
}
