package app.stratos.ui

import android.app.DatePickerDialog
import androidx.compose.ui.platform.LocalContext
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.data.*
import app.stratos.source.attempt
import kotlin.math.roundToInt

private val windows = listOf(7, 30, 90, 365, 0)
private fun duration(ms: Long) = if (ms < 60_000) "${ms / 1000} sec" else span(ms)
private fun percent(part: Long, total: Long) = (100.0 * part / total.coerceAtLeast(1)).roundToInt()

@Composable
fun ListeningScreen(openDiscovery: Boolean, padding: PaddingValues) {
    val shell = LocalShell.current
    var section by rememberSaveable { mutableIntStateOf(if (openDiscovery) 2 else 0) }
    var window by rememberSaveable { mutableIntStateOf(1) }
    var revision by remember { mutableIntStateOf(0) }
    val mode = rememberSaveable { mutableIntStateOf(0) }
    val offline = rememberSaveable { mutableStateOf(false) }
    val options = rememberSaveable { mutableIntStateOf(0) }
    val length = rememberSaveable { mutableIntStateOf(1) }
    val memory = rememberSaveable { mutableIntStateOf(0) }
    val currentYear = java.time.LocalDate.now().year
    var selectedYear by rememberSaveable { mutableIntStateOf((currentYear - 1).coerceAtLeast(1970)) }
    val year = if (section == 5) selectedYear.coerceAtMost(currentYear) else null
    val today=LocalDate.now()
    var startDay by rememberSaveable { mutableLongStateOf(today.minusDays(29).toEpochDay()) }
    var endDay by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val custom=window==windows.size && (section<2 || section==6)
    val from=LocalDate.ofEpochDay(startDay).coerceAtMost(today)
    val through=LocalDate.ofEpochDay(endDay).coerceIn(from,today)
    val days = when {
        section==4 || section==5 -> 0
        custom -> (through.toEpochDay()-from.toEpochDay()+1).toInt()
        else -> windows.getOrElse(window){30}
    }
    Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Gutter - 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconKey(R.drawable.ic_arrow_back, "Back") { shell.nav.popBackStack() }
            Text("Listening", Modifier.weight(1f).padding(start = 10.dp), style = Type.Title)
            IconKey(R.drawable.ic_refresh_stats, "Refresh listening data") { revision++ }
        }
        Tabs(listOf("Overview", "Taste DNA", "Discover", "Mixes", "Memories", "Recap", "Sessions"), section, Modifier.padding(top = 8.dp)) { section = it }
        if (section < 4 || section==6) {
            val labels=listOf("7 days","30 days","90 days","Year","All") + if(section<2 || section==6) listOf("Custom") else emptyList()
            Tabs(labels,if(window in labels.indices) window else 1, Modifier.padding(top = 8.dp)) { window=it }
        }
        if(custom) {
            val context=LocalContext.current
            val zone=ZoneId.systemDefault()
            fun pick(start:Boolean) {
                val date=if(start) from else through
                DatePickerDialog(context,{ _,y,m,d ->
                    val day=LocalDate.of(y,m+1,d).toEpochDay()
                    if(start) { startDay=day; endDay=maxOf(endDay,day) } else endDay=day
                },date.year,date.monthValue-1,date.dayOfMonth).apply {
                    datePicker.minDate=(if(start) LocalDate.of(1970,1,1) else from).atStartOfDay(zone).toInstant().toEpochMilli()
                    datePicker.maxDate=System.currentTimeMillis()
                }.show()
            }
            Row(Modifier.padding(horizontal=Gutter),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Action("From $from",Modifier.weight(1f),primary=false){pick(true)}
                Action("To $through",Modifier.weight(1f),primary=false){pick(false)}
            }
        }
        if (year != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Gutter), verticalAlignment = Alignment.CenterVertically) {
                IconKey(R.drawable.ic_arrow_back, "Previous year", enabled = year > 1970) { selectedYear = year - 1 }
                Spacer(Modifier.weight(1f))
                Text(if (year == currentYear) "$year so far" else "Your $year", style = Type.Section)
                Spacer(Modifier.weight(1f))
                IconKey(R.drawable.ic_chevron_right, "Next year", enabled = year < currentYear) { selectedYear = year + 1 }
            }
        }
        key(days, year, revision, custom, if(custom) from else null) {
            var failed by remember { mutableStateOf(false) }
            val data by produceState<ListeningStats?>(null) {
                value = attempt { shell.library.listeningStats(days, year, if(custom) Period.dates(from,through,System.currentTimeMillis(),ZoneId.systemDefault()) else null) }
                failed = value == null
            }
            val stats = data
            val bottom = padding.calculateBottomPadding() + 20.dp
            when {
                failed -> Notice("Couldn’t read your history", "Your library is unchanged.", action = "Retry") { revision++ }
                stats == null -> Text("Reading your history…", Modifier.padding(Gutter), style = Type.Body)
                section == 3 || section == 4 -> key(section) {
                    CollectionScreen(stats, bottom, offline, if (section == 4) memory else options, length, section == 4)
                }
                section == 6 -> Timeline(stats.period,bottom)
                section == 2 -> Discover(stats, bottom, mode, offline)
                else -> key(section) {
                    val now = shell.player.now.watch(shell.player.now.value)
                    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
                        if (stats.plays == 0) item {
                            Notice("No recorded plays in this period", "Listen for at least ten seconds outside incognito, or choose a wider range.")
                        }
                        if (year != null && stats.plays > 0) recap(stats, year, year < currentYear)
                        if (section == 0 || year != null) overview(stats, days, shell, now.track?.id)
                        else dna(stats, days)
                        item {
                            SettingRow("History settings", "Incognito listening is excluded", icon = R.drawable.ic_settings) {
                                shell.go(StorageRoute)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PairLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = Type.Body, color = Ink.Soft)
        Text(value, style = Type.Figure)
    }
}

@Composable
private fun CardBody(content: @Composable ColumnScope.() -> Unit) {
    Panel(Modifier.padding(top = 10.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), content = content)
    }
}

private fun LazyListScope.recap(stats: ListeningStats, year: Int, complete: Boolean) {
    item {
        CardBody {
            val months = stats.hours.months
            val peak = months.indices.maxBy { months[it] }
            val month = java.time.Month.of(peak + 1).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
            Text("Your busiest month was $month", style = Type.Section)
            Text(duration(months[peak]), style = Type.big(28), color = Ink.Needle)
            Row(Modifier.fillMaxWidth().height(82.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                months.forEachIndexed { i, ms ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.fillMaxWidth().height((54f * ms / months[peak].coerceAtLeast(1)).dp)
                            .background(if (i == peak) Ink.Needle else Ink.Soft, RoundedCornerShape(3.dp)))
                        Text((i + 1).toString(), style = Type.Small)
                    }
                }
            }
            PairLine("New songs", stats.discoveries.toString())
            PairLine("Returning songs", (stats.songs - stats.discoveries).toString())
            if (complete && stats.prior > 0) PairLine("Listening in ${year - 1}", duration(stats.prior))
            for ((label, rows) in listOf("Top artist" to stats.taste.artists, "Top genre" to stats.taste.genres, "Top album" to stats.taste.albums)) {
                rows.firstOrNull()?.takeIf { it.ms > 0 }?.let {
                    Text("$label · ${duration(it.ms)}", Modifier.padding(top = 10.dp), style = Type.Small, color = Ink.Soft)
                    Text(it.label, style = Type.Body)
                }
            }
            Text("Based on recorded plays on this device.", Modifier.padding(top = 12.dp), style = Type.Small, color = Ink.Soft)
        }
    }
}

