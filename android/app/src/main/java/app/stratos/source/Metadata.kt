package app.stratos.source

import app.stratos.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * What one external music database says about a recording, before it has been checked against ours.
 * The parsers are pure functions so they can be tested without a network.
 */
data class MetaCandidate(
    val title: String,
    val artist: String,
    val album: String? = null,
    val albumArtist: String? = null,
    val durationMs: Long = 0,
    val art: String? = null,
    val releaseDate: String? = null,
    val releaseType: String? = null,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val isrc: String? = null,
    val label: String? = null,
    val copyright: String? = null,
    val explicit: Boolean? = null,
    val credits: List<String> = emptyList(),
    val mbid: String? = null,
    val releaseMbid: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val trackCount: Int? = null,
    val discCount: Int? = null,
    val source: String,
)

data class Scored(val candidate: MetaCandidate, val score: Double)

/**
 * Compares an upload's title, artist and length with what a database has. YouTube titles are noisy, so
 * brackets, "feat." credits and version words are handled before the words are compared. A live or remix
 * recording should not satisfy a studio original, so mismatched versions are pushed well below the bar.
 */
object Match {
    const val MIN = 74.0

    private val BRACKETS = Regex("""[(\[【][^)\]】]*[)\]】]""")
    private val FEAT_ANY = Regex("""(?i)\b(feat\.?|ft\.?|featuring)\b.*$""")
    private val REMASTER = Regex("""(?i)\b(remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|radio edit|single version|album version)\b""")
    private val DASH_VERSION = Regex("""(?i)\s+[-–—]\s+(?:\d{4}\s+)?(?:remaster(?:ed)?(?:\s+\d{4})?|live|mono|stereo|acoustic|demo|bonus track)\s*$""")
    private val DASH = Regex("""\s[-–—]\s""")
    private val PUNCT = Regex("""[^\p{L}\p{N}]+""")
    private val SPACE = Regex("""\s+""")
    private val MARKS = Regex("""\p{M}+""")
    private val CHANNEL = Regex("""(?i)\b(vevo|official|topic)\b""")
    private val VEVO = Regex("""(?i)\s*vevo$""")
    private val OFFICIAL_SUFFIX = Regex("""(?i)\s+official$""")
    private val CAMEL = Regex("""(?<=[a-z0-9])(?=[A-Z])""")

    /** A channel name with YouTube's auto-generated suffixes removed: "DaftPunkVEVO" becomes "DaftPunk". */
    fun cleanChannel(raw: String): String = raw.trim().removeSuffix(" - Topic").trim()
        .replace(VEVO, "").replace(OFFICIAL_SUFFIX, "").trim()

    /** "DaftPunk" as "Daft Punk", for search boxes that split words. Names already spaced are untouched. */
    fun spacedName(raw: String): String = raw.replace(CAMEL, " ").replace(SPACE, " ").trim()

    private val VERSIONS = listOf(
        "live" to Regex("""\blive\b"""),
        "remix" to Regex("""\b(remix|rmx|bootleg|mashup|medley|rework)\b"""),
        "cover" to Regex("""\bcover\b"""),
        "karaoke" to Regex("""\b(karaoke|backing track)\b"""),
        "instrumental" to Regex("""\b(instrumental|inst)\b"""),
        "acoustic" to Regex("""\b(acoustic|unplugged)\b"""),
        "demo" to Regex("""\bdemo\b"""),
        "slowed" to Regex("""\b(slowed|reverb|sped up|nightcore|8d)\b"""),
        "extended" to Regex("""\b(extended|club mix|edit)\b"""),
        "session" to Regex("""\b(session|orchestral|piano version|reprise)\b"""),
    )

