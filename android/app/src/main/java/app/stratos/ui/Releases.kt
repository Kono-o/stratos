package app.stratos.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import app.stratos.data.Album

private fun Set<String>.toggleArtist(id:String)=if(id in this) this-id else this+id

@Composable
fun ReleasesScreen(padding:PaddingValues) {
    val shell=LocalShell.current
    val artists=shell.library.keep("artists") { shell.library.artists }.watch(null).orEmpty().filter { it.id.startsWith("yt:") }
    val prefs=shell.graph.prefs
    val settings=prefs.settings.watch(prefs.settings.value)
    val offline=settings.offlineMode
    val available=shell.library.keep("playlists"){shell.library.playlists}.watch(null).orEmpty().filterNot { it.isPublic }
    val target=available.firstOrNull { it.id==settings.releasePlaylist }
    Page("Artist releases",padding) {
        title("Artist releases","From artists you follow. Open a release to save it or play the album.")
        item {
            SettingRow("Release notifications","Check followed artists periodically. The first check establishes a baseline.",
                prefs.settings.watch(prefs.settings.value).releaseAlerts) {
                prefs.update { it.copy(releaseAlerts=!it.releaseAlerts) }
                shell.graph.downloads.schedulePins()
            }
            if(settings.releasePlaylist!=null) {
                SettingRow("Collect new releases",target?.name ?: "Playlist missing or public. Turn off to reset.",true) {
                    prefs.update { it.copy(releasePlaylist=null) }
                    shell.graph.downloads.schedulePins()
                }
            } else {
                SettingRow("Collect new releases","Create a private playlist for new albums from artists you follow. Checks begin with a baseline.",false) {
                    shell.act {
                        val id=shell.library.createPlaylist("New releases")
                        prefs.update { it.copy(releasePlaylist=id) }
                        shell.graph.downloads.schedulePins()
                    }
                }
            }
            if(target!=null) SettingRow("Open ${target.name}","Keep this playlist offline to save new tracks automatically") {
                shell.go(PlaylistRoute(target.id))
            }
        }
        if(offline) item { Notice("Offline mode","Reconnect to check for releases.") }
        else if(artists.isEmpty()) item { Notice("Follow an artist","Find an artist in Search and tap Follow.") }
        else items(artists,key={it.id}) { artist ->
            val key="artist:${artist.id}"
            val page=load(key){shell.catalog.artist(artist.id)}
            SectionTitle(artist.name,action="Artist"){shell.go(ArtistRoute(artist.id))}
            if(settings.releaseAlerts) SettingRow("Release alerts",artist.name,artist.id !in settings.mutedReleases) {
                prefs.update { it.copy(mutedReleases=it.mutedReleases.toggleArtist(artist.id)) }
            }
            if(target!=null) SettingRow("Collect new albums","Add to ${target.name}",artist.id !in settings.excludedReleases) {
                prefs.update { it.copy(excludedReleases=it.excludedReleases.toggleArtist(artist.id)) }
            }
            when(page){
                is Load.Busy -> RowPlaceholders(1)
                is Load.Failed -> Notice("Couldn’t check releases",page.message,action="Retry"){shell.reload(key)}
                is Load.Ready -> {
                    val releases=page.value.albums.distinctBy(Album::id).sortedByDescending { it.year }.take(12)
                    if(releases.isEmpty()) Notice("No releases listed","Try the artist’s page for songs.")
                    else Cases(releases,"following:${artist.id}"){it.year}
                }
            }
        }
    }
}
