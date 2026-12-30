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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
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

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val graph = StratosApp.graph
        val dao = graph.library.dao
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val target = graph.library.audioFile(id)
        val part = File(target.path + ".part")
        try {
            val request = Request.Builder().url(graph.catalog.stream(id)).build()
            // A long recording can outlast the default read limit between chunks on a weak connection.
            // Http.media keeps stream lookups and the audio on one address family, which YouTube requires.
            val client = Http.media.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) throw HttpError(response.code, "The source refused the download (${response.code})")
                val type = response.header("Content-Type").orEmpty()
                if (type.startsWith("text/") || "json" in type) throw IOException("The source didn't return audio")
                val total = response.body.contentLength()
                var read = 0L
                var shown = 0
                response.body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            read += n
                            val percent = if (total > 0) (read * 100 / total).toInt() else 0
                            if (percent >= shown + 4) { shown = percent; dao.setProgress(id, percent) }
                        }
                    }
                }
                if (read == 0L || (total > 0 && read != total)) throw IOException("The download was cut short")
            }
            if (!part.renameTo(target)) throw IOException("Couldn't save the file")
            dao.putDownload(DownloadRow(id, "done", 100, target.path, target.length(), System.currentTimeMillis()))
            Result.success()
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (e: Exception) {
            part.delete()
            val permanent = e is HttpError && e.code in 400..499 && e.code != 429
            if (!permanent && runAttemptCount < 3) return@withContext Result.retry()
            dao.putDownload(DownloadRow(id, "failed", at = System.currentTimeMillis(), error = e.message))
            Result.failure()
        }
    }
}
