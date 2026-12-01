package app.gyrolet.kodilib.player

import app.gyrolet.kodilib.internal.Json
import app.gyrolet.kodilib.internal.Json.ints
import org.json.JSONObject

/** Kodi's players: video (also live TV), audio and pictures. */
public enum class PlayerType(
    /** Kodi's player id. */
    public val playerId: Int,
) {
    AUDIO(0),
    VIDEO(1),
    PICTURE(2),
    ;

    internal companion object {
        fun of(name: String?): PlayerType? =
            when (name) {
                "video" -> VIDEO
                "audio" -> AUDIO
                "picture" -> PICTURE
                else -> null
            }
    }
}

/** A player Kodi runs, from Player.GetActivePlayers. */
public data class ActivePlayer(
    val playerId: Int,
    val type: PlayerType?,
)

/** An audio stream of the playing file. */
public data class AudioStream(
    val index: Int,
    val name: String,
    val language: String,
    val codec: String,
    val bitrate: Int,
    val channels: Int,
    val sampleRate: Int,
    val isDefault: Boolean,
    val isOriginal: Boolean,
    val isImpaired: Boolean,
) {
    internal companion object {
        fun parse(o: JSONObject?): AudioStream? =
            o?.takeIf { it.has("index") }?.let {
                AudioStream(
                    it.optInt("index"),
                    it.optString("name"),
                    it.optString("language"),
                    it.optString("codec"),
                    it.optInt("bitrate"),
                    it.optInt("channels"),
                    it.optInt("samplerate"),
                    it.optBoolean("isdefault"),
                    it.optBoolean("isoriginal"),
                    it.optBoolean("isimpaired"),
                )
            }
    }
}

/** A subtitle of the playing file: embedded, or external (next to the file, or added). */
public data class SubtitleStream(
    val index: Int,
    val name: String,
    val language: String,
    val isDefault: Boolean,
    val isForced: Boolean,
    val isImpaired: Boolean,
) {
    internal companion object {
        fun parse(o: JSONObject?): SubtitleStream? =
            o?.takeIf { it.has("index") }?.let {
                SubtitleStream(
                    it.optInt("index"),
                    it.optString("name"),
                    it.optString("language"),
                    it.optBoolean("isdefault"),
                    it.optBoolean("isforced"),
                    it.optBoolean("isimpaired"),
                )
            }
    }
}

/** A video stream of the playing file. */
public data class VideoStream(
    val index: Int,
    val name: String,
    val language: String,
    val codec: String,
    val width: Int,
    val height: Int,
) {
    internal companion object {
        fun parse(o: JSONObject?): VideoStream? =
            o?.takeIf { it.has("index") }?.let {
                VideoStream(
                    it.optInt("index"),
                    it.optString("name"),
                    it.optString("language"),
                    it.optString("codec"),
                    it.optInt("width"),
                    it.optInt("height"),
                )
            }
    }
}

/** A chapter of the playing file. */
public data class Chapter(
    /** Kodi's chapter number, from 1. */
    val number: Int,
    val title: String,
    val startMs: Long,
)

/** Player.SetRepeat's modes. */
public enum class RepeatMode(
    internal val kodiName: String,
) {
    OFF("off"),
    ONE("one"),
    ALL("all"),
    ;

    internal companion object {
        fun of(name: String?): RepeatMode = entries.firstOrNull { it.kodiName == name } ?: OFF
    }
}

/** Kodi's predefined seek steps (advancedsettings.xml can change their sizes). */
public enum class SeekStep(
    internal val kodiName: String,
) {
    SMALL_FORWARD("smallforward"),
    SMALL_BACKWARD("smallbackward"),
    BIG_FORWARD("bigforward"),
    BIG_BACKWARD("bigbackward"),
}

