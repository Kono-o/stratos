package app.stratos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stratos.R
import app.stratos.cloud.Room
import app.stratos.cloud.mergeDraft
import app.stratos.cloud.SharedSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun RoomsScreen(padding: PaddingValues, first: String = "") {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val account = prefs.session.watch(prefs.session.value)
    val offline = prefs.settings.watch(prefs.settings.value).offlineMode
    val hidden = prefs.privacy.session.watch(prefs.privacy.session.value).active
    if (account == null || offline || hidden) {
        Box(Modifier.padding(padding)) { Notice("Listening rooms unavailable", "Sign in, reconnect and turn off incognito to share music.") }
        return
    }
    key(account.handle) { Rooms(padding, first) }
}

@Composable
private fun Rooms(padding: PaddingValues, first: String) {
    val shell = LocalShell.current
    val cloud = shell.cloud
    val prefs=shell.graph.prefs
    val token=prefs.session.value?.token ?: return
    val scope = rememberCoroutineScope()
    var rooms by remember { mutableStateOf<List<Room>>(emptyList()) }
    var room by remember { mutableStateOf<Room?>(null) }
    val active = room
    var refresh by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var invite by remember(active?.id) { mutableStateOf("") }
    val leaving=active!=null && !active.mine && active.kind in listOf("party","playlist")
    var confirm by remember { mutableStateOf(false) }
    val joined = shell.player.joinedRoom.watch(shell.player.joinedRoom.value)
    val join = joined!=null && joined.id==active?.id
    var waiting by remember { mutableStateOf<app.stratos.cloud.Handoff?>(null) }
    var name by remember { mutableStateOf("") }
    var guest by remember { mutableStateOf("") }
    var kind by remember { mutableIntStateOf(0) }
    val kinds = listOf("playlist","party","blend","device")
    val queue = shell.player.queue.watch(shell.player.queue.value)
    val now = shell.player.now.watch(shell.player.now.value)
    fun back() {
        if (busy) return
        if (room == null) shell.nav.popBackStack() else { room = null; refresh++ }
    }
    BackHandler { back() }
    fun change(block: suspend () -> Room?) {
        if (busy) return
        busy=true
        scope.launch {
            try { room=block(); error=null; refresh++ }
            catch (e:CancellationException) { throw e }
            catch (e:Exception) { error=e.message; refresh++ }
            finally { busy=false }
        }
    }
    fun edit(action:String, id:String?=null, songs:List<SharedSong>?=null, pos:Long=0, member:String?=null) {
        if (active!=null) change {
            cloud.editRoom(active,action,id,songs,pos,member).also { if(action=="close") shell.player.leaveRoom(active.id) }
        }
    }
    // Arriving by an invitation opens its room straight away.
    LaunchedEffect(Unit) { if(first.isNotEmpty() && room==null) change { cloud.room(first) } }
    LaunchedEffect(joined,join,busy) {
        if(join && joined!=null && !busy && joined.revision >= (room?.revision ?: 0)) room=joined
    }
    LaunchedEffect(active?.id,refresh,join) {
        if(join && error==null) return@LaunchedEffect
        while (true) {
            try {
                if (active==null) { rooms=cloud.rooms(); break }
                val next=cloud.room(active.id)
                if (!busy && room?.id==next.id && next.revision >= (room?.revision ?: 0)) {
                    room=next
                    error=null
                }
                if(join) break
                delay(12000)
            } catch (e:CancellationException) { throw e }
            catch (e:Exception) { error=e.message;break }
        }
    }
    if (confirm) AlertDialog(onDismissRequest={confirm=false},title={Text(if(leaving)"Leave this room?" else "Close this room?")},
        text={Text(if(leaving)"You’ll need another invitation to rejoin." else "This removes the room and its queue for everyone. Saved copies stay in your library.")},
        confirmButton={Action(if(leaving)"Leave" else "Close room"){confirm=false;edit("close")}},
        dismissButton={Action("Cancel",primary=false){confirm=false}})
    LazyColumn(Modifier.fillMaxSize(),contentPadding=padding,verticalArrangement=Arrangement.spacedBy(6.dp)) {
        item {
            Row(Modifier.padding(horizontal=Gutter),verticalAlignment=Alignment.CenterVertically) {
                IconKey(R.drawable.ic_arrow_back,"Back"){back()}
                Text(active?.name ?: "Listening rooms",Modifier.weight(1f),style=Type.Section)
                IconKey(R.drawable.ic_refresh_stats,"Refresh"){error=null; refresh++}
            }
        }
        if(joined!=null && !join) item {
            SettingRow("Stop following ${joined.name}","Listening on this device"){shell.player.leaveRoom(joined.id)}
        }
        error?.let { item { Notice("Couldn’t update room",it,action="Refresh"){error=null;refresh++} } }
        if (active==null) {
            item {
                val interrupted=rooms.find { it.id==prefs.interruptedRoom && it.live && it.accepted }
                if(joined==null && interrupted!=null) {
                    SettingRow("Rejoin ${interrupted.name}","Replace this queue and follow the current room position") {
                        change {
                            val fresh=cloud.room(interrupted.id)
                            if(prefs.session.value?.token==token && fresh.accepted) shell.player.joinRoom(fresh)
                            fresh
                        }
                    }
                    SettingRow("Dismiss rejoin suggestion"){ prefs.interruptedRoom=null; refresh++ }
                }
                SectionTitle("Move playback")
                SettingRow("Send this queue","Pause here and save the queue and position to your account. Skips local files and replaces any waiting queue.") {
                    shell.act("Queue ready on your other device") { shell.player.sendQueue() }
                }
                SettingRow("Check for a queue","Preview playback from another signed-in device") {
                    shell.act { waiting=cloud.waitingQueue() }
                }
                waiting?.let { item ->
                    val data=item.data
                    SettingRow("Replace queue with ${data.tracks.size} tracks",
                        "${data.tracks.getOrNull(data.index)?.title ?: "Your queue"} · ${clock(data.positionMs)} · "+if(data.playing)"Resume here" else "Load paused") {
                        shell.act { shell.player.receiveQueue(item); waiting=null }
                    }
                    SettingRow("Discard waiting queue"){ shell.act { cloud.claimQueue(item); waiting=null } }
                }
            }
            for (r in rooms) item(r.id) {
                SettingRow(r.name,listOfNotNull(r.kind,r.peer?.let {"@$it"},if(!r.accepted)"Invitation pending" else null).joinToString(" · ")) {
                    change { cloud.room(r.id) }
                }
            }
            item {
                SectionTitle("New room")
                Tabs(listOf("Playlist","Party","Blend","Devices"),kind){kind=it}
                Text(listOf("Build a private playlist with a friend. You can switch their editing rights off.",
                    "Host controls playback. Both of you can vote on songs.",
                    "Compare up to 50 songs each. Both queues become a shared mix after both people contribute.",
                    "Control playback on another phone signed into this account. Open this room on both phones.")[kind],
                    Modifier.padding(Gutter),style=Type.Body,color=Ink.Soft)
                Field(name,{name=it.take(60)},"Room name",Modifier.padding(horizontal=Gutter))
                if (kind!=3) Field(guest,{guest=it.trim().removePrefix("@").take(60)},"Friend’s username",Modifier.padding(Gutter))
                Action(if(kind==3)"Create device room" else "Invite friend",Modifier.padding(Gutter),
                    enabled=!busy && name.isNotBlank() && (kind==3 || guest.isNotBlank())) {
                    change { cloud.openRoom(name.trim(),kinds[kind],if(kind==3) "" else guest) }
                }
            }
        } else {
            val editable=active.mine || active.editor
            val tracks=active.tracks.map { it.track() }
            item {
                Text(if(active.kind=="device") "Your devices" else "Hosted by @${active.owner}",Modifier.padding(horizontal=Gutter),style=Type.Body)
                if (!active.accepted && !active.mine) SettingRow("Accept invitation","Join @${active.owner} in this ${active.kind}"){edit("accept")}
                if (!active.accepted && active.mine) Text("Waiting for your friend to join",Modifier.padding(Gutter),style=Type.Small)
                if (active.accepted && active.live) {
                    SettingRow("Play here","Replace your queue and follow in the background. Stops after five minutes idle.",join){
                        if(join) shell.player.leaveRoom(active.id) else shell.player.joinRoom(active)
                    }
                    if(active.canAcceptHost) {
                        SettingRow("Accept host role","Take over playback and manage invitations"){edit("acceptHost")}
                        SettingRow("Decline host role"){edit("cancelHost")}
                    }
                    if(active.hostOffer!=null) SettingRow("Cancel host offer","Waiting for @${active.hostOffer}"){edit("cancelHost")}
                    if (active.mine && active.current.isNotEmpty()) {
                        SettingRow(if(active.playing)"Pause everywhere" else "Resume everywhere",active.tracks.find{it.id==active.current}?.title){
                            edit(if(active.playing)"pause" else "play",active.current,pos=active.position)
                        }
                    }
                }
                if(active.kind=="playlist" && (active.mine || active.accepted)) key(active.id) {
                    SharedRules(active,busy) { rules -> change { cloud.editRoom(active,"rules",sections=rules) } }
                }
                if(active.kind in listOf("playlist","party") && (active.mine || active.accepted)) {
                    SectionTitle("People")
                    if(active.mine && active.members.size<24) {
                        SettingRow("Invite with a link","Anyone you give it to can join, until it ends",icon=R.drawable.ic_link) {
                            shell.sheet=Sheet.Share(app.stratos.cloud.Shareable.room(active.id,active.name))
                        }
                        Field(invite,{invite=it.trim().removePrefix("@").take(60)},"Invite by username",Modifier.padding(Gutter))
                        Action("Invite listener",Modifier.padding(horizontal=Gutter),enabled=invite.isNotBlank() && !busy) {
                            edit("invite",member=invite)
                            invite=""
                        }
                    }
                    active.members.forEach { member ->
                        val label=if(member.accepted) "Can edit" else "Invitation pending · Can edit"
                        if(active.mine) {
                            SettingRow("@${member.handle}",label,member.editor) {
                                edit(if(member.editor)"listener" else "editor",member=member.handle)
                            }
                            if(active.kind=="party" && member.accepted && active.hostOffer==null)
                                SettingRow("Offer host role to @${member.handle}","You’ll stay as an editor if they accept") {
                                    edit("offerHost",member=member.handle)
                                }
                            SettingRow(if(member.accepted)"Remove @${member.handle}" else "Cancel invitation for @${member.handle}") {
                                edit("revoke",member=member.handle)
                            }
                        } else Text("@${member.handle} · "+if(member.editor)"Editor" else "Listener",Modifier.padding(Gutter),style=Type.Small)
                    }
                }
                if (active.kind=="blend" && active.accepted) {
                    key(active.id) {
                        CompareTaste(active,busy) { profile ->
                            change { cloud.editRoom(active,if(profile==null)"forgetTaste" else "taste",profile=profile) }
                        }
                    }
                    if(active.compatibility>=0) Text("${active.compatibility}% shared songs",Modifier.padding(Gutter),style=Type.Section)
                    if(active.scores.size>1) Text("Recent matches · "+active.scores.joinToString(" → "){"$it%"},Modifier.padding(horizontal=Gutter),style=Type.Small)
                    if(active.sharedArtists.isNotEmpty()) Text("Artists in common · "+active.sharedArtists.joinToString(),Modifier.padding(Gutter),style=Type.Body)
                    if(active.sharedGenres.isNotEmpty()) Text("Genres in common · "+active.sharedGenres.joinToString(),Modifier.padding(Gutter),style=Type.Body)
                    if(active.sharedDecades.isNotEmpty()) Text("Eras in common · "+active.sharedDecades.joinToString { "${it}s" },Modifier.padding(Gutter),style=Type.Body)
                    SettingRow("Share my queue","Replace my picks with 50 distinct YouTube Music songs, including genre and release decade when available"){
                        val picks=queue.mapNotNull { t -> SharedSong.from(t)?.copy(genre=(t.genre ?: t.genres.firstOrNull())?.take(100),
                            decade=t.releaseYear?.takeIf { it in 1000..2099 }?.let { (it/10)*10 }) }.distinctBy{it.id}.take(50)
                        if(picks.isEmpty()) shell.graph.say("Queue music first") else edit("picks",songs=picks)
                    }
                } else if(active.kind!="blend" && editable && (active.mine || active.accepted)) {
                    val song=now.track?.let(SharedSong::from)
                    if(song!=null) SettingRow("Add current song",song.title){edit("append",songs=listOf(song))}
                    SettingRow("Add my queue","Up to 50 distinct YouTube Music songs"){
                        val picks=queue.mapNotNull(SharedSong::from).distinctBy{it.id}.take(50)
                        if(picks.isEmpty()) shell.graph.say("Queue music first") else edit("append",songs=picks)
                    }
                    if(active.kind=="playlist") key(active.id) {
                        PublishDraft(active,busy) { id,local,songs ->
                            change {
                                val updated=cloud.editRoom(active,"replace",songs=songs)
                                if(updated!=null && prefs.session.value?.token==token) {
                                    prefs.saveDraft(id,active.id,local,token)
                                    shell.library.editPlaylist(id) { it }
                                }
                                updated
                            }
                        }
                    }
                    if(active.mine && active.undo) SettingRow("Undo last queue edit"){edit("undo")}
                }
                if(tracks.isNotEmpty()) {
                    SettingRow("Save a copy",if(active.kind=="playlist") "Edit in Library offline, then publish when connected" else count(tracks.size,"song")){shell.act("Playlist saved"){
                            val id=shell.library.createPlaylist(active.name,tracks)
                            if(active.kind=="playlist" && prefs.session.value?.token==token) {
                                prefs.saveDraft(id,active.id,tracks.map { it.id },token)
                                shell.library.editPlaylist(id) { it }
                            }
                        }}
                    if(active.live && active.mine) Text("Tap a song to start it on joined devices.",Modifier.padding(Gutter),style=Type.Small)
                }
            }
            itemsIndexed(tracks,key={_,t->t.id}) { i,t ->
                var menu by remember { mutableStateOf(false) }
                val linked=t.id in active.links
                val follows=tracks.getOrNull(i-1)?.id in active.links
                if(follows) Text("↳ Linked to previous song",Modifier.padding(horizontal=Gutter),style=Type.Small)
                TrackRow(t,number=i+1,playing=active.current==t.id && active.playing,onMore={menu=!menu}){
                    if(active.live && active.mine && active.accepted) edit("play",t.id) else shell.player.play(tracks,i)
                }
                if(menu) {
                    if(active.kind=="party") SettingRow("Toggle vote","${active.votes[t.id] ?: 0} votes"){edit("vote",t.id)}
                    if(editable && active.kind!="blend") {
                        if(i<tracks.lastIndex) SettingRow(if(linked)"Unlink next song" else "Link to next song",tracks[i+1].title){
                            edit(if(linked)"unlink" else "link",t.id)
                        }
                        if(i>0 && !follows) SettingRow(if(linked)"Move group up" else "Move up"){edit("up",t.id)}
                        if(!follows) SettingRow(if(linked)"Remove linked group" else "Remove song"){edit("remove",t.id)}
                    }
                    SettingRow("Play on this phone"){shell.player.play(tracks,i)}
                }
            }
            item {
                if(active.history.isNotEmpty()) {
                    SectionTitle("Recent changes")
                    var expanded by remember(active.id) { mutableStateOf(false) }
                    Text(active.history.take(if(expanded)20 else 6).joinToString("\n"),Modifier.padding(Gutter),style=Type.Small)
                    if(active.history.size>6) SettingRow(if(expanded)"Show less" else "Show all recent changes"){expanded=!expanded}
                }
                SettingRow(if(leaving)"Leave room" else "Close room",if(leaving)"Your contributions stay in the room" else "Delete this room for everyone"){confirm=true}
            }
        }
    }
}

