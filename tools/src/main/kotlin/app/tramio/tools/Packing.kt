package app.tramio.tools

import app.tramio.core.pack.Kind
import app.tramio.core.pack.Pack
import app.tramio.core.pack.PackFile
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString

/** What a server needs to hand out a city: a list of the files, and the files under names made of what is in them. */
object Packing {
    /** Everything in the app's content that is about the city. The rest, such as fonts and "on your left", stays with the app. */
    fun isCity(path: String) = path == "network.bin" || path == "library.json" || path.startsWith("stories/") || path.endsWith(".pmtiles")

    fun pack(city: String, content: File, out: File): Pack {
        val folder = File(out, city)
        val files = content.walk().filter { it.isFile }.map { it.relativeTo(content).path }.filter(::isCity).sorted().map { path ->
            val bytes = File(content, path).readBytes().toByteString()
            PackFile.of(path, bytes).also { write(File(folder, "f/${it.name}"), bytes.toByteArray(), squeeze = it.kind == Kind.BASE) }
        }.toList()
        check(files.count { it.kind == Kind.BASE } == 2 && files.any { it.kind == Kind.MAP }) { "$content is not a whole city" }
        val pack = Pack(city, files.joinToString { it.path + it.name }.encodeUtf8().sha256().hex().take(12), files)
        write(File(folder, Pack.LIST), Json.encodeToString(pack).encodeToByteArray(), squeeze = true)
        val wanted = files.map { it.name }.toSet()
        File(folder, "f").listFiles().orEmpty().filter { it.name.removeSuffix(".gz") !in wanted }.forEach { it.delete() }
        println("$city ${pack.version}: ${files.size} files, " + Kind.entries.joinToString { k -> "${k.name.lowercase()} %.1f MB".format(files.filter { it.kind == k }.sumOf { it.size } / 1e6) })
        return pack
    }

    /** What is not compressed already gets a smaller copy at its side, which nginx hands out instead (gzip_static). */
    private fun write(to: File, bytes: ByteArray, squeeze: Boolean) {
        to.parentFile.mkdirs()
        to.writeBytes(bytes)
        if (squeeze) GZIPOutputStream(File(to.path + ".gz").outputStream()).use { it.write(bytes) }
    }
}
