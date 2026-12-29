package app.tramio.core.live

import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Point
import app.tramio.core.geo.toLatLon
import app.tramio.core.geo.toPoint
import app.tramio.core.network.Mode
import app.tramio.core.network.Service
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

/** A stop the vehicle will call at; [sequence] counts from 0 at the start of its run. */
data class Call(val sequence: Int, val stop: String)

/** A tram or bus seen by the city's own GPS. */
data class Vehicle(
    val id: String,
    val line: String,
    val mode: Mode,
    val headsign: String?,
    val at: Point,
    val heading: Double?,
    /** When it was there, milliseconds since 1970. */
    val time: Long,
    val delaySeconds: Int,
    val calls: List<Call>,
    /** The number painted on the vehicle. */
    val number: String,
) {
    val service get() = Service.of(line, mode)
}

/**
 * Reads `positions/{bbox}` of the zbiorkom.live open API. Its licence asks for "Data: zbiorkom.live"
 * with a link wherever this data is shown: https://api.zbiorkom.live/api6-open/license
 */
object Zbiorkom {
    const val HOME = "https://zbiorkom.live"

    /**
     * The request for everything within [reach] metres. The box snaps to a coarse grid, so it says
     * which part of town the rider is in and no more.
     */
    fun url(around: Point, reach: Double = 1200.0): String {
        val grid = 1000.0
        val low = Point(floor((around.x - reach) / grid) * grid, floor((around.y - reach) / grid) * grid).toCorner()
        val high = Point(ceil((around.x + reach) / grid) * grid, ceil((around.y + reach) / grid) * grid).toCorner()
        return "https://api.zbiorkom.live/api6-open/warsaw/positions/$low,$high"
    }

    private fun Point.toCorner(): String = toLatLon().let { "${it.lon.short()},${it.lat.short()}" }

    private fun Double.short() = (this * 10_000).roundToLong() / 10_000.0

    fun parse(text: String): List<Vehicle> = json.decodeFromString<Answer>(text).positions.mapNotNull { p ->
        val mode = when (p.vehicle.type) { "0" -> Mode.TRAM; "3" -> Mode.BUS; else -> return@mapNotNull null }
        val (lon, lat) = p.location
        Vehicle(
            id = "${p.vehicle.agency}:${p.vehicle.type}:${p.vehicle.id}",
            line = p.routeName,
            mode = mode,
            headsign = p.headsign,
            at = LatLon(lat, lon).toPoint(),
            heading = p.bearing,
            time = p.timestamp,
            delaySeconds = (p.delay / 1000).toInt(),
            calls = p.upcomingStops.map { Call(it.sequence, it.name) },
            number = p.vehicle.id,
        )
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private class Answer(val positions: List<Position>)
    @Serializable private class Position(
        val vehicle: Machine,
        val routeName: String,
        val location: List<Double>,
        val timestamp: Long,
        val bearing: Double? = null,
        val delay: Long = 0,
        val headsign: String? = null,
        val upcomingStops: List<Upcoming> = emptyList(),
    )
    @Serializable private class Machine(val id: String, val type: String, val agency: String)
    @Serializable private class Upcoming(val sequence: Int, val name: String)
}
