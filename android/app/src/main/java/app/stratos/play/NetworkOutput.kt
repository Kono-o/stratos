package app.stratos.play

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.stratos.data.Library
import app.stratos.data.Prefs
import app.stratos.data.Track
import app.stratos.data.usableFile
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType

internal fun sameSubnet(a:Inet4Address,b:Inet4Address,prefix:Int):Boolean {
    if(prefix !in 1..32) return false
    val x=a.address
    val y=b.address
    for(bit in 0 until prefix) {
        val mask=128 shr (bit%8)
        if((x[bit/8].toInt() xor y[bit/8].toInt()) and mask != 0) return false
    }
    return true
}

internal fun rendererAddress(address:String):Inet4Address {
    val parts=address.split('.')
    require(parts.size==4 && parts.all { it.toIntOrNull() in 0..255 && it.toInt().toString()==it }) { "Use a private IPv4 address" }
    val peer=InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray()) as Inet4Address
    require(peer.isSiteLocalAddress) { "Use a local network receiver" }
    return peer
}

internal fun rendererEndpoint(url:String):HttpUrl=url.trim().toHttpUrl().also {
    require(it.scheme=="http" && it.username.isEmpty() && it.password.isEmpty() && it.fragment==null)
    rendererAddress(it.host)
}

internal fun audioMime(header:String)=when {
    header.startsWith("fLaC") -> "audio/flac"
    header.startsWith("OggS") -> "audio/ogg"
    header.startsWith("RIFF") -> "audio/wav"
    header.startsWith("ftyp",4) -> "audio/mp4"
    header.startsWith("\u001aE\u00df\u00a3") -> "audio/webm"
    header.startsWith("\u00ff\u00f1") || header.startsWith("\u00ff\u00f9") -> "audio/aac"
    else -> "audio/mpeg"
}

internal class NetworkOutput(context:Context,private val library:Library,private val prefs:Prefs,private val scope:CoroutineScope) {
    private val network=context.getSystemService(ConnectivityManager::class.java)
    private val client by lazy {
        OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .callTimeout(8,TimeUnit.SECONDS).build()
    }
    private val server=MutableStateFlow<LocalOutput?>(null)
    val active=server.asStateFlow()
    private var guard:Job?=null
    private var renderer:HttpUrl?=null
    val isDlna get()=renderer!=null
    private fun bindAddress(peer:InetAddress):InetAddress {
        require(peer is Inet4Address && peer.isSiteLocalAddress)
        val net=network.activeNetwork ?: error("Connect to Wi-Fi first")
        val caps=network.getNetworkCapabilities(net) ?: error("No network")
        require(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) { "Use Wi-Fi or Ethernet" }
        return network.getLinkProperties(net)?.linkAddresses?.firstOrNull { link ->
            val address=link.address
            address is Inet4Address && address!=peer && address.isSiteLocalAddress &&
                sameSubnet(address,peer,link.prefixLength)
        }?.address ?: error("Choose a receiver on this network")
    }

    suspend fun discover():List<Renderer> {
        val generation=prefs.privacy.session.value.generation
        fun allowed()=prefs.privacy.canRecord(generation) && !prefs.settings.value.offlineMode
        check(allowed())
        val net=network.activeNetwork ?: error("Connect to Wi-Fi first")
        val caps=network.getNetworkCapabilities(net) ?: error("No network")
        require(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        val link=network.getLinkProperties(net)?.linkAddresses?.firstOrNull {
            it.address is Inet4Address && it.address.isSiteLocalAddress
        } ?: error("Connect to a private IPv4 network")
        val bind=link.address as Inet4Address
        val http=client.newBuilder().socketFactory(net.socketFactory).callTimeout(2,TimeUnit.SECONDS).build()
        return discoverRenderers(bind,http) { peer ->
            allowed() && network.activeNetwork==net && peer is Inet4Address && peer!=bind &&
                peer.isSiteLocalAddress && sameSubnet(bind,peer,link.prefixLength)
        }.also { check(allowed() && network.activeNetwork==net) }
    }

    @Synchronized fun stop(expected:LocalOutput?=null) {
        if(expected!=null && server.value!==expected) return
        guard?.cancel()
        server.value?.close()
        server.value=null
        renderer=null
    }

    suspend fun start(peer:InetAddress,tracks:List<Track>):Pair<LocalOutput,List<LocalAudio>> {
        val generation=prefs.privacy.session.value.generation
        require(tracks.size in 1..2000)
        val bind=bindAddress(peer)
        val files=withContext(Dispatchers.IO) {
            val downloads=library.dao.completeDownloads().associateBy { it.trackId }
            val audio=hashMapOf<String,LocalAudio>()
            tracks.map { track ->
                ensureActive()
                audio.getOrPut(track.id) {
                    val file=downloads[track.id]?.usableFile() ?: error("Save the queue to this phone first")
                    val header=ByteArray(12)
                    file.inputStream().use { it.read(header) }
                    LocalAudio(file,audioMime(String(header,Charsets.ISO_8859_1)))
                }
            }
        }
        check(prefs.privacy.canRecord(generation) && prefs.privacy.canSaveQueue() && !prefs.settings.value.offlineMode)
        val output=LocalOutput(bind,peer,files)
        stop()
        server.value=output
        guard=scope.launch {
            launch {
                combine(prefs.privacy.session,prefs.settings) { mode,settings ->
                    mode.generation!=generation || settings.offlineMode
                }.first { it }
                stop(output)
            }
            while(isActive) {
                delay(30000)
                if(System.nanoTime()-output.lastUse>TimeUnit.MINUTES.toNanos(15)) stop(output)
            }
        }
        return output to files
    }

    suspend fun dlna(endpoint:String,track:Track) {
        val url=rendererEndpoint(endpoint)
        val output=start(rendererAddress(url.host),listOf(track)).first
        renderer=url
        try {
            soap(url,"SetAVTransportURI","<CurrentURI>${output.urls.single()}</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>")
            check(server.value===output)
            soap(url,"Play","<Speed>1</Speed>")
        } catch(e:Exception) { stop(output);throw e }
    }

    suspend fun control(action:String) {
        val url=renderer ?: error("No active DLNA receiver")
        require(action in setOf("Play","Pause","Stop"))
        soap(url,action,if(action=="Play") "<Speed>1</Speed>" else "")
    }

    private suspend fun soap(url:HttpUrl,action:String,args:String)=withContext(Dispatchers.IO) {
        val service="urn:schemas-upnp-org:service:AVTransport:1"
        val xml="""<?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
            <s:Body><u:$action xmlns:u="$service"><InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>"""
        val request=Request.Builder().url(url).header("SOAPACTION","\"$service#$action\"")
            .post(xml.toRequestBody("text/xml; charset=utf-8".toMediaType())).build()
        client.newCall(request).execute().use { check(it.isSuccessful) { "Receiver rejected $action (${it.code})" } }
    }
}
