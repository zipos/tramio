package app.tramio.core.story

import app.tramio.core.geo.LatLon
import app.tramio.core.geo.Point
import app.tramio.core.geo.toPoint
import app.tramio.core.network.Mode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
enum class Language { @SerialName("pl") PL, @SerialName("en") EN }

@Serializable
data class Words(val pl: String, val en: String) {
    operator fun get(language: Language) = if (language == Language.PL) pl else en
}

@Serializable
data class Seconds(val pl: Double, val en: Double) {
    operator fun get(language: Language) = if (language == Language.PL) pl else en
}

@Serializable
data class Place(val lat: Double, val lon: Double)

@Serializable
data class Heading(val deg: Double, val tolerance: Double)

@Serializable
data class Photo(
    val file: String,
    val width: Int,
    val height: Int,
    val caption: Words,
    val author: String,
    val licence: String,
    val licenceUrl: String? = null,
    val source: String,
    val year: Int? = null,
    /** The point that must stay visible when the picture is cropped, from the top left, 0 to 1. */
    val focus: List<Double> = listOf(0.5, 0.5),
) {
    /** The same cut to a small square, for pins and lists. Only the photo of the present has one. */
    val thumb get() = file.substringBeforeLast('/') + "/thumb.webp"
}

/** What a story is about. A rider can choose among these. */
@Serializable
enum class Topic {
    /** Water, heat, power, machines: how the city works. */
    @SerialName("how") HOW,
    /** Trams, metro, trains and the routes they take. */
    @SerialName("rails") RAILS,
    @SerialName("towers") TOWERS,
    /** What makes no sense until somebody explains it. */
    @SerialName("glitches") GLITCHES,
    /** Why a place is called that, and what people really call it. */
    @SerialName("names") NAMES,
    /** Film, television, music, games. */
    @SerialName("screen") SCREEN,
    @SerialName("food") FOOD,
    /** Murals, neon signs, art in the street. */
    @SerialName("walls") WALLS,
    @SerialName("wild") WILD,
    @SerialName("work") WORK,
    /** What is being built. */
    @SerialName("soon") SOON,
    /** The only one with wars and kings in it. */
    @SerialName("history") HISTORY,
}

/** Titles of the Wikipedia articles to go on reading in. Not every subject has one in both languages. */
@Serializable
data class Wiki(val pl: String? = null, val en: String? = null)

class Article(val language: Language, val url: String)

/** The article in the rider's language, or else in the other one. */
fun Wiki.link(language: Language): Article? {
    fun article(l: Language) = (if (l == Language.PL) pl else en)?.let { Article(l, "https://${l.name.lowercase()}.wikipedia.org/wiki/${escaped(it.replace(' ', '_'))}") }
    return article(language) ?: article(if (language == Language.PL) Language.EN else Language.PL)
}

/** [text] as a part of an address. */
fun escaped(text: String) = buildString {
    for (b in text.encodeToByteArray()) {
        val c = b.toInt().toChar()
        if (b > 0 && (c.isLetterOrDigit() || c in "-_.~()!*,:;@")) append(c) else append('%').append((b.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0'))
    }
}

/** A film about it on YouTube: in English, on a channel that very many people watch. */
@Serializable
data class Video(val id: String, val by: String, val title: String) {
    val url get() = "https://www.youtube.com/watch?v=$id"
}

/** The same text read by another voice than the usual one, in `<language>-<voice>.m4a`. */
@Serializable
data class Reading(val voice: String, val language: Language, val seconds: Double)

/** Something worth hearing at a place, on whatever line you happen to pass it. */
@Serializable
data class Story(
    val id: String,
    /** Stories about the same subject share a group; one ride tells at most one of them. */
    val group: String,
    val name: Words,
    val place: Place,
    /** True if a rider can find it with "on your right". */
    val pointsAt: Boolean,
    /** True if it only makes sense at the very place: "the river is below us". */
    val here: Boolean = false,
    /** How far from the place a route may run for the story to make sense, in metres. */
    val reachM: Double,
    /** 0 to 100. */
    val priority: Int,
    val memorial: Boolean = false,
    /** One or two, the main one first. */
    val topics: List<Topic> = emptyList(),
    /** The strand of the city's past it belongs to, if any: no ride should tell only one of them. */
    val strand: String? = null,
    val wiki: Wiki? = null,
    val video: Video? = null,
    val text: Words,
    val seconds: Seconds,
    /** Recordings by somebody else. Few stories have any so far. */
    val readings: List<Reading> = emptyList(),
    /** Points on a street the vehicle has to run along, `[lat, lon]`. */
    val along: List<List<Double>>? = null,
    val heading: Heading? = null,
    val modes: List<Mode>? = null,
    val photo: Photo? = null,
    val then: Photo? = null,
) {
    /** The place on the ground, in metres. */
    @Transient val at = LatLon(place.lat, place.lon).toPoint()
}

@Serializable
data class StoryLibrary(
    /** Who speaks, shown in the app: the voice is synthetic. */
    val voice: String,
    val stories: List<Story>,
    /** Length of the short recordings "On your left." and "On your right." */
    val sideSeconds: Seconds = Seconds(1.0, 1.0),
) {
    /** The places no farther than so many [metres] from a point, and how far they are. The nearest one comes first. */
    fun near(at: Point, metres: Double): List<Pair<Story, Double>> = stories.map { it to it.at.distanceTo(at) }.filter { it.second < metres }.sortedBy { it.second }
}
