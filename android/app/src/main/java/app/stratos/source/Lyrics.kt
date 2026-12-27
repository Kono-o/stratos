package app.stratos.source

import app.stratos.data.LyricsRow
import app.stratos.data.StratosDao
import app.stratos.data.Track
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs

data class LyricLine(val atMs: Long, val text: String)
data class Lyrics(val lines: List<LyricLine>, val plain: String?) {
    val synced get() = lines.isNotEmpty()
}

object Lrc {
    private val stamp = Regex("""\[(\d+):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    fun parse(text: String): List<LyricLine> = text.lines().flatMap { line ->
        val words = line.replace(stamp, "").trim()
        stamp.findAll(line).map { m ->
            val (min, sec, frac) = m.destructured
            LyricLine(min.toLong() * 60_000 + sec.toLong() * 1000 + (if (frac.isEmpty()) 0 else frac.padEnd(3, '0').toLong()), words)
        }.toList()
    }.sortedBy { it.atMs }

    /** Index of the line being sung, or -1 before the first one. */
    fun lineAt(lines: List<LyricLine>, positionMs: Long): Int = lines.indexOfLast { it.atMs <= positionMs }
}

/** Community lyrics from LRCLIB, kept on the device after the first lookup. */
class LyricsSource(private val dao: StratosDao) {
    suspend fun find(track: Track): Lyrics? {
        dao.lyrics(track.id)?.let { return it.toLyrics() }
        val title = cleanTitle(track.title)
        val hit = lookup(title, track.artist, track.durationMs)
            // Uploads are often titled "Artist - Song".
            ?: title.split(" - ", limit = 2).takeIf { it.size == 2 }?.let { lookup(it[1], it[0], track.durationMs) }
        val row = LyricsRow(track.id, hit["syncedLyrics"].text, hit["plainLyrics"].text)
        if (hit != null) dao.putLyrics(row)
        return row.toLyrics()
    }

    private suspend fun lookup(title: String, artist: String, durationMs: Long): JsonElement? =
        Http.json(url("https://lrclib.net/api/search", "track_name" to title, "artist_name" to artist)).items
            .filter { it["syncedLyrics"].text != null || it["plainLyrics"].text != null }
            // A different length means a different version, and its timing would drift.
            .filter { durationMs == 0L || abs((it["duration"].number ?: 0.0) * 1000 - durationMs) < 4000 }
            .minByOrNull { if (it["syncedLyrics"].text != null) 0 else 1 }

    private fun LyricsRow.toLyrics(): Lyrics? {
        val lines = synced?.let(Lrc::parse).orEmpty()
        return if (lines.isEmpty() && plain == null) null else Lyrics(lines, plain)
    }

    companion object {
        fun cleanTitle(title: String) = title
            .replace(Regex("""\s*[(\[](official|lyric|audio|video|visuali[sz]er|free download|out now)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
            .trim()
    }
}
