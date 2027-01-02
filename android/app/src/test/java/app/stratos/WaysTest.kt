package app.stratos

import app.stratos.source.Ways
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WaysTest {
    private val sent = mutableListOf<String>()
    private val request = Request.Builder().url("https://music.youtube.com/youtubei/v1/search").build()

    private fun way(name: String, answer: () -> Int) = OkHttpClient.Builder().addInterceptor { chain ->
        sent += name
        val code = answer()
        if (code == 0) throw IOException("unreachable")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(code).message("").body(name.toResponseBody()).build()
    }.build()

    private fun Ways.code() = runBlocking { ask(request).use { it.code } }

    @Test fun `a refusal moves lookups to the other family and keeps them there`() {
        val ways = Ways(way("4") { 403 }, way("6") { 200 })
        assertEquals(200, ways.code()); assertEquals(200, ways.code())
        assertEquals(listOf("4", "6", "6"), sent)
    }

    @Test fun `nothing changes while IPv4 works or fails for another reason`() {
        for (code in listOf(200, 404, 429, 500)) { sent.clear(); assertEquals(code, Ways(way("4") { code }, way("6") { 200 }).code()); assertEquals(listOf("4"), sent) }
    }

    @Test fun `a phone without IPv6 still gets the refusal`() {
        val ways = Ways(way("4") { 403 }, way("6") { 0 })
        assertEquals(403, ways.code())
        ways.newCall(request).execute().use { assertEquals("4", it.body.string()) }
    }

    @Test fun `being refused both ways isn't answered with more requests`() {
        val ways = Ways(way("4") { 403 }, way("6") { 403 })
        repeat(4) { assertEquals(403, ways.code()) }
        assertEquals(listOf("4", "6", "4", "4", "4"), sent)
    }

    @Test fun `losing IPv6 goes back to IPv4`() {
        var six = 200; var four = 403
        val ways = Ways(way("4") { four }, way("6") { six })
        ways.code(); six = 0; four = 200
        assertTrue(runCatching { ways.code() }.exceptionOrNull() is IOException)
        assertEquals(200, ways.code()); assertEquals("4", sent.last())
    }

    @Test fun `audio follows the address it was given for`() {
        fun of(query: String) = Ways.madeForSix("https://rr1---sn-abc.googlevideo.com/videoplayback?$query".toHttpUrl())
        assertEquals(true, of("ip=2001%3Adb8%3A%3A1")); assertEquals(false, of("ip=203.0.113.9"))
        assertEquals(null, of("ip=0.0.0.0")); assertEquals(null, of("id=1"))
        assertEquals(null, Ways.madeForSix("https://notgooglevideo.com/?ip=::1".toHttpUrl()))
        val choice = Ways.Choice().apply { six = true }
        val ways = Ways(way("4") { 200 }, way("6") { 200 }, choice)
        ways.newCall(Request.Builder().url("https://rr1.googlevideo.com/videoplayback?ip=203.0.113.9").build()).execute().close()
        assertEquals(listOf("4"), sent)
        choice.six = false
        ways.newCall(Request.Builder().url("https://rr1.googlevideo.com/videoplayback?ip=2001:db8::1").build()).execute().close()
        assertEquals(listOf("4", "6"), sent)
    }
}
