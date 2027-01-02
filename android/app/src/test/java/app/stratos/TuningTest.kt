package app.stratos

import app.stratos.data.*
import app.stratos.play.Equaliser
import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class TuningTest {
    private val gains = List(10) { if(it==0) -12f else 0f }

    private fun response(hz:Int,q:Float):Double {
        val filter=Equaliser(48000,2,gains,mapOf(0 to BandTuning(1000,q)))
        var energy=0.0
        for(i in 0 until 4800){
            val x=.2f*sin(2*PI*i*hz/48000).toFloat()
            val sample=filter.process(x,0)
            assertEquals(0f,filter.process(0f,1),0f)
            if(i>=2400) energy+=sample*sample
        }
        return sqrt(energy/1200)/.2
    }

    @Test fun narrowCutPreservesNearbyFrequencies() {
        assertEquals(.251,response(1000,8f),.003)
        assertTrue(response(700,8f)>.94)
        assertTrue(response(700,.5f)<.5)
    }

    @Test fun inaudibleBandDoesNotTrimOtherFrequencies() {
        val eq=Equaliser(16000,1,gains.map { -it },mapOf(0 to BandTuning(15000,1f)))
        assertEquals(.2f,eq.process(.2f,0),0f)
    }

    @Test fun profilesRoundTripIncludingLegacyDefaults() {
        val before=Settings(eq=gains,eqOn=true,tuning=mapOf(0 to BandTuning(2000,2.4f)))
        val profile=SoundProfile.capture(before)
        val saved=AppJson.decodeFromString<SoundProfile>(AppJson.encodeToString(profile))
        assertEquals(before,saved.applyTo(Settings()))
        assertTrue(SoundProfile.capture(Settings()).applyTo(before).tuning.isEmpty())
    }

    @Test fun savedAlbumExcludesPendingAndOtherReleases() {
        val song=Track("1","One","Artist",albumId="a",trackNumber=1)
        val tracks=listOf(song.copy(id="2",trackNumber=2),song,song.copy(id="3"),song.copy(id="4",albumId="b"))
        val states=tracks.associate { it.id to DownloadRow(it.id,if(it.id=="3")"active" else "done",at=0) }
        assertEquals(listOf("1","2"),offlineAlbum("a",tracks,states).map { it.id })
    }

    @Test fun oldEpisodeCleanupPreferencesAreDiscarded() {
        val settings=AppJson.decodeFromString<Settings>("""{"cleanShows":["show"],"autoShows":["show"]}""")
        assertEquals(setOf("show"),settings.autoShows)
        assertFalse(AppJson.encodeToString(settings).contains("cleanShows"))
    }

    @Test fun workersCannotOverwriteRemovedOrFinishedDownloads() {
        val row=DownloadRow("yt:1","active",at=100)
        assertTrue(ownsTransfer(row,100))
        assertFalse(ownsTransfer(row,99))
        assertFalse(ownsTransfer(null,100))
        assertFalse(ownsTransfer(row.copy(state="done"),0))
        assertFalse(ownsTransfer(row.copy(state="done"),100))
        val folder=java.nio.file.Files.createTempDirectory("saved-music").toFile()
        try {
            val target=folder.resolve("song")
            val partial=folder.resolve("song.part")
            partial.writeText("complete")
            publishDownload(partial,target)
            // The app stopped before recording the finished file, so the same song arrives again.
            partial.writeText("complete")
            publishDownload(partial,target)
            assertEquals("complete",target.readText())
            assertFalse(partial.exists())
            // Retrying a damaged copy replaces it only with the whole new file.
            target.writeText("comp")
            partial.writeText("complete")
            publishDownload(partial,target)
            assertEquals("complete",target.readText())
            assertFalse(partial.exists())
        } finally { folder.deleteRecursively() }
    }

    @Test fun piecesOfDifferentEncodingsAreNeverJoined() {
        val folder=java.nio.file.Files.createTempDirectory("saved-music").toFile()
        try {
            val part=Partial(folder.resolve("song"))
            assertTrue(part.matches(100))
            part.file.writeText("half")
            part.total=100
            assertEquals(4L,part.size)
            assertTrue(Partial(folder.resolve("song")).matches(100))
            assertTrue(part.matches(null))
            assertFalse(part.matches(101))
            part.delete()
            assertEquals(0,folder.list()!!.size)
            assertTrue(part.matches(101))
        } finally { folder.deleteRecursively() }
    }
}
