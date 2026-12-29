package app.tramio.core.network

import app.tramio.core.geo.Path
import app.tramio.core.geo.Point
import okio.BufferedSink
import okio.BufferedSource
import kotlin.math.roundToInt

/**
 * The network as one compact file. Whole decimetres and differences between neighbours, written as
 * variable-length numbers: the timetable of the whole city in a few megabytes.
 */
object NetworkFile {
    private const val MAGIC = 0x54524D32 // "TRM2"

    fun write(network: Network, sink: BufferedSink) = with(sink) {
        writeInt(MAGIC)
        text(network.version)
        number(network.days.size)
        for ((day, services) in network.days.entries.sortedBy { it.key }) {
            number(day)
            number(services.size)
            services.forEach { number(it) }
        }
        number(network.stops.size)
        var last = 0 to 0
        for (s in network.stops) {
            text(s.id)
            text(s.name)
            last = position(s.at, last)
        }
        val index = HashMap<Stop, Int>()
        network.stops.forEachIndexed { i, s -> index[s] = i }
        number(network.patterns.size)
        for (p in network.patterns) {
            text(p.line)
            number(p.mode.ordinal)
            text(p.headsign)
            number(p.stops.size)
            var along = 0
            var time = 0
            for (i in p.stops.indices) {
                number(index.getValue(p.stops[i]))
                val a = (p.stopAlong[i] * 10).roundToInt()
                val t = (p.stopSeconds[i] * 10).roundToInt()
                number(a - along)
                number(t - time)
                along = a
                time = t
            }
            number(p.path.size)
            last = 0 to 0
            for (i in 0 until p.path.size) last = position(p.path.point(i), last)
            number(p.starts.size)
            for ((service, minutes) in p.starts.entries.sortedBy { it.key }) {
                number(service)
                number(minutes.size)
                var m = 0
                for (minute in minutes) { number(minute - m); m = minute }
            }
        }
    }

    fun read(source: BufferedSource): Network = with(source) {
        require(readInt() == MAGIC) { "not a network file" }
        val version = text()
        val days = buildMap { repeat(number()) { put(number(), IntArray(number()) { number() }) } }
        var last = 0 to 0
        val stops = List(number()) {
            val id = text()
            val name = text()
            last = position(last)
            Stop(id, name, last.toPoint())
        }
        val patterns = List(number()) { index ->
            val line = text()
            val mode = Mode.entries[number()]
            val headsign = text()
            val n = number()
            val called = ArrayList<Stop>(n)
            val along = DoubleArray(n)
            val time = DoubleArray(n)
            var a = 0
            var t = 0
            for (i in 0 until n) {
                called += stops[number()]
                a += number()
                t += number()
                along[i] = a / 10.0
                time[i] = t / 10.0
            }
            last = 0 to 0
            val points = List(number()) { last = position(last); last.toPoint() }
            val starts = buildMap {
                repeat(number()) {
                    val service = number()
                    var m = 0
                    put(service, IntArray(number()) { m += number(); m })
                }
            }
            Pattern(index, line, mode, headsign, called, along, time, Path(points), starts)
        }
        Network(version, stops, patterns, days)
    }

    private fun Pair<Int, Int>.toPoint() = Point(first / 10.0, second / 10.0)

    private fun BufferedSink.position(p: Point, last: Pair<Int, Int>): Pair<Int, Int> {
        val x = (p.x * 10).roundToInt()
        val y = (p.y * 10).roundToInt()
        signed(x - last.first)
        signed(y - last.second)
        return x to y
    }

    private fun BufferedSource.position(last: Pair<Int, Int>) = last.first + signed() to last.second + signed()

    private fun BufferedSink.number(value: Int) {
        require(value >= 0) { "negative number $value" }
        var v = value
        while (v > 0x7f) { writeByte((v and 0x7f) or 0x80); v = v ushr 7 }
        writeByte(v)
    }

    private fun BufferedSource.number(): Int {
        var out = 0
        var shift = 0
        while (true) {
            val b = readByte().toInt()
            out = out or ((b and 0x7f) shl shift)
            if (b >= 0) return out
            shift += 7
        }
    }

    private fun BufferedSink.signed(v: Int) = number((v shl 1) xor (v shr 31))
    private fun BufferedSource.signed(): Int = number().let { (it ushr 1) xor -(it and 1) }

    private fun BufferedSink.text(s: String) {
        val bytes = s.encodeToByteArray()
        number(bytes.size)
        write(bytes)
    }

    private fun BufferedSource.text(): String = readUtf8(number().toLong())
}
