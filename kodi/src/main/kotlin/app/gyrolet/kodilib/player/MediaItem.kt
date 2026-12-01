package app.gyrolet.kodilib.player

import android.net.Uri
import app.gyrolet.kodilib.internal.Json

/**
 * What Kodi plays: a file or URL, a directory, a library item, a PVR channel or recording, a
 * playlist, or party mode. [File] takes everything Kodi reads: local paths, `content://` and
 * `file://` URIs, http(s), smb, nfs, ftp, dav, upnp, `plugin://` URLs of add-ons, `special://`
 * paths, archives (`zip://`, `rar://`), .strm and playlist files.
 */
public sealed class MediaTarget {
    /** The JSON-RPC item of Player.Open and Playlist.Add; files resolved to [path]. */
    internal abstract fun toJson(path: String? = null): Map<String, Any?>

    /** A file or stream. [headers] are HTTP request headers for http(s) and dav(s) URLs. */
    public data class File
        @JvmOverloads
        constructor(
            val uri: String,
            val headers: Map<String, String> = emptyMap(),
        ) : MediaTarget() {
            override fun toJson(path: String?): Map<String, Any?> = Json.obj("file" to (path ?: uri))
        }

    /** The files of a directory, optionally of its subdirectories too. */
    public data class Directory
        @JvmOverloads
        constructor(
            val path: String,
            val recursive: Boolean = false,
        ) : MediaTarget() {
            override fun toJson(path: String?): Map<String, Any?> =
                Json.obj("directory" to this.path, "recursive" to recursive)
        }

    /** A library item, by its id in Kodi's video or music library. */
    public data class LibraryItem(
        val kind: LibraryKind,
        val id: Int,
    ) : MediaTarget() {
        override fun toJson(path: String?): Map<String, Any?> = Json.obj(kind.idField to id)
    }

    /** Playback of a playlist ([KodiPlaylist]) from [position]. Player.Open only. */
    public data class Playlist
        @JvmOverloads
        constructor(
            val playlistId: Int,
            val position: Int = 0,
        ) : MediaTarget() {
            override fun toJson(path: String?): Map<String, Any?> =
                Json.obj("playlistid" to playlistId, "position" to position)
        }

    /** Party mode: random songs or music videos ("music", "video"), or a smart playlist (.xsp). Player.Open only. */
    public data class PartyMode(
        val mode: String,
    ) : MediaTarget() {
        override fun toJson(path: String?): Map<String, Any?> = Json.obj("partymode" to mode)
    }

    /** A PVR channel, recording or EPG broadcast. Player.Open only. */
    public data class Pvr(
        val kind: PvrKind,
        val id: Int,
    ) : MediaTarget() {
        override fun toJson(path: String?): Map<String, Any?> = Json.obj(kind.idField to id)
    }
}

/** Kinds of library items of [MediaTarget.LibraryItem]. */
public enum class LibraryKind(
    internal val idField: String,
) {
    MOVIE("movieid"),
    EPISODE("episodeid"),
    MUSIC_VIDEO("musicvideoid"),
    SONG("songid"),
    ALBUM("albumid"),
    ARTIST("artistid"),
    GENRE("genreid"),
}

/** Kinds of PVR items of [MediaTarget.Pvr]. */
public enum class PvrKind(
    internal val idField: String,
) {
    CHANNEL("channelid"),
    RECORDING("recordingid"),
    BROADCAST("broadcastid"),
}

/**
 * Something to play with [KodiPlayer.open], and how to start it.
 *
 * ```
 * KodiLib.player.open(mediaItem("https://example.com/film.mkv") {
 *     header("Authorization", "Bearer $token")
 *     startPositionMs = 90_000
 *     subtitle(subtitleUri)
 * })
 * ```
 */