private fun LazyListScope.overview(stats: ListeningStats, days: Int, shell: Shell, current: String?) {
    if (stats.plays > 0) {
        item {
            CardBody {
                Text(duration(stats.time), style = Type.big(33), color = Ink.Needle)
                Text("Listening time · ${count(stats.plays, "play")}", style = Type.Body)
                if (days > 0 && stats.prior > 0) {
                    val change = percent(stats.time, stats.prior) - 100
                    Text("${if (change > 0) "+" else ""}$change% vs. the previous $days days", style = Type.Small, color = Ink.Soft)
                }
                Spacer(Modifier.height(10.dp))
                PairLine("Different songs", stats.songs.toString())
                if (days != 0) PairLine("First recorded listens", stats.discoveries.toString())
                PairLine("Repeat plays", (stats.plays - stats.songs).toString())
                PairLine("Active days", stats.hours.activeDays.toString())
                PairLine("Longest streak", count(stats.hours.longestStreak, "day"))
                PairLine("Per active day", duration(stats.time / stats.hours.activeDays.coerceAtLeast(1)))
            }
        }
        item {
            if(stats.hours.trend.size>1) MonthTrends(stats.hours)
            SectionTitle("Listening by hour")
            CardBody {
                val hours = stats.hours.hours
                val peak = hours.indices.maxBy { hours[it] }
                Row(Modifier.fillMaxWidth().height(92.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
                    hours.forEachIndexed { i, ms ->
                        val fraction = ms.toFloat() / hours[peak].coerceAtLeast(1)
                        Box(Modifier.weight(1f).fillMaxHeight(fraction.coerceAtLeast(.035f))
                            .background(if (ms == 0L) Ink.Line else Ink.Needle.copy(alpha = .35f + .65f * fraction), RoundedCornerShape(3.dp)))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf("00", "06", "12", "18", "23").forEach { Text(it, style = Type.Small, color = Ink.Soft) }
                }
                PairLine("Peak start hour", "%02d:00 · %s".format(peak, duration(hours[peak])))
                Text("Plays of 10 seconds or more, grouped by start time in this device’s time zone.", style = Type.Small, color = Ink.Soft)
            }
        }
    }
    val detail = stats.behavior
    if (detail.samples > 0) item {
        SectionTitle("Playback habits")
        CardBody {
            PairLine("Skips", detail.skips.toString())
            PairLine("Pauses", detail.pauses.toString())
            PairLine("Seeks", detail.seeks.toString())
            PairLine("Distance rewound", duration(detail.backwardMs))
            PairLine("Time buffering", duration(detail.bufferMs))
            PairLine("Shuffle on", "${percent(detail.shuffle.toLong(), detail.samples.toLong())}%")
            Text("Based on ${if (detail.limited) "the latest " else ""}${count(detail.samples, "detailed record")}, including short plays.", style = Type.Small, color = Ink.Soft)
        }
    }
    if (stats.top.isNotEmpty()) {
        val songs = stats.top.map { it.track }
        item { SectionTitle("Top songs", action = "Play all") { shell.player.play(songs) } }
        items(songs.size, key = { songs[it].id }) { i ->
            val song = songs[i]
            val total = stats.top[i].total
            TrackRow(song, number = i + 1, playing = current == song.id,
                detail = "${song.artist} · ${count(total.plays, "play")} · ${duration(total.duration)}",
                onMore = { shell.sheet = Sheet.TrackMenu(song) }) { shell.player.play(songs, i) }
        }
    }
}

private fun LazyListScope.dna(stats: ListeningStats, days: Int) {
    if (stats.plays == 0) return
    item {
        Text("Share of listening time. Changes are in percentage points compared with all time. Missing tags stay unclassified.",
            Modifier.padding(horizontal = Gutter, vertical = 12.dp), style = Type.Small, color = Ink.Soft)
    }
    val taste = stats.taste
    for ((label, rows) in listOf("Artists" to taste.artists, "Genres" to taste.genres, "Albums" to taste.albums,
        "Release decades" to taste.decades, "Tempo" to taste.tempo)) {
        val top = rows.take(6).filter { it.ms > 0 }
        if (top.isEmpty()) continue
        item(label) {
            SectionTitle(label, first = label == "Artists")
            CardBody {
                top.forEach { row ->
                    val share = percent(row.ms, stats.time)
                    val delta = share - percent(row.lifetime, stats.lifetime)
                    val change = if (days == 0 || delta == 0) "" else "  ${if (delta > 0) "+" else ""}$delta pp"
                    PairLine(row.label, "${if (share == 0) "<1" else share}%$change")
                    if(days>0 && stats.prior>0) {
                        val before=percent(row.previous,stats.prior)
                        Text("Previous $days days · $before%  →  $share%",style=Type.Small,color=Ink.Soft)
                    }
                    Box(Modifier.fillMaxWidth().height(5.dp).background(Ink.Line, RoundedCornerShape(4.dp))) {
                        Box(Modifier.fillMaxWidth((row.ms.toFloat() / stats.time).coerceIn(.01f, 1f)).fillMaxHeight().background(Ink.Needle, RoundedCornerShape(4.dp)))
                    }
                    Spacer(Modifier.height(7.dp))
                }
            }
        }
    }
    item {
        val classified = taste.genres.sumOf { it.ms }
        Text("${percent(classified, stats.time)}% of listening time has genre data. Multiple genres split a song’s time equally.",
            Modifier.padding(Gutter), style = Type.Small, color = Ink.Soft)
    }
}

@Composable
private fun Discover(
    stats: ListeningStats, bottom: androidx.compose.ui.unit.Dp,
    selection: MutableIntState, offlineOnly: MutableState<Boolean>,
) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val settings = prefs.settings.watch(prefs.settings.value)
    val offline = settings.offlineMode || offlineOnly.value
    val incognito = prefs.privacy.session.watch(prefs.privacy.session.value).active
    var mode by selection
    val revisit = mode == DiscoveryMode.RETURN.ordinal
    val online = !offline && !incognito && !revisit
    var seed by remember(online) { mutableStateOf<Track?>(null) }
    var related by remember(online) { mutableStateOf(emptyList<Track>()) }
    var loading by remember(online) { mutableStateOf(false) }
    var error by remember(online) { mutableStateOf(false) }
    LaunchedEffect(seed, online) {
        val song = seed ?: return@LaunchedEffect
        loading = true
        error = false
        related = attempt { shell.catalog.radio(song) }.orEmpty()
        error = related.isEmpty()
        loading = false
    }
    val hidden = settings.hiddenPicks
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val picks by key(mode, offline, related, seed, hidden, settings.hiddenArtists, settings.favoriteArtists, settings.tastes, retry) {
        produceState<List<Pick>?>(null) {
            failed = false
            value = attempt {
                shell.library.discover(stats, related, seed, DiscoveryMode.entries[mode], offline, hidden.toSet(), settings.tastes,settings.hiddenArtists,settings.favoriteArtists)
            }
            failed = value == null
        }
    }
    val results = picks.orEmpty()
    val queue = remember(results) { results.map { it.track } }
    val current = shell.player.now.watch(shell.player.now.value).track?.id
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
        item {
            Tabs(listOf("For you", "Explore", "Revisit"), mode) { mode = it }
            Text(when (DiscoveryMode.entries[mode]) {
                DiscoveryMode.CLOSE -> "Unplayed songs that fit your listening history and likes."
                DiscoveryMode.EXPLORE -> "Unplayed songs, with new artists first."
                DiscoveryMode.RETURN -> "Favorites you last played over 30 days ago, across all history."
            }, Modifier.padding(Gutter), style = Type.Small, color = Ink.Soft)
            if (!settings.offlineMode) SettingRow("Offline only", "Limit picks and playback to files on this device", offline) { offlineOnly.value = !offline }
        }
        if (online) {
            val seeds = stats.top.map { it.track }.filter { it.id.startsWith("yt:") }.take(3)
            if (seed == null) {
                items(seeds.size) { i ->
                    val song = seeds[i]
                    SettingRow("Find songs like ${song.title}", "Send this song ID to YouTube Music for more picks") { seed = song }
                }
            } else item {
                SettingRow(when {
                    loading -> "Finding related songs…"
                    error -> "No related songs returned"
                    else -> "Including songs related to ${seed?.title}"
                }, "Tap to return to library picks") { seed = null; related = emptyList(); loading = false }
            }
        }
        if(settings.favoriteArtists.isNotEmpty() && !incognito) item {
            SettingRow("Reset preferred artists","${settings.favoriteArtists.size} prioritized in For you") {
                prefs.update { it.copy(favoriteArtists=emptySet()) }
            }
        }
        if(settings.hiddenArtists.isNotEmpty() && !incognito) item {
            SettingRow("Restore hidden artists","${settings.hiddenArtists.size} hidden on this device") {
                prefs.update { it.copy(hiddenArtists=emptySet()) }
            }
        }
        if (hidden.isNotEmpty() && !incognito) item {
            SettingRow("Restore hidden songs", "${hidden.size} hidden on this device") {
                prefs.update { it.copy(hiddenPicks = emptyList()) }
            }
        }
        when {
            failed -> item { Notice("Couldn’t load picks", "Your library is unchanged.", action = "Retry") { retry++ } }
            picks == null -> item { Text("Finding songs…", Modifier.padding(Gutter), style = Type.Body) }
            queue.isEmpty() -> item { Notice("No matching songs", when {
                settings.offlineMode -> "Add saved music or turn off offline mode in Settings."
                offline -> "Try turning off Offline only or adding more files."
                revisit -> "Check back when your history spans more than 30 days."
                else -> "Save or import more songs to grow your selection."
            }) }
            else -> {
                item { PlayBar(queue, count(queue.size, "song"), offline = offline) }
                items(queue.size, key = { queue[it].id }) { i ->
                    val song = queue[i]
                    TrackRow(song, playing = current == song.id, detail = "${song.artist} · ${results[i].reason}",
                        trailing = {
                            if (!incognito) IconButton(R.drawable.ic_person, "Hide artist ${song.artist}", Modifier.size(38.dp,48.dp), Ink.Soft,17.dp) {
                                prefs.update { it.copy(favoriteArtists=it.favoriteArtists-song.artistKey(),hiddenArtists=(it.hiddenArtists+song.artistKey()).toList().takeLast(500).toSet()) }
                                shell.graph.say("Hidden ${song.artist} from recommendations", "Undo") { prefs.update { it.copy(hiddenArtists = it.hiddenArtists - song.artistKey()) } }
                            }
                            if (!incognito) IconButton(R.drawable.ic_close, "Hide ${song.title}", Modifier.size(38.dp, 48.dp), Ink.Soft, 17.dp) {
                                prefs.update { it.copy(hiddenPicks = (it.hiddenPicks + song.id).distinct().takeLast(500)) }
                                shell.graph.say("Hidden ${song.title}", "Undo") { prefs.update { it.copy(hiddenPicks = it.hiddenPicks - song.id) } }
                            }
                        }, onMore = { shell.sheet = Sheet.TrackMenu(song) }) { shell.player.play(queue, i, offline = offline) }
                }
            }
        }
    }
}

