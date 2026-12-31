package app.stratos.source

import app.stratos.data.LyricsRow
import app.stratos.data.StratosDao
import app.stratos.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs

data class LyricLine(val atMs: Long, val text: String)

data class Lyrics(
    val lines: List<LyricLine>,
    val plain: String?,
    val instrumental: Boolean = false,
    val wordSync: Boolean = false,
) {
    val synced get() = lines.isNotEmpty()
    val empty get() = !synced && plain == null && !instrumental
}

/** One row of an LRCLIB search response, with lyrics or the fact that the recording has none. */
data class LyricHit(
    val id: String?,
    val trackName: String,
    val artistName: String,
    val albumName: String?,
    val durationMs: Long,
    val instrumental: Boolean,
    val hasWordSync: Boolean,
    val synced: String?,
    val plain: String?,
)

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
        val errors = mutableListOf<Throwable>()
        var answered = false
        for ((name, artist) in queries(track, title)) {
            val results = try {
                Http.json(url("https://lrclib.net/api/search", "track_name" to name, "artist_name" to artist.takeIf { it.isNotBlank() }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpError) {
                // LRCLIB says "not found" with a 404 on some endpoints; that is an answer, not a failure.
                if (e.code == 404) { answered = true; continue }
                errors += e
                continue
            } catch (e: Throwable) {
                errors += e
                continue
            }
            answered = true
            val hit = pickHits(parseHits(results), name, artist, track.album, track.durationMs) ?: continue
            val row = LyricsRow(
                track.id, hit.synced, hit.plain,
                instrumental = hit.instrumental.takeIf { hit.synced == null && hit.plain == null },
                hasWordSync = hit.hasWordSync.takeIf { hit.synced != null },
            )
            dao.putLyrics(row)
            return row.toLyrics()
        }
        // If every lookup failed, report it; an empty answer from LRCLIB just means there are no lyrics.
        if (!answered && errors.isNotEmpty()) throw errors.first()
        return null
    }

    /**
     * Queries to try, best first. "Artist - Song" uploads are flipped, featured artists dropped from the
     * title, and a remaster note removed so the original entry can be found.
     */
    private fun queries(track: Track, title: String): List<Pair<String, String>> {
        val artist = track.artist.trim().removeSuffix(" - Topic").trim().takeIf { it.isNotBlank() && !Match.isUnknownArtist(it) }.orEmpty()
        val out = mutableListOf<Pair<String, String>>()
        if (artist.isNotEmpty()) out += title to artist
        out += title to ""
        val parts = title.split(Regex("""\s[-–—]\s"""), limit = 2)
        if (parts.size == 2) {
            val (first, second) = parts[0].trim() to parts[1].trim()
            if (first.isNotBlank() && second.isNotBlank()) {
                out += second to first
                out += second to ""
            }
        }
        val noFeat = title.replace(Regex("""(?i)\s*[(\[]?\s*(feat\.?|ft\.?|featuring)\s+[^)\]]+[)\]]?"""), "").trim()
        if (noFeat.isNotBlank() && noFeat != title) out += noFeat to artist
        val noRemaster = title.replace(Regex("""(?i)\s*[(\[]\s*(?:\d{4}\s+)?remaster(?:ed)?(?:\s+\d{4})?\s*[)\]]"""), "").trim()
        if (noRemaster.isNotBlank() && noRemaster != title) out += noRemaster to artist
        return out.filter { it.first.isNotBlank() }.distinct().take(5)
    }

    private fun LyricsRow.toLyrics(): Lyrics? {
        val lines = synced?.let(Lrc::parse).orEmpty()
        val none = lines.isEmpty() && plain == null && instrumental != true
        return if (none) null else Lyrics(lines, plain, instrumental == true, hasWordSync == true)
    }

    companion object {
        private val UPLOAD_BRACKET = Regex(
            """\s*[(\[](?:official(?:\s+(?:music\s+)?(?:video|audio|lyric\s+video))?|lyrics?|audio|video|visuali[sz]er|free download|out now|hd|hq|4k|m/v|feat\.?|ft\.?|featuring)[^)\]]*[)\]]""",
            RegexOption.IGNORE_CASE,
        )
        private val UPLOAD_TAIL = Regex(
            """\s*[-–—]\s*(?:official\s+)?(?:music\s+)?(?:video|audio|lyrics?|visuali[sz]er)\s*$""",
            RegexOption.IGNORE_CASE,
        )

        fun cleanTitle(title: String) = title
            .replace(UPLOAD_BRACKET, "")
            .replace(UPLOAD_TAIL, "")
            .trim()

        /** LRCLIB search rows; rows without lyrics and not marked instrumental are dropped. */
        fun parseHits(root: JsonElement): List<LyricHit> = root.items.mapNotNull { row ->
            val name = row["trackName"].text ?: row["name"].text ?: return@mapNotNull null
            val artist = row["artistName"].text.orEmpty()
            val synced = row["syncedLyrics"].text
            val plain = row["plainLyrics"].text
            val instrumental = row["instrumental"].flag
            if (synced == null && plain == null && !instrumental) return@mapNotNull null
            LyricHit(
                id = row["id"].text,
                trackName = name,
                artistName = artist,
                albumName = row["albumName"].text,
                durationMs = ((row["duration"].number ?: 0.0) * 1000).toLong(),
                instrumental = instrumental,
                hasWordSync = row["hasWordSync"].flag,
                synced = synced,
                plain = plain,
            )
        }

        /**
         * Picks the result for this recording. Length has to be close because a different version drifts;
         * if nothing is close, a strongly matching title and artist can still win. Synced lyrics are
         * preferred over plain ones, and an "instrumental" entry is only trusted for an exact title match.
         */
        fun pickHits(hits: List<LyricHit>, title: String, artist: String, album: String?, durationMs: Long): LyricHit? {
            val knownArtist = artist.isNotBlank() && !Match.isUnknownArtist(artist)
            fun titleScore(hit: LyricHit) = Match.titleSim(title, hit.trackName)
            fun artistScore(hit: LyricHit) = if (knownArtist) Match.artistSim(artist, hit.artistName) else -1.0
            fun rate(hit: LyricHit, strictLength: Boolean): Double? {
                val t = titleScore(hit)
                if (t < 0.62) return null
                val a = artistScore(hit)
                if (knownArtist && a < 0.25) return null
                val hasLength = durationMs > 0 && hit.durationMs > 0
                if (strictLength && hasLength && abs(hit.durationMs - durationMs) > 8_000) return null
                val l = if (!hasLength) 0.5 else (1.0 - abs(hit.durationMs - durationMs) / 12_000.0).coerceIn(0.0, 1.0)
                val al = if (!album.isNullOrBlank() && hit.albumName != null) Match.titleSim(album, hit.albumName) else 0.0
                val aPart = if (knownArtist) a else 0.5
                var score = 0.50 * t + 0.28 * aPart + 0.17 * l + 0.05 * al
                if (hit.synced != null) score += 0.04
                return score
            }
            fun best(strict: Boolean, block: (LyricHit) -> Boolean): LyricHit? = hits.asSequence()
                .filter(block).mapNotNull { hit -> rate(hit, strict)?.let { hit to it } }
                .maxByOrNull { it.second }?.first

            val withWords: (LyricHit) -> Boolean = { it.synced != null || it.plain != null }
            // 1. Lyrics with a close length.
            best(true, withWords)?.let { return it }
            // 2. A clearly matching instrumental entry, when no lyrics were found close by.
            val instrumentalStrong: (LyricHit) -> Boolean = { hit ->
                hit.instrumental && hit.synced == null && hit.plain == null &&
                    titleScore(hit) >= 0.85 && (!knownArtist || artistScore(hit) >= 0.55) &&
                    (durationMs <= 0 || hit.durationMs <= 0 || abs(hit.durationMs - durationMs) <= 8_000)
            }
            best(true, instrumentalStrong)?.let { return it }
            // 3. No close length: accept only a strong title and artist match (uploads often differ in intro/outro).
            val strong: (LyricHit) -> Boolean = { hit ->
                titleScore(hit) >= 0.8 && (!knownArtist || artistScore(hit) >= 0.5)
            }
            return best(false, { withWords(it) && strong(it) }) ?: best(false, instrumentalStrong)
        }
    }
}
