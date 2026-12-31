package app.tramio.core

import app.tramio.core.geo.Course
import app.tramio.core.geo.Path
import app.tramio.core.geo.Point
import app.tramio.core.geo.turn
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CourseTest {
    /** 500 metres to the north, and then as far to the east. */
    private val corner = Path(listOf(Point(0.0, 0.0), Point(0.0, 500.0), Point(500.0, 500.0)))
    private val random = Random(7)

    /** Drives at [pace] metres a second with positions a few metres off, and gives what the map does each second: metres driven, and its pose. */
    private fun drive(path: Path, from: Double, to: Double, pace: Double): List<Pair<Double, Course.Pose>> {
        val course = Course(path)
        var s = from
        var fix = from
        var off = 0.0
        return buildList {
            while (s < to) {
                s += pace
                // GPS is off by a few metres, and a second later by nearly the same. As the tracker does it, it never goes back.
                off = 0.93 * off + random.nextDouble(-1.6, 1.6)
                fix = maxOf(fix, s + off)
                add(s to course.step(fix, stands = false, 1.0))
            }
        }
    }

    @Test fun turnsWithTheVehicleAndNotBefore() {
        for (pace in listOf(1.0, 2.0, 3.0, 8.0)) {
            val way = drive(corner, 200.0, 800.0, pace)
            val before = way.last { it.first <= 475 }.second.bearing
            assertTrue(abs(turn(0.0, before)) < 12, "at $pace m/s it has turned by $before 25 m before the corner")
            assertTrue(abs(turn(90.0, way.first { it.first >= 500 + 25 + 3 * pace }.second.bearing)) < 20, "at $pace m/s")
        }
    }

    @Test fun turnsInOneMovement() {
        for (pace in listOf(1.0, 2.0, 3.0)) {
            val turns = drive(corner, 300.0, 700.0, pace).zipWithNext { a, b -> turn(a.second.bearing, b.second.bearing) }
            val jolt = turns.zipWithNext { a, b -> abs(b - a) }.max()
            assertTrue(jolt < 8, "at $pace m/s the turning changes by $jolt degrees a second")
            // It does not stand still in the middle of the corner either.
            val turning = turns.indices.filter { abs(turns[it]) > 0.5 }
            assertTrue(turning.last() - turning.first() < turning.size * 1.6, "at $pace m/s it turns ${turning.size} times in ${turning.last() - turning.first()} seconds")
        }
    }

    @Test fun movesAllTheTimeWhileTheVehicleCrawls() {
        val steps = drive(corner, 100.0, 400.0, 1.0).drop(5).zipWithNext { a, b -> b.second.along - a.second.along }
        assertTrue(steps.count { it < 0.1 } < steps.size / 8, "it stands ${steps.count { it < 0.1 }} of ${steps.size} seconds")
    }

    @Test fun aSidestepInTheDrawingTurnsNothing() {
        val kinked = Path(listOf(Point(0.0, 0.0), Point(0.0, 300.0), Point(4.0, 310.0), Point(4.0, 600.0)))
        assertTrue(drive(kinked, 100.0, 500.0, 6.0).all { abs(turn(0.0, it.second.bearing)) < 3 })
    }

    @Test fun comesToRestAtARedLight() {
        val course = Course(corner)
        var s = 300.0
        repeat(20) { s += 8; course.step(s, stands = false, 1.0) }
        repeat(8) { course.step(s + random.nextDouble(0.0, 5.0), stands = true, 1.0) }
        assertTrue(course.rests)
        val still = course.pose
        repeat(60) { assertEquals(still, course.step(s + random.nextDouble(0.0, 5.0), stands = true, 1.0)) }
    }

    @Test fun whereARouteTurnsBackTheMapDoesNotSpin() {
        val back = Path(listOf(Point(0.0, 0.0), Point(0.0, 400.0), Point(12.0, 400.0), Point(12.0, 0.0)))
        val turns = drive(back, 200.0, 700.0, 8.0).zipWithNext { a, b -> abs(turn(a.second.bearing, b.second.bearing)) }
        assertTrue(turns.max() <= 30.01, "${turns.max()}")
    }

    @Test fun outOfThePocketItIsThereAtOnce() {
        val course = Course(corner)
        course.step(100.0, stands = false, 1.0)
        assertEquals(Course.Pose(800.0, 90.0), course.step(800.0, stands = false, 1.0))
    }
}
