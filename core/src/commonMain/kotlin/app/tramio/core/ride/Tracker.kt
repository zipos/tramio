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
        if (hit.distance <= beside) {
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
        val again = if (gap > 20 || awaySince != null) entry(fix, beside)?.takeIf { lost || it > fixAlong - BACK } else null
        if (again != null) settle(again, fix) else away(fix.time)
    }

    /** Where to join the route: a pass that runs the way the phone is moving, the first of equals. */
    private fun entry(fix: Fix, beside: Double): Double? {
        val heading = fix.heading?.takeIf { (fix.speed ?: 0.0) > 2.5 }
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
        doubted = null
    }

    private fun away(time: Long) {
        if (awaySince == null) awaySince = time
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
        /** Seconds without a position before the timetable takes over, and until it gives up. */
        const val SILENT = 8.0
        const val LOST = 150.0
    }
}