@Composable
private fun PublishDraft(room:Room,busy:Boolean,publish:(String,List<String>,List<SharedSong>)->Unit) {
    val library=LocalShell.current.library
    var picking by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    SettingRow("Publish a playlist","Merge a saved copy or replace the list from your library") {
        picking=true
    }
    if(!picking) return
    val choices=library.keep("playlists"){library.playlists}.watch(null).orEmpty()
    val choice=choices.find { it.id==selected }
    if(choice==null) {
        AlertDialog(onDismissRequest={picking=false},title={Text("Choose a playlist")},text={
            LazyColumn(Modifier.heightIn(max=360.dp)) {
                if(choices.isEmpty()) item { Text("Save a copy in your library first.") }
                itemsIndexed(choices,key={_,p->p.id}) { _,p ->
                    SettingRow(p.name,count(p.count,"song")) { selected=p.id }
                }
            }
        },confirmButton={Action("Cancel"){picking=false}})
        return
    }
    key(choice.id) {
        val revision=remember { room.revision }
        val entries=library.keep("entries ${choice.id}"){library.playlistEntries(choice.id)}.watch(null)
        val songs=remember(entries){entries.orEmpty().mapNotNull { SharedSong.from(it.track) }.distinctBy { it.id }}
        val prefs=LocalShell.current.graph.prefs
        val draft=remember { prefs.draft(choice.id)?.takeIf { it.room==room.id } }
        val preview=remember(songs,room.revision) {
            if(draft!=null && songs.size<=200) mergeDraft(draft.base,songs,room.tracks,room.links) else null
        }
        val result=preview?.songs ?: songs
        val ids=result.map { it.id }.toSet()
        val old=room.tracks.map { it.id }.toSet()
        val changed=revision!=room.revision
        val cancel={ selected=null; picking=false }
        AlertDialog(onDismissRequest=cancel,title={Text(if(draft==null)"Replace ${room.name}?" else "Merge into ${room.name}?")},text={
            Text(when {
                changed -> "The shared playlist changed. Reopen the preview to review the latest version."
                entries==null -> "Loading playlist…"
                songs.isEmpty() -> "Choose a playlist with YouTube Music songs."
                songs.size>200 -> "This playlist exceeds the shared limit of 200 songs."
                preview?.conflict!=null -> preview.conflict
                result.map { it.id }==room.tracks.map { it.id } -> "No changes to publish."
                draft!=null -> "Apply your edits from ${choice.name} alongside the room’s edits. ${result.size} songs after merging, ${(ids-old).size} added and ${(old-ids).size} removed. ${entries.size-songs.size} repeats or unsupported entries skipped. Your library copy stays separate."
                else -> "Replace all shared edits with ${songs.size} songs from ${choice.name} in library order. ${(ids-old).size} added, ${(old-ids).size} removed. ${entries.size-songs.size} repeats or unsupported entries skipped. Smart rules stay private. Only the owner can undo the last edit."
            })
        },confirmButton={Action(if(draft==null)"Replace" else "Merge",enabled=!changed && !busy && songs.size in 1..200 && preview?.conflict==null && result.map { it.id }!=room.tracks.map { it.id }){
            cancel()
            publish(choice.id,songs.map { it.id },result)
        }},dismissButton={Action("Cancel",primary=false){cancel()}})
    }
}
