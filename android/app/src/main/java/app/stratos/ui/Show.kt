package app.stratos.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import app.stratos.source.YouTube

@Composable
fun ShowScreen(route:ShowRoute,padding:PaddingValues){
    val shell=LocalShell.current
    val prefs=shell.graph.prefs
    val settings=prefs.settings.watch(prefs.settings.value)
    val id=route.id
    val key="show:$id"
    val followed=id in settings.shows
    val downloaded=shell.library.keep("downloaded tracks"){shell.library.downloadedTracks}.watch(null).orEmpty()
    val saved=shell.library.keep("downloads"){shell.library.downloads}.watch(null).orEmpty().filter { it.state=="done" }.map { it.trackId }.toSet()
    val listing=if(settings.offlineMode) Load.Ready(downloaded.filter { it.showId==id && it.id in saved })
        else load(key,600000){ YouTube.show(id,route.name) }
    val playing=shell.player.now.watch(shell.player.now.value).track
    Page(route.name,padding) {
        title(route.name)
        item {
            SettingRow("Follow show","Keep this podcast on Home",followed) {
                prefs.update { s -> if(followed) s.copy(shows=s.shows-id,autoShows=s.autoShows-id,cleanShows=s.cleanShows-id)
                    else s.copy(shows=s.shows+(id to route.name)) }
                shell.graph.downloads.schedulePins()
            }
            if(followed) SettingRow("Save new episodes","Starts with the latest episode. Checks about every six hours.",id in settings.autoShows){
                prefs.update { s-> if(id in s.autoShows) s.copy(autoShows=s.autoShows-id,cleanShows=s.cleanShows-id) else s.copy(autoShows=s.autoShows+id) }
                shell.graph.downloads.schedulePins()
            }
            if(followed && id in settings.autoShows) SettingRow("Remove finished downloads",
                "After seven days, remove automatic copies from this show. Keep liked, bookmarked and queued episodes.", id in settings.cleanShows) {
                prefs.update { s -> s.copy(cleanShows=if(id in s.cleanShows) s.cleanShows-id else s.cleanShows+id) }
            }
        }
        when(listing) {
            is Load.Failed -> item { Notice("Couldn’t load show",listing.message,action="Retry"){shell.reload(key)} }
            is Load.Busy -> item { RowPlaceholders() }
            is Load.Ready -> {
                val tracks=listing.value
                if(tracks.isEmpty()) item { Notice("No episodes available",if(settings.offlineMode)"Reconnect to see all episodes." else "Try searching for the episode by title.") }
                else item { SectionTitle("Episodes",action="Play oldest first"){shell.player.play(tracks.reversed(),offline=settings.offlineMode)} }
                items(tracks,key={it.id}) { t->
                    TrackRow(t,playing=playing?.id==t.id,saved=t.id in saved,onMore={shell.sheet=Sheet.TrackMenu(t)}){
                        shell.player.play(listOf(t),offline=settings.offlineMode)
                    }
                }
            }
        }
    }
}
