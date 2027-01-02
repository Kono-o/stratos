package app.stratos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.stratos.data.SmartOrder
import app.stratos.data.HistoryPreset
import app.stratos.data.evidence
import app.stratos.data.SmartRule
import app.stratos.data.Condition
import app.stratos.data.ConditionGroup
import app.stratos.data.MatchField
import app.stratos.data.Track
import app.stratos.data.smartSections
import app.stratos.data.MAX_SECTIONS
import app.stratos.data.PlaylistRow
import app.stratos.R
import androidx.compose.ui.draw.rotate
import app.stratos.data.playlistIds
import kotlinx.coroutines.delay

@Composable
fun SmartPlaylist(id: String) {
    val shell = LocalShell.current
    val playlist = shell.library.keep("playlist $id") { shell.library.dao.playlist(id) }.watch(null) ?: return
    val sections = remember(playlist.rule) { playlist.rule.smartSections() }
    var edit by remember(id, playlist.rule) { mutableIntStateOf(if (sections.isEmpty()) 0 else -1) }
    if (edit >= 0) {
        key(edit, playlist.rule) { EditSection(playlist, sections, edit) { edit = -1 } }
        return
    }
    val entries = shell.library.keep("entries $id") { shell.library.playlistEntries(id) }.watch(null)
    val counts = remember(entries) { entries?.filter { it.sourceId == id && it.automatic }?.groupingBy { it.section }?.eachCount() }
    fun update(next: List<SmartRule>) {
        shell.act { shell.library.setSections(id, playlist.rule, next) }
    }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(8.dp)) {
        Text("Smart sections", style = Type.Section)
        Text("Direct songs play first. Each section fills from the songs left by earlier sections. Linked playlists follow.", style = Type.Small, color = Ink.Soft)
    }
    sections.forEachIndexed { i, rule ->
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                val status = if (!rule.enabled) "Paused" else counts?.let { count(it[i] ?: 0, "song") } ?: "Checking…"
                SettingRow(rule.name.ifBlank { "Section ${i + 1}" }, "$status · ${rule.description}") { edit = i }
            }
            if (i > 0) IconButton(R.drawable.ic_keyboard_arrow_down, "Move section ${i + 1} up", Modifier.rotate(180f)) {
                update(sections.toMutableList().apply { add(i - 1, removeAt(i)) })
            }
            IconButton(if (rule.enabled) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                if (rule.enabled) "Pause section ${i + 1}" else "Resume section ${i + 1}", Modifier.padding(end = Gutter)) {
                update(sections.toMutableList().apply { set(i, rule.copy(enabled = !rule.enabled)) })
            }
        }
    }
    if (sections.size < MAX_SECTIONS) SettingRow("Add section", "Choose filters and a separate limit", icon = R.drawable.ic_add) {
        edit = sections.size
    }
}

