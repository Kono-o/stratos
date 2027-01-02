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
import app.stratos.cloud.SharedSong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun RoomsScreen(padding: PaddingValues) {
    val shell = LocalShell.current
    val prefs = shell.graph.prefs
    val account = prefs.session.watch(prefs.session.value)
    val offline = prefs.settings.watch(prefs.settings.value).offlineMode
    val hidden = prefs.privacy.session.watch(prefs.privacy.session.value).active
    if (account == null || offline || hidden) {
        Box(Modifier.padding(padding)) { Notice("Listening rooms unavailable", "Sign in, reconnect and turn off incognito to share music.") }
        return
    }
    key(account.handle) { Rooms(padding) }
}

@Composable
private fun Rooms(padding: PaddingValues) {
    val shell = LocalShell.current
    val cloud = shell.cloud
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
                if(active.kind in listOf("playlist","party") && (active.mine || active.accepted)) {
                    SectionTitle("People")
                    if(active.mine && active.members.size<24) {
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
                    if(active.compatibility>=0) Text("${active.compatibility}% shared songs",Modifier.padding(Gutter),style=Type.Section)
                    if(active.scores.size>1) Text("Recent matches · "+active.scores.joinToString(" → "){"$it%"},Modifier.padding(horizontal=Gutter),style=Type.Small)
                    if(active.sharedArtists.isNotEmpty()) Text("Artists in common · "+active.sharedArtists.joinToString(),Modifier.padding(Gutter),style=Type.Body)
                    SettingRow("Share my queue","Replace my picks with the first 50 distinct YouTube Music songs"){
                        val picks=queue.mapNotNull(SharedSong::from).distinctBy{it.id}.take(50)
                        if(picks.isEmpty()) shell.graph.say("Queue music first") else edit("picks",songs=picks)
                    }
                } else if(active.kind!="blend" && editable && (active.mine || active.accepted)) {
                    val song=now.track?.let(SharedSong::from)
                    if(song!=null) SettingRow("Add current song",song.title){edit("append",songs=listOf(song))}
                    SettingRow("Add my queue","Up to 50 distinct YouTube Music songs"){
                        val picks=queue.mapNotNull(SharedSong::from).distinctBy{it.id}.take(50)
                        if(picks.isEmpty()) shell.graph.say("Queue music first") else edit("append",songs=picks)
                    }
                    if(active.mine && active.undo) SettingRow("Undo last queue edit"){edit("undo")}
                }
                if(tracks.isNotEmpty()) {
                    SettingRow("Save a copy",count(tracks.size,"song")){shell.act("Playlist saved"){shell.library.createPlaylist(active.name,tracks)}}
                    if(active.live && active.mine) Text("Tap a song to start it on joined devices.",Modifier.padding(Gutter),style=Type.Small)
                }
            }
            itemsIndexed(tracks,key={_,t->t.id}) { i,t ->
                var menu by remember { mutableStateOf(false) }
                TrackRow(t,number=i+1,playing=active.current==t.id && active.playing,onMore={menu=!menu}){
                    if(active.live && active.mine && active.accepted) edit("play",t.id) else shell.player.play(tracks,i)
                }
                if(menu) {
                    if(active.kind=="party") SettingRow("Toggle vote","${active.votes[t.id] ?: 0} votes"){edit("vote",t.id)}
                    if(editable && active.kind!="blend") {
                        if(i>0) SettingRow("Move up"){edit("up",t.id)}
                        SettingRow("Remove song"){edit("remove",t.id)}
                    }
                    SettingRow("Play on this phone"){shell.player.play(tracks,i)}
                }
            }
            item {
                if(active.history.isNotEmpty()) {
                    SectionTitle("Recent changes")
                    Text(active.history.take(6).joinToString("\n"),Modifier.padding(Gutter),style=Type.Small)
                }
                SettingRow(if(leaving)"Leave room" else "Close room",if(leaving)"Your contributions stay in the room" else "Delete this room for everyone"){confirm=true}
            }
        }
    }
}
