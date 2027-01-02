package app.stratos.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.stratos.StratosApp
import app.stratos.source.Http
import app.stratos.source.HttpError
import app.stratos.source.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.first

internal data class MusicCopy(val row:DownloadRow,val title:String,val artist:String)
internal fun reviewableMusic(track:Track,albums:Set<String>) =
    track.id.startsWith("yt:") && !track.isEpisode &&
        (albums.isEmpty() || (track.albumId!=null && track.albumId !in albums && track.otherAlbums.none { it.slot.release in albums }))

class Downloads(private val context: Context, private val library: Library, private val prefs: Prefs) {
    fun schedulePins() {
        val settings=prefs.settings.value
        val manager=WorkManager.getInstance(context)
        if(settings.pinnedAlbums.isEmpty() && settings.pinnedLists.isEmpty() && settings.autoShows.isEmpty() && !settings.releaseAlerts && settings.releasePlaylist==null) {
            manager.cancelUniqueWork("refresh-pins")
            return
        }
        val network=if(settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request=androidx.work.PeriodicWorkRequestBuilder<PinWorker>(6,TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).setRequiresStorageNotLow(true).build()).build()
        manager.enqueueUniquePeriodicWork("refresh-pins",androidx.work.ExistingPeriodicWorkPolicy.UPDATE,request)
    }

    internal val queueLock=Mutex()
    /** Returns how many tracks were queued. Tracks whose source doesn't allow copies are left out. */
    /** Songs are kept for Wi-Fi, and the phone isn't on it. */
    val waitsForWifi get() = prefs.settings.value.wifiOnly &&
        context.getSystemService(android.net.ConnectivityManager::class.java)?.isActiveNetworkMetered != false

    suspend fun save(tracks: List<Track>, automatic:Boolean=false, anyNetwork:Boolean=false): Int = queueLock.withLock {
        check(!prefs.settings.value.offlineMode) { "Turn off offline mode to download songs" }
        val unique = tracks.filter { it.canSave && !it.isLocal }.distinctBy { it.id }
        val saved = unique.map { it.id }.chunked(400).flatMap { if(automatic) library.dao.knownDownloads(it) else library.dao.savedIds(it) }.toHashSet()
        val wanted = unique.filterNot { it.id in saved }
        library.remember(wanted)
        val network = if (prefs.settings.value.wifiOnly && !anyNetwork) NetworkType.UNMETERED else NetworkType.CONNECTED
        wanted.forEach { track ->
            val started=System.currentTimeMillis()
            library.dao.putDownload(DownloadRow(track.id, "active", at = started))
            val work = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf("id" to track.id,"started" to started))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).setRequiresStorageNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("save:${track.id}", ExistingWorkPolicy.REPLACE, work)
        }
        wanted.size
    }

    /** A stale scan must never overwrite a new download or resurrect a removed one. */
    suspend fun checkOfflineFiles(): Int = withContext(Dispatchers.IO) {
        var missing = 0
        for (row in library.dao.completeDownloads()) {
            ensureActive()
            if (row.usableFile() == null) {
                val reason = if (row.trackId.startsWith("local:")) "Import the original file again." else "Missing or incomplete file. Tap to retry."
                missing += library.dao.markUnavailable(row.trackId, row.at, reason)
            }
        }
        missing
    }

    /** Only catalog music in managed storage is eligible. Rebuild this list before removal. */
    internal suspend fun reviewMusic():List<MusicCopy> = withContext(Dispatchers.IO) {
        val graph=StratosApp.graph
        check(graph.output.active.value==null) { "Stop network playback before reviewing saved music." }
        val settings=prefs.settings.value
        val protected=graph.player.queue.value.mapTo(hashSetOf()){it.id}
        for(id in settings.pinnedLists) library.playlistEntries(id).first().mapTo(protected){it.track.id}
        val cutoff=System.currentTimeMillis()-30*TimeUnit.DAYS.toMillis(1)
        val recent=library.dao.playCounts().first().filter { it.latest>=cutoff }.mapTo(hashSetOf()){it.trackId}
        val rows=library.dao.completeDownloads().filter {
            it.at<cutoff && it.trackId.startsWith("yt:") && it.trackId !in protected && it.trackId !in recent &&
                it.bytes>0 && it.path==library.audioFile(it.trackId).path
        }.sortedByDescending { it.bytes }
        val result=mutableListOf<MusicCopy>()
        for(batch in rows.chunked(250)) {
            val tracks=library.dao.trackRows(batch.map { it.trackId }).associateBy { it.id }
            for(row in batch) {
                val track=tracks[row.trackId]?.let { decodeTrack(it.json) } ?: continue
                if(track.id!=row.trackId || !reviewableMusic(track,settings.pinnedAlbums)) continue
                result.add(MusicCopy(row,track.title,track.artist))
                if(result.size==30) return@withContext result
            }
        }
        result
    }

    internal suspend fun removeReviewed(selected:Set<MusicCopy>):Int {
        val settings=prefs.settings.value
        val eligible=reviewMusic().filter { it in selected }
        val graph=StratosApp.graph
        return queueLock.withLock {
            var removed=0
            for(copy in eligible) {
                val row=copy.row
                val latest=prefs.settings.value
                if(latest.pinnedAlbums!=settings.pinnedAlbums || latest.pinnedLists!=settings.pinnedLists ||
                    graph.output.active.value!=null) break
                if(graph.player.queue.value.any { it.id==row.trackId } || library.dao.download(row.trackId)!=row) continue
                library.removeDownload(row.trackId)
                removed++
            }
            removed
        }
    }

    suspend fun remove(trackId: String) = queueLock.withLock {
        WorkManager.getInstance(context).cancelUniqueWork("save:$trackId")
        library.removeDownload(trackId)
    }
}

class PinWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context,params) {
    override suspend fun doWork(): Result {
        val graph=StratosApp.graph
        val prefs=graph.prefs
        if(prefs.settings.value.offlineMode || prefs.privacy.active) return Result.success()
        return try {
            for(id in prefs.settings.value.pinnedLists){
                val tracks=graph.library.playlistEntries(id).first().map { it.track }
                if(!prefs.settings.value.offlineMode && !prefs.privacy.active && id in prefs.settings.value.pinnedLists)
                    graph.downloads.save(tracks,automatic=true)
            }
            var failed=false
            val store=applicationContext.getSharedPreferences("album-refresh",Context.MODE_PRIVATE)
            val albums=prefs.settings.value.pinnedAlbums.sorted()
            val cursor=store.getInt("cursor",0)
            val batch=rotation(albums,cursor)
            for(id in batch) {
                if(prefs.settings.value.offlineMode || prefs.privacy.active) return Result.success()
                try {
                    val tracks=graph.catalog.album(id).second
                    if(id in prefs.settings.value.pinnedAlbums && !prefs.privacy.active)
                        graph.downloads.save(tracks,automatic=true)
                } catch(e:CancellationException){throw e}
                catch(_:Exception){failed=true}
            }
            if(albums.isNotEmpty()) store.edit().putInt("cursor",(cursor+batch.size)%albums.size).apply()
            Subscriptions(applicationContext,graph).refresh()
            if(failed && runAttemptCount<2) return Result.retry()
            Result.success()
        } catch(e:CancellationException){throw e}
        catch(e:Exception){Result.retry()}
    }
}

/** Work queued before 0.2.1 has no timestamp. A completed or removed row always wins. */
internal fun ownsTransfer(row:DownloadRow?,started:Long):Boolean =
    row?.state=="active" && (started==0L || row.at==started)

internal fun publishDownload(part:File,target:File) {
    // The same song can already be there when the app stopped between moving the file and recording it.
    if(target.length()==part.length() && target.exists()) { part.delete(); return }
    // Otherwise what's there is the incomplete copy someone asked to have repaired. The swap is atomic and
    // only happens once a complete file is ready, so a copy is never lost along the way.
    java.nio.file.Files.move(part.toPath(),target.toPath(),
        java.nio.file.StandardCopyOption.REPLACE_EXISTING,java.nio.file.StandardCopyOption.ATOMIC_MOVE)
}