    /** Lowercase, accent-free words separated by single spaces, with "&" read as "and". */
    fun fold(text: String): String {
        val plain = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "")
        return plain.lowercase().replace("&", " and ").replace(PUNCT, " ").trim().replace(SPACE, " ")
    }

    /** Which kind of version a title describes: live, remix, cover, instrumental and so on. */
    fun versions(raw: String): Set<String> {
        val text = fold(raw)
        return VERSIONS.filter { (_, pattern) -> pattern.containsMatchIn(text) }.map { it.first }.toSet()
    }

    /** The song's name with brackets, featured artists, remaster notes and upload slogans removed. */
    fun core(raw: String): String {
        var text = BRACKETS.replace(raw, " ")
        text = DASH_VERSION.replace(text, " ")
        text = FEAT_ANY.replace(text, " ")
        text = REMASTER.replace(text, " ")
        return fold(text)
    }

    private fun variants(raw: String): List<String> {
        val out = mutableListOf(core(raw))
        // "Artist - Song" uploads: the part after the dash is the song.
        val dash = DASH.find(raw)
        if (dash != null && dash.range.first > 0) {
            val tail = raw.substring(dash.range.last + 1)
            if (tail.isNotBlank()) out += core(tail)
        }
        return out.filter { it.isNotEmpty() }.distinct()
    }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous; previous = current; current = swap
        }
        return previous[b.length]
    }

    private fun close(a: String, b: String): Double {
        if (a == b) return 1.0
        val longest = max(a.length, b.length)
        if (longest == 0) return 0.0
        return 1.0 - editDistance(a, b).toDouble() / longest
    }

    private fun wordOverlap(a: String, b: String): Double {
        val x = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val y = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (x.isEmpty() || y.isEmpty()) return 0.0
        val common = x.intersect(y).size
        return 2.0 * common / (x.size + y.size)
    }

    /** How alike two titles are, from 0 to 1. */
    fun titleSim(a: String, b: String): Double {
        var best = 0.0
        for (x in variants(a)) for (y in variants(b)) {
            if (x == y) return 1.0
            best = max(best, max(close(x, y), wordOverlap(x, y)))
        }
        return best
    }

    private fun artistWords(s: String): List<String> = fold(CHANNEL.replace(spacedName(cleanChannel(s)), " ")).split(' ')
        .filter { it.length > 1 || it == "x" }.distinct()

    /** How alike two artist credits are. A featured artist is a partial match, not a wrong one. */
    fun artistSim(a: String, b: String): Double {
        val fa = fold(CHANNEL.replace(cleanChannel(a), " "))
        val fb = fold(CHANNEL.replace(cleanChannel(b), " "))
        if (fa.isBlank() || fb.isBlank()) return 0.0
        if (fa == fb) return 1.0
        val wa = artistWords(a); val wb = artistWords(b)
        if (wa.isEmpty() || wb.isEmpty()) return 0.0
        val common = wa.toSet().intersect(wb.toSet()).size
        val overlap = common.toDouble() / min(wa.size, wb.size)
        val dice = 2.0 * common / (wa.size + wb.size)
        return max(close(fa.replace(" ", ""), fb.replace(" ", "")), (overlap + dice) / 2)
    }

    fun durationSim(aMs: Long, bMs: Long): Double {
        if (aMs <= 0 || bMs <= 0) return -1.0
        return when (val d = abs(aMs - bMs)) {
            in 0..2_000 -> 1.0
            in 2_001..5_000 -> .92
            in 5_001..10_000 -> .75
            in 10_001..20_000 -> .5
            in 20_001..35_000 -> .3
            in 35_001..60_000 -> .12
            else -> 0.0
        }
    }

    fun isUnknownArtist(name: String): Boolean {
        val n = fold(name)
        return n.isEmpty() || n == "unknown artist" || n == "youtube" || n == "various artists" || n == "unknown"
    }

    /** 0 to 100. Below [MIN] the candidate is a different song or the wrong version. */
    fun score(title: String, artist: String, durationMs: Long, candidate: MetaCandidate): Double {
        val titleScore = titleSim(title, candidate.title)
        // A title like "Artist - Song" carries the artist too, which helps when the channel name is noise.
        val dash = DASH.find(title)
        val titleArtist = if (dash != null && dash.range.first > 0) title.substring(0, dash.range.first) else null
        val artistScore = when {
            isUnknownArtist(artist) -> if (titleArtist != null) artistSim(titleArtist, candidate.artist) else -1.0
            candidate.artist.isBlank() -> -1.0
            else -> max(artistSim(artist, candidate.artist), titleArtist?.let { artistSim(it, candidate.artist) } ?: 0.0)
        }
        val lengthScore = durationSim(durationMs, candidate.durationMs)
        var total = if (artistScore < 0.0 && lengthScore < 0.0) titleScore * 100.0
        else if (artistScore < 0.0) titleScore * 70.0 + max(lengthScore, 0.0) * 30.0
        else if (lengthScore < 0.0) titleScore * 64.0 + artistScore * 36.0
        else titleScore * 52.0 + artistScore * 26.0 + lengthScore * 22.0
        // Same words, different kind of recording: a live take should not stand in for the studio cut.
        val ours = versions(title)
        val theirs = versions(candidate.title)
        if (ours != theirs) total *= if (ours.isEmpty() || theirs.isEmpty()) .55 else .5
        // A wildly different length is a strong hint even when the text is common.
        if (durationMs > 0 && candidate.durationMs > 0 && abs(durationMs - candidate.durationMs) > 90_000) total *= .6
        return total.coerceIn(0.0, 100.0)
    }
}

