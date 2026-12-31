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

class Downloads(private val context: Context, private val library: Library, private val prefs: Prefs) {
    /** Returns how many tracks were queued. Tracks whose source doesn't allow copies are left out. */
    suspend fun save(tracks: List<Track>): Int {
        val wanted = tracks.filter { it.canSave && !it.isLocal && library.dao.download(it.id)?.state != "done" }
        library.remember(wanted)
        val network = if (prefs.settings.value.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        wanted.forEach { track ->
            library.dao.putDownload(DownloadRow(track.id, "active", at = System.currentTimeMillis()))
            val work = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf("id" to track.id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).setRequiresStorageNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("save:${track.id}", ExistingWorkPolicy.REPLACE, work)
        }
        return wanted.size
    }

    suspend fun remove(trackId: String) {
        WorkManager.getInstance(context).cancelUniqueWork("save:$trackId")
        library.removeDownload(trackId)
    }
}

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
        if (target.exists() && !target.delete()) throw IOException("Couldn't replace the saved file")
        if (!part.renameTo(target)) throw IOException("Couldn't save the file")
        dao.putDownload(DownloadRow(id, "done", 100, target.path, target.length(), System.currentTimeMillis()))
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
        private val downloadClient: OkHttpClient by lazy {
            // A long recording can outlast the default read limit between chunks on a weak connection.
            // Http.media keeps stream lookups and the audio on one address family, which YouTube requires.
            Http.media.newBuilder().readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
        }
    }
}
