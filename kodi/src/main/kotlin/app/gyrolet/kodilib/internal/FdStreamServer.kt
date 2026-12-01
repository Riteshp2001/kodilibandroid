package app.gyrolet.kodilib.internal

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.BufferedReader
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Serves file descriptors of the client to Kodi over loopback HTTP, with range requests.
 *
 * A descriptor is only valid in the process that opened it, and reopening it through
 * `/proc/self/fd` repeats the access check that made the client open a descriptor in the first
 * place (scoped storage, document providers). Kodi reads HTTP natively, including seeking. Each
 * descriptor gets an unguessable URL; the server only listens on 127.0.0.1.
 */
internal class FdStreamServer {
    private class Entry(
        val pfd: ParcelFileDescriptor,
    ) : Closeable {
        val channel: FileChannel = FileInputStream(pfd.fileDescriptor).channel

        /** Size of a seekable descriptor, -1 for pipes and sockets. */
        val size: Long =
            try {
                channel.position(0)
                pfd.statSize
            } catch (_: IOException) {
                -1
            }

        /** Next byte of a descriptor that cannot seek. */
        var streamPosition: Long = 0

        override fun close() {
            runCatching { channel.close() }
            runCatching { pfd.close() }
        }
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    private val random = SecureRandom()
    private var server: ServerSocket? = null

    /** Takes ownership of [pfd]; returns the URL Kodi reads it from. */
    @Synchronized
    fun register(
        pfd: ParcelFileDescriptor,
        name: String?,
    ): String {
        val socket = ensureStarted()
        val token =
            ByteArray(16)
                .also { random.nextBytes(it) }
                .joinToString("") { String.format(Locale.ROOT, "%02x", it) }
        val entry = Entry(pfd)
        entries[token] = entry
        val fileName = if (name.isNullOrEmpty()) "media" else name
        Log.i(TAG, "serving a descriptor as $fileName (${entry.size} bytes)")
        return "http://127.0.0.1:${socket.localPort}/$token/${Uri.encode(fileName)}"
    }

    /** Closes the descriptor served at [url], if any. */
    fun release(url: String?) {
        if (url == null) return
        for ((token, entry) in entries) {
            if (url.contains("/$token/") && entries.remove(token, entry)) entry.close()
        }
    }

    private fun ensureStarted(): ServerSocket {
        server?.let { return it }
        val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        server = socket
        Thread({
            while (true) {
                val client =
                    try {
                        socket.accept()
                    } catch (e: IOException) {
                        Log.w(TAG, "descriptor server stopped", e)
                        return@Thread
                    }
                Thread({ serve(client) }, "KodiFdStream").apply {
                    isDaemon = true
                    start()
                }
            }
        }, "KodiFdServer").apply {
            isDaemon = true
            start()
        }
        return socket
    }

    private fun serve(socket: Socket) {
        try {
            socket.use { s ->
                val input = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                val request = input.readLine() ?: return
                var rangeStart = 0L
                var rangeEnd = -1L
                while (true) {
                    val line = input.readLine()
                    if (line.isNullOrEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon <= 0 || !line.substring(0, colon).trim().equals("Range", ignoreCase = true)) continue
                    val value = line.substring(colon + 1).trim().lowercase(Locale.ROOT)
                    if (!value.startsWith("bytes=")) continue
                    val parts = value.substring(6).split("-", limit = 2)
                    rangeStart = parts[0].trim().toLongOrNull() ?: 0
                    rangeEnd = parts.getOrNull(1)?.trim()?.toLongOrNull() ?: -1
                }

                val parts = request.split(" ")
                val out = s.getOutputStream()
                val head = parts.firstOrNull() == "HEAD"
                if (parts.size < 2 || !(head || parts[0] == "GET")) {
                    respond(out, "405 Method Not Allowed", -1, null)
                    return
                }
                val path = parts[1]
                val slash = path.indexOf('/', 1)
                val entry = entries[if (slash > 1) path.substring(1, slash) else path.substring(1)]
                when {
                    entry == null -> respond(out, "404 Not Found", -1, null)
                    entry.size >= 0 -> serveSeekable(entry, out, head, rangeStart, rangeEnd)
                    else -> serveStream(entry, out, head, rangeStart)
                }
            }
        } catch (_: IOException) {
            // Kodi closes connections when it seeks.
        }
    }

    private fun serveSeekable(
        entry: Entry,
        out: OutputStream,
        head: Boolean,
        start: Long,
        end: Long,
    ) {
        val size = entry.size
        if (start >= size && size > 0) {
            respond(out, "416 Range Not Satisfiable", -1, "Content-Range: bytes */$size\r\n")
            return
        }
        val last = if (end < 0 || end >= size) size - 1 else end
        val length = maxOf(0, last - start + 1)
        val partial = start > 0 || last < size - 1
        val headers =
            "Accept-Ranges: bytes\r\n" +
                if (partial) "Content-Range: bytes $start-$last/$size\r\n" else ""
        respond(out, if (partial) "206 Partial Content" else "200 OK", length, headers)
        if (head) return
        val buffer = ByteBuffer.allocate(BUFFER_SIZE)
        var position = start
        while (position <= last) {
            buffer.clear()
            buffer.limit(minOf(BUFFER_SIZE.toLong(), last - position + 1).toInt())
            val n = entry.channel.read(buffer, position)
            if (n <= 0) break
            out.write(buffer.array(), 0, n)
            position += n
        }
        out.flush()
    }

    /** Pipes and sockets: one sequential reader, from the current position only. */
    private fun serveStream(
        entry: Entry,
        out: OutputStream,
        head: Boolean,
        start: Long,
    ) {
        synchronized(entry) {
            if (start != entry.streamPosition) {
                respond(out, "416 Range Not Satisfiable", -1, null)
                return
            }
            respond(out, "200 OK", -1, null)
            if (head) return
            val buffer = ByteBuffer.allocate(BUFFER_SIZE)
            while (true) {
                val n = entry.channel.read(buffer)
                if (n <= 0) break
                out.write(buffer.array(), 0, n)
                entry.streamPosition += n
                buffer.clear()
            }
            out.flush()
        }
    }

    private fun respond(
        out: OutputStream,
        status: String,
        length: Long,
        headers: String?,
    ) {
        val response =
            buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Connection: close\r\n")
                if (length >= 0) append("Content-Length: ").append(length).append("\r\n")
                if (headers != null) append(headers)
                append("\r\n")
            }
        out.write(response.toByteArray(Charsets.ISO_8859_1))
    }

    private companion object {
        const val TAG = "KodiLib"
        const val BUFFER_SIZE = 1 shl 16
    }
}