@Composable
private fun CollectionScreen(
    stats: ListeningStats, bottom: androidx.compose.ui.unit.Dp, offlineOnly: MutableState<Boolean>,
    selection: MutableIntState, length: MutableIntState, memories: Boolean,
) {
    val shell = LocalShell.current
    var option by selection
    var lengthIndex by length
    val lengths = listOf(15, 30, 45, 60, 90, 120, 180)
    val minutes = lengths[lengthIndex]
    val prefs = shell.graph.prefs
    val settings = prefs.settings.watch(prefs.settings.value)
    val offline = settings.offlineMode || offlineOnly.value
    val links = if (settings.linkedPlayback) settings.songGroups else emptyList()
    var seed by rememberSaveable { mutableIntStateOf(0) }
    val current = shell.player.now.watch(shell.player.now.value).track?.id
    val incognito=prefs.privacy.session.watch(prefs.privacy.session.value).active
    fun startedMix() {
        if(!memories && !prefs.privacy.active && prefs.settings.value.learnMixes)
            prefs.update { it.learnChoice(java.time.LocalDateTime.now(),ContextMix.entries[option]) }
    }
    val result by key(option, minutes, offline, settings.hiddenPicks, settings.hiddenArtists, links, seed) {
        produceState<Result<List<Pick>>?>(null) {
            val hidden = settings.hiddenPicks.toSet()
            val picks = attempt {
                if (memories) shell.library.memories(stats, Memory.entries[option], offline, hidden)
                else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    makeMix(shell.library.discoveryPool(), stats, ContextMix.entries[option], minutes, offline, hidden, links, seed,settings.hiddenArtists)
                }
            }
            value = if (picks == null) Result.failure(IllegalStateException()) else Result.success(picks)
        }
    }
    val picks = result?.getOrNull().orEmpty()
    val songs = remember(picks) { picks.map { it.track } }
    val detail = remember(songs, memories) {
        val count = count(songs.size, "song")
        if (memories) count else {
            val estimate = if (songs.any { it.durationMs <= 0 }) "≈ " else ""
            "$count · $estimate${clock(songs.sumOf { it.mixDuration() })}"
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom)) {
        item {
            if (memories) {
                Tabs(Memory.entries.map { it.label }, option) { option = it }
                Text(when (Memory.entries[option]) {
                    Memory.FIRST -> "Your earliest recorded play of each song, oldest first."
                    Memory.QUARTER -> "Songs from the same three-month calendar quarter in earlier years."
                    Memory.MONTH -> "Songs you played this calendar month in earlier years."
                    Memory.TODAY -> "Songs you played on today’s date in earlier years."
                    Memory.STREAK -> "Songs from your longest run of listening days · ${count(stats.hours.longestStreak, "day")}"
                } + " Up to 100 songs from this device.", Modifier.padding(Gutter), style = Type.Small, color = Ink.Soft)
            } else {
                val now=java.time.LocalDateTime.now()
                val learned=if(incognito)null else settings.mixChoice(now)
                val suggestion=learned ?: suggestedMix(now.hour)
                if(!incognito) SettingRow("Learn my mix routine","Remember mix choices by time of day and weekday or weekend on this phone. Turning off clears them.",settings.learnMixes) {
                    prefs.update { it.copy(learnMixes=!it.learnMixes,mixChoices=emptyMap()) }
                }
                if(option!=suggestion.ordinal) SettingRow("Try ${suggestion.label}",if(learned!=null)"Based on your mix choices around this time" else "Suggested for this time of day on your phone") {
                    option=suggestion.ordinal
                }
                Tabs(ContextMix.entries.map { it.label }, option) { option = it }
                Tabs(lengths.map { "$it min" }, lengthIndex) { lengthIndex = it }
                Text("Uses tempo, tags, likes and plays in the selected period. Whole songs only. Unknown lengths count as 3½ minutes.",
                    Modifier.padding(Gutter), style = Type.Small, color = Ink.Soft)
                SettingRow("Make another mix", icon = R.drawable.ic_shuffle) { seed++ }
            }
            if (!settings.offlineMode) SettingRow("Offline only", "Use saved files without streaming", offline) { offlineOnly.value = !offline }
        }
        when {
            result == null -> item { Text("Choosing songs…", Modifier.padding(Gutter), style = Type.Body) }
            result?.isFailure == true -> item { Notice("Couldn’t load songs", "Try again in a moment.", action = "Retry") { seed++ } }
            songs.isEmpty() -> item {
                Notice("No matching songs", when {
                    settings.offlineMode -> "Add saved music or turn off offline mode in Settings."
                offline -> "Try turning off Offline only or saving more songs."
                    memories -> "Try another memory or check back as your history grows."
                    else -> "Add songs to your library or choose a longer mix."
                })
            }
            else -> {
                item {
                    PlayBar(songs, detail, offline) { startedMix() }
                    SettingRow("Save as playlist", icon = R.drawable.ic_playlist_add) { shell.sheet = Sheet.NewPlaylist(songs) }
                }
                items(songs.size, key = { songs[it].id }) { i ->
                    val song = songs[i]
                    TrackRow(song, playing = current == song.id, detail = "${song.artist} · ${picks[i].reason}",
                        onMore = { shell.sheet = Sheet.TrackMenu(song) }) { startedMix(); shell.player.play(songs, i, offline = offline) }
                }
            }
        }
    }
}