// ---------- Parsing ----------

private fun joinCredit(element: JsonElement?): String? =
    element.items.joinToString("") { credit ->
        // Join phrases keep their spaces: "Daft Punk" + " & " + "Julian Casablancas".
        val join = (credit as? JsonObject)?.get("joinphrase") as? JsonPrimitive
        (credit["name"].text ?: "") + (join?.contentOrNull ?: "")
    }.trim().ifEmpty { null }

private fun isoDay(value: String?): String? {
    val day = value?.substringBefore('T')?.trim() ?: return null
    return day.takeIf { it.matches(Regex("""\d{4}(-\d{2}(-\d{2})?)?""")) }
}

/** Apple's iTunes Search API results as candidates. */
fun parseITunes(root: JsonElement): List<MetaCandidate> = root["results"].items.mapNotNull { row ->
    if (row["wrapperType"].text?.let { it != "track" } == true) return@mapNotNull null
    if (row["kind"].text?.let { it != "song" } == true) return@mapNotNull null
    val title = row["trackName"].text ?: return@mapNotNull null
    val artist = row["artistName"].text ?: return@mapNotNull null
    val art = (row["artworkUrl100"].text ?: row["artworkUrl60"].text)?.let(::largeArt)
    val explicit = when (row["trackExplicitness"].text ?: row["collectionExplicitness"].text) {
        "explicit" -> true
        "cleaned", "notExplicit" -> false
        else -> null
    }
    MetaCandidate(
        title = title,
        artist = artist,
        album = row["collectionName"].text,
        albumArtist = row["collectionArtistName"].text,
        durationMs = row["trackTimeMillis"].number?.toLong() ?: 0,
        art = art,
        releaseDate = isoDay(row["releaseDate"].text),
        genres = listOfNotNull(row["primaryGenreName"].text).distinct(),
        explicit = explicit,
        trackNumber = row["trackNumber"].number?.toInt()?.takeIf { it > 0 },
        discNumber = row["discNumber"].number?.toInt()?.takeIf { it > 0 },
        trackCount = row["trackCount"].number?.toInt()?.takeIf { it > 0 },
        discCount = row["discCount"].number?.toInt()?.takeIf { it > 0 },
        source = "iTunes",
    )
}

/** iTunes returns 100-pixel cover links; the same link at 600 pixels is the album cover. */
private fun largeArt(url: String): String =
    url.replace(Regex("""/\d+x\d+bb(\.\w+)?$""")) { "/600x600bb" + it.groupValues[1] }

fun mbReleaseDate(release: JsonElement?): String? {
    val group = release?.get("release-group")?.get("first-release-date").text
    if (!group.isNullOrBlank()) return isoDay(group)
    val date = release?.get("date").text
    if (!date.isNullOrBlank()) return isoDay(date)
    return release?.get("release-events").items.firstNotNullOfOrNull { isoDay(it["date"].text) }
}

