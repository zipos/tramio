package app.tramio.tools

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Puts everything the app carries into one folder, the same for Android, iOS and the laptop:
 * network.bin, library.json, licences.txt, stories/<id>/, voice/, map/.
 */
object Content {
    fun assemble(content: File, licences: File, out: File) {
        val library = Library.read(File(content, "stories"))
        val wanted = mutableMapOf<String, File>()
        wanted["network.bin"] = File(content, "network.bin")
        for (s in library.stories) {
            for (name in listOf("pl.m4a", "en.m4a") + s.readings.map { "${it.language.name.lowercase()}-${it.voice}.m4a" }) wanted["stories/${s.id}/$name"] = File(content, "stories/${s.id}/$name")
            for (file in listOfNotNull(s.photo?.file, s.photo?.thumb, s.then?.file)) wanted["stories/$file"] = File(content, "stories/$file")
        }
        File(content, "voice").listFiles().orEmpty().filter { it.extension == "m4a" }.forEach { wanted["voice/${it.name}"] = it }
        val map = File(content, "map")
        listOf("warsaw.pmtiles", "style-light.json", "style-dark.json").forEach { wanted["map/$it"] = File(map, it) }
        File(map, "fonts").walk().filter { it.extension == "pbf" }.forEach { wanted["map/" + it.relativeTo(map).path] = it }

        val missing = wanted.filterValues { !it.isFile }
        check(missing.isEmpty()) { "Missing: ${missing.keys.joinToString()}" }
        out.walkBottomUp().filter { it.isFile && it.relativeTo(out).path !in wanted }.forEach { it.delete() }
        for ((name, from) in wanted) {
            val to = File(out, name)
            if (to.exists() && to.length() == from.length() && to.lastModified() >= from.lastModified()) continue
            to.parentFile.mkdirs()
            from.copyTo(to, overwrite = true)
        }
        File(out, "licences.txt").writeText(licences(licences))
        File(out, "library.json").writeText(Json.encodeToString(library))
        println("${library.stories.size} stories, ${library.stories.count { it.photo != null }} with a photo, ${out.walk().filter { it.isFile }.sumOf { it.length() } / 1_000_000} MB")
    }

    /** The licences of what others have made, for a page in the settings: a form feed before each, its first line says what it is for. */
    fun licences(folder: File) = File(folder, "index.txt").readLines().filter { it.isNotBlank() }.joinToString("\u000c") { row ->
        val (file, name) = row.split(" | ")
        // The originals break their lines at 80 letters, twice as many as fit on a phone.
        val paragraphs = File(folder, file).readText().split(Regex("\\n\\s*\\n")).map { it.replace(Regex("(?m)^\\s*[-=]{5,}\\s*$"), "").trim().replace(Regex("\\s*\\n\\s*"), " ") }.filter { it.any(Char::isLetter) }
        (listOf(name) + paragraphs).joinToString("\n")
    }
}
