package app.stratos

import app.stratos.data.AppJson
import app.stratos.data.Release
import app.stratos.source.Archive
import app.stratos.source.Lrc
import app.stratos.source.LyricsSource
import app.stratos.source.YouTube
import app.stratos.source.isOpenLicence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceTest {
    @Test fun `lyrics are read with every timestamp style`() {
        val lines = Lrc.parse("[ar:Someone]\n[00:12.50]One\n[01:02.345]Three\n[00:20]Two\n[00:30.1][00:40.1]Chorus")
        assertEquals(listOf(12_500L, 20_000L, 30_100L, 40_100L, 62_345L), lines.map { it.atMs })
        assertEquals(listOf("One", "Two", "Chorus", "Chorus", "Three"), lines.map { it.text })
    }

    @Test fun `the current line follows the song`() {
        val lines = Lrc.parse("[00:10.00]a\n[00:20.00]b")
        assertEquals(-1, Lrc.lineAt(lines, 9_999))
        assertEquals(0, Lrc.lineAt(lines, 10_000))
        assertEquals(1, Lrc.lineAt(lines, 90_000))
    }

    @Test fun `titles lose upload clutter but keep remix credits`() {
        assertEquals("Song", LyricsSource.cleanTitle("Song (Official Video)"))
        assertEquals("Song (Someone Remix)", LyricsSource.cleanTitle("Song (Someone Remix) [Free Download]"))
    }

    @Test fun `only open licences allow keeping a copy`() {
        assertTrue(isOpenLicence("http://creativecommons.org/licenses/by-nc-sa/3.0/"))
        assertTrue(isOpenLicence("https://creativecommons.org/publicdomain/zero/1.0/"))
        assertFalse(isOpenLicence("All rights reserved"))
        assertFalse(isOpenLicence("https://evil.example/creativecommons.org/licenses/by/4.0/"))
        assertFalse(isOpenLicence(null))
    }

    @Test fun `an archive item becomes one track per recording, in order`() {
        val (album, tracks) = Archive.parse("x", AppJson.parseToJsonElement("""{"metadata":{"title":"LP","creator":["A","B"],"licenseurl":"http://creativecommons.org/licenses/by/3.0/","date":"2009-04-01"},
            "files":[{"name":"02 b.mp3","format":"VBR MP3","title":"Second","track":"2","length":"3:34"},
                     {"name":"01 a.flac","format":"Flac","title":"First"},
                     {"name":"01 a_64kb.mp3","format":"64Kbps MP3","original":"01 a.flac","track":"1"},
                     {"name":"01 a.ogg","format":"Ogg Vorbis","original":"01 a.flac","track":"1/2","title":"First"},
                     {"name":"01 a.mp3","format":"VBR MP3","original":"01 a.flac","track":"1/2","title":"First","length":"214.6"},
                     {"name":"cover.jpg","format":"JPEG"}]}"""))
        assertEquals("A", album.artist)
        assertEquals("2009", album.year)
        assertEquals(listOf("First", "Second"), tracks.map { it.title })
        assertEquals("ia:x/01 a.mp3", tracks[0].id)
        assertEquals(listOf(214_600L, 214_000L), tracks.map { it.durationMs })
        assertTrue(tracks.all { it.canSave })
    }

    @Test fun `odd file names still make a valid address`() =
        assertEquals("https://archive.org/download/x/a%20%23%201.mp3", Archive.streamUrl("x/a # 1.mp3"))

    @Test fun `only a higher version counts as an update`() {
        for ((a, b) in listOf("0.0.2" to "0.0.1", "0.0.10" to "0.0.9", "0.1" to "0.0.9", "1.0.0" to "0.9.9")) {
            assertTrue("$a over $b", Release.isNewer(a, b)); assertFalse("$b over $a", Release.isNewer(b, a))
        }
        assertFalse(Release.isNewer("0.0.1", "0.0.1"))
        assertFalse(Release.isNewer("0.1", "0.1.0"))
    }

    @Test fun `a release is read from GitHub without its markup`() {
        val release = Release.read(AppJson.parseToJsonElement("""{"tag_name":"v0.0.2","body":"## New\r\n- **Faster** search\n\n**Full Changelog**: https://x",
            "assets":[{"name":"stratos.apk.sha256"},{"name":"stratos.apk","size":34,"digest":"sha256:abc","browser_download_url":"https://x/stratos.apk"}]}"""))
        assertEquals(Release("0.0.2", listOf("New", "Faster search"), "https://x/stratos.apk", 34, "abc"), release)
        assertEquals(null, Release.read(AppJson.parseToJsonElement("""{"tag_name":"v0.0.2","assets":[]}""")))
    }

    @Test fun `youtube links give up their video id`() {
        for (link in listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ?si=abc",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&list=RD",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ?feature=share",
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ",
        )) assertEquals(link, "dQw4w9WgXcQ", YouTube.videoId(link))
        for (link in listOf(
            "https://example.com/watch?v=dQw4w9WgXcQ", "https://www.youtube.com/", "https://www.youtube.com/watch?v=short",
            "https://youtube.com.evil.example/watch?v=dQw4w9WgXcQ", "file:///watch?v=dQw4w9WgXcQ", "not a link", "",
        )) assertNull(link, YouTube.videoId(link))
    }

    @Test fun `youtube search results become playable songs`() {
        val root = AppJson.parseToJsonElement("""{"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
            {"itemSectionRenderer":{"contents":[
              {"videoRenderer":{"videoId":"a5uQMwRMHcs","title":{"runs":[{"text":"Daft Punk - Instant Crush "},{"text":"(Official Video)"}]},"ownerText":{"runs":[{"text":"Daft Punk"}]},"lengthText":{"simpleText":"5:40"},"thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/a5uQMwRMHcs/hq720.jpg"}]}}},
              {"videoRenderer":{"videoId":"lTRiuFIWV54","title":{"simpleText":"Live radio"},"ownerText":{"runs":[{"text":"Lofi Girl"}]}}},
              {"lockupViewModel":{"contentId":"abc"}},
              {"videoRenderer":{"videoId":"a5uQMwRMHcs","title":{"runs":[{"text":"Duplicate"}]},"lengthText":{"simpleText":"5:40"}}}
            ]}}
        ]}}}}}""")
        val found = YouTube.parseSearch(root)
        assertEquals(listOf("a5uQMwRMHcs"), found.map { it.id })
        val song = found.single()
        assertEquals("Daft Punk - Instant Crush (Official Video)", song.title)
        val track = YouTube.track(song.id, song.title, song.channel, song.seconds)
        assertEquals("yt:a5uQMwRMHcs", track.id)
        assertEquals("Instant Crush", track.title)
        assertEquals("Daft Punk", track.artist)
        assertEquals("https://www.youtube.com/watch?v=a5uQMwRMHcs", track.page)
        assertEquals(340_000L, track.durationMs)
        assertTrue(track.canSave)
    }

    @Test fun `youtube titles lose upload clutter but not the song`() {
        assertEquals("Instant Crush ft. Julian Casablancas", YouTube.cleanTitle("Daft Punk - Instant Crush (Official Video) ft. Julian Casablancas", "Daft Punk"))
        assertEquals("Blinding Lights", YouTube.cleanTitle("Blinding Lights (Official Audio)", "The Weeknd - Topic"))
        assertEquals("The Weeknd", YouTube.artistName("The Weeknd - Topic"))
        assertEquals("Someone Else - Song", YouTube.cleanTitle("Someone Else - Song (Lyrics)", "Lyric channel"))
        assertEquals("(Official Video)", YouTube.cleanTitle("(Official Video)", "Channel"))
    }

    @Test fun `youtube lengths are read in every style`() {
        assertEquals(340L, YouTube.seconds("5:40"))
        assertEquals(3_804L, YouTube.seconds("1:03:24"))
        assertEquals(42L, YouTube.seconds("0:42"))
        assertNull(YouTube.seconds("live"))
        assertNull(YouTube.seconds(""))
        assertNull(YouTube.seconds(null))
    }

    @Test fun `youtube streams pick the best audio and skip formats without an address`() {
        val root = AppJson.parseToJsonElement("""{"streamingData":{
            "adaptiveFormats":[
              {"itag":137,"url":"https://r1.googlevideo.com/videoplayback?itag=137","mimeType":"video/mp4; codecs=\"avc1.640028\"","bitrate":701270},
              {"itag":140,"url":"https://r1.googlevideo.com/videoplayback?itag=140","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":133829},
              {"itag":251,"url":"https://r1.googlevideo.com/videoplayback?itag=251","mimeType":"audio/webm; codecs=\"opus\"","bitrate":172545},
              {"itag":999,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":9999999}
            ],
            "formats":[{"itag":18,"url":"https://r1.googlevideo.com/videoplayback?itag=18","mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","bitrate":400000}]}}""")
        assertEquals("https://r1.googlevideo.com/videoplayback?itag=251", YouTube.parseStream(root))
        val muxed = AppJson.parseToJsonElement("""{"streamingData":{"adaptiveFormats":[{"itag":999,"mimeType":"audio/webm","bitrate":9999999}],
            "formats":[{"itag":18,"url":"https://r1.googlevideo.com/videoplayback?itag=18","mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","bitrate":400000}]}}""")
        assertEquals("https://r1.googlevideo.com/videoplayback?itag=18", YouTube.parseStream(muxed))
        assertNull(YouTube.parseStream(AppJson.parseToJsonElement("""{"playabilityStatus":{"status":"ERROR","reason":"Video unavailable"}}""")))
    }
}