public class MediaItem private constructor(
    public val target: MediaTarget,
    /** Starts at this position, -1 for the start (or [resume]). */
    public val startPositionMs: Long,
    /** Starts at this percentage, -1 for the start (or [resume]). */
    public val startPercentage: Double,
    /** Starts at the resume point Kodi saved for the item when it was last stopped. */
    public val resume: Boolean,
    /** Starts paused on the first frame. */
    public val startPaused: Boolean,
    /** External subtitles to add once playback started: paths or URIs (`content://` too). */
    public val subtitles: List<String>,
    public val repeat: RepeatMode?,
    public val shuffled: Boolean?,
    /** A player of Kodi's playercorefactory.xml to play with; null for Kodi's choice. */
    public val playerName: String?,
) {
    /** The Player.Open options. */
    internal fun options(): Map<String, Any?> {
        val resume: Any? =
            when {
                startPositionMs >= 0 -> Json.time(startPositionMs)
                startPercentage >= 0 -> startPercentage
                resume -> true
                else -> null
            }
        return Json.obj(
            "resume" to resume,
            "repeat" to repeat?.kodiName,
            "shuffled" to shuffled,
            "playername" to playerName,
        )
    }

    public fun buildUpon(): Builder =
        Builder(target).also { b ->
            b.startPositionMs = startPositionMs
            b.startPercentage = startPercentage
            b.resume = resume
            b.startPaused = startPaused
            b.subtitles += subtitles
            b.repeat = repeat
            b.shuffled = shuffled
            b.playerName = playerName
        }

    override fun toString(): String = "MediaItem($target)"

    public class Builder(
        private val target: MediaTarget,
    ) {
        private val headers = LinkedHashMap<String, String>()

        @set:JvmSynthetic
        public var startPositionMs: Long = -1

        @set:JvmSynthetic
        public var startPercentage: Double = -1.0

        @set:JvmSynthetic
        public var resume: Boolean = false

        @set:JvmSynthetic
        public var startPaused: Boolean = false

        @set:JvmSynthetic
        public var repeat: RepeatMode? = null

        @set:JvmSynthetic
        public var shuffled: Boolean? = null

        @set:JvmSynthetic
        public var playerName: String? = null
        internal val subtitles = ArrayList<String>()

        public constructor(uri: String) : this(MediaTarget.File(uri))

        public constructor(uri: Uri) : this(MediaTarget.File(uri.toString()))

        init {
            (target as? MediaTarget.File)?.let { headers.putAll(it.headers) }
        }

        /** An HTTP request header (http, https, dav and davs URLs). */
        public fun header(
            name: String,
            value: String,
        ): Builder = apply { headers[name] = value }

        public fun headers(headers: Map<String, String>): Builder = apply { this.headers.putAll(headers) }

        public fun userAgent(userAgent: String): Builder = header("User-Agent", userAgent)

        public fun referrer(referrer: String): Builder = header("Referer", referrer)

        public fun startPosition(positionMs: Long): Builder = apply { startPositionMs = positionMs }

        public fun startPercentage(percentage: Double): Builder = apply { startPercentage = percentage }

        public fun resume(resume: Boolean): Builder = apply { this.resume = resume }

        public fun startPaused(paused: Boolean): Builder = apply { startPaused = paused }

        /** An external subtitle: a path or URI (`content://`, `file://`, http(s), ...). */
        public fun subtitle(uri: String): Builder = apply { subtitles += uri }

        public fun subtitle(uri: Uri): Builder = subtitle(uri.toString())

        public fun repeat(mode: RepeatMode?): Builder = apply { repeat = mode }

        public fun shuffled(shuffled: Boolean?): Builder = apply { this.shuffled = shuffled }

        public fun playerName(name: String?): Builder = apply { playerName = name }

        public fun build(): MediaItem {
            val t = target
            val finalTarget = if (t is MediaTarget.File) MediaTarget.File(t.uri, LinkedHashMap(headers)) else t
            return MediaItem(
                finalTarget,
                startPositionMs,
                startPercentage,
                resume,
                startPaused,
                subtitles.toList(),
                repeat,
                shuffled,
                playerName,
            )
        }
    }

    public companion object {
        @JvmStatic
        public fun fromUri(uri: String): MediaItem = Builder(uri).build()

        @JvmStatic
        public fun fromUri(uri: Uri): MediaItem = Builder(uri).build()

        @JvmStatic
        public fun fromTarget(target: MediaTarget): MediaItem = Builder(target).build()
    }
}

/** Builds a [MediaItem] of a path or URI. */
public fun mediaItem(
    uri: String,
    block: MediaItem.Builder.() -> Unit = {},
): MediaItem = MediaItem.Builder(uri).apply(block).build()

/** Builds a [MediaItem] of any [MediaTarget]. */
public fun mediaItem(
    target: MediaTarget,
    block: MediaItem.Builder.() -> Unit = {},
): MediaItem = MediaItem.Builder(target).apply(block).build()
