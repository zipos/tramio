package app.tramio.tools

import app.tramio.core.story.Photo
import app.tramio.core.story.Reading
import app.tramio.core.story.Seconds
import app.tramio.core.story.Story
import app.tramio.core.story.StoryLibrary
import app.tramio.core.story.Topic
import app.tramio.core.story.Video
import app.tramio.core.story.Wiki
import app.tramio.core.story.Words
import app.tramio.core.story.Heading
import app.tramio.core.story.Place
import app.tramio.core.network.Mode
import kotlinx.serialization.json.*
import java.io.File

/** Reads content/stories into the library the app carries. */
object Library {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(root: File): StoryLibrary {
        val stories = root.listFiles()!!.filter { it.isDirectory }.sorted().mapNotNull(::story)
        val side = File(root, "../voice/sides.json").takeIf { it.exists() }?.let { json.decodeFromString<Seconds>(it.readText()) }
        return StoryLibrary("Supertonic 3, ZONOS3 Mini", stories, side ?: Seconds(1.0, 1.1))
    }

    private fun story(dir: File): Story? {
        val s = json.parseToJsonElement(File(dir, "story.json").readText()).jsonObject
        if (s["retired"]?.jsonPrimitive?.booleanOrNull == true) return null
        val voice = json.parseToJsonElement(File(dir, "voice.json").readText()).jsonObject
        fun words(key: String) = s.getValue(key).jsonObject.let { Words(it.getValue("pl").jsonPrimitive.content, it.getValue("en").jsonPrimitive.content) }
        fun length(l: String) = voice.getValue(l).jsonObject.getValue("seconds").jsonPrimitive.double
        val photos = File(dir, "photo.json").takeIf { it.exists() }?.let { json.parseToJsonElement(it.readText()).jsonObject }
        fun photo(key: String) = photos?.get(key)?.takeIf { it !is JsonNull }?.let { json.decodeFromJsonElement<Photo>(it) }?.let { it.copy(file = "${dir.name}/${it.file}") }
        val text = words("text")
        return Story(
            id = dir.name,
            group = s.getValue("group").jsonPrimitive.content,
            name = words("name"),
            place = json.decodeFromJsonElement<Place>(s.getValue("place")),
            pointsAt = s.getValue("pointsAt").jsonPrimitive.boolean,
            here = s["here"]?.jsonPrimitive?.booleanOrNull == true,
            reachM = s.getValue("reachM").jsonPrimitive.double,
            priority = s.getValue("priority").jsonPrimitive.int,
            memorial = s["tone"]?.jsonPrimitive?.content == "memorial",
            topics = s["topics"]?.jsonArray?.map { json.decodeFromJsonElement<Topic>(it) }.orEmpty(),
            strand = s["strand"]?.jsonPrimitive?.contentOrNull,
            wiki = s["wiki"]?.let { json.decodeFromJsonElement<Wiki>(it) },
            video = s["video"]?.let { json.decodeFromJsonElement<Video>(it) },
            text = Words(shown(text.pl), shown(text.en)),
            seconds = Seconds(length("pl"), length("en")),
            readings = voice["readings"]?.let { json.decodeFromJsonElement<List<Reading>>(it) }.orEmpty(),
            along = s["along"]?.takeIf { it !is JsonNull }?.let { json.decodeFromJsonElement(it) },
            heading = s["heading"]?.takeIf { it !is JsonNull }?.let { json.decodeFromJsonElement<Heading>(it) },
            modes = s["modes"]?.takeIf { it !is JsonNull }?.jsonArray?.map { Mode.valueOf(it.jsonPrimitive.content.uppercase()) },
            photo = photo("photo"),
            then = photo("then"),
        )
    }

    /** `{1944|nineteen forty-four}`: the first half is for the eye, the second for the voice. */
    fun shown(text: String) = text.replace(Regex("""\{([^|{}]*)\|[^{}]*\}"""), "$1")
    fun spoken(text: String) = text.replace(Regex("""\{[^|{}]*\|([^{}]*)\}"""), "$1")
}
