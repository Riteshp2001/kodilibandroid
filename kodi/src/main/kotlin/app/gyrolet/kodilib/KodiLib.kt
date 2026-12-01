package app.gyrolet.kodilib

import android.content.Context
import android.view.Surface
import app.gyrolet.kodilib.addons.KodiAddons
import app.gyrolet.kodilib.application.KodiApplication
import app.gyrolet.kodilib.files.KodiFiles
import app.gyrolet.kodilib.info.KodiInfo
import app.gyrolet.kodilib.input.KodiInput
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.EngineRuntime
import app.gyrolet.kodilib.player.KodiPlayer
import app.gyrolet.kodilib.playlist.KodiPlaylist
import app.gyrolet.kodilib.settings.KodiSettings
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Kodi as a playback engine for Android applications.
 *
 * Kodi runs headless in its own process (`:kodi`) and renders into Surfaces of the application:
 * the GUI layer ([attachSurface]: video drawn by Kodi's GL renderer, subtitles) and, for
 * hardware decoding straight to the display (HDR, Dolby Vision, lowest power), the video layer
 * ([attachVideoSurface]). `ui.KodiVideoView` sets both up. Everything else is Kodi's JSON-RPC API:
 * the typed modules ([player], [playlist], [application], [settings], [input], [info], [files],
 * [addons]) cover what a player needs, and [call] reaches every one of Kodi's methods
 * (VideoLibrary, AudioLibrary, PVR, Favourites, ...). [notifications] are Kodi's JSON-RPC
 * notifications.
 *
 * ```
 * KodiLib.create(context)
 * KodiLib.player.open("https://example.com/film.mkv")
 * KodiLib.player.state.collect { state -> ... }
 * ```
 */
public object KodiLib {
    private val client = EngineClient()

    /** Playback: opening media, transport, streams, subtitles, delays, video settings. */
    @JvmStatic
    public val player: KodiPlayer by lazy { KodiPlayer(client) }

    /** The audio, video and picture playlists. */
    @JvmStatic
    public val playlist: KodiPlaylist by lazy { KodiPlaylist(client) }

    /** Volume, mute and versions. */
    @JvmStatic
    public val application: KodiApplication by lazy { KodiApplication(client) }

    /** Kodi's settings (audio output, passthrough, subtitles, decoding, cache, ...). */
    @JvmStatic
    public val settings: KodiSettings by lazy { KodiSettings(client) }

    /** Kodi's actions and text input. */
    @JvmStatic
    public val input: KodiInput by lazy { KodiInput(client) }

    /** Kodi's info labels and boolean conditions. */
    @JvmStatic
    public val info: KodiInfo by lazy { KodiInfo(client) }

    /** Directory listings of everything Kodi reads (smb, nfs, upnp, add-ons, ...). */
    @JvmStatic
    public val files: KodiFiles by lazy { KodiFiles(client) }

    /** Installed add-ons. */
    @JvmStatic
    public val addons: KodiAddons by lazy { KodiAddons(client) }

    // ---- Lifecycle ----------------------------------------------------------------------------

    /**
     * Starts the engine; a no-op while it runs. Kodi starts in its process and is ready when
     * [state] is [EngineState.Ready] (seconds; longer the first time, when Kodi's files are
     * installed). Requests made before then wait for Kodi.
     */
    @JvmStatic
    @JvmOverloads
    public fun create(
        context: Context,
        config: KodiConfig = KodiConfig.DEFAULT,
    ) {
        client.create(context, config)
    }

    /**
     * Stops playback and the engine, ending its process. [create] starts a new one and reuses
     * still-valid attached Surfaces. Detach the Surfaces when their owners destroy them.
     */
    @JvmStatic
    public fun destroy() {
        client.destroy()
    }

    @JvmStatic
    public val isCreated: Boolean get() = client.isCreated

    /** The engine's state. */
    @JvmStatic
    public val state: StateFlow<EngineState> = client.state.asStateFlow()

    /** The engine's current state. */
    @JvmStatic
    public val engineState: EngineState get() = client.state.value

    /** Completes when Kodi is ready; fails when the engine fails or is not created. */
    @JvmStatic
    public fun awaitReady(): KodiCall<Unit> =
        client.launch {
            client.awaitEngine()
        }

    /**
     * Whether this is the engine's process. Android runs the application's Application class in
     * it too; skip the application's own initialization there:
     * `if (KodiLib.isEngineProcess()) return`.
     */
    @JvmStatic
    public fun isEngineProcess(): Boolean = EngineClient.isEngineProcess()

    // ---- Surfaces -----------------------------------------------------------------------------

    /**
     * The Surface of Kodi's GUI layer: Kodi draws subtitles here, and the video too unless it
     * plays on the video layer. [width] and [height] are its size in pixels (0: Kodi asks the
     * Surface). Returns once Kodi uses it; may be called before [create].
     */
    @JvmStatic
    @JvmOverloads
    public fun attachSurface(
        surface: Surface,
        width: Int = 0,
        height: Int = 0,
    ) {
        client.setSurface(EngineRuntime.LAYER_GUI, surface, width, height)
    }

    /** Takes the GUI layer's Surface away; returns once Kodi no longer draws to it. Playback goes on. */
    @JvmStatic
    public fun detachSurface() {
        client.setSurface(EngineRuntime.LAYER_GUI, null, 0, 0)
    }

    /** The GUI layer's Surface changed size. */
    @JvmStatic
    public fun setSurfaceSize(
        width: Int,
        height: Int,
    ) {
        client.resizeSurface(EngineRuntime.LAYER_GUI, width, height)
    }

    /**
     * The Surface of the video layer: MediaCodec decodes video straight to it, for HDR and Dolby
     * Vision output and the lowest power use. The layer belongs below the GUI layer, at [videoRect]
     * (a SurfaceView below a SurfaceView with `setZOrderMediaOverlay(true)`). Without a video layer
     * Kodi renders the video in its GL layer, where Kodi's picture settings, deinterlacing and
     * scaling methods apply.
     */
    @JvmStatic
    @JvmOverloads
    public fun attachVideoSurface(
        surface: Surface,
        width: Int = 0,
        height: Int = 0,
    ) {
        client.setSurface(EngineRuntime.LAYER_VIDEO, surface, width, height)
    }

    /** Takes the video layer's Surface away; returns once Kodi no longer renders to it. */
    @JvmStatic
    public fun detachVideoSurface() {
        client.setSurface(EngineRuntime.LAYER_VIDEO, null, 0, 0)
    }

    @JvmStatic
    public fun setVideoSurfaceSize(
        width: Int,
        height: Int,
    ) {
        client.resizeSurface(EngineRuntime.LAYER_VIDEO, width, height)
    }

    /** Where the video layer belongs, in GUI layer pixels; [VideoRect.EMPTY] without video on it. */
    @JvmStatic
    public val videoRect: StateFlow<VideoRect> = client.videoRect.asStateFlow()

    @JvmStatic
    public fun addVideoRectListener(listener: VideoRectListener) {
        client.addVideoRectListener(listener)
    }

    @JvmStatic
    public fun removeVideoRectListener(listener: VideoRectListener) {
        client.removeVideoRectListener(listener)
    }

    // ---- JSON-RPC ------------------------------------------------------------------------------

    /**
     * Calls any of Kodi's JSON-RPC methods (see `JSONRPC.Introspect` and kodi.wiki "JSON-RPC API")
     * and returns its result: a JSONObject, JSONArray, String, Boolean, Number or null. [params]
     * is a JSONObject, Map or List (by-position parameters); numbers keep their type, so pass a
     * Double where Kodi takes a number.
     *
     * Methods reach Kodi in call order, except library and file queries (`Files.*`,
     * `VideoLibrary.*`, `AudioLibrary.*`, `PVR.*`, `Addons.*`, ...), which run concurrently.
     */
    @JvmStatic
    @JvmOverloads
    public fun call(
        method: String,
        params: Any? = null,
    ): KodiCall<Any?> = client.launch { client.call(method, params) }

    /** Sends a JSON-RPC request (or batch) as text and returns Kodi's response text. */
    @JvmStatic
    public fun request(json: String): KodiCall<String> = client.launch { client.request(json) }

    // ---- Notifications and log --------------------------------------------------------------

    /** Kodi's notifications (see [KodiNotifications]) as they happen. */
    @JvmStatic
    public val notifications: SharedFlow<KodiNotification> = client.notifications.asSharedFlow()

    @JvmStatic
    public fun addNotificationListener(listener: KodiNotificationListener) {
        client.addNotificationListener(listener)
    }

    @JvmStatic
    public fun removeNotificationListener(listener: KodiNotificationListener) {
        client.removeNotificationListener(listener)
    }

    /** Kodi's log from [setLogLevel]'s level on. */
    @JvmStatic
    public val logs: SharedFlow<KodiLogMessage> = client.logs.asSharedFlow()

    /**
     * Receive Kodi's log from [level] on; null stops it. Kodi logs debug entries only with
     * [KodiConfig.debugLogging].
     */
    @JvmStatic
    public fun setLogLevel(level: KodiLogLevel?) {
        client.setLogLevel(level)
    }

    @JvmStatic
    public fun addLogListener(listener: KodiLogListener) {
        client.addLogListener(listener)
    }

    @JvmStatic
    public fun removeLogListener(listener: KodiLogListener) {
        client.removeLogListener(listener)
    }

    @JvmStatic
    public fun addEngineStateListener(listener: EngineStateListener) {
        client.addStateListener(listener)
    }

    @JvmStatic
    public fun removeEngineStateListener(listener: EngineStateListener) {
        client.removeStateListener(listener)
    }
}
