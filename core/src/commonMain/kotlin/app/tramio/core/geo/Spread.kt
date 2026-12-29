package app.tramio.core.geo

/**
 * Which places have room for a picture of their own on a map, scale by scale. The rest are dots until
 * the map comes closer. [places] are in the order in which they get room, and what has room on a small
 * map keeps it on every larger one: nothing that is there goes away while somebody zooms in.
 *
 * [room] is how many metres of ground a picture takes at each scale, from the smallest map to the largest.
 * The [first] of the places are dealt with before all others, as if they were alone. The others get no
 * picture below the scale [later], however much room there is.
 */
class Spread(private val places: List<Point>, private val room: List<Double>, first: Int = 0, later: Int = 0) {
    private val from = IntArray(places.size) { room.size }

    init {
        for (scale in room.indices) deal(0 until first, scale)
        for (scale in later until room.size) deal(first until places.size, scale)
    }

    private fun deal(some: IntRange, scale: Int) {
        for (i in some) if (from[i] > scale && places.indices.none { it != i && crowds(it, i, scale) }) from[i] = scale
    }

    /** True if [other] has a picture, now or on some larger map, that would lie on one at [i] from this scale on. */
    private fun crowds(other: Int, i: Int, scale: Int): Boolean {
        val both = maxOf(scale, from[other])
        return both < room.size && places[other].distanceTo(places[i]) < room[both]
    }

    /** True if the place at [index] is a picture at this scale. */
    fun shows(index: Int, scale: Int) = from[index] <= scale
}
