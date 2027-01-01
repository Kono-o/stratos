package app.stratos.source

import app.stratos.data.AppJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

@Serializable data class Cue(val atMs: Long, val text: String, val endMs: Long? = null)
@Serializable data class LyricLine(val atMs: Long, val text: String, val cues: List<Cue> = emptyList())

object TimedText {
    private val marks = Regex("""<(\d+:\d{1,2}(?:\.\d+)?)>""")

    fun time(raw: String?): Long? {
        val s = raw?.trim() ?: return null
        val ms = when {
            s.endsWith("ms") -> s.dropLast(2).toDoubleOrNull()
            else -> s.removeSuffix("s").split(':').fold(0.0) { acc, part ->
                acc * 60 + (part.toDoubleOrNull() ?: return null)
            } * 1000
        } ?: return null
        return ms.takeIf { it in 0.0..86_400_000.0 }?.let { kotlin.math.round(it).toLong() }
    }

    fun enhanced(start: Long, raw: String): LyricLine {
        val markers = marks.findAll(raw).toList()
        if (markers.isEmpty()) return LyricLine(start, raw)
        val parts = mutableListOf<Cue>()
        if (markers.first().range.first > 0) parts += Cue(start, raw.substringBefore('<'))
        markers.forEachIndexed { index, m ->
            val next = markers.getOrNull(index + 1)
            val text = raw.substring(m.range.last + 1, next?.range?.first ?: raw.length)
            if (text.isNotEmpty()) parts += Cue(time(m.groupValues[1]) ?: start, text, time(next?.groupValues?.get(1)))
        }
        return LyricLine(start, parts.joinToString("") { it.text }, parts)
    }

    fun plus(root: JsonElement): List<LyricLine> = root["lyrics"].items.mapNotNull { line ->
        val cues = line["syllabus"].items.mapNotNull cue@{ part ->
            val at = part["time"].number?.toLong() ?: return@cue null
            val text = (part["text"] as? JsonPrimitive)?.contentOrNull ?: return@cue null
            Cue(at, text, part["duration"].number?.toLong()?.let { at + it })
        }
        val start = line["time"].number?.toLong() ?: cues.firstOrNull()?.atMs ?: return@mapNotNull null
        val text = cues.joinToString("") { it.text }.ifBlank { line["text"].text ?: return@mapNotNull null }
        LyricLine(start, text, cues)
    }.sortedBy { it.atMs }

    fun ttml(xml: String): List<LyricLine> {
        require(!xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true))
        val lines = mutableListOf<LyricLine>()
        val handler = object : DefaultHandler() {
            var inLine = false
            var start: Long? = null
            val parts = mutableListOf<Cue>()
            val times = mutableListOf<Pair<Long?, Long?>>()
            override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
            override fun startElement(uri: String, local: String, q: String, a: Attributes) {
                val at = time(a.getValue("begin"))
                when (local) {
                    "p" -> { inLine = true; start = at; parts.clear(); times.clear() }
                    "span" -> if (inLine) times.add((at ?: times.lastOrNull()?.first) to time(a.getValue("end")))
                    "br" -> if (inLine) parts += Cue(parts.lastOrNull()?.atMs ?: start ?: 0, " ")
                }
            }
            override fun characters(ch: CharArray, offset: Int, length: Int) {
                if (!inLine) return
                val text = String(ch, offset, length)
                if (text.isBlank() && '\n' in text) return
                val at = times.lastOrNull()?.first ?: parts.lastOrNull()?.atMs ?: start ?: return
                parts += Cue(at, text, times.lastOrNull()?.second)
            }
            override fun endElement(uri: String, local: String, q: String) {
                if (local == "span" && inLine) times.removeAt(times.lastIndex)
                if (local != "p") return
                inLine = false
                val at = start ?: parts.firstOrNull()?.atMs ?: return
                val text = parts.joinToString("") { it.text }
                if (text.isNotBlank()) lines += LyricLine(at, text, if (parts.any { it.atMs != at }) parts.toList() else emptyList())
            }
        }
        SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
            .parse(InputSource(StringReader(xml)), handler)
        return lines.sortedBy { it.atMs }
    }

    fun read(raw: String, depth: Int = 0): Lyrics? {
        if (depth > 4) return null
        val body = raw.trim().removePrefix("\uFEFF")
        if (body.startsWith("{")) {
            val root = AppJson.parseToJsonElement(body)
            if (root["lyrics"].items.isNotEmpty()) return timed(plus(root))
            return listOf("ttml", "ttmlContent", "syncedLyrics", "lrc", "lyrics", "content", "data", "result", "plainLyrics")
                .firstNotNullOfOrNull { key -> root[key]?.let { read(it.text ?: it.toString(), depth + 1) } }
        }
        if (body.startsWith("<")) return timed(ttml(body))
        return timed(Lrc.parse(body)) ?: body.takeIf { '\n' in it && !it.startsWith("[") }?.let { Lyrics(emptyList(), it) }
    }

    fun timed(lines: List<LyricLine>): Lyrics? = if (lines.none { it.text.isNotBlank() }) null
        else Lyrics(lines, null, wordSync = lines.any { it.cues.isNotEmpty() })
}
