package app.tramio.model

import app.tramio.core.Fix
import app.tramio.core.network.Pattern

/**
 * A ride without leaving the sofa: drives a route by the timetable, faster than real if asked. If the
 * phone puts the app to sleep, the vehicle waits.
 */
class Demo(val pattern: Pattern, from: Double, private var last: Long, private val pace: Double) {
    private var seconds = pattern.timeAt(from)

    fun fix(now: Long): Fix {
        seconds += (now - last).coerceIn(0, 2000) / 1000.0 * pace
        last = now
        val along = pattern.alongAt(seconds)
        val ahead = pattern.alongAt(seconds + 1)
        return Fix(pattern.path.at(along), now, 5.0, (ahead - along).coerceAtLeast(0.0), pattern.path.headingAt(along))
    }
}
