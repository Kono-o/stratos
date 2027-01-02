package app.stratos.source

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * Reaches YouTube over one address family at a time: IPv4 unless it was refused, then IPv6.
 *
 * YouTube only lets the address that asked for a stream play it, and writes that address into the
 * stream's own. So audio follows the address it was given for, whatever lookups do in the meantime.
 */
class Ways(private val four: Call.Factory, private val six: Call.Factory, private val choice: Choice = Choice()) : Call.Factory {
    /** Shared by everything that talks to YouTube, and forgotten when the app closes. */
    class Choice {
        @Volatile var six = false
        /** When both were last refused, so a refusal isn't answered with twice the requests. */
        @Volatile var refusedAt = 0L
    }

    private fun way(six: Boolean) = if (six) this.six else four

    override fun newCall(request: Request): Call = way(madeForSix(request.url) ?: choice.six).newCall(request)

    /** Sends a lookup. One that's refused is tried once more the other way, which is kept if it works. */
    suspend fun ask(request: Request): Response {
        val first = choice.six
        val answer = try {
            way(first).newCall(request).await()
        } catch (e: IOException) {
            // IPv6 can vanish when the phone changes network. The next try starts from IPv4 again.
            if (first) choice.six = false
            throw e
        }
        if (answer.code != 403 || System.currentTimeMillis() - choice.refusedAt in 0 until PAUSE_MS) return answer
        val second = try {
            way(!first).newCall(request).await()
        } catch (e: IOException) {
            return answer
        } catch (e: Throwable) {
            answer.close()
            throw e
        }
        if (second.code == 403) choice.refusedAt = System.currentTimeMillis()
        if (!second.isSuccessful) { second.close(); return answer }
        answer.close()
        choice.six = !first
        return second
    }

    companion object {
        private const val PAUSE_MS = 60_000L

        /** Whether a stream was handed to an IPv6 address, or null when it doesn't say. */
        fun madeForSix(url: HttpUrl): Boolean? {
            if (url.host != "googlevideo.com" && !url.host.endsWith(".googlevideo.com")) return null
            val ip = url.queryParameter("ip") ?: return null
            return when { ':' in ip -> true; ip.count { it == '.' } == 3 && ip != "0.0.0.0" -> false; else -> null }
        }
    }
}
