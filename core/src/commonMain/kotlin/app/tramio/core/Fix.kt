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
)
