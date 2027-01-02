package app.stratos.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

data class SongTotal(val trackId: String, val firstAt: Long, val lastAt: Long, val lifetime: Long,
                     val duration: Long, val plays: Int, val prior: Long)
data class PlayTime(val key: Long, val at: Long, val listenedMs: Long, val trackId: String = "")
data class RankedSong(val track: Track, val total: SongTotal)
data class TasteShare(val label: String, val ms: Long, val lifetime: Long,val previous:Long=0)
data class Taste(val artists: List<TasteShare>, val genres: List<TasteShare>, val decades: List<TasteShare>,
                 val albums: List<TasteShare>, val tempo: List<TasteShare>)

data class Period(val start: Long, val previous: Long, val now: Long) {
    companion object {
        fun dates(from:LocalDate,through:LocalDate,now:Long,zone:ZoneId):Period {
            require(!through.isBefore(from) && !through.isAfter(Instant.ofEpochMilli(now).atZone(zone).toLocalDate()))
            val count=through.toEpochDay()-from.toEpochDay()+1
            fun start(day:LocalDate)=day.atStartOfDay(zone).toInstant().toEpochMilli()
            return Period(start(from),start(from.minusDays(count)),minOf(now,start(through.plusDays(1))-1))
        }

        fun calendarYear(year: Int, now: Long, zone: ZoneId): Period {
            fun start(y: Int) = LocalDate.of(y, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
            require(year >= 1970 && start(year) <= now)
            return Period(start(year), start(year - 1), minOf(now, start(year + 1) - 1))
        }

        fun endingAt(days: Int, now: Long, zone: ZoneId): Period {
            if (days == 0) return Period(0, 0, now)
            val first = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().minusDays(days - 1L)
            return Period(first.atStartOfDay(zone).toInstant().toEpochMilli(),
                first.minusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli(), now)
        }
    }
}

internal data class MonthSummary(
    var duration:Long=0, var plays:Int=0, var activeDays:Int=0, var discoveries:Int=0
)

class ListeningHours(private val zone: ZoneId, now: Long = System.currentTimeMillis()) {
    internal val memories = MemoryDates(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), zone)
    private val dates = sortedSetOf<LocalDate>()
    val hours = LongArray(24)
    val months = LongArray(12)
    internal val trend=sortedMapOf<YearMonth,MonthSummary>()
    internal fun firstListen(at:Long) {
        val month=YearMonth.from(Instant.ofEpochMilli(at).atZone(zone))
        trend[month]?.let { it.discoveries++ }
    }
    val activeDays get() = dates.size
    val longestStreak: Int get() = streak().second
    internal fun bestRun(): Pair<Long, Long>? {
        val (end, length) = streak()
        if (end == null) return null
        return end.minusDays(length - 1L).atStartOfDay(zone).toInstant().toEpochMilli() to
            end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }
    private fun streak(): Pair<LocalDate?, Int> {
        var end: LocalDate? = null
        var best = 0
        var run = 0
        var previous: LocalDate? = null
        for (date in dates) {
            run = if (previous?.plusDays(1) == date) run + 1 else 1
            if (run >= best) { best = run; end = date }
            previous = date
        }
        return end to best
    }
    fun add(row: PlayTime) {
        val start = Instant.ofEpochMilli(row.at).atZone(zone)
        val month=trend.getOrPut(YearMonth.from(start)) { MonthSummary() }
        if(dates.add(start.toLocalDate())) month.activeDays++
        month.duration+=row.listenedMs
        month.plays++
        hours[start.hour] += row.listenedMs
        months[start.monthValue - 1] += row.listenedMs
    }
}

@Serializable
private data class PlaybackDetail(val outcome: String, val pauses: Int = 0, val seeks: Int = 0,
    val backwardMs: Long = 0, val bufferMs: Long = 0, val shuffle: Boolean = false)

data class Behavior(val samples: Int, val limited: Boolean, val skips: Int, val pauses: Int, val seeks: Int,
                    val backwardMs: Long, val bufferMs: Long, val shuffle: Int) {
    companion object {
        fun read(rows: List<String>): Behavior {
            val entries = rows.take(1000).mapNotNull { runCatching { AppJson.decodeFromString<PlaybackDetail>(it) }.getOrNull() }
            return Behavior(entries.size, rows.size > 1000, entries.count { it.outcome == "skip" },
                entries.sumOf { it.pauses }, entries.sumOf { it.seeks }, entries.sumOf { it.backwardMs },
                entries.sumOf { it.bufferMs }, entries.count { it.shuffle })
        }
    }
}

