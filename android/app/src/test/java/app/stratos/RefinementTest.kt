package app.stratos

import app.stratos.data.*
import app.stratos.play.*
import java.time.LocalDateTime
import org.junit.Assert.*
import org.junit.Test

class RefinementTest {
    @Test fun previousPeriodSharesSplitGenreWeightsExactly() {
        val b=TasteBuilder()
        b.add(Track("yt:a","A","First",genres=listOf("Jazz","Rock")),SongTotal("yt:a",1,2,90001,50000,1,40001))
        b.add(Track("yt:b","B","First",genre="Jazz"),SongTotal("yt:b",1,2,30000,30000,1,0))
        val taste=b.build()
        assertEquals(40001L,taste.genres.sumOf { it.previous })
        assertEquals(40001L,taste.artists.single().previous)
        assertEquals(80000L,taste.genres.sumOf { it.ms })
    }

    @Test fun castTailRespectsIndexAndDuplicatesWithoutForwardingFiles() {
        val a=Track("yt:a","A","artist")
        val b=a.copy(id="yt:b")
        val local=a.copy(id="local:file")
        val queue=listOf(b,a,local,a,b)
        assertEquals(listOf(a,a,b),onlineTail(queue,1))
        assertTrue(runCatching { onlineTail(queue,2) }.isFailure)
    }
    @Test fun receiverCannotRedirectDiscovery() {
        val host="192.168.1.23"
        val peer=rendererAddress(host)
        val url=rendererEndpoint("http://$host:1400/device/root.xml")
        val reply="HTTP/1.1 200 OK\r\nLOCATION: $url\r\n\r\n"
        assertEquals(url,descriptionLocation(reply,peer))
        assertNull(descriptionLocation(reply,rendererAddress("192.168.1.24")))
        val xml="""<root xmlns="urn:schemas-upnp-org:device-1-0"><device><friendlyName>Room</friendlyName>
            <serviceList><service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
            <controlURL>../transport</controlURL></service></serviceList></device></root>"""
        assertEquals(Renderer("Room",rendererEndpoint("http://$host:1400/transport")),readRenderer(url,xml))
        assertNull(readRenderer(url,xml.replace("../transport","http://192.168.1.24:1400/control")))
        assertNull(readRenderer(url,"<!DOCTYPE root>"+xml))
    }
    @Test fun podcastSyncRateIsBounded() {
        assertFalse(podcastSyncDue(119000,0,false,false))
        assertTrue(podcastSyncDue(120000,0,false,false))
        assertFalse(podcastSyncDue(120500,120000,true,false))
        assertTrue(podcastSyncDue(140000,120000,true,false))
        assertTrue(podcastSyncDue(140100,140000,false,true))
    }
    @Test fun routineIsOptInAndSeparatedByDayAndHour() {
        val monday=LocalDateTime.parse("2026-12-28T10:00")
        assertEquals(Settings(),Settings().learnChoice(monday,ContextMix.WORKOUT))
        var s=Settings(learnMixes=true)
        repeat(10) { s=s.learnChoice(monday,ContextMix.WORKOUT) }
        assertEquals(8,s.mixChoices.values.single().size)
        assertEquals(ContextMix.WORKOUT,s.mixChoice(monday.plusDays(1)))
        assertNull(s.mixChoice(monday.plusDays(5)))
        assertNull(s.mixChoice(monday.plusHours(4)))
    }
    @Test fun sharedRecordingRemainsAvailableToBothReleases() {
        val a="yt:MPREb_alpha"
        val b="yt:MPREb_beta"
        fun song(id:String,release:String)=Track("yt:$id",id,"Artist",albumId=release,album=release)
        val one=listOf(song("a",a),song("b",a)).withAlbumSlots(a)
        val two=listOf(song("b",b),song("c",b)).withAlbumSlots(b)
        val shared=two.first().copy(otherAlbums=memberships(b,one.last(),two.first()))
        assertEquals(a,albumLinks(listOf(one.first(),shared)).single().release)
        assertEquals(b,albumLinks(listOf(shared,two.last())).single().release)
        assertEquals(1,albumLinks(listOf(one.first(),shared,two.last())).size)
        assertFalse(reviewableMusic(shared,setOf(a)))
    }
}
