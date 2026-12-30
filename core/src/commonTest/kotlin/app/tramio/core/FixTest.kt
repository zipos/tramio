package app.tramio.core

import app.tramio.core.geo.Point
import kotlin.test.Test
import kotlin.test.assertEquals

class FixTest {
    private fun fix(x: Double, speed: Double? = 0.0, accuracy: Double = 8.0) = Fix(Point(x, 0.0), 0, accuracy, speed)

    @Test
    fun aPhoneThatLiesStillStaysWhereItIs() {
        assertEquals(0.0, fix(3.0).heldAt(fix(0.0)).at.x)
        // Farther than GPS may be wrong, or on the way: it has really moved.
        assertEquals(9.0, fix(9.0).heldAt(fix(0.0)).at.x)
        assertEquals(3.0, fix(3.0, speed = 5.0).heldAt(fix(0.0)).at.x)
        // Steps of a metre add up: it follows as soon as they have led out of the circle.
        assertEquals(8.0, (1..10).fold(fix(0.0)) { before, i -> fix(i.toDouble()).heldAt(before) }.at.x)
    }
}
