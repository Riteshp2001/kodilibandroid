package app.gyrolet.kodilib

import org.json.JSONObject

/**
 * A Kodi notification, as JSON-RPC clients receive it: [method] (`Player.OnPlay`,
 * `Application.OnVolumeChanged`, ...), the [sender] (`xbmc` for Kodi itself, else an add-on id) and
 * [data]. See [KodiNotifications] for the notifications Kodi sends.
 */
public class KodiNotification(
    public val method: String,
    public val sender: String,
    /** JSONObject, JSONArray, String, Boolean, Number or null. */
    public val data: Any?,
    /** The notification's JSON-RPC text. */
    public val json: String,
) {
    /** The part of [method] before the dot: `Player`, `Playlist`, `Application`, ... */
    public val namespace: String get() = method.substringBefore('.')

    /** [data] when it is an object. */
    public val dataObject: JSONObject? get() = data as? JSONObject

    override fun toString(): String = json

    internal companion object {
        /** Null for text that is no notification. */
        fun parse(json: String): KodiNotification? {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
            val method = o.optString("method").takeIf { it.isNotEmpty() } ?: return null
            val params = o.optJSONObject("params")
            val data = params?.opt("data")?.takeIf { it != JSONObject.NULL }
            return KodiNotification(method, params?.optString("sender").orEmpty(), data, json)
        }
    }
}

/** Names of Kodi's notifications ([KodiNotification.method]). */
public object KodiNotifications {
    public const val PLAYER_ON_PLAY: String = "Player.OnPlay"
    public const val PLAYER_ON_RESUME: String = "Player.OnResume"
    public const val PLAYER_ON_PAUSE: String = "Player.OnPause"
    public const val PLAYER_ON_STOP: String = "Player.OnStop"
    public const val PLAYER_ON_SEEK: String = "Player.OnSeek"
    public const val PLAYER_ON_SPEED_CHANGED: String = "Player.OnSpeedChanged"

    /** Playback of the file started (first audio and video frames). */
    public const val PLAYER_ON_AV_START: String = "Player.OnAVStart"

    /** Streams or their properties changed (audio stream, subtitle, video size, ...). */
    public const val PLAYER_ON_AV_CHANGE: String = "Player.OnAVChange"
    public const val PLAYER_ON_PROPERTY_CHANGED: String = "Player.OnPropertyChanged"

    /** Kodi could not open or play the file (engine mode); Player.OnStop follows. */
    public const val PLAYER_ON_ERROR: String = "Player.OnError"
    public const val PLAYLIST_ON_ADD: String = "Playlist.OnAdd"
    public const val PLAYLIST_ON_REMOVE: String = "Playlist.OnRemove"
    public const val PLAYLIST_ON_CLEAR: String = "Playlist.OnClear"
    public const val APPLICATION_ON_VOLUME_CHANGED: String = "Application.OnVolumeChanged"
    public const val INFO_ON_CHANGED: String = "Info.OnChanged"
    public const val SYSTEM_ON_QUIT: String = "System.OnQuit"
    public const val VIDEO_LIBRARY_ON_UPDATE: String = "VideoLibrary.OnUpdate"
    public const val VIDEO_LIBRARY_ON_SCAN_FINISHED: String = "VideoLibrary.OnScanFinished"
    public const val AUDIO_LIBRARY_ON_UPDATE: String = "AudioLibrary.OnUpdate"
}
