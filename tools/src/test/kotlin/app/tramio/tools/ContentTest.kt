package app.tramio.tools

import app.tramio.core.story.Language
import app.tramio.core.story.Topic
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the app carries: texts, recordings, pictures and their licences. */
class ContentTest {
    private val content = File(System.getProperty("content"))
    private val library = Library.read(File(content, "stories"))
    private fun json(id: String, name: String) = Json.parseToJsonElement(File(content, "stories/$id/$name").readText()).jsonObject

    @Test fun everyRecordingSaysTheTextOnTheScreen() {
        val wrong = library.stories.flatMap { s ->
            val text = json(s.id, "story.json").getValue("text").jsonObject
            val voice = json(s.id, "voice.json")
            listOf("pl", "en").filter { l ->
                val hash = MessageDigest.getInstance("SHA-256").digest(Library.spoken(text.getValue(l).jsonPrimitive.content).toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
                voice.getValue(l).jsonObject.getValue("text").jsonPrimitive.content != hash || File(content, "stories/${s.id}/$l.m4a").length() < 20_000
            }.map { "${s.id} $it" }
        }
        assertEquals(emptyList(), wrong, "run tooling/record.py")
    }

    /** Voices to compare read the same text as the usual one, and take about as long: the ride plans with its length. */
    @Test fun everyReadingIsOfTheSameText() {
        for (s in library.stories.filter { it.readings.isNotEmpty() }) {
            val voice = json(s.id, "voice.json")
            for (r in voice.getValue("readings").jsonArray.map { it.jsonObject }) {
                val l = r.getValue("language").jsonPrimitive.content
                assertEquals(voice.getValue(l).jsonObject.getValue("text"), r.getValue("text"), "${s.id} $l ${r.getValue("voice")}")
            }
            for (r in s.readings) {
                assertTrue(File(content, "stories/${s.id}/${r.language.name.lowercase()}-${r.voice}.m4a").length() > 20_000, "${s.id} ${r.voice}")
                assertTrue(r.seconds in s.seconds[r.language] - 8..s.seconds[r.language] + 8, "${s.id} ${r.language} ${r.voice}: ${r.seconds} s, usually ${s.seconds[r.language]}")
            }
        }
    }

    @Test fun textsFitTheirPlace() {
        for (s in library.stories) for (l in Language.entries) {
            assertTrue(s.seconds[l] in 6.0..45.0, "${s.id} takes ${s.seconds[l]} s")
            assertTrue('{' !in s.text[l] && '|' !in s.text[l], "${s.id} shows its pronunciation marks")
            assertTrue(s.name[l].length in 2..42, "${s.id}: the name is too long for one line")
        }
        assertEquals(library.stories.size, library.stories.map { it.id }.toSet().size)
    }

    @Test fun everyPictureMayBeShownAndSaysWhoseItIs() {
        val free = Regex("""(CC0.*|CC BY(-SA)? [1-4]\.\d.*|Public domain.*|Domena publiczna.*|PD.*)""")
        for (p in library.stories.flatMap { listOfNotNull(it.photo, it.then) }) {
            val file = File(content, "stories/${p.file}")
            assertTrue(file.length() in 5_000..400_000, "${p.file}: ${file.length()} bytes")
            assertTrue(free.matches(p.licence), "${p.file}: ${p.licence}")
            assertTrue(p.author.isNotBlank() && p.source.startsWith("https://"), p.file)
            assertTrue(p.focus.size == 2 && p.focus.all { it in 0.0..1.0 }, p.file)
        }
    }

    /** Worth leaving the app for: about half a million people have watched it. */
    @Test fun everyFilmIsWidelyKnown() {
        for (s in library.stories) {
            val film = s.video ?: continue
            val noted = json(s.id, "story.json").getValue("video").jsonObject
            assertTrue(Regex("[A-Za-z0-9_-]{11}").matches(film.id) && film.by.length in 2..24 && film.title.isNotBlank(), "${s.id}: $film")
            assertTrue(noted.getValue("views").jsonPrimitive.long >= 450_000, "${s.id}: too few have seen it")
            assertTrue(Regex("""20\d\d-\d\d-\d\d""").matches(noted.getValue("checkedAt").jsonPrimitive.content), s.id)
        }
    }

    /** Someone picks these in the settings, so each topic has to hold more than a handful. */
    @Test fun everyStoryHasItsTopicsAndNoneIsNearlyEmpty() {
        val strands = setOf("royal", "partitions", "interwar", "occupation", "ghetto", "uprising-1944", "jewish-warsaw", "communist", "after-1989")
        for (s in library.stories) {
            assertTrue(s.topics.size in 1..2 && s.topics.toSet().size == s.topics.size, "${s.id}: ${s.topics}")
            assertTrue(s.strand == null || s.strand in strands, "${s.id}: ${s.strand}")
            for (title in listOfNotNull(s.wiki?.pl, s.wiki?.en)) assertTrue(title.isNotBlank() && "_" !in title && "://" !in title, "${s.id}: $title")
        }
        for (topic in Topic.entries) assertTrue(library.stories.count { topic in it.topics } >= 5, "$topic")
    }

    @Test fun mostStoriesAreOnSomeRoute() {
        val network = loadNetwork(File(content, "network.bin"))
        val never = library.stories.filter { s ->
            network.near(app.tramio.core.geo.LatLon(s.place.lat, s.place.lon).let { app.tramio.core.geo.Point((it.lon - 21.01) * 68_325.0, (it.lat - 52.23) * 111_271.7) }).none { p ->
                app.tramio.core.ride.Programme(p, app.tramio.core.story.StoryLibrary("", listOf(s)), Language.PL).cues.isNotEmpty()
            }
        }
        assertEquals(emptyList(), never.map { it.id }, "no line passes these")
    }
}