@Composable
private fun EditSection(playlist: PlaylistRow, sections: List<SmartRule>, index: Int, back: () -> Unit) {
    val id = playlist.id
    val shell = LocalShell.current
    val existing = sections.getOrNull(index)
    var draft by remember(existing) { mutableStateOf(existing ?: SmartRule()) }
    var from by remember(existing) { mutableStateOf(existing?.fromYear?.toString().orEmpty()) }
    var to by remember(existing) { mutableStateOf(existing?.toYear?.toString().orEmpty()) }
    var limit by remember(existing) { mutableStateOf(draft.limit.toString()) }
    var advanced by remember(existing) { mutableStateOf(draft.mood.isNotBlank() || draft.minBpm != null ||
        draft.maxBpm != null || draft.minPlays != null || draft.maxPlays != null || draft.minutes != null) }
    var history by remember(existing) { mutableStateOf(draft.needsDates) }
    val prefs = shell.graph.prefs
    val detailed = prefs.settings.watch(prefs.settings.value).detailedHistory
    val rule = draft.copy(fromYear = from.toIntOrNull(), toYear = to.toIntOrNull(), limit = limit.toIntOrNull() ?: 0)
    val valid = rule.valid && listOf(from, to).all { it.isEmpty() || it.toIntOrNull() in 1500..2099 }
    val preview by produceState<List<Track>?>(null, id, rule, valid, playlist.excluded) {
        value = null
        if (valid) {
            delay(220)
            shell.library.preview(id, sections.take(index), rule, playlist.excluded.playlistIds().toSet()).collect { value = it }
        }
    }
    val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)
    fun save(value: SmartRule?) {
        val next = sections.toMutableList()
        when {
            value == null -> next.removeAt(index)
            existing == null -> next.add(value)
            else -> next[index] = value
        }
        shell.act(if (value == null) "Removed section" else "Section saved") {
            shell.library.setSections(id, playlist.rule, next)
            if (shell.sheet == Sheet.SmartPlaylist(id)) shell.sheet = null
        }
    }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
        if (sections.isNotEmpty()) Action("Back to sections", primary = false) { back() }
        Text("Smart section ${index + 1}", style = Type.Section)
        Field(draft.name, { draft = draft.copy(name = it.take(60)) }, "Section name (optional)")
        Text("Preview excludes direct songs and earlier sections. Paused sections show what would match if resumed.", style = Type.Small, color = Ink.Soft)
        Text(if (valid) preview?.let { count(it.size, "match", "matches") + if (draft.minutes == null) "" else " · ${clock(it.sumOf { t -> t.durationMs })}" } ?: "Checking library…"
            else when {
                rule.playedWithinDays != null && rule.maxPlays == 0 -> "Unplayed songs cannot have a recent play."
                rule.playedWithinDays != null && rule.playedWithinDays <= (rule.restDays ?: 0) -> "Played within must be longer than the rest period."
                rule.needsDates && listOfNotNull(rule.playedWithinDays, rule.restDays, rule.skipRestDays).any { it !in 1..3650 } -> "Choose between 1 and 3,650 days."
                rule.groups.any { !it.valid } -> "Enter a value for each condition or remove the empty condition."
                else -> "Check year, tempo and play ranges, song limit and minutes."
            }, style = Type.Body, color = if (valid) Ink.Text else Ink.Needle)
        Field(draft.artist, { draft = draft.copy(artist = it.take(100)) }, "Artist contains")
        Field(draft.album, { draft = draft.copy(album = it.take(100)) }, "Album contains")
        Field(draft.genre, { draft = draft.copy(genre = it.take(100)) }, "Genre contains")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(from, { from = it.filter(Char::isDigit).take(4) }, "From year", Modifier.weight(1f), keyboard = numbers)
            Field(to, { to = it.filter(Char::isDigit).take(4) }, "To year", Modifier.weight(1f), keyboard = numbers)
        }
    }
    if(draft.groups.size>1) Tabs(listOf("All groups","Any group"),if(draft.anyGroup) 1 else 0) {
        draft=draft.copy(anyGroup=it==1)
    }
    draft.groups.forEachIndexed { index,group ->
        fun update(items:List<Condition>,any:Boolean=group.any) {
            val groups=draft.groups.toMutableList()
            if(items.isEmpty()) groups.removeAt(index) else groups[index]=ConditionGroup(items,any)
            draft=draft.copy(groups=groups)
        }
        SectionTitle("Group ${index+1}",action="Remove"){update(emptyList())}
        Tabs(listOf("All conditions","Any condition"),if(group.any) 1 else 0){ update(group.conditions,it==1) }
        group.conditions.forEachIndexed { i,condition ->
            fun change(value:Condition) = update(group.conditions.toMutableList().apply { set(i,value) })
            Tabs(MatchField.entries.map { it.label },condition.field.ordinal) { change(condition.copy(field=MatchField.entries[it])) }
            Field(condition.text,{change(condition.copy(text=it.take(100)))},condition.field.label+if(condition.exclude)" excludes" else " contains")
            SettingRow("Exclude matches",null,condition.exclude) { change(condition.copy(exclude=!condition.exclude)) }
            SettingRow("Remove condition"){update(group.conditions.filterIndexed { j,_ -> j!=i })}
        }
        if(group.conditions.size<8) SettingRow("Add condition to group ${index+1}") { update(group.conditions+Condition()) }
    }
    if(draft.groups.size<6) SettingRow("Add condition group","Combine alternatives and exclusions with the filters above") {
        draft=draft.copy(groups=draft.groups+ConditionGroup(listOf(Condition())))
    }
    SettingRow("Listening history", if (draft.needsDates) draft.description else "Quick rules, recent plays and skips",
        icon = app.stratos.R.drawable.ic_history) { history = !history }
    if (history) {
        Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(8.dp)) {
            Text("Quick rules replace play counts, date filters and sorting. Other filters stay as set.", style = Type.Small, color = Ink.Soft)
            HistoryPreset.entries.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { preset ->
                        Action(preset.label, Modifier.weight(1f), primary = false) { draft = preset.applyTo(draft) }
                    }
                }
            }
            Text(draft.description, style = Type.Small, color = Ink.Soft)
            Text("Played within · days", style = Type.Body)
            Field(draft.playedWithinDays?.toString().orEmpty(), { draft = draft.copy(playedWithinDays = it.filter(Char::isDigit).take(4).toIntOrNull()) },
                "Any date", keyboard = numbers)
            Text("Rest after playing · days", style = Type.Body)
            Field(draft.restDays?.toString().orEmpty(), { draft = draft.copy(restDays = it.filter(Char::isDigit).take(4).toIntOrNull()) },
                "No rest period", keyboard = numbers)
            Text("Rest after skipping · days", style = Type.Body)
            Field(draft.skipRestDays?.toString().orEmpty(), { draft = draft.copy(skipRestDays = it.filter(Char::isDigit).take(4).toIntOrNull()) },
                "Ignore skips", keyboard = numbers)
            Text("Today counts as day one. A play of at least 10 seconds after a skip ends the skip rest. Only recorded history on this device is used.",
                style = Type.Small, color = Ink.Soft)
            if (!detailed && draft.skipRestDays != null) Text("Detailed history is off. Only previously recorded skips count.",
                style = Type.Small, color = Ink.Needle)
        }
    }
    SettingRow("Advanced filters", "Mood, tempo, play count and time budget", icon = app.stratos.R.drawable.ic_tune) { advanced = !advanced }
    if (advanced) Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
        Field(draft.mood, { draft = draft.copy(mood = it.take(100)) }, "Mood or tag contains")
        Text("Tempo · 1–500 BPM", style = Type.Small, color = Ink.Soft)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(draft.minBpm?.toString().orEmpty(), { draft = draft.copy(minBpm = it.filter(Char::isDigit).take(3).toIntOrNull()) },
                "Min BPM", Modifier.weight(1f), keyboard = numbers)
            Field(draft.maxBpm?.toString().orEmpty(), { draft = draft.copy(maxBpm = it.filter(Char::isDigit).take(3).toIntOrNull()) },
                "Max BPM", Modifier.weight(1f), keyboard = numbers)
        }
        Text("Plays on this device", style = Type.Small, color = Ink.Soft)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(draft.minPlays?.toString().orEmpty(), { draft = draft.copy(minPlays = it.filter(Char::isDigit).take(6).toIntOrNull()) },
                "Min plays", Modifier.weight(1f), keyboard = numbers)
            Field(draft.maxPlays?.toString().orEmpty(), { draft = draft.copy(maxPlays = it.filter(Char::isDigit).take(6).toIntOrNull()) },
                "Max plays", Modifier.weight(1f), keyboard = numbers)
        }
        Text("Time budget · minutes", style = Type.Small, color = Ink.Soft)
        Field(draft.minutes?.toString().orEmpty(), { draft = draft.copy(minutes = it.filter(Char::isDigit).take(4).toIntOrNull()) },
            "Time budget in minutes (1–1440)", keyboard = numbers)
        Text("Set max plays to 0 for unplayed songs. A time budget skips songs with unknown lengths and applies only to smart matches.",
            style = Type.Small, color = Ink.Soft)
    }
    SettingRow("Liked only", on = draft.liked) { draft = draft.copy(liked = !draft.liked) }
    SettingRow("Available offline", "Saved on this device", draft.offline) { draft = draft.copy(offline = !draft.offline) }
    SettingRow("Imported files only", on = draft.imported) { draft = draft.copy(imported = !draft.imported) }
    Text("Sort matches by", Modifier.padding(horizontal = Gutter), style = Type.Body)
    if (draft.order == SmartOrder.DAILY) Text("Rotates each day, favoring likes and less-played songs.", Modifier.padding(horizontal = Gutter), style = Type.Small)
    Tabs(SmartOrder.entries.map { it.label }, draft.order.ordinal) { draft = draft.copy(order = SmartOrder.entries[it]) }
    Column(Modifier.padding(horizontal = Gutter), Arrangement.spacedBy(10.dp)) {
        Field(limit, { limit = it.filter(Char::isDigit).take(3) }, "Song limit (1–500)", keyboard = numbers)
        if (valid) preview?.let { songs ->
            if (songs.isEmpty()) Text("No matches yet. New songs can match later.", style = Type.Small, color = Ink.Soft)
            songs.take(4).forEach { Text("${it.title} · ${it.artist}", style = Type.Small, maxLines = 1) }
            if (songs.size > 4) Text("+${songs.size - 4} more", style = Type.Small, color = Ink.Soft)
        }
        Action("Save rule", Modifier.fillMaxWidth(), enabled = valid && !playlist.isPublic) {
            save(rule.copy(name = rule.name.trim(), artist = rule.artist.trim(), album = rule.album.trim(), genre = rule.genre.trim(), mood = rule.mood.trim()))
        }
        var confirm by remember { mutableStateOf(false) }
        if (existing != null) Action(if (confirm) "Tap again to remove" else "Remove section", Modifier.fillMaxWidth(), primary = false) {
            if (confirm) save(null) else confirm = true
        }
    }
}

