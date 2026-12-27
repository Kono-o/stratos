package app.stratos.data

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import app.stratos.BuildConfig
import app.stratos.MainActivity
import app.stratos.R
import app.stratos.StratosApp
import app.stratos.source.Http
import app.stratos.source.HttpError
import app.stratos.source.await
import app.stratos.source.get
import app.stratos.source.items
import app.stratos.source.number
import app.stratos.source.text
import app.stratos.source.url
import app.stratos.ui.explain
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.Request

data class Release(val version: String, val notes: List<String>, val apk: String, val bytes: Long, val sha256: String?) {
    companion object {
        /** Reads GitHub's description of a release. Null when it has no app attached. */
        fun read(json: JsonElement?): Release? {
            val apk = json["assets"].items.firstOrNull { it["name"].text == "stratos.apk" } ?: return null
            return Release(
                json["tag_name"].text?.removePrefix("v") ?: return null,
                json["body"].text.orEmpty().lines()
                    .map { it.trim().trimStart('#', '-', '*', ' ').replace("**", "").replace("`", "") }
                    .filter { it.isNotEmpty() && !it.startsWith("Full Changelog") },
                apk["browser_download_url"].text ?: return null,
                apk["size"].number?.toLong() ?: 0,
                apk["digest"].text?.substringAfter("sha256:", "")?.ifEmpty { null },
            )
        }

        fun isNewer(version: String, than: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(version); val b = parts(than)
            for (i in 0 until maxOf(a.size, b.size)) { val d = a.getOrElse(i) { 0 }.compareTo(b.getOrElse(i) { 0 }); if (d != 0) return d > 0 }
            return false
        }
    }
}

/**
 * An update being offered, and how far along it is. [confirm] opens Android's own install question,
 * and [asked] stays true once it has been on screen.
 */
data class Update(
    val release: Release, val step: Step = Step.Offered, val done: Float = 0f, val problem: String? = null,
    val confirm: Intent? = null, val asked: Boolean = false,
) {
    enum class Step { Offered, Downloading, Installing }
}

/** Finds new versions on GitHub, downloads them and hands them to Android to install. */
class Updates(private val context: Context, private val scope: CoroutineScope) {
    private val current = MutableStateFlow<Update?>(null)
    val state: StateFlow<Update?> = current
    private val folder = File(context.cacheDir, "update")
    private var job: Job? = null

    /** Offers the latest release if it's newer than this one. False when there's nothing to offer. */
    suspend fun check(): Boolean {
        if (current.value != null) return true
        val json = try {
            Http.json(url("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest"))
        } catch (e: HttpError) {
            if (e.code == 404) null else throw e // No releases yet
        }
        val release = Release.read(json)?.takeIf { Release.isNewer(it.version, BuildConfig.VERSION_NAME) }
        if (release == null) withContext(Dispatchers.IO) { folder.deleteRecursively() }
        current.value = release?.let(::Update)
        return release != null
    }

    /** Quietly checks when the app opens. Being offline isn't worth a message then. */
    fun checkOnStart() {
        if (!BuildConfig.DEBUG && BuildConfig.REPO.isNotEmpty()) scope.launch { runCatching { check() } }
    }

    fun start() {
        val release = current.value?.release ?: return
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            try {
                current.value = Update(release, Update.Step.Downloading)
                val apk = download(release)
                current.value = Update(release, Update.Step.Installing, 1f)
                install(apk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(explain(e))
            }
        }
    }

    fun dismiss() {
        job?.cancel()
        current.value = null
    }

    fun confirmShown() = current.update { it?.copy(confirm = null, asked = true) }

    private fun fail(problem: String?) = current.update { it?.let { u -> Update(u.release, problem = problem) } }

    private suspend fun download(release: Release): File = withContext(Dispatchers.IO) {
        val file = File(folder, "${release.sha256 ?: "stratos"}.apk")
        if (release.sha256 != null && file.exists() && hash(file) == release.sha256) return@withContext file
        folder.deleteRecursively(); folder.mkdirs()
        val part = File(folder, "part")
        Http.client.newCall(Request.Builder().url(release.apk).build()).await().use { response ->
            if (!response.isSuccessful) throw HttpError(response.code, "GitHub didn't send the update. Try again in a moment.")
            val total = response.body.contentLength().takeIf { it > 0 } ?: release.bytes
            part.outputStream().use { out ->
                val from = response.body.byteStream(); val buffer = ByteArray(32 * 1024); var got = 0L
                while (true) {
                    ensureActive()
                    val n = from.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n); got += n
                    current.update { it?.copy(done = if (total > 0) (got.toFloat() / total).coerceAtMost(1f) else 0f) }
                }
            }
        }
        if (release.sha256 != null && hash(part) != release.sha256) { part.delete(); throw IOException("The download was damaged. Try again.") }
        if (!part.renameTo(file)) throw IOException("There isn't enough space for the update.")
        file
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from -> val buffer = ByteArray(32 * 1024); while (true) { val n = from.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Android checks that the update is signed with the same key as this app, and refuses it otherwise. */
    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName.removeSuffix(".debug"))
            setSize(apk.length())
            // Once Stratos has updated itself, Android lets it do so again without asking.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("stratos", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    internal fun heard(intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                current.update { it?.copy(confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)) }
            PackageInstaller.STATUS_SUCCESS -> current.value = null
            PackageInstaller.STATUS_FAILURE_ABORTED -> fail(null) // Turned down in Android's question
            PackageInstaller.STATUS_FAILURE_STORAGE -> fail("There isn't enough space for the update.")
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                fail("This update can't replace the copy you have. Get it from GitHub instead.")
            else -> fail("Android couldn't install the update. Try again.")
        }
    }
}

/** Hears from Android how an install is going. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = StratosApp.graph.updates.heard(intent)
}

/** Android closes the app to replace it and won't let it reopen itself, so this leaves a way back in. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val notifications = NotificationManagerCompat.from(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= 33) return
        notifications.createNotificationChannel(NotificationChannelCompat.Builder("updates", NotificationManagerCompat.IMPORTANCE_HIGH).setName("Updates").build())
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        notifications.notify(
            1, NotificationCompat.Builder(context, "updates").setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Stratos is up to date").setContentText("You have version ${BuildConfig.VERSION_NAME}. Tap to open.")
                .setContentIntent(open).setAutoCancel(true).setTimeoutAfter(3_600_000).build(),
        )
    }
}
