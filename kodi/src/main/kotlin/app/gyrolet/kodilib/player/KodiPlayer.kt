package app.gyrolet.kodilib.player

import android.net.Uri
import android.util.Log
import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.KodiException
import app.gyrolet.kodilib.KodiItem
import app.gyrolet.kodilib.PlayerStateListener
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json
import app.gyrolet.kodilib.internal.Json.objects
import app.gyrolet.kodilib.internal.Rpc
import app.gyrolet.kodilib.internal.RpcCall
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kodi's player (JSON-RPC `Player.*`): opening media, transport, seeking, speed and tempo, audio,
 * video and subtitle streams, delays, chapters, view modes and the per-video settings of Kodi's
 * video and audio settings dialogs. Commands act on the active player and reach Kodi in call
 * order.
 *
 * Observe [state] (or add a [PlayerStateListener]) for what plays and where.
 */
public class KodiPlayer internal constructor(
    private val client: EngineClient,
) {
    private val resolver = MediaResolver(client)
    private val tracker = PlayerTracker(client, onStarted = ::onStarted, onEnded = ::onEnded)
    private val lock = Any()
    private var served = mutableListOf<String>()
    private var pendingSubtitles = emptyList<String>()

    init {
        tracker.start()
    }

    /** The player's state; updated while observed. */
    public val state: StateFlow<PlayerState> = tracker.state.asStateFlow()

    /** The player's latest state. */
    public val currentState: PlayerState get() = tracker.state.value

    /** Receives every change of [state] on the main thread; polls the position meanwhile. */
    public fun addStateListener(listener: PlayerStateListener) {
        tracker.addListener(listener)
    }

    public fun removeStateListener(listener: PlayerStateListener) {
        tracker.removeListener(listener)
    }

    // ---- Opening --------------------------------------------------------------------------------

    /** Plays [item], replacing what plays. */
    public fun open(item: MediaItem): KodiCall<Unit> =
        client.launch {
            client.ordered { rpc ->
                val previous: List<String>
                val current = mutableListOf<String>()
                val path = (item.target as? MediaTarget.File)?.let { resolver.resolve(it, current) }
                synchronized(lock) {
                    previous = served
                    served = current
                    pendingSubtitles = item.subtitles
                }
                resolver.clearSubtitles()
                tracker.opening(item.startPaused)
                try {
                    rpc.call("Player.Open", Json.obj("item" to item.target.toJson(path), "options" to item.options()))
                } catch (e: KodiException) {
                    tracker.openFailed(e.message ?: "Kodi refused to open the file")
                    current.forEach(client::releaseFile)
                    throw e
                } finally {
                    releaseLater(previous)
                }
            }
        }

    /** Plays a path or URI. */
    public fun open(uri: String): KodiCall<Unit> = open(MediaItem.fromUri(uri))

    public fun open(uri: Uri): KodiCall<Unit> = open(MediaItem.fromUri(uri))

    // ---- Transport ------------------------------------------------------------------------------

    public fun play(): KodiCall<Unit> = setPaused(false)

    public fun pause(): KodiCall<Unit> = setPaused(true)

    public fun setPaused(paused: Boolean): KodiCall<Unit> {
        tracker.cancelHold()
        return command { rpc, id -> rpc.call("Player.PlayPause", Json.obj("playerid" to id, "play" to !paused)) }
    }

    public fun togglePause(): KodiCall<Unit> {
        tracker.cancelHold()
        return command { rpc, id -> rpc.call("Player.PlayPause", Json.obj("playerid" to id, "play" to "toggle")) }
    }

    public fun stop(): KodiCall<Unit> = command { rpc, id -> rpc.call("Player.Stop", Json.obj("playerid" to id)) }

    /** Next item of the playlist being played. */
    public fun next(): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call(
                "Player.GoTo",
                Json.obj(
                    "playerid" to id,
                    "to" to "next",
                ),
            )
        }

    public fun previous(): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call(
                "Player.GoTo",
                Json.obj(
                    "playerid" to id,
                    "to" to "previous",
                ),
            )
        }

    /** Plays the item at [position] of the playlist being played. */
    public fun goTo(position: Int): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call(
                "Player.GoTo",
                Json.obj(
                    "playerid" to id,
                    "to" to position,
                ),
            )
        }

    // ---- Seeking --------------------------------------------------------------------------------

    public fun seekTo(positionMs: Long): KodiCall<Unit> = seek(Json.obj("time" to Json.time(positionMs)))

    /** Relative seek by whole seconds (negative: back). */
    public fun seekBy(seconds: Int): KodiCall<Unit> = seek(Json.obj("seconds" to seconds))

    public fun seekToPercentage(percentage: Double): KodiCall<Unit> =
        seek(
            Json.obj(
                "percentage" to percentage.coerceIn(0.0, 100.0),
            ),
        )

    /** Seeks by one of Kodi's seek steps (sizes from advancedsettings.xml). */
    public fun seek(step: SeekStep): KodiCall<Unit> = seek(Json.obj("step" to step.kodiName))

    /** Seeks to the start of a chapter, by its [Chapter.number]. */
    public fun seekToChapter(number: Int): KodiCall<Unit> =
        command { rpc, id ->
            val chapter =
                chapters(rpc, id).firstOrNull { it.number == number } ?: throw KodiException("no chapter $number")
            rpc.call(
                "Player.Seek",
                Json.obj("playerid" to id, "value" to Json.obj("time" to Json.time(chapter.startMs))),
            )
        }

    /** The next chapter, or a big step forward without chapters. */
    public fun nextChapter(): KodiCall<Unit> = action("chapterorbigstepforward")

    /** The previous chapter, or a big step back without chapters. */
    public fun previousChapter(): KodiCall<Unit> = action("chapterorbigstepback")

    private fun seek(value: Map<String, Any?>): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call("Player.Seek", Json.obj("playerid" to id, "value" to value))
            tracker.request(PlayerTracker.POSITION)
        }

    // ---- Speed and tempo ------------------------------------------------------------------------

    /**
     * Kodi's playback speed: 1 normal, 0 paused, 2 to 32 fast forward, -1 to -32 rewind (powers of
     * two). For other rates use [setTempo].
     */
    public fun setSpeed(speed: Int): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call("Player.SetSpeed", Json.obj("playerid" to id, "speed" to speed))
            tracker.request(PlayerTracker.POSITION)
        }

    /** Plays faster or slower with audio (above 0.75 and below 2.1); 1.0 is normal. */
    public fun setTempo(tempo: Double): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call("Player.SetTempo", Json.obj("playerid" to id, "tempo" to tempo))
            tracker.request(PlayerTracker.POSITION)
        }

    // ---- Streams and subtitles ------------------------------------------------------------------

    /** Selects an audio stream by its [AudioStream.index]. */
    public fun selectAudioStream(index: Int): KodiCall<Unit> = streamCommand("Player.SetAudioStream", "stream", index)

    public fun nextAudioStream(): KodiCall<Unit> = streamCommand("Player.SetAudioStream", "stream", "next")

    /** Selects a video stream (angle) by its [VideoStream.index]. */
    public fun selectVideoStream(index: Int): KodiCall<Unit> = streamCommand("Player.SetVideoStream", "stream", index)

    /** Selects a subtitle by its [SubtitleStream.index] and shows subtitles if [enable]. */
    @JvmOverloads
    public fun selectSubtitle(
        index: Int,
        enable: Boolean = true,
    ): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call("Player.SetSubtitle", Json.obj("playerid" to id, "subtitle" to index, "enable" to enable))
            tracker.request(PlayerTracker.FULL)
        }

    public fun setSubtitlesEnabled(enabled: Boolean): KodiCall<Unit> =
        streamCommand("Player.SetSubtitle", "subtitle", if (enabled) "on" else "off")

    public fun nextSubtitle(): KodiCall<Unit> = streamCommand("Player.SetSubtitle", "subtitle", "next")

    /** Adds and shows an external subtitle: a path or URI (`content://` too). */
    public fun addSubtitle(uri: String): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call("Player.AddSubtitle", Json.obj("playerid" to id, "subtitle" to resolver.subtitlePath(uri)))
            tracker.request(PlayerTracker.FULL)
        }

    public fun addSubtitle(uri: Uri): KodiCall<Unit> = addSubtitle(uri.toString())

    /** Audio delay in seconds (positive: later), in steps of 0.025 within ±10 s by default. */
    public fun setAudioDelay(seconds: Double): KodiCall<Double> = delayCommand("Player.SetAudioDelay", seconds)

    public fun audioDelay(): KodiCall<Double> =
        client.launch {
            (client.call("Player.GetAudioDelay") as? JSONObject)?.optDouble("offset", 0.0)
                ?: 0.0
        }

    /** Subtitle delay in seconds (positive: later), in steps of 0.1 within ±10 s by default. */
    public fun setSubtitleDelay(seconds: Double): KodiCall<Double> = delayCommand("Player.SetSubtitleDelay", seconds)

    public fun subtitleDelay(): KodiCall<Double> =
        client.launch {
            (client.call("Player.GetSubtitleDelay") as? JSONObject)?.optDouble("offset", 0.0)
                ?: 0.0
        }

    // ---- Video ------------------------------------------------------------------------------------

    /** The settings of Kodi's video and audio settings dialogs for the current video. */
    public fun videoSettings(): KodiCall<VideoSettings> =
        query {
            rpc,
            id,
            ->
            VideoSettings.parse(rpc.call("Player.GetVideoSettings", Json.obj("playerid" to id)) as JSONObject)
        }

    /** Changes video and audio settings of the current video; returns the settings now in effect. */
    public fun setVideoSettings(update: VideoSettingsUpdate): KodiCall<VideoSettings> =
        query { rpc, id ->
            VideoSettings.parse(
                rpc.call(
                    "Player.SetVideoSettings",
                    Json.obj(
                        "playerid" to id,
                        "settings" to update.toJson(),
                    ),
                ) as JSONObject,
            )
        }

    @JvmSynthetic
    public fun setVideoSettings(block: VideoSettingsUpdate.() -> Unit): KodiCall<VideoSettings> =
        setVideoSettings(VideoSettingsUpdate().apply(block))

    public fun viewMode(): KodiCall<ViewModeInfo> =
        client.launch {
            val o = client.call("Player.GetViewMode") as JSONObject
            ViewModeInfo(
                ViewMode.of(o.optString("viewmode")),
                o.optDouble("zoom", 1.0),
                o.optDouble("pixelratio", 1.0),
                o.optDouble("verticalshift", 0.0),
                o.optBoolean("nonlinearstretch"),
            )
        }

    public fun setViewMode(mode: ViewMode): KodiCall<Unit> =
        client.launch {
            if (mode == ViewMode.CUSTOM) {
                client.ordered { rpc ->
                    rpc.call(
                        "Player.SetVideoSettings",
                        Json.obj(
                            "playerid" to playerId(rpc),
                            "settings" to Json.obj("viewmode" to mode.id),
                        ),
                    )
                }
            } else {
                client.call("Player.SetViewMode", Json.obj("viewmode" to mode.kodiName))
            }
        }

    /** The custom view mode: zoom and pixel ratio 0.5 to 2, vertical shift -2 to 2; null keeps a value. */
    public fun setCustomViewMode(
        zoom: Double?,
        pixelRatio: Double?,
        verticalShift: Double?,
        nonLinearStretch: Boolean?,
    ): KodiCall<Unit> =
        client.launch {
            val custom =
                Json.obj(
                    "zoom" to zoom,
                    "pixelratio" to pixelRatio,
                    "verticalshift" to verticalShift,
                    "nonlinearstretch" to nonLinearStretch,
                )
            client.call("Player.SetViewMode", Json.obj("viewmode" to custom))
        }

    /** Zoom of pictures, 1 to 10. */
    public fun zoom(level: Int): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call(
                "Player.Zoom",
                Json.obj(
                    "playerid" to id,
                    "zoom" to level,
                ),
            )
        }

    /** Rotates pictures. */
    @JvmOverloads
    public fun rotate(clockwise: Boolean = true): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call(
                "Player.Rotate",
                Json.obj(
                    "playerid" to id,
                    "value" to if (clockwise) "clockwise" else "counterclockwise",
                ),
            )
        }

    // ---- Playlist modes ---------------------------------------------------------------------------

    public fun setRepeat(mode: RepeatMode): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call(
                "Player.SetRepeat",
                Json.obj(
                    "playerid" to id,
                    "repeat" to mode.kodiName,
                ),
            )
        }

    public fun setShuffle(shuffled: Boolean): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call(
                "Player.SetShuffle",
                Json.obj(
                    "playerid" to id,
                    "shuffle" to shuffled,
                ),
            )
        }

    public fun setPartyMode(enabled: Boolean): KodiCall<Unit> =
        command { rpc, id -> rpc.call("Player.SetPartymode", Json.obj("playerid" to id, "partymode" to enabled)) }

    // ---- Queries ----------------------------------------------------------------------------------

    /** Everything Kodi reports about the active player. */
    public fun properties(): KodiCall<PlayerProperties> =
        query { rpc, id ->
            PlayerProperties.parse(
                rpc.call(
                    "Player.GetProperties",
                    Json.obj(
                        "playerid" to id,
                        "properties" to PlayerProperties.ALL,
                    ),
                ) as JSONObject,
            )
        }

    /** The playing item; [properties] are fields of Kodi's List.Fields.All (title, art, plot, ...). */
    @JvmOverloads
    public fun item(properties: List<String> = KodiItem.DEFAULT_PROPERTIES): KodiCall<KodiItem> =
        query { rpc, id ->
            val result =
                rpc.call(
                    "Player.GetItem",
                    Json.obj("playerid" to id, "properties" to properties),
                ) as JSONObject
            KodiItem.parse(result.optJSONObject("item") ?: JSONObject())
        }

    /** Decoders, formats, frame rate and HDR type of the current playback. */
    public fun mediaInfo(): KodiCall<MediaInfo> =
        client.launch {
            val r =
                client.batch(
                    listOf(
                        RpcCall("XBMC.GetInfoLabels", Json.obj("labels" to MediaInfo.LABELS)),
                        RpcCall("XBMC.GetInfoBooleans", Json.obj("booleans" to listOf(MediaInfo.HW_DECODER))),
                    ),
                )
            val labels = r[0].getOrThrow() as JSONObject
            MediaInfo.parse(labels, (r[1].getOrNull() as? JSONObject)?.optBoolean(MediaInfo.HW_DECODER) == true)
        }

    public fun chapters(): KodiCall<List<Chapter>> = query { rpc, id -> chapters(rpc, id) }

    /** The players Kodi runs. */
    public fun activePlayers(): KodiCall<List<ActivePlayer>> =
        client.launch {
            Json.run { (client.call("Player.GetActivePlayers") as? JSONArray).objects() }.map {
                ActivePlayer(it.optInt("playerid"), PlayerType.of(it.optString("type")))
            }
        }

    // ---- Implementation ---------------------------------------------------------------------------

    private fun <T> command(block: suspend (Rpc, Int) -> T): KodiCall<Unit> =
        client.launch {
            client.ordered { rpc -> block(rpc, playerId(rpc)) }
        }

    private fun <T> query(block: suspend (Rpc, Int) -> T): KodiCall<T> =
        client.launch {
            client.ordered { rpc -> block(rpc, playerId(rpc)) }
        }

    private fun streamCommand(
        method: String,
        name: String,
        value: Any,
    ): KodiCall<Unit> =
        command { rpc, id ->
            rpc.call(method, Json.obj("playerid" to id, name to value))
            tracker.request(PlayerTracker.FULL)
        }

    private fun delayCommand(
        method: String,
        seconds: Double,
    ): KodiCall<Double> =
        query { rpc, id ->
            val offset =
                (
                    rpc.call(
                        method,
                        Json.obj("playerid" to id, "offset" to seconds),
                    ) as? JSONObject
                )?.optDouble("offset", seconds)
                    ?: seconds
            tracker.request(PlayerTracker.FULL)
            offset
        }

    private fun action(name: String): KodiCall<Unit> =
        client.launch {
            client.call("Input.ExecuteAction", Json.obj("action" to name))
            tracker.request(PlayerTracker.POSITION)
        }

    private suspend fun chapters(
        rpc: Rpc,
        id: Int,
    ): List<Chapter> =
        Json.run { (rpc.call("Player.GetChapters", Json.obj("playerid" to id)) as? JSONArray).objects() }.map {
            Chapter(it.optInt("index"), it.optString("title"), (it.optDouble("time", 0.0) * 1000).toLong())
        }

    /** The active player: the tracked one, else the one Kodi reports (video first). */
    private suspend fun playerId(rpc: Rpc): Int {
        tracker.state.value.playerId
            .takeIf { it >= 0 }
            ?.let { return it }
        val players = Json.run { (rpc.call("Player.GetActivePlayers") as? JSONArray).objects() }
        val byType = players.associateBy { it.optString("type") }
        val chosen =
            byType["video"] ?: byType["audio"] ?: players.firstOrNull() ?: throw KodiException("nothing is playing")
        return chosen.optInt("playerid")
    }

    private fun onStarted() {
        val subtitles = synchronized(lock) { pendingSubtitles.also { pendingSubtitles = emptyList() } }
        if (subtitles.isEmpty()) return
        client.scope.launch {
            for (uri in subtitles) {
                try {
                    addSubtitle(uri).await()
                } catch (e: KodiException) {
                    Log.w(TAG, "cannot add the subtitle $uri: ${e.message}")
                }
            }
        }
    }

    private fun onEnded() {
        val ended = synchronized(lock) { served.also { served = mutableListOf() } }
        releaseLater(ended)
    }

    /** Releases served descriptors once Kodi has closed them. */
    private fun releaseLater(urls: List<String>) {
        if (urls.isEmpty()) return
        client.scope.launch {
            delay(RELEASE_DELAY_MS)
            urls.forEach(client::releaseFile)
        }
    }

    private companion object {
        const val TAG = "KodiLib"
        const val RELEASE_DELAY_MS = 5000L
    }
}
