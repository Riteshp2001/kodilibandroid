package app.gyrolet.kodilib.internal

import android.util.Log
import java.io.File
import java.io.RandomAccessFile

/**
 * Follows Kodi's log file while a client wants log messages: every entry of this run's log, from
 * its first line, at the requested level and above. An entry is one log line with the lines that
 * continue it (Kodi writes multi-line messages without a prefix on their further lines).
 */
internal class LogTail(
    private val file: File,
    private val sink: (level: Int, entry: String) -> Unit,
) {
    @Volatile
    private var minLevel = -1
    private var thread: Thread? = null

    @Synchronized
    fun setLevel(level: Int) {
        minLevel = level
        if (level >= 0 && thread == null) {
            thread =
                Thread(::run, "KodiLogTail").apply {
                    isDaemon = true
                    start()
                }
        }
    }

    private fun run() {
        var offset = 0L
        var pending = ByteArray(0)
        var entry: StringBuilder? = null
        var entryLevel = -1
        val buffer = ByteArray(1 shl 16)

        fun line(text: String) {
            val level = KodiLogFormat.levelOf(text)
            val current = entry
            if (level < 0 && current != null) {
                current.append('\n').append(text)
                return
            }
            if (current != null && entryLevel >= minLevel) sink(entryLevel, current.toString())
            entry = StringBuilder(text)
            entryLevel = maxOf(level, 0)
        }

        try {
            while (minLevel >= 0) {
                val length = file.length()
                if (length < offset) offset = 0
                if (length > offset) {
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(offset)
                        while (true) {
                            val n = raf.read(buffer)
                            if (n <= 0) break
                            offset += n
                            pending += buffer.copyOf(n)
                        }
                    }
                    // Only whole lines are decoded: a read may end inside a UTF-8 sequence.
                    var start = 0
                    for (i in pending.indices) {
                        if (pending[i] != '\n'.code.toByte()) continue
                        line(String(pending, start, i - start, Charsets.UTF_8).trimEnd('\r').removePrefix("\uFEFF"))
                        start = i + 1
                    }
                    pending = pending.copyOfRange(start, pending.size)
                } else {
                    // An entry is complete once the next one starts, or when Kodi writes nothing.
                    val current = entry
                    if (current != null && entryLevel >= minLevel) sink(entryLevel, current.toString())
                    entry = null
                }
                Thread.sleep(POLL_MS)
            }
        } catch (e: Exception) {
            Log.w("KodiLib", "log forwarding stopped", e)
        } finally {
            synchronized(this) { thread = null }
        }
    }

    private companion object {
        const val POLL_MS = 250L
    }
}

/** Kodi's log line format: `2026-12-01 06:37:41.934 T:3299    info <general>: text`. */
internal object KodiLogFormat {
    val LINE =
        Regex(
            """^(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}) T:(\d+)\s+(\w+) <([^>]*)>: ?(.*)$""",
            RegexOption.DOT_MATCHES_ALL,
        )

    /** The level (0 debug to 4 fatal) of a line that starts an entry, -1 for other lines. */
    fun levelOf(line: String): Int {
        val match = LINE.find(line) ?: return -1
        return when (match.groupValues[3]) {
            "debug" -> 0
            "info" -> 1
            "warning" -> 2
            "error" -> 3
            "fatal" -> 4
            else -> 1
        }
    }
}
