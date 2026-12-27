package app.stratos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.media3.common.Player
import app.stratos.R
import app.stratos.source.Lrc

/** The one block of red in the app: a strip that carries whatever is playing. */
@Composable
fun MiniPlayer() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val position = shell.player.position.watch(0L)
    val track = now.track ?: return
    Column(Modifier.fillMaxWidth().background(Ink.Signal).clickable(onClickLabel = "Open player") { shell.panel = Panel.None; shell.playerOpen = true }) {
        Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
            Art(track.art, Modifier.size(60.dp))
            Column(Modifier.weight(1f).padding(start = 14.dp, end = 4.dp)) {
                Text(track.title, color = Ink.Black, style = Type.Button, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, Modifier.padding(top = 1.dp), Ink.Black, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (now.playing) "Pause" else "Play", tint = Ink.Black, size = 28.dp) { shell.player.toggle() }
            IconButton(R.drawable.ic_skip_next, "Next", tint = Ink.Black, size = 26.dp) { shell.player.next() }
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(Ink.Black.copy(alpha = .22f))) {
            Box(Modifier.fillMaxWidth(if (now.durationMs > 0) (position.toFloat() / now.durationMs).coerceIn(0f, 1f) else 0f).height(3.dp).background(Ink.Black))
        }
    }
}

@Composable
fun PlayerScreen() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    BackHandler { if (shell.panel != Panel.None) shell.panel = Panel.None else shell.playerOpen = false }
    if (now.track == null) { LaunchedEffect(Unit) { shell.playerOpen = false }; return }

    var drag by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier.fillMaxSize().offset { IntOffset(0, drag.toInt()) }.background(Ink.Black).windowInsetsPadding(WindowInsets.safeDrawing)
            // Nothing behind the player should react to a tap that misses a control.
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        val pull = Modifier.pointerInput(Unit) {
            detectVerticalDragGestures(
                onDragEnd = { if (drag > 140.dp.toPx()) shell.playerOpen = false; drag = 0f }, onDragCancel = { drag = 0f },
            ) { _, y -> drag = (drag + y).coerceAtLeast(0f) }
        }
        Row(Modifier.fillMaxWidth().then(pull).height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(R.drawable.ic_keyboard_arrow_down, if (shell.panel == Panel.None) "Close player" else "Back to player", size = 28.dp) {
                if (shell.panel != Panel.None) shell.panel = Panel.None else shell.playerOpen = false
            }
            Text(
                when (shell.panel) { Panel.None -> now.track.album ?: now.track.source; Panel.Lyrics -> "Lyrics"; Panel.Queue -> "Queue" },
                Modifier.weight(1f).padding(horizontal = 8.dp), if (shell.panel == Panel.None) Ink.Soft else Ink.White, style = Type.Tab, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (shell.panel == Panel.Queue) IconButton(R.drawable.ic_delete, "Clear upcoming", tint = Ink.Soft, size = 22.dp) { shell.player.clearUpcoming() }
            else IconButton(R.drawable.ic_more_vert, "More options") { shell.sheet = Sheet.TrackMenu(now.track) }
        }
        AnimatedContent(shell.panel, Modifier.weight(1f), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) }, label = "panel") { panel ->
            when (panel) {
                Panel.None -> Deck(pull)
                Panel.Lyrics -> LyricsPanel()
                Panel.Queue -> QueuePanel()
            }
        }
    }
}