@Composable
private fun Timeline(period:Period,bottom:androidx.compose.ui.unit.Dp) {
    val shell=LocalShell.current
    val prefs=shell.graph.prefs
    val gap=prefs.settings.watch(prefs.settings.value).sessionBreak
    val data by produceState<List<ListeningSession>?>(null,period,gap) {
        value=attempt { shell.library.timeline(period,gap) }.orEmpty()
    }
    val groups=data ?: return
    val byTrack=remember(groups){ groups.flatMap { it.plays }.groupBy { it.track.id } }
    val formatter=remember { java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy · HH:mm") }
    var selected by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=bottom)) {
        item {
            Text("Up to 500 recent detailed plays, including skips. A new player session or a $gap-minute break starts a group. Tap a song for its recorded habits.",
                Modifier.padding(Gutter),style=Type.Small,color=Ink.Soft)
            val gaps=listOf(10,20,30,60,120)
            Tabs(gaps.map { "$it min" },gaps.indexOf(gap).coerceAtLeast(0)) { i -> prefs.update { it.copy(sessionBreak=gaps[i]) } }
            if(groups.isEmpty()) Notice("No detailed plays","Choose another period or enable detailed history in Storage and privacy.")
        }
        groups.forEachIndexed { i,group ->
            val songs=group.plays.map { it.track }
            item("session-$i") {
                val offset=group.first.detail.offsetMinutes?.takeIf { it in -1080..1080 }?.let { java.time.ZoneOffset.ofTotalSeconds(it*60) }
                val date=java.time.Instant.ofEpochMilli(group.first.at).atZone(offset ?: ZoneId.systemDefault())
                SectionTitle(formatter.format(date),action="Replay"){shell.player.play(songs)}
                val repeats=if(group.longestRepeat>1) " · ${group.longestRepeat} in a row" else ""
                SettingRow("${count(songs.size,"play")} · ${duration(group.duration)}$repeats","Save this session as a playlist") {
                    shell.sheet=Sheet.AddTo(songs)
                }
            }
            items(songs.size) { index ->
                val entry=group.plays[index]
                val song=entry.track
                val key="$i-$index"
                val outcome=when(entry.detail.outcome) {
                    "skip" -> "Skipped"
                    "repeat" -> "Repeated"
                    "auto","ended" -> "Reached end"
                    else -> "Played"
                }
                TrackRow(song,detail="${song.artist} · $outcome · ${duration(entry.ms)}",onMore={shell.sheet=Sheet.TrackMenu(song)}) {
                    selected=if(selected==key) null else key
                }
                if(selected==key) CardBody {
                    val rows=byTrack.getValue(song.id)
                    val passage=mostPlayedPassage(rows)
                    PairLine("Detailed plays in this view",rows.size.toString())
                    PairLine("Skips",rows.count { it.detail.outcome=="skip" }.toString())
                    PairLine("Reached end",rows.count { it.detail.outcome in listOf("auto","ended","repeat") }.toString())
                    PairLine("Total time",duration(rows.sumOf { it.ms }))
                    PairLine("Rewound",duration(rows.sumOf { it.detail.backwardMs }))
                    PairLine("Pauses / seeks","${rows.sumOf { it.detail.pauses }} / ${rows.sumOf { it.detail.seeks }}")
                    if(passage!=null) PairLine("Most heard section ≈","${clock(passage.start)} – ${clock(passage.end)}")
                    Action("Play song",Modifier.fillMaxWidth()){shell.player.play(listOf(song))}
                }
            }
        }
    }
}

