package app.stratos.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

@Serializable
enum class SmartOrder(val label: String) {
    TITLE("Title"), NEWEST("Newest"), MOST_PLAYED("Most played"), LEAST_PLAYED("Least played"),
    RECENT("Last played"), LONGEST_AGO("Longest ago"), DAILY("Daily mix")
}

@Serializable
data class SmartRule(
    val artist: String = "",
    val album: String = "",
    val genre: String = "",
    val fromYear: Int? = null,
    val toYear: Int? = null,
    val liked: Boolean = false,
    val offline: Boolean = false,
    val imported: Boolean = false,
    val order: SmartOrder = SmartOrder.TITLE,
    val limit: Int = 50,
    val mood: String = "",
    val minBpm: Int? = null,
    val maxBpm: Int? = null,
    val minPlays: Int? = null,
    val maxPlays: Int? = null,
    val minutes: Int? = null,
    val playedWithinDays: Int? = null,
    val restDays: Int? = null,
    val skipRestDays: Int? = null,
    val name: String = "",
    val enabled: Boolean = true,
    val groups:List<ConditionGroup> = emptyList(),
    val anyGroup:Boolean=false,
) {
    val valid get() = groups.size<=6 && groups.all { it.valid } && name.length <= 60 && limit in 1..500 && listOf(artist, album, genre, mood).all { it.length <= 100 } &&
        (minBpm ?: 1) in 1..(maxBpm ?: 500) && (maxBpm ?: 500) in 1..500 &&
        (minPlays ?: 0) in 0..(maxPlays ?: 999999) && (maxPlays ?: 999999) in 0..999999 &&
        (minutes ?: 1) in 1..1440 &&
        listOfNotNull(playedWithinDays, restDays, skipRestDays).all { it in 1..3650 } &&
        (playedWithinDays == null || (maxPlays != 0 && (restDays ?: 0) < playedWithinDays)) &&
        (fromYear ?: 1500) in 1500..(toYear ?: 2099) && (toYear ?: 2099) in 1500..2099
    val needsCounts get() = order == SmartOrder.DAILY || minPlays != null || maxPlays != null || order == SmartOrder.MOST_PLAYED || order == SmartOrder.LEAST_PLAYED
    val needsDates get() = order == SmartOrder.DAILY || playedWithinDays != null || restDays != null || skipRestDays != null
    val needsHistory get() = needsDates || needsCounts || order == SmartOrder.RECENT || order == SmartOrder.LONGEST_AGO
    val description get() = buildList {
        if(groups.isNotEmpty()) add(groups.joinToString(if(anyGroup)" or " else " and "){it.description})
        if (artist.isNotBlank()) add(artist)
        if (album.isNotBlank()) add(album)
        if (genre.isNotBlank()) add(genre)
        if (fromYear != null || toYear != null) add("${fromYear ?: "…"}–${toYear ?: "…"}")
        if (mood.isNotBlank()) add(mood)
        if (minBpm != null || maxBpm != null) add("${minBpm ?: "…"}–${maxBpm ?: "…"} BPM")
        if (maxPlays == 0) add("Unplayed")
        else if (minPlays != null || maxPlays != null) add("${minPlays ?: 0}–${maxPlays ?: "…"} plays")
        if (playedWithinDays != null) add("Played in last $playedWithinDays d")
        if (restDays != null) add("Rest $restDays d")
        if (skipRestDays != null) add("Rest skips $skipRestDays d")
        if (minutes != null) add("$minutes min")
        if (liked) add("Liked")
        if (offline) add("Offline")
        if (imported) add("Imported")
        add("Up to $limit")
    }.joinToString(" · ")

    fun select(
        pool: List<RuleSong>, counts: Map<String, Int>, exclude: Set<String>,
        lastPlayed: Map<String, Long> = emptyMap(), skipped: Map<String, Long> = emptyMap(),
        zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone),
    ): List<Track> {
        if (!valid) return emptyList()
        fun cutoff(days: Int) = today.minusDays(days - 1L).atStartOfDay(zone).toInstant().toEpochMilli()
        val since = playedWithinDays?.let(::cutoff)
        val rest = restDays?.let(::cutoff)
        val skip = skipRestDays?.let(::cutoff)
        val byTitle = compareBy<Track, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.id }
        val sort = when (order) {
            SmartOrder.DAILY -> {
                // Stable weighted sampling without replacement. Avoid changing the comparator mid-sort.
                val scores = HashMap<String, Double>()
                val likedIds = pool.asSequence().filter { it.liked }.map { it.track.id }.toHashSet()
                compareBy<Track> { track ->
                    scores.getOrPut(track.id) {
                        val seed = today.toEpochDay() * 31L + track.id.hashCode()
                        val weight = (if (track.id in likedIds) 1.5 else 1.0) /
                            kotlin.math.sqrt(1.0 + (counts[track.id] ?: 0).coerceAtLeast(0))
                        -kotlin.math.ln(1.0 - kotlin.random.Random(seed).nextDouble()) / weight
                    }
                }.then(byTitle)
            }
            SmartOrder.TITLE -> byTitle
            SmartOrder.NEWEST -> compareByDescending<Track> { it.releaseYear }.then(byTitle)
            SmartOrder.MOST_PLAYED -> compareByDescending<Track> { counts[it.id] ?: 0 }.then(byTitle)
            SmartOrder.RECENT -> compareByDescending<Track> { lastPlayed[it.id] ?: Long.MIN_VALUE }.then(byTitle)
            SmartOrder.LONGEST_AGO -> compareBy<Track> { lastPlayed[it.id] ?: Long.MAX_VALUE }.then(byTitle)
            SmartOrder.LEAST_PLAYED -> compareBy<Track> { counts[it.id] ?: 0 }.then(byTitle)
        }
        // A timed rule may need a shorter song well beyond the first N ranked candidates.
        val timed = if (minutes != null) mutableListOf<Track>() else null
        val budget = (minutes ?: 0) * 60_000L
        val moodText = mood.trim()
        val top = java.util.PriorityQueue<Track>(limit, sort.reversed())
        val artistText = artist.trim()
        val albumText = album.trim()
        val genreText = genre.trim()
        for ((track, isLiked, isOffline) in pool) {
            if (track.id in exclude || liked && !isLiked || offline && !isOffline || imported && !track.isLocal) continue
            if(groups.isNotEmpty() && !(if(anyGroup) groups.any { it.matches(track) } else groups.all { it.matches(track) })) continue
            if (needsDates) {
                val played = lastPlayed[track.id]
                if (since != null && (played == null || played < since)) continue
                if (rest != null && played != null && played >= rest) continue
                if (skip != null) {
                    val lastSkip = skipped[track.id]
                    // A qualifying play and its skip share a start time. A later listen cancels the cooldown.
                    if (lastSkip != null && lastSkip >= skip && (played == null || played <= lastSkip)) continue
                }
            }
            if (minBpm != null || maxBpm != null) {
                val bpm = track.bpm ?: continue
                if (bpm !in (minBpm ?: 1)..(maxBpm ?: 500)) continue
            }
            if (needsCounts && (counts[track.id] ?: 0) !in (minPlays ?: 0)..(maxPlays ?: Int.MAX_VALUE)) continue
            if (moodText.isNotEmpty() && track.mood?.contains(moodText, true) != true &&
                track.tags.none { it.contains(moodText, true) }) continue
            if (artistText.isNotEmpty() && !track.artist.contains(artistText, true) && track.albumArtist?.contains(artistText, true) != true) continue
            if (albumText.isNotEmpty() && track.album?.contains(albumText, true) != true) continue
            if (genreText.isNotEmpty() && track.genre?.contains(genreText, true) != true && track.genres.none { it.contains(genreText, true) }) continue
            if (fromYear != null || toYear != null) {
                val year = track.releaseYear ?: continue
                if (year !in (fromYear ?: 1000)..(toYear ?: 9999)) continue
            }
            if (timed != null) {
                if (track.durationMs in 1..budget) timed.add(track)
                continue
            }
            if (top.size < limit) top.add(track)
            else if (sort.compare(track, top.peek()) < 0) { top.remove(); top.add(track) }
        }
        if (timed == null) return top.sortedWith(sort)
        timed.sortWith(sort)
        var left = budget
        return buildList {
            for (track in timed) {
                if (track.durationMs > left) continue
                add(track)
                left -= track.durationMs
                if (size == limit || left == 0L) break
            }
        }
    }
}

