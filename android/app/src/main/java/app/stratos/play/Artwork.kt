package app.stratos.play

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import app.stratos.BuildConfig
import app.stratos.StratosApp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.MessageDigest

internal const val ANDROID_AUTO = "com.google.android.projection.gearhead"

/** A cover, fetched the way the app's own screens do: from the same cache, and with the same spare addresses. */
private suspend fun cover(context: Context, address: Any, size: Int): Bitmap? {
    val request = ImageRequest.Builder(context).data(address).size(size).precision(Precision.INEXACT).allowHardware(false).build()
    return (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
}

/** Covers for the lock screen, the notification and the car's player. */
@OptIn(UnstableApi::class)
internal class Covers(private val context: Context, private val scope: CoroutineScope) : BitmapLoader {
    override fun supportsMimeType(mimeType: String) = mimeType.startsWith("image/")
    override fun decodeBitmap(data: ByteArray) = load { BitmapFactory.decodeByteArray(data, 0, data.size) }
    override fun loadBitmap(uri: Uri) = load { cover(context, uri.toString(), 720) }

    private fun load(read: suspend () -> Bitmap?): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        scope.launch(Dispatchers.IO) {
            try { future.set(read() ?: throw IOException("No cover")) } catch (e: Exception) { future.setException(e) }
        }.invokeOnCompletion { if (it != null) future.cancel(false) }
        return future
    }
}

/** Covers for the lists in the car, which can't open web addresses itself. Nobody else may ask. */
class ArtProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val app = context ?: throw FileNotFoundException()
        // The system vouches for this name, so another app can't borrow it.
        if (mode != "r" || (Process.myUid() != android.os.Binder.getCallingUid() && callingPackage != ANDROID_AUTO)) throw FileNotFoundException()
        val address = uri.getQueryParameter("of")?.takeIf { it.startsWith("https://") || it.within(app.filesDir) } ?: throw FileNotFoundException()
        val folder = File(app.cacheDir, "car").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(folder, "$name.jpg")
        if (file.length() == 0L) {
            val image = runBlocking(Dispatchers.IO) { cover(app, address, 320) } ?: throw FileNotFoundException("No cover")
            val part = File.createTempFile("cover", null, folder)
            part.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            if (!part.renameTo(file)) { part.delete(); throw FileNotFoundException() }
            folder.listFiles()?.takeIf { it.size > KEPT }?.sortedBy { it.lastModified() }?.take(KEPT / 4)?.forEach { it.delete() }
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun String.within(folder: File) = runCatching {
        File(removePrefix("file://")).canonicalPath.startsWith(folder.canonicalPath + File.separator)
    }.getOrDefault(false)

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        private const val KEPT = 400
        fun of(art: String?): Uri? = StratosApp.graph.catalog.art(art)?.takeIf { it.isNotBlank() }?.let {
            Uri.Builder().scheme("content").authority("${BuildConfig.APPLICATION_ID}.art").appendPath("cover").appendQueryParameter("of", it).build()
        }
    }
}
