package app.stratos

import app.stratos.cloud.batches
import app.stratos.cloud.forSync
import app.stratos.cloud.storable
import app.stratos.data.AppJson
import app.stratos.data.Track
import app.stratos.data.playlistIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncShapeTest {
    @Test fun textNeverEndsInHalfAnEmoji() {
        assertEquals("ab", "a\u0000b".storable())
        assertEquals("a\uFFFDb", "a\uD83Db".storable())
        assertEquals("\uFFFD", "\uDE00".storable())
        assertEquals("a😀", "a😀".storable(3))
        assertEquals("a", "a😀".storable(2))
        assertEquals("", "😀".storable(1))
    }

    @Test fun oddSongsFitTheServerLimits() {
        val song = Track("yt:1", "t".repeat(900), "a".repeat(900), artistId = "", album = "b".repeat(900), albumId = "x".repeat(700),
            art = "https://" + "i".repeat(1000), durationMs = -1, genre = "g".repeat(200), tags = List(150) { "s".repeat(200) }).forSync()
        assertEquals(listOf(400, 400, 400, 100, 100), listOf(song.title, song.artist, song.album!!, song.genre!!, song.tags[0]).map { it.length })
        assertNull(song.artistId); assertNull(song.albumId); assertNull(song.art)
        assertEquals(0L, song.durationMs)
        assertEquals(100, song.tags.size)
        assertNull(Track("yt:1", "a", "b", art = "file:///cover").forSync().art)
    }

    @Test fun nestedJsonIsCleaned() {
        val raw = AppJson.parseToJsonElement("""{"a\u0000":["x\u0000y",1,null,true]}""")
        assertEquals("""{"a":["xy",1,null,true]}""", raw.storable().toString())
    }

    @Test fun batchesRespectBothLimitsAndKeepOrder() {
        assertEquals(emptyList<List<Int>>(), emptyList<Int>().batches(2, 10) { it })
        assertEquals(listOf(listOf(1, 2), listOf(3)), listOf(1, 2, 3).batches(2, 10) { it })
        assertEquals(listOf(listOf(4), listOf(50), listOf(5, 5), listOf(1)), listOf(4, 50, 5, 5, 1).batches(9, 10) { it })
    }

    @Test fun damagedListsReadAsEmpty() {
        assertEquals(emptyList<String>(), "[oops".playlistIds())
        assertEquals(listOf("a"), """["a"]""".playlistIds())
    }
}