/** Picks the release a song belongs to: prefer official, original and the album the user already knows. */
fun chooseRelease(releases: List<JsonElement>, preferredAlbum: String?): JsonElement? {
    if (releases.isEmpty()) return null
    val wanted = preferredAlbum?.takeIf { it.isNotBlank() }?.let { Match.fold(it) }
    fun rank(rel: JsonElement): Double {
        var s = 0.0
        if (rel["status"].text == "Official") s += 3
        if (mbReleaseDate(rel) != null) s += 2 else s -= 2
        when (rel["release-group"]?.get("primary-type").text) {
            "Album" -> s += 1.5
            "Single" -> s += 1.2
            "EP" -> s += 1.0
            null -> Unit
            else -> s += .5
        }
        if (wanted != null && rel["title"].text?.let { Match.fold(it) } == wanted) s += 5
        return s
    }
    // Among equally good releases the earliest is the original, not a reissue.
    return releases.maxWithOrNull(compareBy<JsonElement> { rank(it) }.thenBy { mbReleaseDate(it) ?: "9999" })
}

private fun releaseType(release: JsonElement?): String? {
    val group = release?.get("release-group") ?: return null
    val primary = group["primary-type"].text ?: return null
    val secondary = group["secondary-types"].items.mapNotNull { it.text }
    return if (secondary.isEmpty()) primary else "$primary (${secondary.joinToString(", ")})"
}

private fun parseCredits(root: JsonElement): List<String> {
    val found = linkedSetOf<String>()
    fun add(type: String?, name: String?) {
        if (type.isNullOrBlank() || name.isNullOrBlank()) return
        val role = type.replace('-', ' ').replaceFirstChar { it.uppercase() }
        found += "$role: $name"
    }
    root["relations"].items.forEach { rel ->
        val person = rel["artist"]["name"].text
        if (person != null) {
            add(rel["type"].text, person)
        } else {
            rel["work"]?.let { work ->
                work["relations"].items.forEach { inner -> add(inner["type"].text, inner["artist"]["name"].text) }
            }
        }
    }
    return found.take(16)
}

/** Label names from a MusicBrainz release response. */
fun parseReleaseLabel(root: JsonElement): String? = labelsIn(root)

private fun labelsIn(release: JsonElement?): String? = release?.get("label-info").items
    .mapNotNull { it["label"]?.get("name").text }.distinct().joinToString(", ").ifBlank { null }

/** One recording row from a MusicBrainz search response. */
fun parseMusicBrainzSearchRow(row: JsonElement): MetaCandidate? {
    val title = row["title"].text ?: return null
    val artist = joinCredit(row["artist-credit"]) ?: "Unknown artist"
    val release = chooseRelease(row["releases"].items, null)
    return MetaCandidate(
        title = title,
        artist = artist,
        album = release?.get("title").text,
        durationMs = row["length"].number?.toLong() ?: 0,
        releaseDate = mbReleaseDate(release),
        mbid = row["id"].text,
        releaseMbid = release?.get("id").text,
        source = "MusicBrainz",
    )
}

/** A full MusicBrainz recording lookup (artist credits, releases, genres, tags, ISRCs, credits). */
fun parseMusicBrainzRecording(root: JsonElement, preferredAlbum: String? = null): MetaCandidate? {
    val title = root["title"].text ?: return null
    val artist = joinCredit(root["artist-credit"]) ?: "Unknown artist"
    val releases = root["releases"].items
    val release = chooseRelease(releases, preferredAlbum)
    val releaseArtist = joinCredit(release?.get("artist-credit"))
    val discs = release?.get("media").items.orEmpty()
    // A recording lookup lists the matching track under "tracks"; a release lookup uses "track".
    val chosenDisc = discs.firstOrNull { medium ->
        medium["tracks"].items.isNotEmpty() || medium["track"].items.any { it["number"].text?.toIntOrNull() != null }
    }
    val track = chosenDisc?.let { it["tracks"].items.firstOrNull() ?: it["track"].items.firstOrNull() }
    val trackNo = track?.get("number").text?.substringBefore('/')?.trim()?.toIntOrNull()
    val discNo = chosenDisc?.get("position").number?.toInt()
    val trackCount = chosenDisc?.get("track-count").number?.toInt()?.takeIf { it > 0 }
    val discCount = discs.size.takeIf { it > 0 }
    val label = labelsIn(release)
    val genres = root["genres"].items.sortedByDescending { it["count"].number ?: 0.0 }.mapNotNull { it["name"].text }
    val tags = root["tags"].items.filter { (it["count"].number ?: 0.0) > 0 }.sortedByDescending { it["count"].number ?: 0.0 }.mapNotNull { it["name"].text }
    return MetaCandidate(
        title = title,
        artist = artist,
        album = release?.get("title").text,
        albumArtist = releaseArtist,
        durationMs = root["length"].number?.toLong() ?: 0,
        // A recording knows when it first came out, even when the release we picked is a later compilation.
        releaseDate = isoDay(root["first-release-date"].text) ?: mbReleaseDate(release),
        releaseType = releaseType(release),
        genres = genres,
        tags = tags,
        isrc = root["isrcs"].items.firstNotNullOfOrNull { it.text },
        label = label ?: release?.get("label-info").items.firstNotNullOfOrNull { it["label"]?.get("name").text },
        credits = parseCredits(root),
        mbid = root["id"].text,
        releaseMbid = release?.get("id").text,
        trackNumber = trackNo?.takeIf { it > 0 },
        discNumber = discNo?.takeIf { it > 0 },
        trackCount = trackCount,
        discCount = discCount,
        source = "MusicBrainz",
    )
}

