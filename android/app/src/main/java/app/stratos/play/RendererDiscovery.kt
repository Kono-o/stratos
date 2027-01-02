package app.stratos.play

import java.io.StringReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.*
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xml.sax.InputSource
import org.w3c.dom.Element

internal data class Renderer(val name:String,val control:HttpUrl)

internal fun descriptionLocation(reply:String,source:InetAddress):HttpUrl? {
    val headers=reply.substringBefore("\r\n\r\n").lines()
    if(!headers.first().startsWith("HTTP/1.1 200 ")) return null
    val location=headers.singleOrNull { it.substringBefore(':').equals("location",true) } ?: return null
    return runCatching { rendererEndpoint(location.substringAfter(':')) }.getOrNull()
        ?.takeIf { it.host==source.hostAddress }
}

internal fun readRenderer(location:HttpUrl,text:String):Renderer? {
    if(text.length>131072 || "<!" in text.replace(Regex("<!--[^<>]*-->"),"") || '\u0000' in text) return null
    val parser=DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware=true
        isExpandEntityReferences=false
    }.newDocumentBuilder()
    parser.setEntityResolver { _,_-> throw IllegalArgumentException("External reference") }
    val doc=parser.parse(InputSource(StringReader(text.removePrefix("\uFEFF"))))
    fun Element.field(name:String)=getElementsByTagNameNS("*",name).item(0)?.textContent?.trim()
    val root=doc.documentElement
    val base=root.field("URLBase")?.let { location.resolve(it) ?: return null } ?: location
    val services=root.getElementsByTagNameNS("*","service")
    for(i in 0 until services.length) {
        val service=services.item(i) as Element
        if(service.field("serviceType")!="urn:schemas-upnp-org:service:AVTransport:1") continue
        val path=service.field("controlURL")?.takeIf { it.isNotBlank() } ?: continue
        val url=base.resolve(path) ?: continue
        if(url.host!=location.host || url.port!=location.port || url.scheme!="http" ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment!=null) continue
        return Renderer(root.field("friendlyName")?.take(80)?.ifBlank { null } ?: url.host,url)
    }
    return null
}

internal suspend fun discoverRenderers(bind:Inet4Address,client:OkHttpClient,allowed:(InetAddress)->Boolean):List<Renderer> =
    withContext(Dispatchers.IO) {
        val locations=linkedSetOf<HttpUrl>()
        val request=listOf("M-SEARCH * HTTP/1.1","HOST: 239.255.255.250:1900","MAN: \"ssdp:discover\"",
            "MX: 2","ST: urn:schemas-upnp-org:device:MediaRenderer:1","","").joinToString("\r\n").toByteArray()
        DatagramSocket(0,bind).use { socket ->
            socket.soTimeout=250
            socket.send(DatagramPacket(request,request.size,InetAddress.getByName("239.255.255.250"),1900))
            val until=System.nanoTime()+2500000000L
            val bytes=ByteArray(4096)
            while(System.nanoTime()<until && locations.size<12) {
                ensureActive()
                val packet=DatagramPacket(bytes,bytes.size)
                try { socket.receive(packet) } catch(_:SocketTimeoutException) { continue }
                if(!allowed(packet.address)) continue
                descriptionLocation(String(bytes,0,packet.length,Charsets.US_ASCII),packet.address)?.let(locations::add)
            }
        }
        val results=mutableListOf<Renderer>()
        for(batch in locations.chunked(4)) {
            results+=batch.map { location -> async {
                if(!allowed(rendererAddress(location.host))) return@async null
                try {
                    client.newCall(Request.Builder().url(location).build()).execute().use { response ->
                        if(!response.isSuccessful) return@use null
                        val source=response.body.source()
                        if(source.request(131073)) return@use null
                        readRenderer(location,source.readUtf8())
                    }
                } catch(e:CancellationException) { throw e }
                catch(_:Exception) { null }
            } }.awaitAll().filterNotNull()
        }
        results.distinctBy { it.control }
    }
