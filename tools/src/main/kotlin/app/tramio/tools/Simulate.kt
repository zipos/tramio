package app.tramio.tools

import app.tramio.core.network.Network
import app.tramio.core.recognise.Certainty
import app.tramio.core.recognise.Recogniser
import java.util.stream.IntStream
import kotlin.random.Random

/** Boards [rides] random vehicles all over the city and asks the recogniser where it is. */
object Simulate {
    class Result(val sureAfter: Double?, val right: Boolean, val likelyRight: Boolean, val wrong: String?)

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
            val phone = city.Phone()
            var sure: Double? = null
            var right = false
            var likely = false
            var wrong: String? = null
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
                if (g.certainty == Certainty.SURE) {
                    sure = t - board
                    right = same
                    if (!same) wrong = "${run.pattern} taken for ${g.best!!.pattern} (${"%.2f".format(g.best!!.probability)})"
                    break
                }
                t += 1
            }
            Result(sure, right, likely, wrong)
        }.toList()
    }

    fun report(name: String, all: List<Result>) {
        val sure = all.mapNotNull { it.sureAfter }.sorted()
        fun part(n: Int) = "%.1f%%".format(100.0 * n / all.size)
        println("$name: sure in 4 min ${part(sure.size)}, of these wrong ${all.count { it.sureAfter != null && !it.right }}; seconds until sure: half ${sure.getOrNull(sure.size / 2)}, 90% ${sure.getOrNull(sure.size * 9 / 10)}")
        all.mapNotNull { it.wrong }.take(8).forEach { println("   $it") }
    }
}