// ---------- Merging ----------

private fun datePrecision(date: String?): Int = when {
    date == null -> 0
    Regex("""^\d{4}-\d{2}-\d{2}""").containsMatchIn(date) -> 3
    Regex("""^\d{4}-\d{2}""").containsMatchIn(date) -> 2
    Regex("""^\d{4}""").containsMatchIn(date) -> 1
    else -> 0
}

private fun dateYear(date: String?): Int? = date?.trim()?.take(4)?.toIntOrNull()?.takeIf { it in 1000..2999 }

/**
 * The original release year wins, so a remaster's album date doesn't move a song to a later decade.
 * Among dates from the earliest year the most precise one does; a tie goes to MusicBrainz, then to
 * what the track already knew, then to iTunes.
 */
private fun betterDate(existing: String?, brainz: String?, itunes: String?): String? {
    val all = listOfNotNull(
        brainz?.takeIf { datePrecision(it) > 0 }?.let { it to 2 },
        existing?.takeIf { datePrecision(it) > 0 }?.let { it to 1 },
        itunes?.takeIf { datePrecision(it) > 0 }?.let { it to 0 },
    )
    if (all.isEmpty()) return existing
    val earliest = all.mapNotNull { dateYear(it.first) }.minOrNull()
    val pool = if (earliest == null) all else all.filter { dateYear(it.first) == earliest }
    return pool.maxWithOrNull(compareBy<Pair<String, Int>> { datePrecision(it.first) }.thenBy { it.second })?.first ?: existing
}

fun isUploadThumbnail(art: String?): Boolean = art != null && Regex("""^https?://([a-z0-9-]+\.)*(ytimg\.com)/""").containsMatchIn(art)

