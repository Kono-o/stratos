package app.stratos

import app.stratos.data.*
import app.stratos.source.YouTube
import org.junit.Assert.*
import org.junit.Test

class EpisodeTest {
    @Test fun episodeResultsPreserveShowAndDropMalformedDuplicates() {
        val row = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"abcdefghijk"},
          "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Sample talk"}]}}},
          {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Yesterday"},{"text":" • "},
          {"text":"Show name","navigationEndpoint":{"browseEndpoint":{"browseId":"MPSP123"}}},{"text":"1:10:05"}]}}}]}}"""
        val results = YouTube.parseEpisodes(AppJson.parseToJsonElement("""[$row,$row,{"musicResponsiveListItemRenderer":{}}]"""))
        val episode = results.single()
        assertTrue(episode.isEpisode)
        assertEquals("MPSP123", episode.showId)
        assertEquals("Show name", episode.artist)
        assertEquals(4205000L, episode.durationMs)
        assertTrue(AppJson.decodeFromString<Track>(AppJson.encodeToString(episode)).isEpisode)
        assertFalse(episode.copy(releaseType = null).isEpisode)
    }

    @Test fun episodeIdCanComeFromTheOverlayPlayButton() {
        val root = AppJson.parseToJsonElement("""{"musicResponsiveListItemRenderer":{
            "overlay":{"musicItemThumbnailOverlayRenderer":{"content":{"musicPlayButtonRenderer":{
                "playNavigationEndpoint":{"watchEndpoint":{"videoId":"ABCDEFGHIJK"}}}}}},
            "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Talk"}]}}}]}}""")
        assertEquals("yt:ABCDEFGHIJK", YouTube.parseEpisodes(root).single().id)
    }

    @Test fun showChapterParsingAndRefresh() {
        val row=AppJson.parseToJsonElement("""{"musicMultiRowListItemRenderer":{
            "title":{"runs":[{"text":"Talk"}]},"onTap":{"watchEndpoint":{"videoId":"ABCDEFGHIJK"}},
            "description":{"runs":[{"text":"00:00 Start\n00:12 Intro\n00:12 Duplicate\n00:04 Early\n1:00:30 End"}]}}}""")
        val t=YouTube.parseShow(row,"MPSP123","Show").single()
        assertEquals(listOf(0L,12000L,3630000L),t.chapters.map { it.at })
        assertEquals("MPSP123",t.showId)
        val older=t.copy(id="yt:abcdefghijk")
        assertEquals(listOf(t),newEpisodes(null,listOf(t,older)))
        assertEquals(listOf(t),newEpisodes(listOf(older.id),listOf(t,older)))
        assertTrue(newEpisodes(listOf(t.id),listOf(t,older)).isEmpty())
        assertTrue(chapters("00:12 Start\n00:30 Later",21000).isEmpty())
        assertEquals(listOf(3,1),rotation(listOf(1,2,3),2,2))
        assertTrue(rotation(emptyList<Int>(),0).isEmpty())
    }

    @Test fun resumeRewindsAndCompletionScalesForShortEpisodes() {
        fun at(position: Long, duration: Long, outcome: String? = null) =
            EpisodeProgress.capture("id", position, duration, outcome, 0)
        assertEquals(47000L, at(50000, 0).resumeMs)
        assertEquals(0L, at(-100, 20000).resumeMs)
        assertFalse(at(11000, 12000).finished)
        assertTrue(at(11900, 12000).finished)
        assertFalse(at(970000, 1000000, "skip").finished)
        assertTrue(at(990000, 1000000).finished)
        assertEquals(0L, at(990000, 1000000).resumeMs)
        assertTrue(at(50000, 0, "ended").finished)
    }
}
