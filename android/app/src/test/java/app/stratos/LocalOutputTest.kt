package app.stratos

import app.stratos.play.*
import java.io.File
import java.net.InetAddress
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class LocalOutputTest {
    @Test fun onlyPrivateReceiversAndSameSubnet() {
        val a=rendererAddress("192.168.0.20")
        assertTrue(sameSubnet(a,rendererAddress("192.168.0.31"),24))
        assertFalse(sameSubnet(a,rendererAddress("192.168.1.31"),24))
        for(bad in listOf("http://localhost/","http://127.0.0.1","http://8.8.8.8","http://test@192.168.1.1/"))
            assertTrue(runCatching { rendererEndpoint(bad) }.isFailure)
    }

    @Test fun seekAndClose() {
        val file=File.createTempFile("stratos",".bin")
        val local=InetAddress.getByName("127.0.0.1")
        try {
            file.writeText("abcdefghij")
            val audio=LocalAudio(file,"audio/mpeg")
            val server=LocalOutput(local,local,listOf(audio,audio))
            val url=server.urls.first()
            fun open(path:String=url,range:String?=null,method:String="GET")=(URL(path).openConnection() as HttpURLConnection).apply {
                requestMethod=method
                connectTimeout=1000
                readTimeout=2000
                if(range!=null) setRequestProperty("Range",range)
            }
            server.use {
                assertEquals(2,it.urls.distinct().size)
                assertEquals(10,open(method="HEAD").contentLength)
                val range=open(range="bytes=3-6")
                assertEquals(206,range.responseCode)
                assertEquals("defg",range.inputStream.bufferedReader().use { it.readText() })
                assertEquals("hij",open(range="bytes=-3").inputStream.bufferedReader().use { it.readText() })
                assertEquals(416,open(range="bytes=11-").responseCode)
                assertEquals(404,open(url+"x").responseCode)
            }
            assertTrue(runCatching { open().responseCode }.isFailure)
        } finally {file.delete()}
    }
}