/** Joins MusicBrainz and iTunes details onto a track. Anything already known from the source wins. */
fun mergeMetadata(track: Track, brainz: MetaCandidate?, itunes: MetaCandidate?): Track {
    if (brainz == null && itunes == null) return track
    val primary = brainz ?: itunes!!
    fun pick(a: String?, b: String?): String? = a?.takeIf { it.isNotBlank() } ?: b?.takeIf { it.isNotBlank() }
    // Keep what the source already knew (Audius genres, local tags) at the front, then the databases.
    val combinedGenres = (track.genres + listOfNotNull(track.genre) + brainz?.genres.orEmpty() + itunes?.genres.orEmpty())
        .map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(6)
    val genreWords = combinedGenres.map { it.lowercase() }.toSet()
    val combinedTags = (track.tags + brainz?.tags.orEmpty())
        .map { it.trim() }.filter { it.length > 1 && it.lowercase() !in genreWords }.distinctBy { it.lowercase() }.take(10)
    val genre = pick(track.genre, combinedGenres.firstOrNull())
    val artist = pick(brainz?.artist?.takeIf { !Match.isUnknownArtist(it) }, itunes?.artist?.takeIf { !Match.isUnknownArtist(it) }) ?: track.artist
    val album = pick(track.album, pick(brainz?.album, itunes?.album))
    val albumArtist = pick(track.albumArtist, pick(brainz?.albumArtist, itunes?.albumArtist)) ?: albumArtistFor(itunes)
    val art = when {
        track.art != null && !isUploadThumbnail(track.art) -> track.art
        itunes?.art != null -> itunes.art
        brainz?.releaseMbid != null -> "https://coverartarchive.org/release/${brainz.releaseMbid}/front-500"
        else -> track.art
    }
    val credits = (track.credits + brainz?.credits.orEmpty()).distinctBy { it.lowercase() }.take(16)
    val sources = buildList {
        track.metadataSource?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.let(::addAll)
        brainz?.source?.let(::add)
        itunes?.source?.let(::add)
    }.distinct()
    // YouTube upload titles can still carry the artist's name; the databases know the song's own title.
    val title = if (track.id.startsWith("yt:")) pick(brainz?.title, itunes?.title) ?: track.title else track.title
    return track.copy(
        title = title,
        artist = artist,
        albumArtist = albumArtist?.takeIf { !it.equals(artist, ignoreCase = true) || track.albumArtist != null },
        album = album,
        durationMs = if (track.durationMs > 0) track.durationMs else primary.durationMs,
        art = art,
        genre = genre,
        genres = combinedGenres.ifEmpty { track.genres },
        tags = combinedTags,
        releaseDate = betterDate(track.releaseDate, brainz?.releaseDate, itunes?.releaseDate),
        releaseType = pick(track.releaseType, pick(brainz?.releaseType, itunes?.releaseType)),
        explicit = track.explicit ?: brainz?.explicit ?: itunes?.explicit,
        isrc = pick(track.isrc, pick(brainz?.isrc, itunes?.isrc)),
        label = pick(track.label, pick(brainz?.label, itunes?.label)),
        copyright = pick(track.copyright, pick(brainz?.copyright, itunes?.copyright)),
        credits = credits,
        mbid = pick(track.mbid, brainz?.mbid),
        releaseMbid = pick(track.releaseMbid, brainz?.releaseMbid),
        trackNumber = track.trackNumber ?: brainz?.trackNumber ?: itunes?.trackNumber,
        discNumber = track.discNumber ?: brainz?.discNumber ?: itunes?.discNumber,
        trackCount = track.trackCount ?: brainz?.trackCount ?: itunes?.trackCount,
        discCount = track.discCount ?: brainz?.discCount ?: itunes?.discCount,
        metadataSource = sources.ifEmpty { listOfNotNull(track.metadataSource) }.joinToString(", "),
        enrichedAt = System.currentTimeMillis(),
    )
}

private fun albumArtistFor(itunes: MetaCandidate?): String? {
    // iTunes has no separate album-artist field for most songs; its compilation artist stands in when set.
    val collectionArtist = itunes?.albumArtist
    return if (collectionArtist != null && !Match.isUnknownArtist(collectionArtist)) collectionArtist else null
}

// ---------- Lookup ----------

data class Hints(
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long,
    /** Artist names to search with, most likely first. */
    val searchArtists: List<String> = emptyList(),
) {
    companion object {
        private val DASH = Regex("""^(.{2,60}?)\s*[-–—]\s+(.+)$""")

        fun of(track: Track): Hints {
            val cleaned = LyricsSource.cleanTitle(track.title).trim()
            val channelRaw = track.artist.trim()
            val channel = Match.cleanChannel(channelRaw)
            val unknown = channel.isBlank() || Match.isUnknownArtist(channel)
            val channelName = if (unknown) channelRaw else Match.spacedName(channel)
            var title = cleaned
            var artist = channelName
            var titleArtist: String? = null
            DASH.find(cleaned)?.let { dash ->
                val head = dash.groupValues[1].trim()
                val tail = dash.groupValues[2].trim()
                if (tail.isNotBlank()) {
                    if (unknown) {
                        // "Artist - Song" from a channel simply called YouTube: the title knows better.
                        title = tail; artist = head; titleArtist = head
                    } else if (Match.artistSim(head, channelRaw) >= 0.86 && Match.versions(head).isEmpty()) {
                        // The channel is "DaftPunkVEVO" while the title spells the artist out.
                        title = tail; artist = head; titleArtist = head
                    }
                }
            }
            val names = linkedSetOf<String>()
            fun offer(name: String?) {
                val value = name?.trim()?.takeIf { it.isNotBlank() && !Match.isUnknownArtist(it) } ?: return
                val spaced = Match.spacedName(value)
                if (spaced.isNotBlank()) names += spaced
                names += value
            }
            offer(titleArtist)
            if (!unknown) offer(channel)
            if (artist != channelName) offer(artist)
            return Hints(title, artist, track.album, track.durationMs, names.toList())
        }
    }
}

