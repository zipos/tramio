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
    /** The last position that was on the route. */
    var lastAt: Point? = null
        private set
    private var fixAlong = 0.0
    private var doubted: Pair<Double, Long>? = null
    /** The first of the positions beside the route that nothing has explained yet. */
    private var strayAt: Long? = null
    private var lastStray = 0L
    /** Since when it has been moving against the route. */
    private var contraryAt: Long? = null
    /** Seen moving against the route. Standing still proves nothing until it moves the right way. */
    private var against = false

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
        // After a gap it may be further on. After a while beside the route anything goes: a street that
        // the route uses twice may have been taken for the wrong time.
        val lost = awaySince?.let { fix.time - it > ASTRAY } == true
        val again = if (!unsure && (gap > 20 || strayAt != null)) entry(fix, beside)?.takeIf { lost || it > fixAlong - BACK } else null
        if (again != null) settle(again, fix) else away(fix.time)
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
            speed += (v - speed) * (gap / 6.0).coerceAtMost(1.0)
        } else speed = fix.speed ?: 0.0
        // Standing still, positions wander a few metres back and forth; the vehicle does not.
        fixAlong = if (s < fixAlong && fixAlong - s < BACK && lastFix != 0L) fixAlong else s
        along = fixAlong
        lastFix = fix.time
        awaySince = null
        strayAt = null
        contraryAt = null
        against = false
        doubted = null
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
        val gap = (now - lastFix) / 1000.0
        if (along == null || awaySince != null || gap < SILENT) return
        val blind = (gap - SILENT).coerceAtMost(LOST)
        along = pattern.alongAt(pattern.timeAt(fixAlong) + blind * 0.9).coerceAtLeast(fixAlong)
    }

    /** True while the position is an estimate. */
    fun isGuessing(now: Long) = along != null && now - lastFix > SILENT * 1000

    companion object {
        private const val NEAR = 45.0
        private const val BACK = 60.0
        private const val TOP_SPEED = 25.0
        private const val PLAUSIBLE = 32.0
        private const val USELESS = 150.0
        /** Metres by which two passes must differ before the nearer one is the better one. */
        private const val SAME = 25.0
        /** Milliseconds beside the route after which its place on the route is open again. */
        private const val ASTRAY = 8_000L
        /** Milliseconds over which positions beside the route must agree to be believed. */
        private const val CONFIRMED = 5_000L
        /** Milliseconds between two positions beside the route that can still speak for each other. */
        private const val TOGETHER = 60_000L
        /** Metres a second from which the direction of movement can be trusted. */
        private const val MOVING = 2.5
        /** Seconds without a position before the timetable takes over, and until it gives up. */
        const val SILENT = 8.0
        const val LOST = 150.0
    }
}
