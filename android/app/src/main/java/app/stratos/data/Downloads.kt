package app.stratos.data

import android.content.Context
import androidx.core.content.edit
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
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

class Downloads(private val context: Context, private val library: Library, private val prefs: Prefs) {
    private val automaticEpisodes=context.getSharedPreferences("auto-episode-files",Context.MODE_PRIVATE)

    internal fun markEpisode(row:DownloadRow) {
        automaticEpisodes.edit { putLong(row.trackId,row.at) }
    }

    internal suspend fun cleanEpisodes(pinned:Set<String>) {
        if(prefs.settings.value.cleanShows.isEmpty()) return
        val cutoff=System.currentTimeMillis()-TimeUnit.DAYS.toMillis(7)
        val graph=StratosApp.graph
        for(row in library.dao.finishedDownloads(cutoff)) {
            if(row.trackId in pinned || automaticEpisodes.getLong(row.trackId,-1)!=row.at) continue
            queueLock.withLock {
                val id=row.trackId
                val track=library.dao.track(id)?.let(::decodeTrack) ?: return@withLock
                val current=library.dao.episode(id) ?: return@withLock
                val settings=prefs.settings.value
                if(!current.finished || current.updatedAt>cutoff || prefs.privacy.active || settings.offlineMode ||
                    !canCleanEpisode(track,settings,graph.player.queue.value) ||
                    library.dao.download(id)!=row || automaticEpisodes.getLong(id,-1)!=row.at) return@withLock
                library.removeDownload(id)
                automaticEpisodes.edit { remove(id) }
            }
        }
    }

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

    private val queueLock=Mutex()
    /** Returns how many tracks were queued. Tracks whose source doesn't allow copies are left out. */
    suspend fun save(tracks: List<Track>, automatic:Boolean=false, subscribedShow:String?=null): Int = queueLock.withLock {
        check(!prefs.settings.value.offlineMode) { "Turn off offline mode to download songs" }
        val unique = tracks.filter { it.canSave && !it.isLocal }.distinctBy { it.id }
        if(!automatic) automaticEpisodes.edit { unique.forEach { remove(it.id) } }
        val saved = unique.map { it.id }.chunked(400).flatMap { if(automatic) library.dao.knownDownloads(it) else library.dao.savedIds(it) }.toHashSet()
        val wanted = unique.filterNot { it.id in saved }
        library.remember(wanted)
        val network = if (prefs.settings.value.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        wanted.forEach { track ->
            library.dao.putDownload(DownloadRow(track.id, "active", at = System.currentTimeMillis()))
            val work = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf("id" to track.id,"autoEpisode" to (automatic && subscribedShow!=null && track.showId==subscribedShow && track.isEpisode && subscribedShow in prefs.settings.value.autoShows)))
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

    suspend fun remove(trackId: String) = queueLock.withLock {
        automaticEpisodes.edit { remove(trackId) }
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
            val protected=hashSetOf<String>()
            for(id in prefs.settings.value.pinnedLists){
                val tracks=graph.library.playlistEntries(id).first().map { it.track }
                tracks.mapTo(protected) { it.id }
                if(!prefs.settings.value.offlineMode && !prefs.privacy.active && id in prefs.settings.value.pinnedLists)
                    graph.downloads.save(tracks,automatic=true)
            }
            graph.downloads.cleanEpisodes(protected)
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

internal fun canCleanEpisode(track:Track,settings:Settings,queue:List<Track>) =
    track.isEpisode && track.id.startsWith("yt:") && track.showId in settings.cleanShows &&
    track.showId in settings.autoShows && settings.bookmarks[track.id].isNullOrEmpty() &&
    queue.none { it.id==track.id }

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
        if (Http.offline) return@withContext Result.retry()
        val target = graph.library.audioFile(id)
        val part = File(target.path + ".part")
        try {
            // Two at a time keeps the connection busy without crowding out playback or draining the battery.
            slots.acquire()
            try {
                fetch(id, target, part)
            } finally {
                slots.release()
            }
            Result.success()
        } catch (e: CancellationException) {
            // A cancelled save has already had its row dropped; a stopped worker keeps its piece for resume.
            val abandoned = withContext(NonCancellable) {
                runCatching { dao.download(id) == null }.getOrDefault(false)
            }
            if (abandoned) {
                part.delete()
                target.delete()
            }
            throw e
        } catch (e: Exception) {
            if (Http.offline) return@withContext Result.retry()
            val permanent = permanent(e)
            if (!permanent && runAttemptCount + 1 < MAX_ATTEMPTS) return@withContext Result.retry()
            part.delete()
            dao.putDownload(DownloadRow(id, "failed", at = System.currentTimeMillis(), error = e.message))
            Result.failure()
        }
    }

    private suspend fun fetch(id: String, target: File, part: File) {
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
            val existing = if (part.exists()) part.length().coerceAtLeast(0) else 0L
            val builder = Request.Builder().url(graph.catalog.stream(id))
            if (existing > 0) builder.header("Range", "bytes=$existing-")
            var restart = false
            downloadClient.newCall(builder.build()).await().use { response ->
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
                if (!resumed) part.delete()
                val startAt = if (resumed) existing else 0L
                val length = response.body.contentLength()
                val total = when {
                    range?.total != null -> range.total
                    response.code == 200 && length >= 0 -> length
                    length >= 0 -> startAt + length
                    else -> -1L
                }
                if(total>0) checkBudget(total)
                var read = startAt
                var shown = if (total > 0) (startAt * 100 / total).toInt().coerceIn(0, 100) else 0
                if (total <= 0) dao.setProgress(id, -1)
                else if (shown > 0) dao.setProgress(id, shown)
                else if (!resumed && existing > 0) dao.setProgress(id, 0)
                response.body.byteStream().use { input ->
                    FileOutputStream(part, resumed).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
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
                if (part.length() != read) throw IOException("The download didn't match the audio it received")
            }
            if (restart) {
                if (!canRestart) throw IOException("The source refused to continue the download")
                canRestart = false
                continue
            }
            break
        }
        if (!part.exists() || part.length() == 0L) throw IOException("The download was empty")
        commitLock.withLock {
            val latest=graph.prefs.settings.value.downloadLimitGiB
            if(latest>0 && !fitsBudget(dao.downloadedBytes(),part.length(),latest))
                throw PermanentDownloadError("Download budget reached. Adjust it in Storage and privacy.")
            if (target.exists() && !target.delete()) throw IOException("Couldn't replace the saved file")
            if (!part.renameTo(target)) throw IOException("Couldn't save the file")
            val complete=DownloadRow(id, "done", 100, target.path, target.length(), System.currentTimeMillis())
            dao.putDownload(complete)
            if(inputData.getBoolean("autoEpisode",false)) graph.downloads.markEpisode(complete)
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
        private val commitLock = Mutex()
        private val downloadClient: OkHttpClient by lazy {
            // A long recording can outlast the default read limit between chunks on a weak connection.
            // Http.media keeps stream lookups and the audio on one address family, which YouTube requires.
            Http.media.newBuilder().readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
        }
    }
}