private class Weights {
    private val totals = mutableMapOf<String, TasteShare>()
    fun add(label: String?, ms: Long, lifetime: Long, previous:Long) {
        val name = label?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val key = name.lowercase()
        val prior = totals[key]
        totals[key] = TasteShare(prior?.label ?: name, ms + (prior?.ms ?: 0), lifetime + (prior?.lifetime ?: 0), previous+(prior?.previous ?: 0))
    }
    fun ranked() = totals.values.sortedWith(compareByDescending<TasteShare> { it.ms }.thenBy { it.label })
}

internal class TasteBuilder {
    private val artists = Weights()
    private val genres = Weights()
    private val decades = Weights()
    private val albums = Weights()
    private val tempo = Weights()

    fun add(t: Track, total: SongTotal) {
        val ms = total.duration
        val ever = total.lifetime
        val artist = t.artist.trim().takeUnless { it.equals("Unknown artist", true) || it.equals("YouTube Music", true) }
        artists.add(artist, ms, ever,total.prior)
        t.album?.takeIf { it.isNotBlank() }?.let { albums.add(listOfNotNull(it, t.albumArtist ?: artist).joinToString(" · "), ms, ever,total.prior) }
        decades.add(t.releaseYear?.let { "${it / 10 * 10}s" }, ms, ever,total.prior)
        t.bpm?.takeIf { it > 0 }?.let { bpm ->
            tempo.add(when { bpm < 90 -> "Under 90 BPM"; bpm < 120 -> "90–119 BPM"; bpm < 150 -> "120–149 BPM"; else -> "150+ BPM" }, ms, ever,total.prior)
        }
        // Split each recording's time across distinct genre tags to avoid inflating its weight.
        val tags = t.genresForTaste()
        tags.forEachIndexed { i, tag ->
            fun share(v: Long) = v / tags.size + if (i < v % tags.size) 1 else 0
            genres.add(tag, share(ms), share(ever),share(total.prior))
        }
    }
    fun build() = Taste(artists.ranked(), genres.ranked(), decades.ranked(), albums.ranked(), tempo.ranked())
}

internal fun Track.genresForTaste() = (genres + listOfNotNull(genre)).map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

data class ListeningStats(
    val period: Period, val totals: Map<String, SongTotal>, val taste: Taste, val hours: ListeningHours,
    val behavior: Behavior, val top: List<RankedSong>, val forgotten: List<RankedSong>,
) {
    val time = totals.values.sumOf { it.duration }
    val prior = totals.values.sumOf { it.prior }
    val lifetime = totals.values.sumOf { it.lifetime }
    val plays = totals.values.sumOf { it.plays }
    val songs = totals.values.count { it.plays > 0 }
    val discoveries = totals.values.count { it.firstAt >= period.start }
}

/** Read on demand. Keep compact totals, batch large queries and release full track objects after ranking. */
suspend fun Library.listeningStats(days: Int, year: Int? = null, range:Period?=null): ListeningStats = withContext(Dispatchers.Default) {
    val zone = ZoneId.systemDefault()
    val now = System.currentTimeMillis()
    val period = range ?: if (year == null) Period.endingAt(days, now, zone) else Period.calendarYear(year, now, zone)
    val totals = dao.songTotals(period.start, period.previous, period.now).associateBy { it.trackId }
    val hours = ListeningHours(zone, period.now)
    var cursor = 0L
    while (true) {
        val batch = dao.playTimes(period.start, period.now, cursor)
        batch.forEach(hours::add)
        if (days == 0 && year == null) batch.forEach(hours.memories::add)
        if (batch.size < 2048) break
        cursor = batch.last().key
    }
    totals.values.forEach { if(it.firstAt in period.start..period.now) hours.firstListen(it.firstAt) }
    val taste = TasteBuilder()
    val top = mutableListOf<RankedSong>()
    val forgotten = mutableListOf<RankedSong>()
    val topOrder = compareByDescending<RankedSong> { it.total.duration }.thenBy { it.track.title }
    val oldOrder = compareByDescending<RankedSong> { it.total.lifetime }.thenBy { it.total.lastAt }
    val cutoff = period.now - 30 * Library.DAY
    for (batch in totals.keys.chunked(300)) {
        ensureActive()
        for (row in dao.trackRows(batch)) {
            val track = decodeTrack(row.json) ?: continue
            val total = totals.getValue(row.id)
            taste.add(track, total)
            if (total.plays > 0) top.add(RankedSong(track, total))
            if (total.lastAt < cutoff && (track.isLocal || track.id.startsWith("yt:"))) forgotten.add(RankedSong(track, total))
        }
        top.sortWith(topOrder)
        forgotten.sortWith(oldOrder)
        if (top.size > 20) top.subList(20, top.size).clear()
        if (forgotten.size > 60) forgotten.subList(60, forgotten.size).clear()
    }
    ListeningStats(period, totals, taste.build(), hours, Behavior.read(dao.latestDetails(period.start, period.now)), top, forgotten)
}
