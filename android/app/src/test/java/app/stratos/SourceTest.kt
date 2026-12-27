package app.stratos

import app.stratos.data.AppJson
import app.stratos.data.Release
import app.stratos.source.Archive
import app.stratos.source.Lrc
import app.stratos.source.LyricsSource
import app.stratos.source.isOpenLicence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
