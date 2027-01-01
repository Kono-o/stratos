package app.stratos

import app.stratos.data.*
import org.junit.Assert.*
import org.junit.Test

class AlbumLinksTest {
    private val release = "yt:MPREb_test"
    private fun song(n: Int) = Track("yt:$n", "Song $n", "Guest $n", albumId = release, album = "Set")
    private val full = listOf(song(1), song(2), song(3)).withAlbumSlots(release)
    private val other = Track("yt:other", "Extra", "Artist")

    @Test fun individualAddsLinkOnlyWhenCompleteAndUndoOnRemoval() {
        val list = mutableListOf(other)
        full.forEach { assertTrue(albumLinks(list).isEmpty()); list.add(it) }
        val link = albumLinks(list).single()
        assertTrue(link.contiguous)
        assertEquals(1, link.start)
        assertEquals(full, link.songs)
        list.removeAt(2)
        assertTrue(albumLinks(list).isEmpty())
    }

    @Test fun partialEditionsAndRepeatsNeverCollapse() {
        val alternate = listOf(song(1), song(2), song(9)).withAlbumSlots(release)
        assertTrue(albumLinks(full.take(2) + alternate.last()).isEmpty())
        assertTrue(albumLinks(full + full.first()).isEmpty())
        assertTrue(albumLinks(full.map { it.copy(albumSlot = null) }).isEmpty())
        assertTrue(albumLinks(full.map { it.copy(albumSlot = it.albumSlot!!.copy(size = 2000)) }).isEmpty())
    }

    @Test fun gatherIsExplicitAndPreservesSurroundingSongs() {
        val list = listOf(other, full.last(), other, full.first(), full[1], other)
        val link = albumLinks(list).single()
        assertFalse(link.contiguous)
        assertEquals(listOf(other) + full + listOf(other, other), link.gather(list))
        assertEquals(full.last(), list[1])
    }

    @Test fun updatesOnlyFollowStrictExtensions() {
        val before = listOf(other) + full + other
        val link = albumLinks(before).single()
        val extended = listOf(song(1), song(4), song(2), song(3)).withAlbumSlots(release)
        assertEquals(listOf(other) + extended + other, link.follow(before, extended))
        assertSame(before, link.follow(before, extended.reversed()))
        assertSame(before, link.follow(before, full.take(2)))
        assertSame(before, link.follow(before, extended.map { it.copy(albumSlot = null) }))
        val custom = full.reversed()
        assertEquals(custom + extended[1], albumLinks(custom).single().follow(custom, extended))
    }

    @Test fun importedTracksNeedMatchingArtistYearAndNumbering() {
        val local = full.mapIndexed { i, t -> t.copy(id = "local:$i", albumSlot = null,
            albumId = null, albumArtist = "Band", releaseDate = "2002") }
        assertEquals(local, albumLinks(local).single().songs)
        assertTrue(albumLinks(local.take(2) + local.last().copy(releaseDate = "2004")).isEmpty())
        assertTrue(albumLinks(local.take(2) + local.last().copy(discNumber = 2)).isEmpty())
        assertTrue(albumLinks(local.take(2) + local.last().copy(trackNumber = 2)).isEmpty())
    }

    @Test fun addingAnAlbumCanFillTheGapsOrKeepRepeats() {
        assertEquals(full.drop(1), additions(full.take(1), full + full, false))
        assertEquals(full, additions(full, full, true))
        assertTrue(additions(full, full, false).isEmpty())
    }
}