/** How long the whole song was when its first piece arrived. Pieces of two different encodings must never be joined. */
internal class Partial(target:File) {
    val file=File(target.path+".part")
    private val note=File(target.path+".part.total")
    val size get()=file.length()
    var total:Long?
        get()=runCatching { note.readText().toLong() }.getOrNull()
        set(value) { if(value==null) note.delete() else note.writeText(value.toString()) }
    fun matches(now:Long?)=total.let { it==null || now==null || it==now }
    fun delete() { file.delete(); note.delete() }
}

internal fun fitsBudget(used:Long,next:Long,limitGiB:Int) =
    limitGiB<=0 || (next>=0 && used>=0 && next<=limitGiB*1073741824L-used)

/** The bytes a "Content-Range: bytes 10-19/100" header describes. */
data class ContentRange(val start: Long, val total: Long?)

fun parseContentRange(header: String?): ContentRange? {
    if (header == null) return null
    val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).find(header) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    if (end < start) return null
    val total = match.groupValues[3].takeIf { it != "*" }?.toLongOrNull()
    if (total != null && total <= end) return null
    return ContentRange(start, total)
}

/** A failure worth trying again later, even though it looks like a refusal. */
private class StaleStreamError(message: String) : IOException(message)
private class PermanentDownloadError(message: String) : IOException(message)

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val graph = StratosApp.graph
        val dao = graph.library.dao
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val started=inputData.getLong("started",0)
        if(!ownsTransfer(dao.download(id),started)) return@withContext Result.success()
        if (Http.offline) return@withContext Result.retry()
        val target = graph.library.audioFile(id)
        val part = Partial(target)
        try {
            // A cancelled transfer can still be letting go of this file when its replacement starts.
            transfers.getOrPut(id) { Mutex() }.withLock {
                if(!ownsTransfer(dao.download(id),started)) return@withContext Result.success()
                // Two at a time keeps the connection busy without crowding out playback or draining the battery.
                slots.withPermit { fetch(id, target, part, started) }
            }
            Result.success()
        } catch (e: CancellationException) {
            // Cancellation only owns incomplete bytes, never the published offline copy.
            withContext(NonCancellable) {
                graph.downloads.queueLock.withLock {
                    if(dao.download(id)==null) part.delete()
                }
            }
            throw e
        } catch (e: Exception) {
            if (Http.offline) return@withContext Result.retry()
            val permanent = permanent(e)
            if (!permanent && runAttemptCount + 1 < MAX_ATTEMPTS) return@withContext Result.retry()
            graph.downloads.queueLock.withLock {
                if(ownsTransfer(dao.download(id),started)) {
                    part.delete()
                    dao.putDownload(DownloadRow(id, "failed", at = System.currentTimeMillis(), error = e.message))
                }
            }
            Result.failure()
        }
    }

    private suspend fun fetch(id: String, target: File, part: Partial, started:Long) = coroutineScope {
        val graph = StratosApp.graph
        val dao = graph.library.dao
        val limit=graph.prefs.settings.value.downloadLimitGiB
        val used=if(limit>0) dao.downloadedBytes() else 0L
        fun checkBudget(size:Long) {
            if(!fitsBudget(used,size,limit)) throw PermanentDownloadError("Download budget reached. Adjust it in Storage and privacy.")
        }
        checkBudget(1)
        var canRestart = true
        while (true) {
            val existing = part.size
            val builder = Request.Builder().url(graph.catalog.stream(id))
            if (existing > 0) builder.header("Range", "bytes=$existing-")
            var restart = false
            val call = downloadClient.newCall(builder.build())
            // Reading blocks, so a cancelled download has to hang up to stop.
            val hangUp = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
            try { call.await().use { response ->
                if (response.code == 416 && existing > 0) {
                    // The saved piece no longer matches the source. Start once from the beginning.
                    part.delete()
                    restart = true
                    return@use
                }
                if (!response.isSuccessful) {
                    if (response.code == 403 || response.code == 410) {
                        graph.catalog.invalidate(id)
                        throw StaleStreamError("The source refused the download (${response.code})")
                    }
                    throw HttpError(response.code, "The source refused the download (${response.code})")
                }
                val type = response.header("Content-Type").orEmpty().lowercase()
                if (type.startsWith("text/") || "json" in type) throw PermanentDownloadError("The source didn't return audio")
                val resumed = existing > 0 && response.code == 206
                if (response.code == 206 && !resumed) throw IOException("The source answered with an unexpected range")
                val range = if (resumed) parseContentRange(response.header("Content-Range")) ?: throw IOException("The source sent an unreadable range") else null
                if (range != null && range.start != existing) throw IOException("The source resumed from the wrong place")
                if (range != null && !part.matches(range.total)) {
                    part.delete()
                    restart = true
                    return@use
                }
                if (!resumed) part.delete()
                val startAt = if (resumed) existing else 0L
                val length = response.body.contentLength()
                val total = when {
                    range?.total != null -> range.total
                    response.code == 200 && length >= 0 -> length
                    length >= 0 -> startAt + length
                    else -> -1L
                }
                if(total>0) { checkBudget(total); part.total=total }
                var read = startAt
                var shown = if (total > 0) (startAt * 100 / total).toInt().coerceIn(0, 100) else 0
                if (total <= 0) dao.setProgress(id, -1)
                else if (shown > 0) dao.setProgress(id, shown)
                else if (!resumed && existing > 0) dao.setProgress(id, 0)
                response.body.byteStream().use { input ->
                    FileOutputStream(part.file, resumed).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            currentCoroutineContext().ensureActive()
                            checkBudget(read+n)
                            output.write(buffer, 0, n)
                            read += n
                            if (total > 0) {
                                val percent = (read * 100 / total).toInt().coerceIn(0, 100)
                                if (percent >= shown + 4) {
                                    shown = percent
                                    dao.setProgress(id, percent)
                                }
                            }
                        }
                        output.flush()
                    }
                }
                if (read == 0L) throw IOException("The download was empty")
                if (total > 0 && read < total) throw IOException("The download was cut short")
                if (total > 0 && read > total) throw IOException("The source sent more audio than it promised")
                if (part.size != read) throw IOException("The download didn't match the audio it received")
            } } finally { hangUp.cancel() }
            if (restart) {
                if (!canRestart) throw IOException("The source refused to continue the download")
                canRestart = false
                continue
            }
            break
        }
        if (part.size == 0L) throw IOException("The download was empty")
        graph.downloads.queueLock.withLock {
            if(!ownsTransfer(dao.download(id),started)) return@withLock
            val latest=graph.prefs.settings.value.downloadLimitGiB
            if(latest>0 && !fitsBudget(dao.downloadedBytes(),part.size,latest))
                throw PermanentDownloadError("Download budget reached. Adjust it in Storage and privacy.")
            withContext(NonCancellable) {
                publishDownload(part.file,target)
                part.delete()
                dao.putDownload(DownloadRow(id, "done", 100, target.path, target.length(), System.currentTimeMillis()))
            }
        }
    }

    private fun permanent(e: Exception): Boolean = when (e) {
        is PermanentDownloadError -> true
        is StaleStreamError -> false
        is HttpError -> e.code in 400..499 && e.code != 408 && e.code != 429
        else -> false
    }

    companion object {
        private const val MAX_ATTEMPTS = 4
        private val slots = Semaphore(2)
        private val transfers = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
        private val downloadClient: OkHttpClient by lazy {
            // A long recording can outlast the default read limit between chunks on a weak connection.
            // Http.media keeps stream lookups and the audio on one address family, which YouTube requires.
            Http.media.newBuilder().readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
        }
    }
}
