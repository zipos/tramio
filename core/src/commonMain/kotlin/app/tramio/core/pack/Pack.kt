package app.tramio.core.pack

import app.tramio.core.story.Language
import kotlinx.serialization.Serializable
import okio.ByteString

/**
 * Everything that is one city's and not the app's, as its server lists it: the network, the stories
 * with their recordings and photos, the map. The app asks for the list first and then for the files.
 */
@Serializable
data class Pack(
    val city: String,
    /** Changes with every file. */
    val version: String,
    val files: List<PackFile>,
) {
    /** What the app cannot begin without. */
    val base get() = files.filter { it.kind == Kind.BASE }

    /** The whole city for somebody who listens in [language], in the order in which it is of use. */
    fun whole(language: Language) = files.filter { it.language == null || it.language == language }.sortedBy { it.kind }

    companion object {
        /** The number rises when an older app could not read the files any more. It then goes on with the list it knows. */
        const val LIST = "pack-1.json"
    }
}

enum class Kind { BASE, THUMB, RECORDING, PHOTO, MAP }

@Serializable
data class PackFile(
    /** Its name in the app's content: "stories/stadion/pl.m4a". */
    val path: String,
    val size: Long,
    /** Its name on the server and on the phone, made of what is in it. A changed file is a new one. */
    val name: String,
) {
    val kind get() = when {
        path.endsWith(".pmtiles") -> Kind.MAP
        path.endsWith(".m4a") -> Kind.RECORDING
        path.endsWith("thumb.webp") -> Kind.THUMB
        path.startsWith("stories/") -> Kind.PHOTO
        else -> Kind.BASE
    }

    /** Of a recording: "pl.m4a" and "pl-b.m4a" are Polish. */
    val language get() = if (kind != Kind.RECORDING) null else Language.entries.find { path.substringAfterLast('/').startsWith(it.name.lowercase()) }

    companion object {
        fun of(path: String, content: ByteString) = PackFile(path, content.size.toLong(), content.sha256().hex().take(20) + "." + path.substringAfterLast('.'))
    }
}
