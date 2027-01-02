package app.stratos.data

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import app.stratos.Graph
import app.stratos.MainActivity
import app.stratos.R
import app.stratos.source.YouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** Rotate through subscriptions to bound the size of a periodic check even for large libraries. */
internal fun <T> rotation(items:List<T>,cursor:Int,limit:Int=10):List<T> {
    if(items.isEmpty()) return emptyList()
    return List(minOf(limit,items.size)){items[(cursor.coerceAtLeast(0)%items.size+it)%items.size]}
}

internal fun Settings.releaseTarget(id:String)=releasePlaylist?.takeUnless { id in excludedReleases }
internal fun Settings.alertFor(id:String)=releaseAlerts && id !in mutedReleases

internal class Subscriptions(val context:Context,val graph:Graph) {
    private val store=context.getSharedPreferences("subscriptions",Context.MODE_PRIVATE)
    private val settings get()=graph.prefs.settings.value
    private val checkArtists get()=settings.releaseAlerts || settings.releasePlaylist!=null
    private val paused get()=settings.offlineMode || graph.prefs.privacy.active

    suspend fun refresh(){
        if(paused) return
        val shows=settings.autoShows.sorted()
        val start=store.getInt("shows",0)
        val batch=rotation(shows,start)
        for(id in batch){
            if(paused) return
            val name=settings.shows[id] ?: continue
            try {
                val tracks=YouTube.show(id,name)
                if(tracks.isEmpty() || id !in settings.autoShows || paused) continue
                val previous=store.getString(id,null)?.split(',')
                val new=newEpisodes(previous,tracks)
                val unfinished=new.filter { graph.library.dao.episode(it.id)?.finished!=true }
                if(unfinished.isNotEmpty()) graph.downloads.save(unfinished,automatic=true)
                store.edit { putString(id,tracks.joinToString(","){it.id}) }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){ /* Retry this subscription at its next scheduled check. */ }
            delay(400)
        }
        if(shows.isNotEmpty()) store.edit {putInt("shows",(start+batch.size)%shows.size)}
        if(!checkArtists || paused) return
        val artists=graph.library.artists.first().filter { it.id.startsWith("yt:UC") }.sortedBy { it.id }
        val offset=store.getInt("artists",0)
        val selected=rotation(artists,offset)
        for(artist in selected){
            if(paused || !checkArtists) return
            try {
                val albums=YouTube.artist(artist.id.removePrefix("yt:")).albums.distinctBy { it.id }
                if(albums.isEmpty() || paused || !checkArtists) continue
                val known=store.getStringSet(artist.id,null)
                val fresh=albums.filter { known!=null && it.id !in known && it.artistId==artist.id }
                val destination=settings.releaseTarget(artist.id)
                val pending=fresh.map { it.id }.toMutableSet()
                if(destination!=null) {
                    for(album in fresh.take(3)) {
                        if(paused || destination!=settings.releaseTarget(artist.id)) return
                        try {
                            val tracks=graph.catalog.album(album.id).second
                            if(paused || destination!=settings.releaseTarget(artist.id)) return
                            graph.library.addToPlaylist(destination,tracks,privateOnly=true)
                            pending.remove(album.id)
                        } catch(e:CancellationException){throw e}
                        catch(_:Exception){ /* Keep this release eligible for the next check. */ }
                    }
                } else pending.clear()
                val completed=fresh.filter { it.id !in pending }
                if(completed.isNotEmpty() && settings.alertFor(artist.id)) notify(artist,completed)
                store.edit { putStringSet(artist.id,(albums.map { it.id }.filterNot { it in pending }+known.orEmpty()).distinct().take(250).toSet()) }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){ /* A failed artist must not stall other checks. */ }
            delay(400)
        }
        if(artists.isNotEmpty()) store.edit {putInt("artists",(offset+selected.size)%artists.size)}
    }

    private fun notify(artist:Artist,albums:List<Album>){
        if(Build.VERSION.SDK_INT>=33 && ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
        val manager=NotificationManagerCompat.from(context)
        manager.createNotificationChannel(NotificationChannelCompat.Builder("releases",NotificationManagerCompat.IMPORTANCE_DEFAULT)
            .setName("Artist releases").build())
        val intent=Intent(context,MainActivity::class.java).setAction("app.stratos.RELEASES")
        val open=PendingIntent.getActivity(context,2,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(artist.id,2,NotificationCompat.Builder(context,"releases").setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("New from ${artist.name}").setContentText(albums.take(3).joinToString { it.title })
            .setContentIntent(open).setAutoCancel(true).build())
    }
}
