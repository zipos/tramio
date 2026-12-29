package app.tramio.model

import app.tramio.core.Fix
import app.tramio.core.network.Pattern

/** A ride without leaving the sofa: drives a route by the timetable, faster than real if asked. */
class Demo(val pattern: Pattern, private val from: Double, private val began: Long, private val pace: Double) {
    fun fix(now: Long): Fix {
        val seconds = pattern.timeAt(from) + (now - began) / 1000.0 * pace
        val along = pattern.alongAt(seconds)
        val ahead = pattern.alongAt(seconds + 1)
        return Fix(pattern.path.at(along), now, 5.0, (ahead - along).coerceAtLeast(0.0), pattern.path.headingAt(along))
    }
}
