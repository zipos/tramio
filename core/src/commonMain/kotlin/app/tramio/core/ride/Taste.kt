package app.tramio.core.ride

import app.tramio.core.story.Story
import app.tramio.core.story.Topic

/** How much a rider wants to hear. Fewer stories are better ones: the plan keeps those worth most. */
enum class Amount(
    /** Seconds of silence after each story. */
    val silence: Double,
) { FEW(300.0), SOME(120.0), MANY(40.0), ALL(7.0) }

/** What the rider has chosen in the settings. */
data class Taste(val topics: Set<Topic> = Topic.entries.toSet(), val amount: Amount = Amount.ALL) {
    fun wants(story: Story) = story.topics.isEmpty() || story.topics.any { it in topics }
}
