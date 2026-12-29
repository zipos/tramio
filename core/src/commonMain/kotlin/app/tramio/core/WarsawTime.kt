package app.tramio.core

/** Warsaw's calendar and clock, whatever the phone is set to. */
object WarsawTime {
    private const val HOUR = 3_600_000L
    private const val DAY = 86_400_000L

    /** Days since 1970-01-01 and seconds since midnight, both on Warsaw's clock. */
    fun dayAndSecond(time: Long): Pair<Int, Int> {
        val local = time + (if (isSummer(time)) 2 else 1) * HOUR
        return local.floorDiv(DAY).toInt() to (local.mod(DAY) / 1000).toInt()
    }

    /** Summer time runs from the last Sunday of March to the last Sunday of October, 01:00 UTC. */
    private fun isSummer(time: Long): Boolean {
        val year = yearOf(time.floorDiv(DAY).toInt())
        return time >= lastSunday(year, 3) * DAY + HOUR && time < lastSunday(year, 10) * DAY + HOUR
    }

    private fun lastSunday(year: Int, month: Int): Long {
        val last = day(year, month, 31)
        // 1970-01-01 was a Thursday, so day 3 was the first Sunday.
        return (last - (last - 3).mod(7)).toLong()
    }

    /** Days since 1970-01-01 of a date. */
    fun day(year: Int, month: Int, day: Int): Int {
        val y = if (month <= 2) year - 1 else year
        val era = y.floorDiv(400)
        val yoe = y - era * 400
        val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
        return era * 146_097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719_468
    }

    private fun yearOf(day: Int): Int {
        val z = day + 719_468
        val era = z.floorDiv(146_097)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        return yoe + era * 400 + if (doy >= 306) 1 else 0
    }
}