private val DASH_SEPARATOR = Regex("""\s[-–—]\s""")

/** Titles worth searching for: the cleaned title, and the song half of an "Artist - Song" upload. */
fun queryTitles(title: String): List<String> {
    val out = mutableListOf(title)
    val dash = DASH_SEPARATOR.find(title)
    if (dash != null) {
        val tail = title.substring(dash.range.last + 1).trim()
        if (tail.isNotBlank() && tail != title) out += tail
    }
    return out.distinct()
}

private fun quote(text: String) = "\"" + text.replace(Regex("""["\\]"""), " ").trim() + "\""

/** MusicBrainz search queries. Several spellings of the artist ride in one Lucene clause. */
fun musicBrainzQueries(hints: Hints): List<String> {
    val out = mutableListOf<String>()
    for (title in queryTitles(hints.title)) {
        val artists = hints.searchArtists.map { it.trim() }.filter { it.isNotEmpty() }.take(3)
        if (artists.isNotEmpty()) {
            val clause = artists.joinToString(" OR ") { "artist:${quote(it)}" }
            out += "recording:${quote(title)} AND " + if (artists.size == 1) clause else "($clause)"
        }
        out += "recording:${quote(title)}"
    }
    return out.distinct().take(4)
}

fun iTunesTerms(hints: Hints): List<String> {
    val out = mutableListOf<String>()
    val artists = hints.searchArtists.map { it.trim() }.filter { it.isNotEmpty() }.take(2)
    for (title in queryTitles(hints.title)) {
        for (artist in artists) out += "$title $artist"
        out += title
    }
    return out.distinct().take(5)
}

/**
 * Fetches genres, release dates, credits, identifiers and artwork for a track from MusicBrainz and the
 * iTunes Search API. Both are free and need no account. The result is merged into the track and remembered
 * with it, so a song is only looked up once unless the user asks again.
 */
class MetadataSource {
    private val throttle = Mutex()
    private var lastMusicBrainz = 0L
    private val locks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val recent = object : LinkedHashMap<String, Track>(32, .75f, true) {
        override fun removeEldestEntry(e: Map.Entry<String, Track>) = size > 32
    }

    suspend fun enrich(input: Track, force: Boolean = false): Track {
        if (!force && input.enrichedAt > 0L) return input
        val lock = locks.computeIfAbsent(input.id) { Mutex() }
        return lock.withLock {
            if (!force) {
                if (input.enrichedAt > 0L) return@withLock input
                // A background lookup may have just finished for the same song.
                synchronized(recent) { recent[input.id] }?.let { cached ->
                    return@withLock cached.copy(
                        album = cached.album ?: input.album,
                        albumId = cached.albumId ?: input.albumId,
                        page = cached.page ?: input.page,
                        art = cached.art ?: input.art,
                    )
                }
            }
            val result = fetch(input)
            synchronized(recent) { recent[input.id] = result }
            result
        }
    }

    private suspend fun fetch(input: Track): Track {
        val hints = Hints.of(input)
        val failures = mutableListOf<Throwable>()
        fun record(e: Throwable) { synchronized(failures) { failures += e } }
        val (brainz, itunes) = coroutineScope {
            val mb = async {
                try { lookupMusicBrainz(hints) } catch (e: CancellationException) { throw e } catch (e: Throwable) { record(e); null }
            }
            val it = async {
                try { lookupITunes(hints) } catch (e: CancellationException) { throw e } catch (e: Throwable) { record(e); null }
            }
            mb.await() to it.await()
        }
        if (brainz == null && itunes == null && failures.isNotEmpty()) throw failures.first()
        val bestBrainz = brainz?.maxByOrNull { it.score }?.candidate
        val bestItunes = itunes?.maxByOrNull { it.score }?.candidate
        // A MusicBrainz match is the more structured one, but keep iTunes too for genre, art and track numbers.
        val merged = mergeMetadata(input, bestBrainz, bestItunes)
        // Sources answered but had no confident match: remember the lookup so it isn't repeated on every open.
        return if (merged.enrichedAt == 0L) merged.copy(enrichedAt = System.currentTimeMillis()) else merged
    }

