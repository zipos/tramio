package app.tramio.core.geo

import kotlin.math.abs
import kotlin.math.exp

/** A number on its way to another one. It sets off gently, and comes to rest there without going too far. */
internal class Follow(var at: Double, private val pull: Double, private val limit: Double = Double.MAX_VALUE) {
    var speed = 0.0; private set

    /** The next [dt] seconds, however long that is: a spring that is damped just enough not to swing. */
    fun step(goal: Double, dt: Double) {
        val x = at - goal
        val c = speed + pull * x
        val e = exp(-pull * dt)
        val to = goal + (x + c * dt) * e
        val fastest = limit * dt
        if (abs(to - at) > fastest) { speed = if (to > at) limit else -limit; at += speed * dt }
        else { speed = (speed - pull * c * dt) * e; at = to }
    }
}

/**
 * How a map follows a vehicle on its route: where it is, and which way is up. A position comes once a second, some
 * metres off, and a street is drawn as a line with corners. The map must show neither: it glides, it turns while
 * the vehicle turns, and it lies still when the vehicle stands.
 */
class Course(private val path: Path) {
    data class Pose(val along: Double, val bearing: Double)

    private var goal = 0.0
    private var along = Follow(0.0, 2.0)
    /** Which way the road goes, with some play, as in a steering wheel: small bends do not turn the map. */
    private var road = 0.0
    private var bearing = Follow(0.0, 1.5, TURNING)

    /** Where the map is, or is on its way to. Null before the first [step]. */
    var pose: Pose? = null; private set
    /** True once nothing moves any more, and nothing will until the vehicle does. */
    val rests get() = abs(along.at - goal) < 0.5 && abs(along.speed) < 0.3 && abs(bearing.at - road) < 0.5 && abs(bearing.speed) < 0.3

    /** The vehicle has got [to], [dt] seconds after the last step. While it [stands] it has not, whatever GPS says. */
    fun step(to: Double, stands: Boolean, dt: Double): Pose {
        val old = pose
        if (old == null || abs(to - along.at) > JUMP) return jump(to)
        if (!stands || abs(to - goal) > ADRIFT) goal = to
        if (rests) return old
        along.step(goal, dt)
        val off = turn(road, ahead())
        road += off - off.coerceIn(-PLAY, PLAY)
        bearing.step(road, dt)
        return Pose(along.at, (bearing.at % 360 + 360) % 360).also { pose = it }
    }

    /** The phone comes out of the pocket, or the line has just been chosen. */
    private fun jump(to: Double): Pose {
        goal = to
        along = Follow(to, 2.0)
        road = ahead()
        bearing = Follow(road, 1.5, TURNING)
        return Pose(to, road).also { pose = it }
    }

    /** The road right here: looking farther ahead, the map would turn while the vehicle still waits before the corner. */
    private fun ahead() = path.headingAt(along.at + 5, 50.0)

    private companion object {
        const val JUMP = 150.0
        /** Metres by which GPS moves a vehicle that stands. */
        const val ADRIFT = 8.0
        /** Degrees. */
        const val PLAY = 5.0
        /** Degrees a second: more than that makes people dizzy, and where a route turns back on itself it would be all of it at once. */
        const val TURNING = 30.0
    }
}