@Composable
fun MatchExplanation(parent: String, song: String) {
    val shell = LocalShell.current
    val library = shell.library
    var show by remember(parent, song) { mutableStateOf(false) }
    SettingRow("Why this song?", icon = app.stratos.R.drawable.ic_info) { show = !show }
    if (!show) return
    val entries = library.keep("entries $parent") { library.playlistEntries(parent) }.watch(null)
    val entry = remember(entries, song) { entries?.firstOrNull { it.track.id == song } }
    Column(Modifier.padding(horizontal = Gutter, vertical = 8.dp), Arrangement.spacedBy(6.dp)) {
        when {
            entries == null -> Text("Checking playlist…", style = Type.Small)
            entry == null -> Text("This song is no longer in the playlist.", style = Type.Small)
            else -> key(entry.sourceId, song) {
                val source = entry.sourceId
                Text(if (entry.automatic) "Smart rule in ${entry.sourceName}" else "Added directly to ${entry.sourceName}",
                    style = Type.Body)
                if (entry.automatic) {
                    val rule = entry.rule
                    entry.sectionLabel?.let { Text(it, style = Type.Body) }
                    if (rule != null) {
                        val history = if (rule.needsHistory) library.dao.ruleHistory(song).watch(null) else null
                        Text("${rule.description} · Sorted by ${rule.order.label.lowercase()}", style = Type.Small, color = Ink.Soft)
                        rule.evidence(entry.track, history).forEach { Text(it, style = Type.Small) }
                    }
                }
                if (source != parent) Action("Open source playlist", primary = false) {
                    shell.sheet = null
                    shell.go(PlaylistRoute(source))
                }
            }
        }
    }
}
