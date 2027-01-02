package app.stratos.play

import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.Inet4Address
import java.net.ServerSocket
import java.net.Socket
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class LocalAudio(val file:File,val mime:String)

internal fun byteSlice(header:String?,size:Long):LongRange? {
    if(size<=0) return null
    if(header==null) return 0L until size
    val match=Regex("bytes=([0-9]*)-([0-9]*)",RegexOption.IGNORE_CASE).matchEntire(header) ?: return null
    val (first,last)=match.destructured
    if(first.isEmpty()) {
        val count=last.toLongOrNull()?.takeIf { it>0 } ?: return null
        return (size-count).coerceAtLeast(0L) until size
    }
    val start=first.toLongOrNull() ?: return null
    val end=if(last.isEmpty()) size-1 else last.toLongOrNull() ?: return null
    return (start..minOf(end,size-1)).takeUnless { it.isEmpty() }
}

/** A short-lived, receiver-only list of files. Paths are random capabilities, never filesystem names. */
internal class LocalOutput(bind:InetAddress,private val peer:InetAddress,files:List<LocalAudio>):AutoCloseable {
    private val paths=files.associateBy { "/"+UUID.randomUUID() }
    private val listener=ServerSocket(0,4,bind)
    private val sockets=ConcurrentHashMap.newKeySet<Socket>()
    private val workers=ThreadPoolExecutor(0,3,10,TimeUnit.SECONDS,SynchronousQueue())
    val urls=paths.keys.map { "http://${bind.hostAddress}:${listener.localPort}$it" }
    @Volatile var lastUse=System.nanoTime()
        private set
    init {
        Thread({
            while(!listener.isClosed) {
                val socket=try { listener.accept() } catch(_:java.io.IOException) { break }
                if(socket.inetAddress!=peer) { socket.close(); continue }
                sockets.add(socket)
                try {
                    workers.execute {
                        try { socket.use { serve(it) } }
                        catch(_:java.io.IOException) { /* The renderer may cancel a previous range on seek. */ }
                        finally { sockets.remove(socket) }
                    }
                } catch(_:java.util.concurrent.RejectedExecutionException) {
                    sockets.remove(socket); socket.close()
                }
            }
        },"Stratos local output").apply { isDaemon=true;start() }
    }
    private fun serve(socket:Socket) {
        socket.soTimeout=6000
        val input=socket.getInputStream().buffered()
        val buffer=ByteArray(8192)
        var length=0
        while(length<buffer.size) {
            val b=input.read()
            if(b<0) return
            buffer[length++]=b.toByte()
            if(length>=4 && b==10 && buffer[length-2]==13.toByte() && buffer[length-3]==10.toByte() && buffer[length-4]==13.toByte()) break
        }
        val lines=String(buffer,0,length,Charsets.US_ASCII).split("\r\n")
        val request=lines.first().split(" ")
        val output=socket.getOutputStream()
        fun headers(status:String,extra:String) {
            output.write("HTTP/1.1 $status\r\nConnection: close\r\nCache-Control: no-store\r\n$extra\r\n".toByteArray(Charsets.US_ASCII))
        }
        val audio=paths[request.getOrNull(1)]
        if(length==buffer.size || request.first() !in listOf("HEAD","GET") || audio==null || !audio.file.isFile) {
            headers("404 Not Found","Content-Length: 0\r\n"); return
        }
        val range=lines.firstOrNull { it.startsWith("Range:",true) }?.substringAfter(':')?.trim()
        RandomAccessFile(audio.file,"r").use { file ->
            val size=file.length()
            val slice=byteSlice(range,size)
            if(slice==null) {
                headers("416 Range Not Satisfiable","Content-Range: bytes */$size\r\nContent-Length: 0\r\n"); return
            }
            var remaining=slice.last-slice.first+1
            val extra=if(range==null) "" else "Content-Range: bytes ${slice.first}-${slice.last}/$size\r\n"
            headers(if(range==null)"200 OK" else "206 Partial Content",
                "Accept-Ranges: bytes\r\nContent-Type: ${audio.mime}\r\nContent-Length: $remaining\r\ntransferMode.dlna.org: Streaming\r\n$extra")
            lastUse=System.nanoTime()
            if(request.first()=="HEAD") return
            file.seek(slice.first)
            while(remaining>0 && !listener.isClosed) {
                val bytes=file.read(buffer,0,minOf(remaining,buffer.size.toLong()).toInt())
                if(bytes<=0) break
                output.write(buffer,0,bytes)
                remaining-=bytes
                lastUse=System.nanoTime()
            }
        }
    }
    override fun close() {
        listener.close()
        workers.shutdownNow()
        sockets.forEach { runCatching { it.close() } }
    }
}