@Composable
private fun Deck(pull: Modifier) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val track = now.track ?: return
    val liked = shell.library.likes.watch(emptyList()).any { it.id == track.id }
    val state = shell.library.downloads.watch(emptyList()).firstOrNull { it.trackId == track.id }?.state

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val room = maxHeight
        val art = min(maxWidth - 40.dp, room - 310.dp).coerceAtLeast(120.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(Modifier.fillMaxWidth().then(pull), Alignment.Center) { Art(track.art, Modifier.size(art)) }
            Column(Modifier.fillMaxWidth().height((room - art).coerceAtLeast(306.dp)), Arrangement.SpaceEvenly) {
                Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(track.title, Modifier.basicMarquee(iterations = Int.MAX_VALUE), style = Type.Title, maxLines = 1)
                        Text(track.artist, Modifier.then(if (track.artistId != null) Modifier.clickable { shell.go(ArtistRoute(track.artistId)) } else Modifier).padding(vertical = 4.dp), Ink.Soft, style = Type.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(if (liked) R.drawable.ic_favorite_fill else R.drawable.ic_favorite, if (liked) "Unlike" else "Like", size = 28.dp) { shell.act { shell.library.setLiked(track, !liked) } }
                }
                SeekBar()
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    IconButton(R.drawable.ic_shuffle, "Shuffle", Modifier.semantics { stateDescription = if (now.shuffle) "On" else "Off" }, if (now.shuffle) Ink.White else Ink.Faint) { shell.player.toggleShuffle() }
                    IconButton(R.drawable.ic_skip_previous, "Previous", Modifier.size(60.dp), size = 38.dp) { shell.player.previous() }
                    Box(
                        Modifier.size(76.dp).background(if (now.playing) Ink.Signal else Ink.White).clickable { shell.player.toggle() }
                            .semantics { contentDescription = if (now.playing) "Pause" else "Play"; if (now.buffering) stateDescription = "Loading" },
                        Alignment.Center,
                    ) { Glyph(if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, tint = if (now.buffering) Ink.Black.copy(alpha = .45f) else Ink.Black, size = 42.dp) }
                    IconButton(R.drawable.ic_skip_next, "Next", Modifier.size(60.dp), size = 38.dp) { shell.player.next() }
                    val repeating = now.repeat != Player.REPEAT_MODE_OFF
                    IconButton(
                        if (now.repeat == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat, "Repeat",
                        Modifier.semantics { stateDescription = when (now.repeat) { Player.REPEAT_MODE_ONE -> "One song"; Player.REPEAT_MODE_ALL -> "All"; else -> "Off" } }, if (repeating) Ink.White else Ink.Faint,
                    ) { shell.player.cycleRepeat() }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween) {
                    IconButton(R.drawable.ic_lyrics, "Lyrics", tint = Ink.Soft) { shell.panel = Panel.Lyrics }
                    IconButton(R.drawable.ic_timer, "Sleep timer", tint = if (now.sleepAt != null) Ink.White else Ink.Soft) { shell.sheet = Sheet.Sleep }
                    if (track.canSave && !track.isLocal) IconButton(if (state == "done") R.drawable.ic_download_done else R.drawable.ic_download, if (state == "done") "Saved offline" else "Save offline", tint = if (state == "done") Ink.White else Ink.Soft, enabled = state != "active") { if (state != "done") shell.save(listOf(track)) }
                    IconButton(R.drawable.ic_playlist_add, "Add to playlist", tint = Ink.Soft) { shell.sheet = Sheet.AddTo(listOf(track)) }
                    IconButton(R.drawable.ic_queue_music, "Queue", tint = Ink.Soft) { shell.panel = Panel.Queue }
                }
            }
        }
    }
}

@Composable
fun SeekBar(modifier: Modifier = Modifier) {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val position = shell.player.position.watch(0L)
    var held by remember { mutableStateOf<Float?>(null) }
    val duration = now.durationMs.coerceAtLeast(1)
    val length by rememberUpdatedState(duration)
    val at = held ?: (position.toFloat() / duration).coerceIn(0f, 1f)
    Column(modifier.fillMaxWidth().padding(horizontal = Gutter)) {
        Canvas(
            Modifier.fillMaxWidth().height(36.dp)
                .semantics {
                    contentDescription = "Seek"
                    stateDescription = "${clock(position)} of ${clock(duration)}"
                    progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f)
                    setProgress { shell.player.seek((it * duration).toLong()); true }
                }
                .pointerInput(Unit) { detectTapGestures { shell.player.seek((it.x / size.width * length).toLong()) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { held = (it.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { held?.let { h -> shell.player.seek((h * length).toLong()) }; held = null }, onDragCancel = { held = null },
                    ) { change, _ -> held = (change.position.x / size.width).coerceIn(0f, 1f) }
                },
        ) {
            val y = size.height / 2
            val x = size.width * at
            drawRect(Ink.Line, Offset(0f, y - 1.5.dp.toPx()), Size(size.width, 3.dp.toPx()))
            drawRect(Ink.Signal, Offset(0f, y - 1.5.dp.toPx()), Size(x, 3.dp.toPx()))
            val h = (if (held != null) 26.dp else 18.dp).toPx()
            drawRect(Ink.White, Offset((x - 1.5.dp.toPx()).coerceIn(0f, size.width - 3.dp.toPx()), y - h / 2), Size(3.dp.toPx(), h))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(clock((at * duration).toLong()), color = Ink.Soft, style = Type.Figure)
            Text(if (now.durationMs > 0) clock(now.durationMs) else "", color = Ink.Soft, style = Type.Figure)
        }
    }
}

@Composable
private fun LyricsPanel() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    val track = now.track ?: return
    val enabled = shell.graph.prefs.settings.watch(shell.graph.prefs.settings.value).lyrics
    if (!enabled) return Notice("Lyrics are off", "Looking up lyrics sends the song's title and artist to LRCLIB.", action = "Turn on") { shell.graph.prefs.update { it.copy(lyrics = true) } }
    val key = "lyrics:${track.id}"
    val load = load(key) { java.util.Optional.ofNullable(shell.graph.lyrics.find(track)) }
    val lyrics = load.value?.orElse(null)

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                load is Load.Busy -> Text("Finding lyrics", Modifier.padding(Gutter), Ink.Soft, style = Type.Lyric)
                load is Load.Failed -> Notice("Couldn't load lyrics", load.message, action = "Try again") { shell.reload(key) }
                lyrics == null -> Notice("No lyrics for this one", "LRCLIB is community-run, so newer and smaller releases are often missing.")
                lyrics.synced -> {
                    val position = shell.player.position.watch(0L)
                    val current = Lrc.lineAt(lyrics.lines, position + 250)
                    val list = rememberLazyListState()
                    BoxWithConstraints {
                        val centre = with(androidx.compose.ui.platform.LocalDensity.current) { (maxHeight * .32f).roundToPx() }
                        // Follow the song, but leave the list alone while someone is reading ahead.
                        LaunchedEffect(current) { if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem(current, -centre) }
                        LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(horizontal = Gutter, vertical = maxHeight * .34f)) {
                            items(lyrics.lines.size) { i ->
                                val line = lyrics.lines[i]
                                val color by animateColorAsState(if (i == current) Ink.White else Ink.White.copy(alpha = if (i < current) .26f else .42f), tween(220), label = "line")
                                Text(line.text.ifEmpty { " " }, Modifier.fillMaxWidth().clickable { shell.player.seek(line.atMs) }.padding(vertical = 9.dp), color, style = Type.Lyric)
                            }
                        }
                    }
                }
                else -> LazyColumn(contentPadding = PaddingValues(Gutter)) { item { Text(lyrics.plain.orEmpty(), style = Type.Lyric.copy(fontSize = Type.Section.fontSize, lineHeight = Type.Lead.lineHeight * 1.15f)) } }
            }
        }
        SmallDeck()
    }
}