/** Kodi's view modes: how the video fits the GUI layer. */
public enum class ViewMode(
    internal val kodiName: String,
    /** The view mode number of [VideoSettings.viewMode]. */
    public val id: Int,
) {
    NORMAL("normal", 0),
    ZOOM("zoom", 1),
    STRETCH_4X3("stretch4x3", 2),
    WIDE_ZOOM("widezoom", 3),
    STRETCH_16X9("stretch16x9", 4),
    ORIGINAL("original", 5),
    CUSTOM("custom", 6),
    STRETCH_16X9_NONLINEAR("stretch16x9nonlin", 7),
    ZOOM_120_WIDTH("zoom120width", 8),
    ZOOM_110_WIDTH("zoom110width", 9),
    ;

    internal companion object {
        fun of(name: String?): ViewMode = entries.firstOrNull { it.kodiName == name } ?: NORMAL

        fun of(id: Int): ViewMode = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

/** Player.GetViewMode: the view mode and the custom view mode's values. */
public data class ViewModeInfo(
    val mode: ViewMode,
    val zoom: Double,
    val pixelRatio: Double,
    val verticalShift: Double,
    val nonLinearStretch: Boolean,
)

/** Kodi's HDR types of a video stream. */
public enum class HdrType {
    NONE,
    HDR10,
    HLG,
    DOLBY_VISION,
    ;

    internal companion object {
        fun of(label: String?): HdrType =
            when (label) {
                "hdr10" -> HDR10
                "hlg" -> HLG
                "dolbyvision" -> DOLBY_VISION
                else -> NONE
            }
    }
}

/**
 * How Kodi plays the current file (its "player process info"): decoders, formats, frame rate and
 * HDR type. Values are 0 or empty until Kodi knows them.
 */
public data class MediaInfo(
    val videoDecoder: String,
    val isHardwareDecoded: Boolean,
    val pixelFormat: String,
    val videoWidth: Int,
    val videoHeight: Int,
    /** Display aspect ratio. */
    val aspectRatio: Double,
    val frameRate: Double,
    val deinterlaceMethod: String,
    val hdrType: HdrType,
    val audioDecoder: String,
    val audioChannels: String,
    val audioSampleRate: Int,
    val audioBitsPerSample: Int,
) {
    internal companion object {
        /** A boolean condition, not a label. */
        const val HW_DECODER: String = "Player.Process(videohwdecoder)"

        val LABELS: List<String> =
            listOf(
                "Player.Process(videodecoder)",
                "Player.Process(pixformat)",
                "Player.Process(videowidth)",
                "Player.Process(videoheight)",
                "Player.Process(videodar)",
                "Player.Process(videofps)",
                "Player.Process(deintmethod)",
                "VideoPlayer.HdrType",
                "Player.Process(audiodecoder)",
                "Player.Process(audiochannels)",
                "Player.Process(audiosamplerate)",
                "Player.Process(audiobitspersample)",
            )

        fun parse(
            labels: JSONObject,
            hardwareDecoded: Boolean,
        ): MediaInfo {
            fun s(label: String) = labels.optString(label)

            // Kodi formats these with the region's digit grouping ("3,840").
            fun i(label: String) = s(label).filter(Char::isDigit).toIntOrNull() ?: 0

            fun d(label: String) = s(label).replace(',', '.').toDoubleOrNull() ?: 0.0
            return MediaInfo(
                videoDecoder = s("Player.Process(videodecoder)"),
                isHardwareDecoded = hardwareDecoded,
                pixelFormat = s("Player.Process(pixformat)"),
                videoWidth = i("Player.Process(videowidth)"),
                videoHeight = i("Player.Process(videoheight)"),
                aspectRatio = d("Player.Process(videodar)"),
                frameRate = d("Player.Process(videofps)"),
                deinterlaceMethod = s("Player.Process(deintmethod)"),
                hdrType = HdrType.of(s("VideoPlayer.HdrType")),
                audioDecoder = s("Player.Process(audiodecoder)"),
                audioChannels = s("Player.Process(audiochannels)"),
                audioSampleRate = i("Player.Process(audiosamplerate)"),
                audioBitsPerSample = i("Player.Process(audiobitspersample)"),
            )
        }
    }
}

/** Player.GetProperties: everything Kodi reports about a player. */
public data class PlayerProperties(
    val type: PlayerType?,
    /** Kodi's speed: 0 paused, 1 normal (see [tempo]), else fast forward or rewind. */
    val speed: Int,
    val positionMs: Long,
    val durationMs: Long,
    val percentage: Double,
    val playlistId: Int,
    val playlistPosition: Int,
    val repeat: RepeatMode,
    val shuffled: Boolean,
    val partyMode: Boolean,
    val canSeek: Boolean,
    val canChangeSpeed: Boolean,
    val canMove: Boolean,
    val canZoom: Boolean,
    val canRotate: Boolean,
    val canShuffle: Boolean,
    val canRepeat: Boolean,
    val isLive: Boolean,
    val cachePercentage: Double,
    val audioStreams: List<AudioStream>,
    val currentAudioStream: AudioStream?,
    val subtitles: List<SubtitleStream>,
    val currentSubtitle: SubtitleStream?,
    val subtitlesEnabled: Boolean,
    val videoStreams: List<VideoStream>,
    val currentVideoStream: VideoStream?,
) {
    internal companion object {
        val ALL: List<String> =
            listOf(
                "type",
                "partymode",
                "speed",
                "time",
                "percentage",
                "totaltime",
                "playlistid",
                "position",
                "repeat",
                "shuffled",
                "canseek",
                "canchangespeed",
                "canmove",
                "canzoom",
                "canrotate",
                "canshuffle",
                "canrepeat",
                "currentaudiostream",
                "audiostreams",
                "subtitleenabled",
                "currentsubtitle",
                "subtitles",
                "live",
                "currentvideostream",
                "videostreams",
                "cachepercentage",
            )

        fun parse(o: JSONObject): PlayerProperties {
            val audio = o.optJSONArray("audiostreams")
            val subs = o.optJSONArray("subtitles")
            val video = o.optJSONArray("videostreams")
            return PlayerProperties(
                type = PlayerType.of(o.optString("type")),
                speed = o.optInt("speed"),
                positionMs = Json.millis(o.optJSONObject("time")),
                durationMs = Json.millis(o.optJSONObject("totaltime")),
                percentage = o.optDouble("percentage", 0.0),
                playlistId = o.optInt("playlistid", -1),
                playlistPosition = o.optInt("position", -1),
                repeat = RepeatMode.of(o.optString("repeat")),
                shuffled = o.optBoolean("shuffled"),
                partyMode = o.optBoolean("partymode"),
                canSeek = o.optBoolean("canseek"),
                canChangeSpeed = o.optBoolean("canchangespeed"),
                canMove = o.optBoolean("canmove"),
                canZoom = o.optBoolean("canzoom"),
                canRotate = o.optBoolean("canrotate"),
                canShuffle = o.optBoolean("canshuffle"),
                canRepeat = o.optBoolean("canrepeat"),
                isLive = o.optBoolean("live"),
                cachePercentage = o.optDouble("cachepercentage", 0.0),
                audioStreams = Json.run { audio.objects() }.mapNotNull { AudioStream.parse(it) },
                currentAudioStream = AudioStream.parse(o.optJSONObject("currentaudiostream")),
                subtitles = Json.run { subs.objects() }.mapNotNull { SubtitleStream.parse(it) },
                currentSubtitle = SubtitleStream.parse(o.optJSONObject("currentsubtitle")),
                subtitlesEnabled = o.optBoolean("subtitleenabled"),
                videoStreams = Json.run { video.objects() }.mapNotNull { VideoStream.parse(it) },
                currentVideoStream = VideoStream.parse(o.optJSONObject("currentvideostream")),
            )
        }
    }
}

/**
 * The video and audio settings of the current playback, as in Kodi's video and audio settings
 * dialogs (engine patch 0004): picture, view mode, deinterlacing, scaling, tone mapping, volume
 * amplification. [supports] tells which ones the current renderer can apply.
 */
public data class VideoSettings(
    /** 0 to 100 (50 unchanged). */
    val brightness: Double,
    /** 0 to 100 (50 unchanged). */
    val contrast: Double,
    /** 0 to 100 (20 unchanged). */
    val gamma: Double,
    /** -1 to 1. */
    val sharpness: Double,
    /** 0 to 1. */
    val noiseReduction: Double,
    val postProcess: Boolean,
    /** Kodi's EINTERLACEMETHOD; one of [interlaceMethods]. */
    val interlaceMethod: Int,
    /** Kodi's ESCALINGMETHOD; one of [scalingMethods]. */
    val scalingMethod: Int,
    val viewMode: ViewMode,
    val zoom: Double,
    val pixelRatio: Double,
    val verticalShift: Double,
    val nonLinearStretch: Boolean,
    /** 0 off, 1 Reinhard, 2 ACES, 3 Hable (HDR to SDR in the GL output). */
    val toneMapMethod: Int,
    /** 0.1 to 5. */
    val toneMapParam: Double,
    /** Decibels, 0 to 60. */
    val volumeAmplification: Double,
    /** Decibels, -10 to 30 (downmixing). */
    val centerMixLevel: Int,
    val supports: Set<String>,
    val interlaceMethods: List<Int>,
    val scalingMethods: List<Int>,
) {
    internal companion object {
        fun parse(o: JSONObject): VideoSettings {
            val supports = o.optJSONObject("supports")
            return VideoSettings(
                brightness = o.optDouble("brightness", 50.0),
                contrast = o.optDouble("contrast", 50.0),
                gamma = o.optDouble("gamma", 20.0),
                sharpness = o.optDouble("sharpness", 0.0),
                noiseReduction = o.optDouble("noisereduction", 0.0),
                postProcess = o.optBoolean("postprocess"),
                interlaceMethod = o.optInt("interlacemethod"),
                scalingMethod = o.optInt("scalingmethod"),
                viewMode = ViewMode.of(o.optInt("viewmode")),
                zoom = o.optDouble("zoom", 1.0),
                pixelRatio = o.optDouble("pixelratio", 1.0),
                verticalShift = o.optDouble("verticalshift", 0.0),
                nonLinearStretch = o.optBoolean("nonlinearstretch"),
                toneMapMethod = o.optInt("tonemapmethod"),
                toneMapParam = o.optDouble("tonemapparam", 1.0),
                volumeAmplification = o.optDouble("volumeamplification", 0.0),
                centerMixLevel = o.optInt("centermixlevel"),
                supports =
                    supports
                        ?.keys()
                        ?.asSequence()
                        ?.filter { supports.optBoolean(it) }
                        ?.toSet() ?: emptySet(),
                interlaceMethods = Json.run { o.optJSONArray("interlacemethods").ints() },
                scalingMethods = Json.run { o.optJSONArray("scalingmethods").ints() },
            )
        }
    }
}

/** Changes for [KodiPlayer.setVideoSettings]; settings left null keep their value. */
public class VideoSettingsUpdate {
    public var brightness: Double? = null
    public var contrast: Double? = null
    public var gamma: Double? = null
    public var sharpness: Double? = null
    public var noiseReduction: Double? = null
    public var postProcess: Boolean? = null
    public var interlaceMethod: Int? = null
    public var scalingMethod: Int? = null
    public var viewMode: ViewMode? = null
    public var zoom: Double? = null
    public var pixelRatio: Double? = null
    public var verticalShift: Double? = null
    public var nonLinearStretch: Boolean? = null
    public var toneMapMethod: Int? = null
    public var toneMapParam: Double? = null
    public var volumeAmplification: Double? = null
    public var centerMixLevel: Int? = null

    internal fun toJson(): Map<String, Any?> =
        Json.obj(
            "brightness" to brightness,
            "contrast" to contrast,
            "gamma" to gamma,
            "sharpness" to sharpness,
            "noisereduction" to noiseReduction,
            "postprocess" to postProcess,
            "interlacemethod" to interlaceMethod,
            "scalingmethod" to scalingMethod,
            "viewmode" to viewMode?.id,
            "zoom" to zoom,
            "pixelratio" to pixelRatio,
            "verticalshift" to verticalShift,
            "nonlinearstretch" to nonLinearStretch,
            "tonemapmethod" to toneMapMethod,
            "tonemapparam" to toneMapParam,
            "volumeamplification" to volumeAmplification,
            "centermixlevel" to centerMixLevel,
        )
}
