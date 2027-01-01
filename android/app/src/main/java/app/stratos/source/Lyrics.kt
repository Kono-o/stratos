package app.stratos.source

import app.stratos.data.LyricsRow
import app.stratos.data.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import app.stratos.data.StratosDao
import app.stratos.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlin.math.abs

@Serializable data class CachedLyrics(val libraries: List<String>, val result: Lyrics)

@Serializable data class Lyrics(
    val lines: List<LyricLine>,
    val plain: String?,
    val instrumental: Boolean = false,
    val wordSync: Boolean = false,
    val provider: String = "LRCLIB",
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
            TimedText.enhanced((min.toLongOrNull() ?: 0L).coerceAtMost(1440) * 60_000 + sec.toLong() * 1000 + (if (frac.isEmpty()) 0 else frac.padEnd(3, '0').toLong()), words)
        }.toList()
    }.sortedBy { it.atMs }

    /** Index of the line being sung, or -1 before the first one. */
    fun lineAt(lines: List<LyricLine>, positionMs: Long): Int = lines.indexOfLast { it.atMs <= positionMs }
}

/** Community lyrics from LRCLIB, kept on the device after the first lookup. */
class LyricsSource(private val dao: StratosDao, private val privacy: app.stratos.data.PrivateListening, private val betterKey: () -> String) {
    private val slots = Semaphore(3)

    suspend fun find(track: Track, libraries: List<String>): Lyrics? = withContext(Dispatchers.IO) {
        val generation = privacy.session.value.generation
        val enabled = LyricProvider.entries.filter { it.name in libraries }
        if (enabled.isEmpty()) return@withContext null
        val keys = enabled.map { it.name }
        val old = dao.lyrics(track.id)
        val cached = old?.let { row ->
            if (row.synced?.startsWith("stratos:") == true) {
                runCatching { AppJson.decodeFromString<CachedLyrics>(row.synced.removePrefix("stratos:")) }.getOrNull()
            } else row.toLyrics()?.let { CachedLyrics(listOf("LRCLIB"), it) }
        }
        if (cached?.libraries == keys) return@withContext cached.result
        val responses = enabled.map { provider ->
            async {
                slots.withPermit {
                    try {
                        withTimeoutOrNull(7000) {
                            val hit = if (provider == LyricProvider.LRCLIB) lrclib(track) else provider.lookup(track, betterKey())
                            Result.success(hit?.copy(provider = provider.label))
                        } ?: Result.failure(java.io.IOException("Lyrics library timed out"))
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { Result.failure(e) }
                }
            }
        }.awaitAll()
        val fallback = cached?.result?.takeIf { song -> enabled.any { it.label == song.provider } }
        val selected = bestLyrics(responses.mapNotNull { it.getOrNull() } + listOfNotNull(fallback), track.durationMs)
        if (selected == null && responses.all { it.isFailure }) throw responses.first().exceptionOrNull()!!
        if (selected != null && (responses.none { it.isFailure } || selected.wordSync)) {
            val payload = AppJson.encodeToString(CachedLyrics(keys, selected))
            if (payload.length < 300_000 && privacy.canRecord(generation)) dao.putLyrics(LyricsRow(track.id, "stratos:$payload", null, old?.offsetMs ?: 0L))
        }
        selected
    }

    private suspend fun lrclib(track: Track): Lyrics? {
        val errors = mutableListOf<Throwable>()
        var answered = false
        for ((name, artist) in queries(track)) {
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
    private fun queries(track: Track): List<Pair<String, String>> {
        val hints = Hints.of(track)
        val title = hints.title
        val artists = hints.searchArtists.map { it.trim() }.filter { it.isNotBlank() && !Match.isUnknownArtist(it) }.take(2)
        val out = mutableListOf<Pair<String, String>>()
        for (artist in artists) out += title to artist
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
        if (noFeat.isNotBlank() && noFeat != title) out += noFeat to artists.firstOrNull().orEmpty()
        val noRemaster = title.replace(Regex("""(?i)\s*[(\[]\s*(?:\d{4}\s+)?remaster(?:ed)?(?:\s+\d{4})?\s*[)\]]"""), "").trim()
        if (noRemaster.isNotBlank() && noRemaster != title) out += noRemaster to artists.firstOrNull().orEmpty()
        return out.filter { it.first.isNotBlank() }.distinct().take(5)
    }

    private fun LyricsRow.toLyrics(): Lyrics? {
        val lines = synced?.let(Lrc::parse).orEmpty()
        val none = lines.isEmpty() && plain == null && instrumental != true
        return if (none) null else Lyrics(lines, plain, instrumental == true, lines.any { it.cues.isNotEmpty() })
    }

    companion object {
        private val UPLOAD_BRACKET = Regex(
            """\s*[(\[]\s*(?:official(?:\s+(?:music|lyric|lyrics)?\s*(?:video|audio))?|music\s+video|lyric(?:s)?\s+video|lyrics?|audio|video|visuali[sz]er|free download|out now|hd|hq|4k|1080p|720p|m/v|mv|explicit|clean(?:\s+version)?|remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|feat\.?|ft\.?|featuring)[^)\]]*[)\]]""",
            RegexOption.IGNORE_CASE,
        )
        private val UPLOAD_TAIL = Regex(
            """\s*[-–—]\s*(?:official\s+)?(?:(?:music|lyric|lyrics?)\s+)?(?:video|audio|lyrics?|visuali[sz]er)\s*$""",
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


internal fun bestLyrics(options: List<Lyrics>, duration: Long): Lyrics? {
    val valid = options.filter { !it.empty && (duration <= 0 || (it.lines.lastOrNull()?.atMs ?: 0L) <= duration + 8000) }
    val longest = valid.maxOfOrNull { it.lines.sumOf { line -> line.text.length } } ?: return null
    return valid.maxByOrNull { hit ->
        val coverage = hit.lines.sumOf { it.text.length }.toDouble() / longest.coerceAtLeast(1)
        when {
            hit.instrumental -> 0.0
            !hit.synced -> 1.0
            else -> 2.0 + coverage + if (hit.wordSync && coverage >= .65) 1.0 else 0.0
        }
    }
}