    private suspend fun lookupITunes(hints: Hints): List<Scored> {
        if (hints.title.isBlank()) return emptyList()
        for (term in iTunesTerms(hints)) {
            val root = Http.json(url("https://itunes.apple.com/search", "term" to term, "media" to "music", "entity" to "song", "limit" to "20"))
            val hits = parseITunes(root).map { Scored(it, Match.score(hints.title, hints.artist, hints.durationMs, it)) }
                .filter { it.score >= Match.MIN }.sortedByDescending { it.score }
            if (hits.isNotEmpty()) return hits.take(8)
        }
        return emptyList()
    }

    /** MusicBrainz asks for at most one request a second, and a short retry when it is busy. */
    private suspend fun musicBrainz(url: okhttp3.HttpUrl, attempts: Int = 4): JsonElement {
        var last: Throwable? = null
        for (attempt in 0 until attempts) {
            throttle.withLock {
                val gap = 1_150 - (System.currentTimeMillis() - lastMusicBrainz)
                if (gap > 0) delay(gap)
                lastMusicBrainz = System.currentTimeMillis()
            }
            try {
                return Http.json(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpError) {
                last = e
                if (e.code != 429 && e.code != 503 && e.code !in 500..599) throw e
            } catch (e: java.io.IOException) {
                last = e
            }
            if (attempt < attempts - 1) delay(900L * (attempt + 1))
        }
        throw last ?: HttpError(503, "MusicBrainz is busy")
    }

    /** The label and catalogue info live on the release, so fetch them once when a match has no label yet. */
    private suspend fun withLabel(candidate: MetaCandidate): MetaCandidate {
        if (candidate.label != null || candidate.releaseMbid == null) return candidate
        return try {
            val root = musicBrainz(url("https://musicbrainz.org/ws/2/release/${candidate.releaseMbid}", "inc" to "labels", "fmt" to "json"), attempts = 1)
            parseReleaseLabel(root)?.let { candidate.copy(label = it) } ?: candidate
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            candidate
        }
    }

    private suspend fun lookupMusicBrainz(hints: Hints): List<Scored> {
        if (hints.title.isBlank()) return emptyList()
        val base = "https://musicbrainz.org/ws/2/recording"
        val inc = "artist-credits+releases+release-groups+media+genres+tags+isrcs+artist-rels+recording-rels+work-rels+work-level-rels"
        val preferred = hints.album?.takeIf { it.isNotBlank() }
        for (query in musicBrainzQueries(hints)) {
            val rows = musicBrainz(url(base, "query" to query, "fmt" to "json", "limit" to "8"))["recordings"].items
            if (rows.isEmpty()) continue
            val ranked = rows.mapNotNull { row ->
                val candidate = parseMusicBrainzSearchRow(row) ?: return@mapNotNull null
                val baseScore = Match.score(hints.title, hints.artist, hints.durationMs, candidate)
                if (baseScore < Match.MIN) return@mapNotNull null
                // Several recordings can tie on title and length. Prefer the one that knows its release,
                // and especially the album the user is looking at.
                val onAlbum = preferred != null && candidate.album != null && Match.titleSim(preferred, candidate.album) >= .88
                Scored(candidate, baseScore + (if (candidate.releaseDate != null) 1.5 else 0.0) + (if (onAlbum) 4.0 else 0.0))
            }.sortedByDescending { it.score }.take(2)
            if (ranked.isEmpty()) continue
            var fallback: Scored? = null
            for (row in ranked) {
                if (fallback == null) fallback = row
                val id = row.candidate.mbid ?: continue
                val detail = try {
                    musicBrainz(url("$base/$id", "inc" to inc, "fmt" to "json"))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    // The search row already had the basics; failing to enrich it shouldn't lose the match.
                    continue
                }
                val candidate = parseMusicBrainzRecording(detail, hints.album) ?: continue
                val score = Match.score(hints.title, hints.artist, hints.durationMs, candidate)
                if (score >= Match.MIN) return listOf(Scored(withLabel(candidate), score))
            }
            // The recording matched but its full details could not be fetched; keep the basics from the search.
            if (fallback != null) return listOf(fallback)
        }
        return emptyList()
    }
}
