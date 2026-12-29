package app.tramio.core.story

import app.tramio.core.network.Mode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
)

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
    val text: Words,
    val seconds: Seconds,
    /** Points on a street the vehicle has to run along, `[lat, lon]`. */
    val along: List<List<Double>>? = null,
    val heading: Heading? = null,
    val modes: List<Mode>? = null,
    val photo: Photo? = null,
    val then: Photo? = null,
)

@Serializable
data class StoryLibrary(
    /** Who speaks, shown in the app: the voice is synthetic. */
    val voice: String,
    val stories: List<Story>,
    /** Length of the short recordings "On your left." and "On your right." */
    val sideSeconds: Seconds = Seconds(1.0, 1.0),
)
