package app.tramio.core

import app.tramio.core.geo.Path
import app.tramio.core.geo.Point
import app.tramio.core.geo.toLatLon
import app.tramio.core.network.Mode
import app.tramio.core.network.Network
import app.tramio.core.network.Pattern
import app.tramio.core.network.Stop
import app.tramio.core.story.Place
import app.tramio.core.story.Seconds
import app.tramio.core.story.Story
import app.tramio.core.story.StoryLibrary
import app.tramio.core.story.Topic
import app.tramio.core.story.Words

/** A small town with streets that a test can hold in its head. Speeds are 10 m/s, stops 500 m apart. */
object Sample {
    val NOON = City.millis(12, 0)

    object City {
        /** Tuesday 29 December 2026 by Warsaw's clock. */
        val day = WarsawTime.day(2026, 12, 29)
        fun millis(hour: Int, minute: Int, second: Int = 0) = day * 86_400_000L + ((hour - 1) * 3600L + minute * 60 + second) * 1000
    }

    fun pattern(id: Int, line: String, headsign: String, vararg corners: Point, mode: Mode = Mode.BUS, everyMinutes: Int = 10): Pattern {
        val path = Path(corners.toList())
        val n = (path.length / 500).toInt()
        val along = DoubleArray(n + 1) { path.length * it / n }
        return Pattern(
            id, line, mode, headsign, along.mapIndexed { i, s -> Stop("$id-$i", "$headsign $i", path.at(s)) }, along,
            DoubleArray(n + 1) { along[it] / 10 }, path, mapOf(0 to IntArray(18 * 60 / everyMinutes) { 5 * 60 + it * everyMinutes }),
        )
    }

    /** East along a street, 6 km. */
    val east = pattern(0, "1", "East", Point(0.0, 0.0), Point(6000.0, 0.0))
    val west = pattern(1, "1", "West", Point(6000.0, 0.0), Point(0.0, 0.0))
    /** Shares the first 2 km with line 1, then turns north. */
    val north = pattern(2, "2", "North", Point(0.0, 0.0), Point(2000.0, 0.0), Point(2000.0, 4000.0))
    /** Runs beside line 1, 400 m to the south. */
    val beside = pattern(3, "3", "Beside", Point(0.0, -400.0), Point(6000.0, -400.0))
    val network = Network("test", listOf(east, west, north, beside).flatMap { it.stops }, listOf(east, west, north, beside), mapOf(City.day to intArrayOf(0)))

    fun story(id: String, x: Double, y: Double, seconds: Double = 20.0, priority: Int = 50, group: String = id, pointsAt: Boolean = true, here: Boolean = false, reach: Double = 100.0, along: List<Point>? = null, modes: List<Mode>? = null, topics: List<Topic> = emptyList(), strand: String? = null) =
        Point(x, y).toLatLon().let { at ->
            Story(id, group, Words(id, id), Place(at.lat, at.lon), pointsAt, here, reach, priority, text = Words(id, id), seconds = Seconds(seconds, seconds),
                along = along?.map { p -> p.toLatLon().let { listOf(it.lat, it.lon) } }, modes = modes, topics = topics, strand = strand)
        }

    fun library(vararg stories: Story) = StoryLibrary("nobody", stories.toList(), Seconds(1.0, 1.0))
}
