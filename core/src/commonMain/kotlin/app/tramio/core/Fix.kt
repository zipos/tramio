package app.tramio.core

import app.tramio.core.geo.Point

/** One position from the phone. */
data class Fix(
    val at: Point,
    /** Milliseconds since 1970. */
    val time: Long,
    /** Radius in metres that holds the true position two times out of three. */
    val accuracy: Double,
    /** Metres a second, if the phone knows. */
    val speed: Double? = null,
    /** Degrees from north, if the phone knows. */
    val heading: Double? = null,
) {
    /**
     * The same position as [before] while the phone lies still. GPS never does, and a map that follows
     * it by a metre every second is drawn all the time and empties the battery.
     */
    fun heldAt(before: Fix?): Fix =
        if (before != null && (speed ?: 0.0) < 0.8 && at.distanceTo(before.at) < accuracy.coerceIn(5.0, 25.0)) copy(at = before.at) else this
}
