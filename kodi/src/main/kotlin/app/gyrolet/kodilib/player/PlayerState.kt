package app.gyrolet.kodilib.player

import android.os.SystemClock
import app.gyrolet.kodilib.KodiItem

/** What the player is doing. */
public enum class PlaybackStatus {
    /** Nothing is playing. */
    IDLE,

    /** A file is being opened; it hasn't started yet. */
    OPENING,

    /** Playback waits for data. */
    BUFFERING,
    PLAYING,
    PAUSED,

    /** The file played to its end. */
    ENDED,

    /** Kodi could not open or play the file, see [PlayerState.error]. */
    ERROR,
}

/**
 * The player's state as [KodiPlayer.state] reports it. KodiLib updates it from Kodi's
 * notifications, and polls the position while someone observes it and something plays; between
 * updates, [currentPositionMs] extrapolates the position.
 */
public data class PlayerState(
    val status: PlaybackStatus,
    /** Kodi's id of the active player, -1 when none. */
    val playerId: Int,
    val type: PlayerType?,
    val item: KodiItem?,
    val positionMs: Long,
    val durationMs: Long,
    /** Kodi's speed: 0 paused, 1 normal (at [tempo]), else fast forward (2 to 32) or rewind (-1 to -32). */
    val speed: Int,
    /**
     * Playback tempo at normal speed: 1.0 is normal; Kodi plays tempos above 0.75 and below
     * advancedsettings.xml's `<video><maxtempo>` (2.1 in KodiLib), with audio.
     */
    val tempo: Double,
    val cachePercentage: Double,
    val canSeek: Boolean,
    val isLive: Boolean,
    val audioStreams: List<AudioStream>,
    val currentAudioStream: AudioStream?,
    val subtitles: List<SubtitleStream>,
    val currentSubtitle: SubtitleStream?,
    val subtitlesEnabled: Boolean,
    val videoStreams: List<VideoStream>,
    val currentVideoStream: VideoStream?,
    val chapters: List<Chapter>,
    /** Decoders, formats and HDR type; null until playback started. */
    val mediaInfo: MediaInfo?,
    /** Seconds; positive values play audio later. */
    val audioDelay: Double,
    /** Seconds; positive values show subtitles later. */
    val subtitleDelay: Double,
    val repeat: RepeatMode,
    val shuffled: Boolean,
    /** The playlist being played, -1 when none. */
    val playlistId: Int,
    /** Position of [item] in [playlistId]'s playlist, -1 when none. */
    val playlistPosition: Int,
    /** Why playback failed when [status] is [PlaybackStatus.ERROR]. */
    val error: String?,
    /** [SystemClock.elapsedRealtime] when [positionMs] was current. */
    val positionTimestamp: Long,
) {
    /** Whether a file is open (opening, buffering, playing or paused). */
    val isActive: Boolean
        get() =
            status == PlaybackStatus.OPENING ||
                status == PlaybackStatus.BUFFERING ||
                status == PlaybackStatus.PLAYING ||
                status == PlaybackStatus.PAUSED

    val isPlaying: Boolean get() = status == PlaybackStatus.PLAYING

    val isPaused: Boolean get() = status == PlaybackStatus.PAUSED

    /** The playback rate: 0 when not playing, [tempo] at normal speed, else [speed]. */
    val rate: Double
        get() =
            when {
                status != PlaybackStatus.PLAYING -> 0.0
                speed == 1 -> tempo
                else -> speed.toDouble()
            }

    /** The position now: [positionMs] plus the time played since [positionTimestamp]. */
    public fun currentPositionMs(): Long {
        val elapsed = SystemClock.elapsedRealtime() - positionTimestamp
        val position = positionMs + (elapsed * rate).toLong()
        return when {
            position < 0 -> 0
            durationMs in 1..<position -> durationMs
            else -> position
        }
    }

    public companion object {
        @JvmField
        public val IDLE: PlayerState =
            PlayerState(
                status = PlaybackStatus.IDLE,
                playerId = -1,
                type = null,
                item = null,
                positionMs = 0,
                durationMs = 0,
                speed = 0,
                tempo = 1.0,
                cachePercentage = 0.0,
                canSeek = false,
                isLive = false,
                audioStreams = emptyList(),
                currentAudioStream = null,
                subtitles = emptyList(),
                currentSubtitle = null,
                subtitlesEnabled = false,
                videoStreams = emptyList(),
                currentVideoStream = null,
                chapters = emptyList(),
                mediaInfo = null,
                audioDelay = 0.0,
                subtitleDelay = 0.0,
                repeat = RepeatMode.OFF,
                shuffled = false,
                playlistId = -1,
                playlistPosition = -1,
                error = null,
                positionTimestamp = 0,
            )
    }
}
