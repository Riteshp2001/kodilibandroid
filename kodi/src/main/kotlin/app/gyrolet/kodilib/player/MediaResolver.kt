package app.gyrolet.kodilib.player

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import app.gyrolet.kodilib.KodiException
import app.gyrolet.kodilib.internal.EngineClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale

/** Turns the paths and URIs of the application into paths Kodi opens. */
internal class MediaResolver(
    private val client: EngineClient,
) {
    private val context: Context get() = client.appContext ?: throw KodiException("call KodiLib.create() first")

    /** A path for [target]; descriptors it serves are added to [served]. */
    suspend fun resolve(
        target: MediaTarget.File,
        served: MutableList<String>,
    ): String {
        val uri = Uri.parse(target.uri)
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            "content" -> withContext(Dispatchers.IO) { contentPath(uri, served) }
            "file" -> uri.path ?: target.uri
            "http", "https", "dav", "davs" -> withHeaders(target.uri, target.headers)
            else -> target.uri
        }
    }

    /** A path Kodi can add as a subtitle; `content://` subtitles are copied to a file. */
    suspend fun subtitlePath(uri: String): String {
        val parsed = Uri.parse(uri)
        return when (parsed.scheme?.lowercase(Locale.ROOT)) {
            "content" -> withContext(Dispatchers.IO) { copySubtitle(parsed) }
            "file" -> parsed.path ?: uri
            else -> uri
        }
    }

    /** The file path of a MediaStore item when it is readable, else the descriptor served over HTTP. */
    private suspend fun contentPath(
        uri: Uri,
        served: MutableList<String>,
    ): String {
        val resolver = context.contentResolver
        runCatching {
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val data = c.getString(0)
                    if (data != null && File(data).canRead()) return data
                }
            }
        }
        val pfd =
            try {
                resolver.openFileDescriptor(uri, "r")
            } catch (e: FileNotFoundException) {
                throw KodiException("cannot open $uri", e)
            } catch (e: SecurityException) {
                throw KodiException("no permission to read $uri", e)
            } ?: throw KodiException("no descriptor for $uri")
        val url = client.serveFile(pfd, displayName(uri) ?: "media")
        served += url
        return url
    }

    private fun copySubtitle(uri: Uri): String {
        val name = displayName(uri) ?: "subtitle.srt"
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0) name.substring(dot) else ".srt"
        val base = (if (dot > 0) name.substring(0, dot) else name).replace(Regex("[^\\w .-]"), "_")
        val dir = client.cacheDir(SUBTITLE_DIR)
        val out = File(dir, base + ext)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("cannot read $uri")
            input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        } catch (e: IOException) {
            throw KodiException("cannot copy the subtitle $uri", e)
        } catch (e: SecurityException) {
            throw KodiException("no permission to read $uri", e)
        }
        return out.path
    }

    private fun displayName(uri: Uri): String? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }

    /** Deletes the subtitles copied for earlier files. */
    suspend fun clearSubtitles() =
        withContext(Dispatchers.IO) {
            try {
                client.cacheDir(SUBTITLE_DIR).listFiles()?.forEach {
                    if (!it.delete()) Log.w("KodiLib", "Could not remove a copied subtitle")
                }
            } catch (e: SecurityException) {
                Log.w("KodiLib", "Could not clean up copied subtitles", e)
            }
        }

    companion object {
        const val SUBTITLE_DIR = "kodilib-subtitles"

        /** Kodi takes HTTP request headers as "url|Name=value&Name2=value2", URL-encoded. */
        fun withHeaders(
            url: String,
            headers: Map<String, String>,
        ): String {
            if (headers.isEmpty()) return url
            val sb = StringBuilder(url).append(if (url.contains('|')) '&' else '|')
            var first = true
            for ((name, value) in headers) {
                if (!first) sb.append('&')
                first = false
                sb.append(encode(name)).append('=').append(encode(value))
            }
            return sb.toString()
        }

        private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}
