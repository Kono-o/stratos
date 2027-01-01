package app.stratos

import app.stratos.data.AppJson
import app.stratos.source.*
import org.junit.Assert.*
import org.junit.Test

class MusicTest {
    private fun json(input: String) = AppJson.parseToJsonElement(input)

    @Test fun radioAndPlaylistIds() {
        val root = json("""{"playlistPanelVideoRenderer":{"videoId":"01234567890","title":{"runs":[{"text":"Example"}]},"shortBylineText":{"runs":[{"text":"Artist"}]},"lengthText":{"runs":[{"text":"2:00"}]}}}""")
        assertEquals(120000L, YouTube.parseRadio(root).single().durationMs)
        val list = json("""{"musicResponsiveListItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"VLPLabcdefghij"}},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Collection"}]}}}]}}""")
        assertTrue(YouTube.parsePlaylists(list).single().isPlaylist)
    }

    @Test fun songsKeepCreditsAndAlbumLinks() {
        val row = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"abcdefghijk"},
          "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Sample"}]}}},
          {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[
            {"text":"Test","navigationEndpoint":{"browseEndpoint":{"browseId":"UCtest"}}},
            {"text":"Release","navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_test"}}},
            {"text":"3:15"},{"text":"10 plays"}]}}}]}}"""
        val track = YouTube.parseSongs(json("[$row,$row,{}]")).single()
        assertEquals("yt:abcdefghijk", track.id)
        assertEquals("yt:UCtest", track.artistId)
        assertEquals("yt:MPREb_test", track.albumId)
        assertEquals("Test", track.artist)
        assertEquals(195000L, track.durationMs)
    }

    @Test fun artistsAndReleasesAreDistinct() {
        val root = json("""[{"musicResponsiveListItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"UCartist"}},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Test"}]}}}]}},
            {"musicTwoRowItemRenderer":{"navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_record"}},
            "title":{"runs":[{"text":"Record"}]},"subtitle":{"runs":[{"text":"2025"}]}}}]""")
        val artist = YouTube.parseArtists(root).single()
        assertEquals("Test", artist.name)
        val release = YouTube.releaseCards(root, artist).single()
        assertEquals("yt:UCartist", release.artistId)
        assertEquals("2025", release.year)
        assertTrue(YouTube.parseSongs(root).isEmpty())
    }

    @Test fun timedSpansPreserveSpacesAndMilliseconds() {
        val result = TimedText.read("""<tt xmlns="http://www.w3.org/ns/ttml"><body><p begin="00:01.25"><span begin="1.25s" end="1800ms">One</span> <span begin="2s">two</span></p></body></tt>""")!!
        assertEquals("One two", result.lines.single().text)
        assertEquals(2000L, result.lines.single().cues.last().atMs)
        assertTrue(result.wordSync)
        assertEquals(result, AppJson.decodeFromString<Lyrics>(AppJson.encodeToString(result)))
    }

    @Test fun invalidXmlDoesNotResolveEntities() {
        assertTrue(runCatching { TimedText.ttml("""<!DOCTYPE tt SYSTEM "file:///unavailable"><tt/>""") }.isFailure)
    }

    @Test fun syllablesAndEnhancedLrc() {
        val a = TimedText.read("""{"lyrics":[{"time":200,"syllabus":[{"time":200,"text":"One ","duration":300},{"time":500,"text":"two"}]}]}""")!!
        val b = TimedText.read("[00:00.20]<00:00.20>One <00:00.50>two")!!
        assertEquals(a.lines, b.lines)
        assertEquals("One two", a.lines.single().text)
    }

    @Test fun chooseCompleteTimingAndRejectDrift() {
        val timed = TimedText.read("[00:01]<00:01>Test <00:02>case")!!
        val line = TimedText.read("[00:01]Test case")!!
        val late = TimedText.read("[04:00]Other version")!!
        assertEquals(timed, bestLyrics(listOf(line, timed, late), 10000))
        assertNull(bestLyrics(listOf(late), 10000))
        assertEquals(line, bestLyrics(listOf(line, TimedText.read("[00:01]<00:01>x")!!), 10000))
    }
}
