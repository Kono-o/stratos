package app.stratos

import app.stratos.data.Album
import app.stratos.data.AppJson
import app.stratos.data.ContentRange
import app.stratos.data.Release
import app.stratos.data.parseContentRange
import app.stratos.data.Track
import app.stratos.source.Hints
import app.stratos.source.Lrc
import app.stratos.source.LyricsSource
import app.stratos.source.Match
import app.stratos.source.MetaCandidate
import app.stratos.source.YouTube
import app.stratos.source.iTunesTerms
import app.stratos.source.mergeMetadata
import app.stratos.source.musicBrainzQueries
import app.stratos.source.parseITunes
import app.stratos.source.parseMusicBrainzRecording
import app.stratos.source.parseMusicBrainzSearchRow
import app.stratos.source.parseReleaseLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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




    @Test fun `only a higher version counts as an update`() {
        for ((a, b) in listOf("0.0.2" to "0.0.1", "0.0.10" to "0.0.9", "0.1" to "0.0.9", "1.0.0" to "0.9.9")) {
            assertTrue("$a over $b", Release.isNewer(a, b)); assertFalse("$b over $a", Release.isNewer(b, a))
        }
        assertFalse(Release.isNewer("0.0.1", "0.0.1"))
        assertFalse(Release.isNewer("0.1", "0.1.0"))
        assertFalse(Release.isNewer("9.0.0-beta", "0.1.0"))
        assertFalse(Release.isNewer("9.bad.0", "0.1.0"))
    }

    @Test fun `a release is read from GitHub without its markup`() {
        val release = Release.read(AppJson.parseToJsonElement("""{"tag_name":"v0.0.2","body":"## New\r\n- **Faster** search\n\n**Full Changelog**: https://x",
            "assets":[{"name":"stratos.apk.sha256"},{"name":"stratos.apk","size":34,"digest":"sha256:abc","browser_download_url":"https://x/stratos.apk"}]}"""))
        assertEquals(Release("0.0.2", listOf("New", "Faster search"), "https://x/stratos.apk", 34, "abc"), release)
        assertEquals(null, Release.read(AppJson.parseToJsonElement("""{"tag_name":"v0.0.2","assets":[]}""")))
    }

    @Test fun `youtube playlist links give up their playlist id`() {
        for (link in listOf(
            "https://www.youtube.com/playlist?list=PLSbDLF8wQ3oKcstd9ybCSv2lNm_8NTYkI",
            "https://music.youtube.com/playlist?list=OLAK5uy_k1234567890&si=abc",
            "https://m.youtube.com/playlist?list=PL1234567890",
        )) assertEquals(link, link.substringAfter("list=").substringBefore("&"), YouTube.playlistId(link))
        for (link in listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL1234567890",
            "https://youtu.be/dQw4w9WgXcQ?list=PL1234567890",
            "https://example.com/playlist?list=PL1234567890",
            "https://www.youtube.com/playlist?list=short",
            "https://www.youtube.com/playlist?list=PL123456789!",
            "https://www.youtube.com/playlist",
            "ftp://youtube.com/playlist?list=PL1234567890",
            "not a link", "",
        )) assertNull(link, YouTube.playlistId(link))
    }

    @Test fun `youtube album and playlist links give up their album key`() {
        assertEquals("MPREb_tc3z4MYeOpY", YouTube.albumKey("https://music.youtube.com/browse/MPREb_tc3z4MYeOpY"))
        assertEquals("MPREb_tc3z4MYeOpY", YouTube.albumKey("https://music.youtube.com/browse/MPREb_tc3z4MYeOpY?si=abc"))
        assertEquals("MPREb_tc3z4MYeOpY", YouTube.albumKey("https://www.youtube.com/browse/MPREb_tc3z4MYeOpY"))
        assertEquals("VLOLAK5uy_k1234567890", YouTube.albumKey("https://music.youtube.com/playlist?list=OLAK5uy_k1234567890"))
        assertEquals("VLPLSbDLF8wQ3oKcstd9ybCSv2lNm_8NTYkI", YouTube.albumKey("https://www.youtube.com/playlist?list=PLSbDLF8wQ3oKcstd9ybCSv2lNm_8NTYkI"))
        for (link in listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL1234567890",
            "https://youtu.be/dQw4w9WgXcQ",
            "https://music.youtube.com/browse/MPREb_",
            "https://music.youtube.com/browse/MPREb_bad!",
            "https://music.youtube.com/browse/UC1234567890",
            "https://music.youtube.com/browse/MPREb_tc3z4MYeOpY/extra",
            "https://example.com/browse/MPREb_tc3z4MYeOpY",
            "ftp://music.youtube.com/browse/MPREb_tc3z4MYeOpY",
            "not a link", "",
        )) assertNull(link, YouTube.albumKey(link))
    }

    @Test fun `youtube album search results become albums`() {
        val root = AppJson.parseToJsonElement("""{"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
            {"musicShelfRenderer":{"contents":[
              {"musicResponsiveListItemRenderer":{
                "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_tc3z4MYeOpY"}},
                "flexColumns":[
                  {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Random Access Memories"}]}}},
                  {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Album"},{"text":" • "},{"text":"Daft Punk"},{"text":" • "},{"text":"2013"}]}}}
                ],
                "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
                  {"url":"https://lh3.googleusercontent.com/small","width":60,"height":60},
                  {"url":"https://lh3.googleusercontent.com/big","width":544,"height":544}
                ]}}}
              }},
              {"musicResponsiveListItemRenderer":{
                "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_tc3z4MYeOpY"}},
                "flexColumns":[
                  {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Duplicate"}]}}}
                ]
              }},
              {"musicResponsiveListItemRenderer":{
                "navigationEndpoint":{"browseEndpoint":{"browseId":"UC123"}},
                "flexColumns":[
                  {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Not an album"}]}}}
                ]
              }},
              {"musicResponsiveListItemRenderer":{
                "navigationEndpoint":{"browseEndpoint":{"browseId":"MPREb_kind"}},
                "flexColumns":[
                  {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Discovery"}]}}},
                  {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Compilation"},{"text":" • "},{"text":"Various Artists"},{"text":" • "},{"text":"2001"}]}}}
                ]
              }}
            ]}}
        ]}}}}}""")
        val found = YouTube.parseAlbums(root)
        assertEquals(listOf("yt:MPREb_tc3z4MYeOpY", "yt:MPREb_kind"), found.map { it.id })
        val first = found[0]
        assertEquals("Random Access Memories", first.title)
        assertEquals("Daft Punk", first.artist)
        assertEquals("2013", first.year)
        assertEquals("https://lh3.googleusercontent.com/big", first.art)
        val second = found[1]
        assertEquals("Various Artists", second.artist)
        assertEquals("2001", second.year)
        assertNull(second.art)
        assertEquals(1, YouTube.parseAlbums(root, limit = 1).size)
    }

    @Test fun `youtube album songs keep their order and lengths`() {
        val album = Album("yt:MPREb_tc3z4MYeOpY", "Random Access Memories", "Daft Punk", art = "https://art")
        val root = AppJson.parseToJsonElement("""{"contents":{"musicShelfRenderer":{"contents":[
            {"musicResponsiveListItemRenderer":{
              "playlistItemData":{"videoId":"IluRBvnYMoY"},
              "flexColumns":[
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Give Life Back to Music"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Daft Punk"},{"text":" • "},{"text":"feat. Someone"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"50M plays"}]}}}
              ],
              "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"4:34"}]}}}]
            }},
            {"musicResponsiveListItemRenderer":{
              "playlistItemData":{"videoId":"ajGKWk0auOc"},
              "flexColumns":[
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"The Game of Love"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[]}}}
              ],
              "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"5:22"}]}}}]
            }},
            {"musicResponsiveListItemRenderer":{
              "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"No video id"}]}}}]
            }}
        ]}}}""")
        val tracks = YouTube.parseAlbumTracks(root, album)
        assertTrue(tracks.all { it.albumSlot == null })
        assertEquals(listOf("yt:IluRBvnYMoY", "yt:ajGKWk0auOc"), tracks.map { it.id })
        val first = tracks[0]
        assertEquals("Give Life Back to Music", first.title)
        assertEquals("Daft Punk", first.artist)
        assertEquals(274_000L, first.durationMs)
        assertEquals("Random Access Memories", first.album)
        assertEquals("yt:MPREb_tc3z4MYeOpY", first.albumId)
        assertEquals("https://art", first.art)
        assertEquals("https://www.youtube.com/watch?v=IluRBvnYMoY", first.page)
        assertTrue(first.canSave)
        assertEquals(1, first.trackNumber)
        val second = tracks[1]
        assertEquals("Daft Punk", second.artist)
        assertEquals(322_000L, second.durationMs)
        assertEquals(2, second.trackNumber)
    }

    @Test fun `youtube playlist pages become a playable album`() {
        val root = AppJson.parseToJsonElement("""{"microformat":{"microformatDataRenderer":{"title":"Random Access Memories",
            "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/abc/hqdefault.jpg","width":480,"height":360}]}}},
            "playlistHeaderRenderer":{"subtitle":{"simpleText":"Daft Punk • Album"}}}""")
        val videos = listOf(
            lockup("IluRBvnYMoY", "Daft Punk - Give Life Back to Music (Official Audio)", "Daft Punk", "4:34"),
            lockup("ajGKWk0auOc", "The Game of Love", "Daft Punk", "5:22"),
        )
        val (album, tracks) = YouTube.parsePlaylist(root, videos, "PLSbDLF8wQ3oKcstd9ybCSv2lNm_8NTYkI")
        assertEquals("yt:VLPLSbDLF8wQ3oKcstd9ybCSv2lNm_8NTYkI", album.id)
        assertEquals("Random Access Memories", album.title)
        assertEquals("Daft Punk", album.artist)
        assertEquals("https://i.ytimg.com/vi/abc/hqdefault.jpg", album.art)
        assertTrue(album.isPlaylist)
        assertEquals(listOf("yt:IluRBvnYMoY", "yt:ajGKWk0auOc"), tracks.map { it.id })
        val first = tracks.single { it.id == "yt:IluRBvnYMoY" }
        assertEquals("Give Life Back to Music", first.title)
        assertEquals("Daft Punk", first.artist)
        assertEquals(274_000L, first.durationMs)
        assertEquals("Random Access Memories", first.album)
        assertEquals(album.id, first.albumId)
        assertEquals(album.art, first.art)
        assertEquals("https://www.youtube.com/watch?v=IluRBvnYMoY", first.page)
        assertTrue(first.canSave)

        val releaseRoot = AppJson.parseToJsonElement("""{"playlistHeaderRenderer":{"subtitle":{"simpleText":"Daft Punk - Topic • Album"}}}""")
        val (release, _) = YouTube.parsePlaylist(releaseRoot, emptyList(), "OLAK5uy_k1234567890")
        assertEquals("Daft Punk", release.artist)
        assertFalse(release.isPlaylist)
        val owned = AppJson.parseToJsonElement("""{"videoOwnerRenderer":{"title":{"runs":[{"text":"Someone"}]}}}""")
        assertEquals("Someone", YouTube.parsePlaylist(owned, emptyList(), "PL1234567890").first.artist)
        assertEquals("YouTube playlist", YouTube.parsePlaylist(owned, emptyList(), "PL1234567890").first.title)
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

    @Test fun `youtube search reads video lockups in order next to classic rows`() {
        fun lockup(id: String, title: String, channel: String, badge: String, type: String = "LOCKUP_CONTENT_TYPE_VIDEO") =
            """{"lockupViewModel":{"contentType":"$type","contentId":"$id",
                "metadata":{"lockupMetadataViewModel":{"title":{"content":"$title"},
                  "metadata":{"contentMetadataViewModel":{"metadataRows":[{"metadataParts":[{"text":{"content":"$channel"}}]}]}}}},
                "contentImage":{"thumbnailViewModel":{"overlays":[{"thumbnailOverlayBadgeViewModel":{"thumbnailBadges":[{"thumbnailBadgeViewModel":{"text":"$badge"}}]}}]}}}}"""
        val root = AppJson.parseToJsonElement("""{"contents":[{"horizontalShelfViewModel":{"items":[
            ${lockup("a5uQMwRMHcs", "Daft Punk - Instant Crush", "Daft Punk", "5:40")},
            ${lockup("PL1234567890", "A playlist", "Someone", "12 songs", "LOCKUP_CONTENT_TYPE_PLAYLIST")},
            ${lockup("jfKfPfyJRdk", "Live radio", "Lofi Girl", "LIVE")}
        ]}},{"itemSectionRenderer":{"contents":[
            {"videoRenderer":{"videoId":"FGBhQbmPwH8","title":{"runs":[{"text":"One More Time"}]},"ownerText":{"runs":[{"text":"Daft Punk"}]},"lengthText":{"simpleText":"5:20"}}},
            {"videoRenderer":{"videoId":"a5uQMwRMHcs","title":{"runs":[{"text":"Duplicate result"}]},"lengthText":{"simpleText":"5:40"}}}
        ]}}]}""")
        val found = YouTube.parseSearch(root)
        assertEquals(listOf("a5uQMwRMHcs", "FGBhQbmPwH8"), found.map { it.id })
        assertEquals("Daft Punk - Instant Crush", found[0].title)
        assertEquals("Daft Punk", found[0].channel)
        assertEquals(340L, found[0].seconds)
        assertEquals("One More Time", found[1].title)
        assertEquals(320L, found[1].seconds)
        assertEquals(1, YouTube.parseSearch(root, limit = 1).size)
    }

    @Test fun `youtube refusals are reported in plain words`() {
        assertTrue("too many" in YouTube.httpMessage(429))
        assertTrue("trouble" in YouTube.httpMessage(503))
        assertTrue("find" in YouTube.httpMessage(404))
        assertTrue("another network" in YouTube.httpMessage(403))
        assertTrue("451" in YouTube.httpMessage(451))
    }

    @Test fun `youtube titles lose upload clutter but not the song`() {
        assertEquals("Instant Crush ft. Julian Casablancas", YouTube.cleanTitle("Daft Punk - Instant Crush (Official Video) ft. Julian Casablancas", "Daft Punk"))
        assertEquals("Blinding Lights", YouTube.cleanTitle("Blinding Lights (Official Audio)", "The Weeknd - Topic"))
        assertEquals("The Weeknd", YouTube.artistName("The Weeknd - Topic"))
        assertEquals("Someone Else - Song", YouTube.cleanTitle("Someone Else - Song (Lyrics)", "Lyric channel"))
        assertEquals("(Official Video)", YouTube.cleanTitle("(Official Video)", "Channel"))
        // The artist before the dash is recognised through VEVO and Topic channel names.
        assertEquals("Instant Crush", YouTube.cleanTitle("Daft Punk - Instant Crush (Official Video)", "DaftPunkVEVO"))
        assertEquals("Instant Crush", YouTube.cleanTitle("Daft Punk - Instant Crush", "Daft Punk - Topic"))
        assertEquals("Blinding Lights", YouTube.cleanTitle("Blinding Lights (Music Video)", "The Weeknd"))
        assertEquals("Song", YouTube.cleanTitle("Song (Lyric Video)", "Artist"))
        assertEquals("Song", YouTube.cleanTitle("Song (Remastered 2011)", "Artist"))
        assertEquals("Song", YouTube.cleanTitle("Song - Lyric Video", "Artist"))
        assertEquals("DaftPunk", YouTube.artistName("DaftPunkVEVO"))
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

    @Test fun `youtube streams skip surround sound the phone cannot decode`() {
        val root = AppJson.parseToJsonElement("""{"streamingData":{
            "adaptiveFormats":[
              {"itag":328,"url":"https://r1.googlevideo.com/ec3","mimeType":"audio/mp4; codecs=\"ec-3\"","bitrate":768000},
              {"itag":140,"url":"https://r1.googlevideo.com/m4a","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":130677},
              {"itag":251,"url":"https://r1.googlevideo.com/opus","mimeType":"audio/webm; codecs=\"opus\"","bitrate":159872}
            ],
            "formats":[
              {"itag":18,"url":"https://r1.googlevideo.com/muxed","mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","bitrate":400000}
            ]}}""")
        assertEquals("https://r1.googlevideo.com/opus", YouTube.parseStream(root))
        val surroundOnly = AppJson.parseToJsonElement("""{"streamingData":{
            "adaptiveFormats":[{"itag":328,"url":"https://r1.googlevideo.com/ec3","mimeType":"audio/mp4; codecs=\"ec-3\"","bitrate":768000}],
            "formats":[{"itag":18,"url":"https://r1.googlevideo.com/muxed","mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","bitrate":400000}]}}""")
        assertEquals("https://r1.googlevideo.com/muxed", YouTube.parseStream(surroundOnly))
        val silent = AppJson.parseToJsonElement("""{"streamingData":{
            "adaptiveFormats":[{"itag":328,"url":"https://r1.googlevideo.com/ec3","mimeType":"audio/mp4; codecs=\"ac-3\"","bitrate":768000}],
            "formats":[{"itag":137,"url":"https://r1.googlevideo.com/video","mimeType":"video/mp4; codecs=\"avc1.640028\"","bitrate":701270}]}}""")
        assertNull(YouTube.parseStream(silent))
    }

    @Test fun `visitor ids are decoded from the watch page`() {
        assertEquals("abc=", YouTube.visitorFromPage("""{"visitorData":"abc\u003d"}"""))
        assertEquals("a&b/c", YouTube.visitorFromPage("""{"VISITOR_DATA":"a\u0026b\/c"}"""))
        assertNull(YouTube.visitorFromPage("no visitor here"))
    }

    @Test fun `download ranges are read and checked`() {
        assertEquals(ContentRange(0, 1000), parseContentRange("bytes 0-99/1000"))
        assertEquals(ContentRange(100, 1000), parseContentRange("Bytes 100-199/1000"))
        assertEquals(ContentRange(100, null), parseContentRange("bytes 100-199/*"))
        assertEquals(ContentRange(0, 1), parseContentRange("bytes 0-0/1"))
        for (bad in listOf(null, "", "items 0-9/10", "bytes 10-9/100", "bytes 0-100/100", "bytes 0-99", "bytes -1-9/10")) {
            assertNull(bad, parseContentRange(bad))
        }
    }

    // ---- Song details ----

    private val itunesJson = AppJson.parseToJsonElement("""{"resultCount":1,"results":[
        {"wrapperType":"track","kind":"song","trackName":"Instant Crush","artistName":"Daft Punk & Julian Casablancas","collectionName":"Random Access Memories","collectionArtistName":"Daft Punk","trackTimeMillis":337560,"releaseDate":"2013-05-17T07:00:00Z","primaryGenreName":"Electronic","trackExplicitness":"notExplicit","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/x/100x100bb.jpg","trackNumber":8,"discNumber":1,"trackCount":13,"discCount":1},
        {"wrapperType":"collection","collectionName":"Not a song"}]}""")

    private val brainzJson = AppJson.parseToJsonElement("""{
        "id":"924d395e-d5a8-4391-b907-684c78c34f99","title":"Instant Crush","length":337560,
        "artist-credit":[{"name":"Daft Punk","joinphrase":" & "},{"name":"Julian Casablancas"}],
        "isrcs":["USSM11302063"],
        "genres":[{"name":"Electronic","count":3}],
        "tags":[{"name":"electronic","count":5},{"name":"french touch","count":4},{"name":"unused","count":0}],
        "relations":[
            {"type":"producer","artist":{"name":"Thomas Bangalter"}},
            {"type":"performance","work":{"id":"w1","relations":[{"type":"composer","artist":{"name":"Guy-Manuel de Homem-Christo"}}]}}
        ],
        "releases":[
            {"id":"reissue","title":"Random Access Memories (Deluxe)","status":"Official","date":"2023-05-12","artist-credit":[{"name":"Daft Punk"}],"release-group":{"primary-type":"Album","first-release-date":"2023-05-12"}},
            {"id":"orig","title":"Random Access Memories","status":"Official","date":"2013-05-17","artist-credit":[{"name":"Daft Punk"}],"release-group":{"primary-type":"Album","first-release-date":"2013-05-17"},"label-info":[{"label":{"name":"Columbia"}}],"media":[{"position":1,"track-count":13,"track":[{"number":"8","title":"Instant Crush"}]}]},
            {"id":"bootleg","title":"Random Access Memories","status":"Bootleg","date":"2013-05-20","release-group":{"primary-type":"Album","first-release-date":"2013-05-20"}}
        ]}""")

    @Test fun `itunes results become clean candidates with large artwork`() {
        val list = parseITunes(itunesJson)
        assertEquals(1, list.size)
        val c = list[0]
        assertEquals("Instant Crush", c.title)
        assertEquals("Daft Punk & Julian Casablancas", c.artist)
        assertEquals("Random Access Memories", c.album)
        assertEquals("Daft Punk", c.albumArtist)
        assertEquals("2013-05-17", c.releaseDate)
        assertEquals(337_560L, c.durationMs)
        assertEquals(listOf("Electronic"), c.genres)
        assertEquals(false, c.explicit)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/x/600x600bb.jpg", c.art)
        assertEquals(8, c.trackNumber)
        assertEquals(13, c.trackCount)
        assertEquals(1, c.discCount)
    }

    @Test fun `musicbrainz search rows carry the release to look up`() {
        val c = parseMusicBrainzSearchRow(AppJson.parseToJsonElement("""{"id":"mbid1","title":"Instant Crush","length":337560,
            "artist-credit":[{"name":"Daft Punk","joinphrase":" & "},{"name":"Julian Casablancas"}],
            "releases":[{"id":"rel1","title":"Random Access Memories","status":"Official","date":"2013-05-17"}]}"""))!!
        assertEquals("Instant Crush", c.title)
        assertEquals("Daft Punk & Julian Casablancas", c.artist)
        assertEquals("Random Access Memories", c.album)
        assertEquals("2013-05-17", c.releaseDate)
        assertEquals("rel1", c.releaseMbid)
        assertEquals(337_560L, c.durationMs)
    }

    @Test fun `musicbrainz lookup gives genres tags isrc credits label and the original release`() {
        val c = parseMusicBrainzRecording(brainzJson, "Random Access Memories")!!
        assertEquals("Daft Punk & Julian Casablancas", c.artist)
        assertEquals("Random Access Memories", c.album)
        assertEquals("Daft Punk", c.albumArtist)
        assertEquals("orig", c.releaseMbid)
        assertEquals("2013-05-17", c.releaseDate)
        assertEquals("Album", c.releaseType)
        assertEquals("USSM11302063", c.isrc)
        assertEquals("Columbia", c.label)
        assertEquals(8, c.trackNumber)
        assertEquals(1, c.discNumber)
        assertEquals(listOf("Electronic"), c.genres)
        assertEquals(listOf("electronic", "french touch"), c.tags)
        assertTrue(c.credits.contains("Producer: Thomas Bangalter"))
        assertTrue(c.credits.contains("Composer: Guy-Manuel de Homem-Christo"))
        assertEquals("924d395e-d5a8-4391-b907-684c78c34f99", c.mbid)
    }

    @Test fun `a youtube track is enriched from both databases without losing its own details`() {
        val track = Track(
            id = "yt:abc", title = "Instant Crush", artist = "Daft Punk", album = "Random Access Memories", albumId = "yt:MPREb_x",
            art = "https://i.ytimg.com/vi/abc/mqdefault.jpg", durationMs = 337_000, canSave = true, page = "https://www.youtube.com/watch?v=abc",
        )
        val brainz = parseMusicBrainzRecording(brainzJson, track.album)
        val itunes = parseITunes(itunesJson).first()
        val merged = mergeMetadata(track, brainz, itunes)
        assertEquals("Daft Punk & Julian Casablancas", merged.artist)
        assertEquals("Daft Punk", merged.albumArtist)
        assertEquals("Random Access Memories", merged.album)
        assertEquals("yt:MPREb_x", merged.albumId)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/x/600x600bb.jpg", merged.art)
        assertEquals(listOf("Electronic"), merged.genres)
        assertEquals("Electronic", merged.genre)
        assertEquals(listOf("french touch"), merged.tags)
        assertEquals("2013-05-17", merged.releaseDate)
        assertEquals(2013, merged.releaseYear)
        assertEquals("The 2010s", merged.era)
        assertEquals("Album", merged.releaseType)
        assertEquals("USSM11302063", merged.isrc)
        assertEquals("Columbia", merged.label)
        assertEquals(false, merged.explicit)
        assertEquals(8, merged.trackNumber)
        assertEquals("924d395e-d5a8-4391-b907-684c78c34f99", merged.mbid)
        assertEquals("orig", merged.releaseMbid)
        assertEquals("MusicBrainz, iTunes", merged.metadataSource)
        assertEquals(337_000L, merged.durationMs)
        assertTrue(merged.enrichedAt > 0)
        assertTrue(merged.credits.any { it.startsWith("Producer: ") })
        // Art that was already good is never replaced by a YouTube thumbnail or another lookup.
        val kept = mergeMetadata(track.copy(art = "https://example.com/cover.jpg"), brainz, itunes)
        assertEquals("https://example.com/cover.jpg", kept.art)
    }

    @Test fun `a song finds its decade`() {
        assertEquals("The '90s", Track("x:1", "a", "b", releaseDate = "1997-05-21").era)
        assertEquals("The 2010s", Track("x:1", "a", "b", releaseDate = "2013").era)
        assertEquals("The '60s", Track("x:1", "a", "b", releaseDate = "1965-01-01").era)
        assertNull(Track("x:1", "a", "b", releaseDate = "unknown").releaseYear)
    }

    @Test fun `matching prefers the right recording and rejects other versions`() {
        val studio = MetaCandidate("Instant Crush", "Daft Punk & Julian Casablancas", durationMs = 337_560, source = "test")
        val upload = "Daft Punk - Instant Crush (Official Video)"
        assertTrue(Match.score(upload, "Daft Punk", 337_000, studio) >= Match.MIN)
        assertTrue(Match.score("Instant Crush", "Daft Punk", 337_560, studio) >= 90)
        // Channel names like DaftPunkVEVO still identify the artist.
        assertTrue(Match.score("Instant Crush", "DaftPunkVEVO", 337_560, studio) >= Match.MIN)
        // A live take should not stand in for the studio recording.
        val live = Match.score("Instant Crush (Live)", "Daft Punk", 337_560, studio)
        assertTrue("live scored $live", live < Match.MIN)
        // A different song is rejected even with the same artist and length.
        val wrong = Match.score("One More Time", "Daft Punk", 337_560, studio)
        assertTrue("wrong scored $wrong", wrong < Match.MIN)
        val vevo = Match.score("Instant Crush", "DaftPunkVEVO", 337_560, studio)
        assertTrue("vevo scored $vevo", vevo >= 90)
        assertEquals(setOf("remix"), Match.versions("Song (Someone Remix)"))
        assertEquals("song", Match.core("Song (Someone Remix)"))
        assertEquals("song", Match.core("Song (Official Video) [HD]"))
    }

    @Test fun `lyrics pick the synced entry for the right version`() {
        val hits = LyricsSource.parseHits(AppJson.parseToJsonElement("""[
            {"id":1,"trackName":"My Song","artistName":"The Band","albumName":"LP","duration":200.0,"instrumental":false,"syncedLyrics":"[00:01.00]One","plainLyrics":"One","hasWordSync":false},
            {"id":2,"trackName":"My Song","artistName":"The Band","duration":200.5,"instrumental":false,"syncedLyrics":null,"plainLyrics":"One","hasWordSync":false},
            {"id":3,"trackName":"My Song","artistName":"The Band","duration":200.0,"instrumental":true,"syncedLyrics":null,"plainLyrics":null,"hasWordSync":false}
        ]"""))
        val chosen = LyricsSource.pickHits(hits, "My Song", "The Band", "LP", 200_000)!!
        assertEquals("1", chosen.id)
        assertNotNull(chosen.synced)
    }

    @Test fun `instrumental recordings and loose lengths are handled`() {
        val instrumental = LyricsSource.parseHits(AppJson.parseToJsonElement("""[
            {"id":9,"trackName":"Prelude","artistName":"Composer","duration":120.0,"instrumental":true,"syncedLyrics":null,"plainLyrics":null}
        ]"""))
        assertTrue(LyricsSource.pickHits(instrumental, "Prelude", "Composer", null, 120_000)!!.instrumental)
        // A live upload with a long intro: exact title and artist still win when the length is well off.
        val live = LyricsSource.parseHits(AppJson.parseToJsonElement("""[
            {"id":5,"trackName":"My Song","artistName":"The Band","duration":260.0,"syncedLyrics":"[00:01.00]One","plainLyrics":"One"}
        ]"""))
        assertEquals("5", LyricsSource.pickHits(live, "The Band - My Song", "", null, 200_000)!!.id)
        // A different song at that length is still not accepted.
        assertNull(LyricsSource.pickHits(live, "Another Song", "", null, 200_000))
    }

    @Test fun `upload clutter is removed from titles for lookup`() {
        assertEquals("Song", LyricsSource.cleanTitle("Song (Official Music Video)"))
        assertEquals("Song", LyricsSource.cleanTitle("Song (feat. Guest)"))
        assertEquals("Song", LyricsSource.cleanTitle("Song - Official Video"))
        assertEquals("Song (Someone Remix)", LyricsSource.cleanTitle("Song (Someone Remix)"))
        assertEquals("Song", LyricsSource.cleanTitle("Song (Music Video)"))
        assertEquals("Song", LyricsSource.cleanTitle("Song (Remastered 2011)"))
        assertEquals("Song", LyricsSource.cleanTitle("Song - Lyric Video"))
    }

    @Test fun `lookup hints clean youtube channel names and build searches`() {
        val vevo = Hints.of(Track("yt:a", "Instant Crush", "DaftPunkVEVO"))
        assertEquals("Instant Crush", vevo.title)
        assertEquals("Daft Punk", vevo.artist)
        assertEquals(listOf("Daft Punk", "DaftPunk"), vevo.searchArtists)
        assertEquals("recording:\"Instant Crush\" AND (artist:\"Daft Punk\" OR artist:\"DaftPunk\")", musicBrainzQueries(vevo).first())
        assertEquals("Instant Crush Daft Punk", iTunesTerms(vevo).first())

        // "Artist - Song" uploads keep the artist written in the title, even when the channel is VEVO.
        val dashed = Hints.of(Track("yt:b", "Daft Punk - Instant Crush (Official Video)", "DaftPunkVEVO"))
        assertEquals("Instant Crush", dashed.title)
        assertEquals("Daft Punk", dashed.artist)
        assertEquals("Daft Punk", dashed.searchArtists.first())

        // A bare YouTube channel still gets an artist from the title.
        val unknown = Hints.of(Track("yt:c", "Daft Punk - Instant Crush", "YouTube"))
        assertEquals("Instant Crush", unknown.title)
        assertEquals("Daft Punk", unknown.artist)

        // A dash inside a real song title is not mistaken for an artist.
        val subtitle = Hints.of(Track("yt:d", "Song - Part 2", "The Band"))
        assertEquals("Song - Part 2", subtitle.title)
        assertEquals("The Band", subtitle.artist)

        // With one artist the query needs no parentheses.
        val single = Hints("Song", "The Band", null, 0, listOf("The Band"))
        assertEquals("recording:\"Song\" AND artist:\"The Band\"", musicBrainzQueries(single).first())
    }

    @Test fun `musicbrainz media gives the disc and track position and labels come from release`() {
        val json = AppJson.parseToJsonElement("""{
            "id":"rec","title":"Instant Crush","length":337560,
            "artist-credit":[{"name":"Daft Punk"}],
            "releases":[{"id":"rel","title":"Random Access Memories","status":"Official","date":"2013-05-17",
              "release-group":{"primary-type":"Album","first-release-date":"2013-05-17"},
              "media":[
                {"position":1,"track-count":13,"tracks":[{"number":"8","title":"Instant Crush","length":337560}]},
                {"position":2,"track-count":4,"tracks":[{"number":"2","title":"Bonus"}]}
              ]}]}""")
        val c = parseMusicBrainzRecording(json)!!
        assertEquals(8, c.trackNumber)
        assertEquals(1, c.discNumber)
        assertEquals(13, c.trackCount)
        assertEquals(2, c.discCount)
        assertNull(c.label)
        assertEquals("Columbia", parseReleaseLabel(AppJson.parseToJsonElement("""{"label-info":[{"label":{"name":"Columbia"}},{"label":{"name":"Columbia"}}]}""")))
        assertNull(parseReleaseLabel(AppJson.parseToJsonElement("""{"label-info":[]}""")))
    }

    @Test fun `merging keeps native genres source names and the original release era`() {
        val track = Track(
            "yt:z", "Daft Punk - Instant Crush", "DaftPunkVEVO",
            genres = listOf("French House"), releaseDate = "2023", metadataSource = "YouTube Music", durationMs = 337_560,
        )
        val brainz = parseMusicBrainzRecording(brainzJson, track.album)
        val itunes = parseITunes(itunesJson).first()
        val merged = mergeMetadata(track, brainz, itunes)
        assertEquals("Instant Crush", merged.title)
        assertEquals(listOf("French House", "Electronic"), merged.genres)
        assertEquals("French House", merged.genre)
        assertEquals("YouTube Music, MusicBrainz, iTunes", merged.metadataSource)
        assertEquals("2013-05-17", merged.releaseDate)
        assertEquals(13, merged.trackCount)
        assertEquals(1, merged.discCount)

        // A year-only MusicBrainz date from 1997 beats a remaster album's 2023 date.
        val old = MetaCandidate("Song", "The Band", releaseDate = "1997", source = "MusicBrainz")
        val remaster = MetaCandidate("Song", "The Band", releaseDate = "2023-05-12", releaseType = "Album", source = "iTunes")
        assertEquals("1997", mergeMetadata(Track("yt:r", "Song", "The Band", releaseDate = "2023"), old, remaster).releaseDate)
        // The most precise date wins within the same year.
        val dated = mergeMetadata(Track("yt:d", "Song", "The Band", releaseDate = "1997"), old, remaster.copy(releaseDate = "1997-08-01"))
        assertEquals("1997-08-01", dated.releaseDate)
    }
}

private fun lockup(id: String, name: String, channel: String, length: String) = AppJson.parseToJsonElement("""
    {"contentType":"LOCKUP_CONTENT_TYPE_VIDEO","contentId":"$id",
     "metadata":{"lockupMetadataViewModel":{"title":{"content":"$name"},"metadata":{"contentMetadataViewModel":{"metadataRows":[{"metadataParts":[{"text":{"content":"$channel"}}]}]}}}},
     "contentImage":{"thumbnailViewModel":{"overlays":[{"thumbnailOverlayBadgeViewModel":{"thumbnailBadges":[{"thumbnailBadgeViewModel":{"text":"$length"}}]}}]}}}
""".trimIndent())