@Composable
private fun SmallDeck() {
    val shell = LocalShell.current
    val now = shell.player.now.watch(shell.player.now.value)
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        SeekBar()
        Row(Modifier.fillMaxWidth().padding(start = Gutter, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(now.track?.title.orEmpty(), style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(now.track?.artist.orEmpty(), color = Ink.Soft, style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(R.drawable.ic_skip_previous, "Previous", size = 28.dp) { shell.player.previous() }
            IconButton(if (now.playing) R.drawable.ic_pause else R.drawable.ic_play_arrow, if (now.playing) "Pause" else "Play", size = 32.dp) { shell.player.toggle() }
            IconButton(R.drawable.ic_skip_next, "Next", size = 28.dp) { shell.player.next() }
        }
    }
}

@Composable
private fun QueuePanel() {
    val shell = LocalShell.current
    val queue = shell.player.queue.watch(shell.player.queue.value)
    val now = shell.player.now.watch(shell.player.now.value)
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), rememberLazyListState((now.index - 1).coerceAtLeast(0))) {
            // Rows are keyed by position, so a drag keeps hold of its row while songs move through it.
            items(queue.size) { i ->
                val track = queue[i]
                TrackRow(track, playing = i == now.index, trailing = {
                    IconButton(R.drawable.ic_close, "Remove ${track.title}", tint = Ink.Faint, size = 18.dp, enabled = i != now.index) { shell.player.remove(i) }
                    Box(
                        Modifier.size(44.dp, 48.dp).pointerInput(i) {
                            var from = i
                            var moved = 0f
                            val row = 64.dp.toPx()
                            detectVerticalDragGestures(onDragStart = { from = i; moved = 0f }) { change, y ->
                                change.consume()
                                moved += y
                                val step = if (moved > row / 2) 1 else if (moved < -row / 2) -1 else 0
                                if (step != 0 && from + step in shell.player.queue.value.indices) { shell.player.move(from, from + step); from += step; moved -= step * row }
                            }
                        }.semantics {
                            contentDescription = "Reorder ${track.title}"
                            customActions = listOf(
                                androidx.compose.ui.semantics.CustomAccessibilityAction("Move up") { shell.player.move(i, i - 1); true },
                                androidx.compose.ui.semantics.CustomAccessibilityAction("Move down") { shell.player.move(i, i + 1); true },
                            )
                        },
                        Alignment.Center,
                    ) { Glyph(R.drawable.ic_drag_indicator, tint = Ink.Soft, size = 22.dp) }
                }) { shell.player.jump(i) }
            }
        }
        SmallDeck()
    }
}
