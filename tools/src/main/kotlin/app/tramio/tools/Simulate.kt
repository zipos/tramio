package app.tramio.tools

import app.tramio.core.geo.turn
import app.tramio.core.network.Network
import app.tramio.core.recognise.Certainty
import app.tramio.core.recognise.Recogniser
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.random.Random

/** Boards [rides] random vehicles all over the city and asks the recogniser where it is. */
object Simulate {
    /** [offeredAfter] and [offer]: the first line shown as a possible one. [backwards]: seconds for which the way back was shown on top. */
    class Result(val sureAfter: Double?, val right: Boolean, val likelyRight: Boolean, val wrong: String?, val offeredAfter: Double?, val offer: Offer?, val backwards: Int)
    enum class Offer { RIGHT, OTHER_LINE, WAY_BACK }

    fun recognise(network: Network, rides: Int, live: Boolean, seed: Int = 1): List<Result> {
        val day = network.days.keys.min() + 1
        val city = City(network, day, Random(seed))
        val byTime = city.runs.filter { it.begins > 6 * 3600 && it.begins < 21 * 3600 && it.pattern.length > 3000 }
        val pick = Random(seed + 1)
        val chosen = List(rides) { byTime[pick.nextInt(byTime.size)] to pick.nextDouble() }
        return IntStream.range(0, rides).parallel().mapToObj { n ->
            val (run, where) = chosen[n]
            val board = run.begins + (run.ends - run.begins) * where * 0.7
            val nearby = city.runs.filter { it.begins < board + 400 && it.ends > board - 100 }
            val r = Recogniser(network)
            val phone = city.Phone(random = Random(seed * 100_003 + n))
            var sure: Double? = null
            var right = false
            var likely = false
            var wrong: String? = null
            var offeredAfter: Double? = null
            var offer: Offer? = null
            var backwards = 0
            var t = board
            while (t < minOf(board + 240, run.ends - 30)) {
                val here = run.pattern.path.at(run.alongAt(t))
                r.onFix(phone.fix(t, here))
                if (live && ((t - board) % 10).toInt() == 0) {
                    val asOf = t - 4
                    r.onVehicles(nearby.mapNotNull { it.seen(asOf, day) }.filter { it.at.distanceTo(here) < 1500 }, City.millis(day, t))
                }
                val g = r.guess(City.millis(day, t))
                val same = g.best?.pattern?.let { it.line == run.pattern.line && it.headsign == run.pattern.headsign } == true
                if (g.certainty != Certainty.LOOKING && t - board >= 60 && same) likely = true
                if (g.certainty != Certainty.LOOKING) {
                    val best = g.best!!
                    // Against the traffic: the path runs the other way where the vehicle is.
                    val back = abs(turn(run.pattern.path.headingAt(run.alongAt(t)), best.pattern.path.headingAt(best.along))) > 120
                    if (back) backwards++
                    if (offer == null) { offeredAfter = t - board; offer = if (same) Offer.RIGHT else if (back) Offer.WAY_BACK else Offer.OTHER_LINE }
                }
                if (g.certainty == Certainty.SURE) {
                    sure = t - board
                    right = same
                    if (!same) wrong = "${run.pattern} taken for ${g.best!!.pattern} (${"%.2f".format(g.best!!.probability)})"
                    break
                }
                t += 1
            }
            Result(sure, right, likely, wrong, offeredAfter, offer, backwards)
        }.toList()
    }

    fun report(name: String, all: List<Result>) {
        val sure = all.mapNotNull { it.sureAfter }.sorted()
        fun part(n: Int) = "%.1f%%".format(100.0 * n / all.size)
        println("$name: sure in 4 min ${part(sure.size)}, of these wrong ${all.count { it.sureAfter != null && !it.right }}; seconds until sure: half ${sure.getOrNull(sure.size / 2)}, 90% ${sure.getOrNull(sure.size * 9 / 10)}")
        val offered = all.mapNotNull { it.offeredAfter }.sorted()
        println("   first offer after ${offered.getOrNull(offered.size / 2)} s: right ${part(all.count { it.offer == Offer.RIGHT })}, another line on the same road ${part(all.count { it.offer == Offer.OTHER_LINE })}, the way back ${part(all.count { it.offer == Offer.WAY_BACK })}; the way back on top at some time ${part(all.count { it.backwards > 0 })}, ${"%.1f".format(all.sumOf { it.backwards }.toDouble() / all.size)} s a ride")
        all.mapNotNull { it.wrong }.take(8).forEach { println("   $it") }
    }
}