@Composable
private fun MonthTrends(hours:ListeningHours) {
    val trend=hours.trend
    val formatter=remember { java.time.format.DateTimeFormatter.ofPattern("MMM yyyy") }
    var page by remember(hours) { mutableIntStateOf(0) }
    val last=trend.lastKey().minusMonths(page*6L)
    val first=maxOf(last.minusMonths(5),trend.firstKey())
    val peak=remember(hours){trend.values.maxOf { it.duration }.coerceAtLeast(1)}
    SectionTitle("Monthly trends")
    CardBody {
        Text("Within your selected dates · First listens count newly heard songs.",style=Type.Small,color=Ink.Soft)
        var month=last
        while(month>=first) {
            val row=trend[month] ?: MonthSummary()
            Spacer(Modifier.height(12.dp))
            PairLine(month.format(formatter),duration(row.duration))
            Box(Modifier.fillMaxWidth().height(5.dp).background(Ink.Soft.copy(alpha=.12f))) {
                Box(Modifier.fillMaxWidth(row.duration.toFloat()/peak).fillMaxHeight().background(Ink.Needle))
            }
            Text("${count(row.plays,"play")} · ${count(row.activeDays,"active day")} · ${row.discoveries} new",style=Type.Small,color=Ink.Soft)
            month=month.minusMonths(1)
        }
        if(first>trend.firstKey() || page>0) Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Action("Earlier",primary=false,enabled=first>trend.firstKey()){page++}
            Action("Later",primary=false,enabled=page>0){page--}
        }
    }
}