data class RuleSong(val track: Track, val liked: Boolean, val offline: Boolean)
data class RuleCandidate(val json: String, val liked: Boolean, val offline: Boolean)
data class RuleMember(val playlistId: String, val trackId: String)
data class PlayCount(val trackId: String, val total: Int, val latest: Long)
data class LastSkip(val trackId: String, val latest: Long)

internal enum class HistoryPreset(val label: String) {
    UNHEARD("Unplayed"), FAVORITES("Old favorites"), ROTATION("In rotation"), RESET("Reset history");

    fun applyTo(rule: SmartRule): SmartRule {
        val base = rule.copy(minPlays = null, maxPlays = null, playedWithinDays = null, restDays = null,
            skipRestDays = null, order = SmartOrder.TITLE)
        return when (this) {
            UNHEARD -> base.copy(maxPlays = 0, skipRestDays = 7)
            FAVORITES -> base.copy(minPlays = 3, restDays = 30, skipRestDays = 7, order = SmartOrder.MOST_PLAYED)
            ROTATION -> base.copy(playedWithinDays = 30, restDays = 2, skipRestDays = 7, order = SmartOrder.RECENT)
            RESET -> base
        }
    }
}
fun String?.smartRule(): SmartRule? = this?.let { runCatching { AppJson.decodeFromString<SmartRule>(it) }.getOrNull()?.takeIf { r -> r.valid } }

