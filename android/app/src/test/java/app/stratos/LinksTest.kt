package app.stratos

import app.stratos.cloud.Address
import app.stratos.cloud.LinkDraft
import app.stratos.cloud.Shareable
import app.stratos.data.Album
import app.stratos.data.AppJson
import app.stratos.data.Settings
import app.stratos.data.Track
import app.stratos.source.CoverArt
import app.stratos.source.MovingCovers
import app.stratos.source.PopularAlbums
import app.stratos.source.YouTube
import app.stratos.source.newest
import app.stratos.ui.homeOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    private val site = "https://music.example"
    private val list = "0b7e3f0e-5d1c-4b7a-9f0e-1a2b3c4d5e6f"
    private fun of(text: String) = Address.of(text, site)

    @Test fun `every address the site hands out opens the right thing`() {
        assertEquals(Address.Link("road-trip"), of("$site/s/road-trip"))
        assertEquals(Address.Link("road-trip"), of("stratos://open/s/road-trip"))
        assertEquals(Address.Link("road-trip"), of(" $site/s/Road-Trip/?utm=1#x "))
        assertEquals(Address.Song("yt:dQw4w9WgXcQ"), of("$site/song/dQw4w9WgXcQ"))
        assertEquals(Address.Playlist(list), of("$site/playlist/$list"))
        assertEquals(Address.Playlist(list), of("$site/playlist?x=1&id=$list"))
        assertEquals(Address.Playlist(list), of("stratos://playlist/$list"))
        assertEquals(Address.Person("ada_1"), of("$site/@Ada_1"))
        assertEquals(Address.Person("ada_1"), of("stratos://open/@ada_1"))
    }

    @Test fun `other addresses are left alone`() {
        for (text in listOf("", "https://youtube.com/watch?v=dQw4w9WgXcQ", "$site.evil.com/s/abc", "$site/", "$site/s/", "$site/s/../api", "$site/s/a/b", "$site/song/short",
            "$site/playlist/nope", "$site/playlist", "$site/@", "$site/privacy", "stratos://playlist/", "stratos://open/", "javascript:alert(1)")) assertNull(text, of(text))
        assertNull(Address.of("https:///s/abc", ""))
    }

    @Test fun `a link never carries this phone's own files`() {
        val mine = Track("local:1", "Demo", "Me", art = "file:///data/cover.jpg")
        val song = Track("yt:dQw4w9WgXcQ", "Song", "Someone", art = "content://x", durationMs = -5)
        val draft = Shareable.playlist(list, "Mix", listOf(mine, song))
        assertEquals(listOf("yt:dQw4w9WgXcQ"), draft.tracks.map { it.id })
        assertNull(draft.art)
        assertEquals(0L, draft.tracks.single().durationMs)
        assertEquals(300, Shareable.playlist(list, "Long", List(900) { song }).tracks.size)
    }

    @Test fun `what the server must be told is always written out`() {
        val text = AppJson.encodeToString(LinkDraft("song", "yt:dQw4w9WgXcQ", "Song", signed = true))
        assertTrue(text, text.contains("\"signed\":true"))
        assertFalse(text, text.contains("slug") || text.contains("hours"))
    }

    @Test fun `covers are asked for at the size they're shown`() {
        val small = "https://lh3.googleusercontent.com/abc=w120-h120-l90-rj"
        assertEquals("https://lh3.googleusercontent.com/abc=w1200-h1200-l90-rj", CoverArt.at(small, 1200))
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/a/b.jpg/544x544bb.jpg", CoverArt.at("https://is1-ssl.mzstatic.com/image/thumb/a/b.jpg/100x100bb.jpg", 544))
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg", CoverArt.at("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", 544))
        assertEquals("https://example.com/a.jpg", CoverArt.at("https://example.com/a.jpg", 1200))
        assertEquals(listOf(226, 226, 544, 1200, 1200), listOf(50, 226, 480, 900, 4000).map(CoverArt::step))
        assertEquals(listOf("https://example.com/a.jpg"), CoverArt.all("https://example.com/a.jpg"))
    }

    @Test fun `a moving cover only goes on its own album`() {
        assertTrue(MovingCovers.matches("Discovery", "Daft Punk", "Discovery", "Daft Punk"))
        assertTrue(MovingCovers.related("Lateralus", "Lateralus (Remastered Edition)"))
        assertTrue(MovingCovers.related("Aashiqui 2", "Aashiqui 2 (Original Motion Picture Soundtrack)"))
        assertFalse(MovingCovers.related("Blue", "Bluebird")); assertFalse(MovingCovers.related("Lateralus", "Undertow"))
        assertTrue(MovingCovers.matches("Blue (Deluxe Edition)", "Ada, Bo", "Blue - Single", "Ada & Bo"))
        assertFalse(MovingCovers.matches("Discovery", "Daft Punk", "Discovery", "Mr Nobody"))
        assertFalse(MovingCovers.matches("Discovery", "Daft Punk", "Discovery Live", "Daft Punk"))
        fun page(address: String) = """<script type="application/json" id="serialized-server-data">{"data":[{"x":{"motionDetailSquare":{"video":"$address"}}},{"motionDetailSquare":{"video":"https://mvod.itunes.apple.com/other.m3u8"}}]}</script>"""
        assertEquals("https://mvod.itunes.apple.com/a/b.m3u8", MovingCovers.film(page("https://mvod.itunes.apple.com/a/b.m3u8")))
        assertNull(MovingCovers.film(page("https://evil.example/a.m3u8")))
        assertNull(MovingCovers.film("<html></html>"))
    }

    @Test fun `genre songs come from a list about that genre, and a recent one`() {
        fun list(title: String) = Album("yt:VL$title", title, "YouTube Music", isPlaylist = true)
        val pop = listOf(list("Pop's Biggest Hits"), list("Pop Hits 2025"), list("Pop Hits 2026"), list("Pop Hits 2012"))
        assertEquals("Pop Hits 2026", YouTube.pickEditorial(pop, "Pop", 2026)?.title)
        assertEquals("Pop's Biggest Hits", YouTube.pickEditorial(pop.filterNot { "202" in it.title }, "Pop", 2026)?.title)
        assertNull(YouTube.pickEditorial(pop, "World", 2026))
        assertEquals("Pop's Biggest Hits", YouTube.pickEditorial(pop.take(1), "", 2026)?.title)
        assertNull(YouTube.pickEditorial(emptyList(), "", 2026))
    }

    @Test fun `new releases are recent, and no artist fills the list`() {
        fun album(id: String, year: String?) = Album(id, id, "A", year = year)
        val found = newest(listOf(listOf(album("a1", "2026"), album("a2", "2026"), album("a3", "2026")), listOf(album("b1", "2025"), album("b0", "2019")), listOf(album("c", null))), 2026)
        assertEquals(listOf("a1", "a2", "b1"), found.map { it.id })
    }

    @Test fun `the chart survives odd rows`() {
        val root = AppJson.parseToJsonElement("""{"feed":{"results":[{"id":"1","name":"One","artistName":"Ada","artworkUrl100":"https://is1.mzstatic.com/x/100x100bb.jpg","releaseDate":"2026-03-01"},{"id":"2"},{"id":"1","name":"One","artistName":"Ada"}]}}""")
        assertEquals(listOf("2026"), PopularAlbums.parse(root).map { it.year })
        assertEquals(emptyList<Album>(), PopularAlbums.parse(AppJson.parseToJsonElement("[]")))
    }

    @Test fun `Home keeps every part, in the order chosen`() {
        val order = homeOrder(Settings(homeOrder = listOf("chart", "gone", "albums", "chart")))
        assertEquals(listOf("chart", "albums"), order.take(2))
        assertEquals(homeOrder(Settings()).toSet(), order.toSet())
        assertEquals(order.size, order.toSet().size)
    }
}
