package app.stratos.source

import app.stratos.BuildConfig
import app.stratos.data.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HttpError(val code: Int, message: String) : IOException(message)

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", AGENT).build())
        }
        .build()

    // MusicBrainz and LRCLIB ask clients to identify the app and where to find it.
    val AGENT = "Stratos/${BuildConfig.VERSION_NAME} (https://github.com/${BuildConfig.REPO})"

    suspend fun json(url: HttpUrl): JsonElement = json(Request.Builder().url(url).build())

    suspend fun json(request: Request): JsonElement = withContext(Dispatchers.IO) {
        client.newCall(request).await().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw HttpError(response.code, message(body) ?: "Request failed (${response.code})")
            AppJson.parseToJsonElement(body.ifBlank { "null" })
        }
    }

    private fun message(body: String): String? = runCatching {
        val root = AppJson.parseToJsonElement(body)
        listOf("msg", "message", "error_description", "error").firstNotNullOfOrNull { root[it].text }
    }.getOrNull()
}

/** Retries an image on its mirrors, listed in the address after "#", when the first host is down. */
class Mirrors : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val hosts = request.url.fragment?.split(',').orEmpty().filter { it.isNotBlank() }
        if (hosts.isEmpty()) return chain.proceed(request)
        var failure: IOException? = null
        for (host in listOf(request.url.host) + hosts) {
            val address = runCatching { request.url.newBuilder().host(host).build() }.getOrNull() ?: continue
            try {
                val response = chain.proceed(request.newBuilder().url(address).build())
                if (response.isSuccessful) return response
                response.close()
            } catch (e: IOException) {
                if (chain.call().isCanceled()) throw e
                failure = e
            }
        }
        throw failure ?: IOException("No server has this image")
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, r, _ -> r.close() }
    })
}

fun url(base: String, vararg query: Pair<String, String?>): HttpUrl = base.toHttpUrl().newBuilder().apply {
    query.forEach { (key, value) -> if (value != null) addQueryParameter(key, value) }
}.build()

// Small readers for loosely typed API responses.
operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
val JsonElement?.items: List<JsonElement> get() = (this as? JsonArray).orEmpty()
val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
val JsonElement?.flag: Boolean get() = text == "true"
val JsonElement?.number: Double? get() = text?.toDoubleOrNull()
