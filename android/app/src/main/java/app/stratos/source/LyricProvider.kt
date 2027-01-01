package app.stratos.source

import app.stratos.data.AppJson
import app.stratos.data.Track
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.Base64

enum class LyricProvider(val label: String, val detail: String) {
    LRCLIB("LRCLIB", "Line timing, plain text and instrumental matches"),
    RED("lrc.red", "Syllable timing by recording ID"),
    BINI("BiniLyrics", "Recording matches via lrc.red"),
    BETTER("BetterLyrics", "Uncached requests need a personal API key"),
    PLUS("LyricsPlus", "Syllable timing from community catalogues"),
    UNISON("Unison", "Listener contributions and corrections"),
    KUGOU("KuGou", "Line timing for a wider range of languages");

    companion object {
        private val client by lazy { Http.client.newBuilder().followRedirects(false)
            .callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build() }
        private suspend fun read(address: HttpUrl, key: String = ""): String? =
            client.newCall(Request.Builder().url(address).apply {
                if (address.host == "lyrics-api.boidu.dev" && key.isNotBlank()) header("X-API-Key", key)
            }.build()).await().use { r ->
                if (r.code == 404 || r.code == 204) return null
                if (!r.isSuccessful) throw HttpError(r.code, "Lyrics library unavailable")
                val source = r.body.source()
                if (source.request(512 * 1024L + 1)) return null
                source.readUtf8()
            }
    }

    suspend fun lookup(t: Track, betterKey: String): Lyrics? {
        val title = LyricsSource.cleanTitle(t.title)
        val artist = t.artist
        val seconds = (t.durationMs / 1000).takeIf { it > 0 }?.toString()
        val isrc = t.isrc?.uppercase()?.takeIf { Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}").matches(it) }
        suspend fun json(address: HttpUrl) = read(address)?.let(AppJson::parseToJsonElement)
        fun matches(row: JsonElement, name: String, credit: String, scale: Int = 1000): Boolean {
            val length = row["duration"].number?.times(scale)?.toLong() ?: 0
            return (length <= 0 || t.durationMs <= 0 || kotlin.math.abs(length - t.durationMs) <= 8000) &&
                Match.titleSim(title, row[name].text.orEmpty()) >= .8 &&
                Match.artistSim(artist, row[credit].text.orEmpty()) >= .5
        }
        val body = when (this) {
            LRCLIB -> error("LRCLIB uses the ranked search adapter")
            RED -> {
                val code = isrc ?: json(url("https://lrc.red/search.json", "q" to "$title $artist"))["hits"].items
                    .firstOrNull { matches(it, "title", "artist") }?.get("isrc").text?.uppercase()
                    ?.takeIf { Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}").matches(it) } ?: return null
                read(url("https://lrc.red/s/$code.ttml"))
            }
            BINI -> {
                val address = if (isrc != null) url("https://lrc.red/api/v1", "isrc" to isrc)
                    else url("https://lrc.red/api/v1", "track" to title, "artist" to artist, "duration" to seconds, "album" to t.album)
                val target = json(address)["results"].items.firstOrNull { matches(it, "track_name", "artist_name") }
                    ?.get("lyricsUrl").text?.toHttpUrlOrNull() ?: return null
                if (!target.isHttps || target.host !in setOf("binimum.org", "lrc.red") && !target.host.endsWith(".binimum.org") && !target.host.endsWith(".lrc.red")) return null
                read(target)
            }
            BETTER -> read(url("https://lyrics-api.boidu.dev/getLyrics", "s" to title, "a" to artist, "d" to seconds), betterKey)
            PLUS -> read(url("https://lyricsplus.binimum.org/v2/lyrics/get", "title" to title,
                "artist" to artist, "album" to t.album, "duration" to seconds, "isrc" to isrc))
            UNISON -> {
                val data = json(url("https://unison.boidu.dev/lyrics", "song" to title, "artist" to artist,
                    "duration" to seconds, "album" to t.album))["data"] ?: return null
                if (data["song"].text != null && !matches(data, "song", "artist")) return null
                val text = data["lyrics"].text ?: return null
                if (data["syncType"].text == "plain") return Lyrics(emptyList(), text)
                text
            }
            KUGOU -> {
                val hit = json(url("https://lyrics.kugou.com/search", "ver" to "1", "man" to "yes", "client" to "pc",
                    "keyword" to "$artist $title", "duration" to t.durationMs.takeIf { it > 0 }?.toString()))["candidates"].items
                    .firstOrNull { matches(it, "song", "singer", 1) } ?: return null
                val encoded = json(url("https://lyrics.kugou.com/download", "fmt" to "lrc", "charset" to "utf8",
                    "client" to "pc", "ver" to "1", "id" to hit["id"].text, "accesskey" to hit["accesskey"].text))["content"].text ?: return null
                Base64.getDecoder().decode(encoded).decodeToString()
            }
        }
        return body?.let { TimedText.read(it) }
    }
}