data class RuleHistory(val plays: Int, val lastPlay: Long?, val lastSkip: Long?)

internal fun SmartRule.evidence(track: Track, history: RuleHistory?, zone: ZoneId = ZoneId.systemDefault()): List<String> {
    fun date(time: Long) = java.time.Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
    fun match(values: List<String>, search: String) =
        values.firstOrNull { it.contains(search.trim(), ignoreCase = true) }
    return buildList {
        if (artist.isNotBlank()) match(listOfNotNull(track.artist, track.albumArtist), artist)?.let { add("Artist · $it") }
        if (album.isNotBlank()) track.album?.let { add("Album · $it") }
        if (genre.isNotBlank()) match(track.genresForTaste(), genre)?.let { add("Genre · $it") }
        if (mood.isNotBlank()) match(listOfNotNull(track.mood) + track.tags, mood)?.let { add("Mood or tag · $it") }
        if (fromYear != null || toYear != null || order == SmartOrder.NEWEST) track.releaseYear?.let { add("Released in $it") }
        if (minBpm != null || maxBpm != null) track.bpm?.let { add("$it BPM") }
        if (order == SmartOrder.DAILY) add("Daily mix favors likes and less-played songs")
        if (liked) add("Liked song")
        if (offline) add("Saved on this device")
        if (imported) add("Imported file")
        if (needsHistory && history != null) {
            add(if (history.lastPlay == null) "No recorded plays" else
                "${history.plays} ${if (history.plays == 1) "play" else "plays"} · Last played ${date(history.lastPlay)}")
            if (skipRestDays != null) add(when {
                history.lastSkip == null -> "No recorded skips"
                history.lastPlay != null && history.lastPlay > history.lastSkip -> "Played again after the last skip"
                else -> "Last skipped ${date(history.lastSkip)}"
            })
        }
        if (isEmpty()) add("Kept in your library")
    }
}
