package app.tramio.tools

import app.tramio.core.network.Pattern
import app.tramio.core.ride.Amount
import app.tramio.core.ride.Programme
import app.tramio.core.ride.Taste
import app.tramio.core.story.Language
import java.io.File
import kotlin.random.Random

/** People who ride for so many [minutes] on any line, the busy ones more often: what they hear, and where they hear nothing. */
internal class Riders(private val minutes: Int) {
    private class Rider(val on: Pattern, val from: Double)

    private val library = Library.read(File("content/stories"))

    private val riders = run {
        val routes = loadNetwork().patterns.filter { it.seconds > minutes * 60 }
        val often = routes.runningFold(0) { sum, p -> sum + p.starts.values.maxOf { it.size } }
        val random = Random(5)
        List(COUNT) {
            val n = random.nextInt(often.last())
            val p = routes[often.indexOfLast { it <= n }]
            Rider(p, random.nextDouble(p.seconds - minutes * 60))
        }
    }

    private fun told(rider: Rider, taste: Taste) =
        Programme(rider.on, library, Language.PL, taste = taste).plan(rider.from).filter { it.start < rider.from + minutes * 60 }

    /** How much they hear, and about what. */
    fun mix() {
        for (amount in Amount.entries.reversed()) {
            val rides = riders.parallelStream().map { told(it, Taste(amount = amount)) }.toList()
            val told = rides.map { it.size }.sorted()
            val topics = rides.flatten().groupingBy { it.story.topics.first() }.eachCount()
            println("$amount: in $minutes minutes ${told[COUNT / 10]} to ${told[COUNT * 9 / 10]} stories, half of the rides at least ${told[COUNT / 2]}, none on ${told.count { it == 0 } * 100 / COUNT}% of them; speaking ${(rides.sumOf { r -> r.sumOf { it.cue.seconds } } / COUNT / minutes / 0.6).toInt()}% of the time")
            println("  " + topics.entries.sortedByDescending { it.value }.joinToString { "${it.key.name.lowercase()} ${it.value * 100 / told.sum()}%" })
        }
    }

    /**
     * The stops at which a story would end the silence for most of them, each reckoned without the
     * riders whom a stop above it has helped already: the places to look for the next stories.
     */
    fun silence(stops: Int = 40) {
        var silent = riders.parallelStream().filter { told(it, Taste()).isEmpty() }.toList().map { it to passes(it) }
        println("Nothing to hear on ${percent(silent.size)} of the rides of $minutes minutes. With a story at")
        for (n in 1..stops) {
            val (stop, _) = silent.flatMap { it.second }.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: break
            val (helped, rest) = silent.partition { stop in it.second }
            silent = rest
            val lines = helped.groupingBy { it.first.on.line }.eachCount().entries.sortedByDescending { it.value }.take(12)
            println("%3d. %-32s %s   %s".format(n, stop, percent(rest.size), lines.joinToString(" ") { it.key }))
        }
    }

    /** The stops at which there is time to tell something. */
    private fun passes(rider: Rider): Set<String> {
        val aboard = rider.from + 20..rider.from + minutes * 60 - 25
        return rider.on.stops.filterIndexed { i, _ -> rider.on.stopSeconds[i] in aboard }.mapTo(mutableSetOf()) { it.name }
    }

    private fun percent(rides: Int) = "%4.1f%%".format(java.util.Locale.ROOT, 100.0 * rides / COUNT)

    private companion object {
        const val COUNT = 6000
    }
}
