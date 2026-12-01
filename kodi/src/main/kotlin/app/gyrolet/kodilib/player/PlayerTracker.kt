package app.gyrolet.kodilib.player

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import app.gyrolet.kodilib.EngineState
import app.gyrolet.kodilib.KodiException
import app.gyrolet.kodilib.KodiItem
import app.gyrolet.kodilib.KodiNotification
import app.gyrolet.kodilib.KodiNotifications
import app.gyrolet.kodilib.PlayerStateListener
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json
import app.gyrolet.kodilib.internal.Json.objects
import app.gyrolet.kodilib.internal.RpcCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Keeps [state] current: Kodi's player notifications change it at once and trigger a refresh of
 * the details; while someone observes the state, the position is polled as long as something
 * plays.
 */
internal class PlayerTracker(
    private val client: EngineClient,
) {
    val state = MutableStateFlow(PlayerState.IDLE)
    private val listeners = CopyOnWriteArrayList<PlayerStateListener>()
    private val main = Handler(Looper.getMainLooper())
    private val pending = AtomicInteger()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val transitionLock = Any()
    private var openNotifications: MutableList<KodiNotification>? = null
    private var onPlaybackStarted: (() -> Unit)? = null

    /** Changes with every state change made from a notification: older refresh results are stale. */
    private val events = AtomicLong()

    /** Whether the file started playing: Player.OnAVStart, or its position advanced. */
    @Volatile
    private var avStarted = false

    /** The first position a refresh saw since Player.OnPlay, -1 before. */
    @Volatile
    private var firstPositionMs = -1L

    /** When open() sent Player.Open, until Kodi's Player.OnPlay; 0 when no open is pending. */
    @Volatile
    private var openPendingSince = 0L

    @Volatile
    private var holdPaused = false

    fun start() {
        client.addNotificationHandler(::onNotification)
        client.scope.launch { client.state.collect { onEngineState(it) } }
        client.scope.launch { state.subscriptionCount.collect { if (it > 0) request(POSITION) } }
        client.scope.launch { loop() }
    }

    fun addListener(listener: PlayerStateListener) {
        if (listeners.addIfAbsent(listener)) request(POSITION)
    }

    fun removeListener(listener: PlayerStateListener) {
        listeners.remove(listener)
    }

    /** Refreshes the state soon ([FULL] or [POSITION]). */
    fun request(flags: Int) {
        pending.updateAndGet { it or flags }
        wake.trySend(Unit)
    }

    /** Stage notifications until Kodi accepts the open; they can arrive before its reply. */
    suspend fun open(
        startPaused: Boolean,
        onStarted: () -> Unit,
        request: suspend () -> Unit,
    ) {
        client.awaitEngine()
        val buffered = mutableListOf<KodiNotification>()
        synchronized(transitionLock) {
            check(openNotifications == null)
            openNotifications = buffered
        }
        var accepted = false
        try {
            request()
            accepted = true
        } finally {
            synchronized(transitionLock) {
                if (openNotifications === buffered) {
                    openNotifications = null
                    if (accepted) {
                        onPlaybackStarted = onStarted
                        opening(startPaused)
                    }
                    buffered.forEach(::applyNotification)
                }
            }
        }
    }

    private fun opening(startPaused: Boolean) {
        events.incrementAndGet()
        openPendingSince = SystemClock.elapsedRealtime()
        avStarted = false
        firstPositionMs = -1
        holdPaused = startPaused
        set(PlayerState.IDLE.copy(status = PlaybackStatus.OPENING, positionTimestamp = SystemClock.elapsedRealtime()))
        request(FULL)
    }

    /** The application resumed or paused playback itself: a start hold no longer applies. */
    fun cancelHold() {
        holdPaused = false
    }

    // ---- Notifications ----------------------------------------------------------------------------

    private fun onNotification(n: KodiNotification) {
        if (n.namespace != "Player") return
        synchronized(transitionLock) {
            val buffered = openNotifications
            if (buffered == null) applyNotification(n) else buffered.add(n)
        }
    }

    private fun applyNotification(n: KodiNotification) {
        val data = n.dataObject
        val player = data?.optJSONObject("player")
        val id = player?.optInt("playerid", -1) ?: -1
        val now = SystemClock.elapsedRealtime()
        when (n.method) {
            KodiNotifications.PLAYER_ON_PLAY -> {
                events.incrementAndGet()
                openPendingSince = 0
                avStarted = false
                firstPositionMs = -1
                val previous = state.value
                set(
                    PlayerState.IDLE.copy(
                        status = PlaybackStatus.OPENING,
                        playerId = if (id >= 0) id else previous.playerId,
                        speed = player?.optInt("speed", 1) ?: 1,
                        positionTimestamp = now,
                    ),
                )
                if (holdPaused && id >= 0) client.scope.launch { holdPausedAtStart(id) }
                request(FULL)
            }
            KodiNotifications.PLAYER_ON_AV_START -> {
                avStarted = true
                request(FULL)
                val onStarted = onPlaybackStarted
                onPlaybackStarted = null
                onStarted?.invoke()
            }
            KodiNotifications.PLAYER_ON_PAUSE -> {
                events.incrementAndGet()
                state.update {
                    it.copy(
                        status = PlaybackStatus.PAUSED,
                        speed = 0,
                        positionMs = it.currentPositionMs(),
                        positionTimestamp = now,
                    )
                }
                dispatch()
                request(POSITION)
            }
            KodiNotifications.PLAYER_ON_RESUME, KodiNotifications.PLAYER_ON_SPEED_CHANGED -> {
                events.incrementAndGet()
                val speed = player?.optInt("speed", 1) ?: 1
                state.update {
                    val status =
                        when {
                            speed == 0 -> PlaybackStatus.PAUSED
                            avStarted -> PlaybackStatus.PLAYING
                            else -> PlaybackStatus.OPENING
                        }
                    it.copy(
                        status = status,
                        speed = speed,
                        positionMs = it.currentPositionMs(),
                        positionTimestamp = now,
                    )
                }
                dispatch()
                request(POSITION)
            }
            KodiNotifications.PLAYER_ON_SEEK -> {
                val time = player?.optJSONObject("time")
                if (time != null) {
                    events.incrementAndGet()
                    state.update { it.copy(positionMs = Json.millis(time), positionTimestamp = now) }
                    dispatch()
                }
                request(POSITION)
            }
            KodiNotifications.PLAYER_ON_AV_CHANGE, KodiNotifications.PLAYER_ON_PROPERTY_CHANGED -> request(FULL)
            KodiNotifications.PLAYER_ON_ERROR -> {
                events.incrementAndGet()
                openPendingSince = 0
                holdPaused = false
                onPlaybackStarted = null
                state.update { it.copy(status = PlaybackStatus.ERROR, error = "Kodi could not play the file") }
                dispatch()
            }
            KodiNotifications.PLAYER_ON_STOP -> {
                // While open() waits for Kodi, this is the previous file, stopped for the new one.
                if (openPendingSince != 0L) return
                events.incrementAndGet()
                avStarted = false
                firstPositionMs = -1
                holdPaused = false
                val ended = data?.optBoolean("end") == true
                state.update {
                    when {
                        it.status == PlaybackStatus.ERROR ->
                            PlayerState.IDLE.copy(
                                status = PlaybackStatus.ERROR,
                                error = it.error,
                            )
                        ended ->
                            it.copy(
                                status = PlaybackStatus.ENDED,
                                playerId = -1,
                                speed = 0,
                                positionMs = if (it.durationMs > 0) it.durationMs else it.positionMs,
                                positionTimestamp = now,
                            )
                        else -> PlayerState.IDLE
                    }
                }
                dispatch()
            }
        }
    }

    private fun onEngineState(engine: EngineState) {
        synchronized(transitionLock) {
            if (client.state.value != engine) return
            when (engine) {
                EngineState.Ready -> request(FULL)
                EngineState.Starting -> Unit
                EngineState.Stopped -> reset(PlayerState.IDLE)
                is EngineState.Failed -> {
                    val wasActive = state.value.isActive || openPendingSince != 0L
                    reset(
                        if (wasActive) {
                            PlayerState.IDLE.copy(
                                status = PlaybackStatus.ERROR,
                                error = engine.message,
                            )
                        } else {
                            PlayerState.IDLE
                        },
                    )
                }
            }
        }
    }

    private fun reset(newState: PlayerState) {
        events.incrementAndGet()
        openNotifications = null
        onPlaybackStarted = null
        openPendingSince = 0
        avStarted = false
        firstPositionMs = -1
        holdPaused = false
        set(newState)
    }

    /** Kodi starts playing at once; pause it as soon as it can pause (it refuses before). */
    private suspend fun holdPausedAtStart(playerId: Int) {
        val deadline = SystemClock.elapsedRealtime() + HOLD_TIMEOUT_MS
        while (holdPaused && SystemClock.elapsedRealtime() < deadline) {
            val result =
                try {
                    client.call("Player.PlayPause", Json.obj("playerid" to playerId, "play" to false)) as? JSONObject
                } catch (e: KodiException) {
                    null
                }
            if (result?.optInt("speed", -1) == 0) break
            delay(HOLD_RETRY_MS)
        }
        holdPaused = false
        request(POSITION)
    }

    // ---- Refresh -----------------------------------------------------------------------------------

    private suspend fun loop() {
        while (true) {
            if (pending.get() == 0) {
                val interval = pollInterval()
                if (interval > 0) withTimeoutOrNull(interval) { wake.receive() } else wake.receive()
            }
            val flags = pending.getAndSet(0).takeIf { it != 0 } ?: POSITION
            if (client.state.value != EngineState.Ready) continue
            try {
                refresh(flags)
            } catch (e: CancellationException) {
                throw e
            } catch (e: KodiException) {
                Log.d(TAG, "player refresh: ${e.message}")
            } catch (e: Exception) {
                Log.w(TAG, "player refresh failed", e)
            }
        }
    }

    private fun pollInterval(): Long {
        if (state.subscriptionCount.value == 0 && listeners.isEmpty()) return 0
        return when (state.value.status) {
            PlaybackStatus.OPENING, PlaybackStatus.BUFFERING, PlaybackStatus.PLAYING -> POLL_MS
            PlaybackStatus.PAUSED -> POLL_PAUSED_MS
            else -> 0
        }
    }

    private suspend fun refresh(flags: Int) {
        val seq = events.get()
        val current = state.value
        val guess = current.playerId.takeIf { it >= 0 } ?: PlayerType.VIDEO.playerId
        if (flags and FULL != 0 || !current.isActive || current.playerId < 0) {
            refreshFull(seq, guess, retry = true)
        } else {
            refreshPosition(seq, guess)
        }
    }

    private suspend fun refreshFull(
        seq: Long,
        playerId: Int,
        retry: Boolean,
    ) {
        val r =
            client.batch(
                listOf(
                    RpcCall("Player.GetActivePlayers"),
                    RpcCall(
                        "Player.GetProperties",
                        Json.obj(
                            "playerid" to playerId,
                            "properties" to PlayerProperties.ALL,
                        ),
                    ),
                    RpcCall(
                        "Player.GetItem",
                        Json.obj(
                            "playerid" to playerId,
                            "properties" to KodiItem.DEFAULT_PROPERTIES,
                        ),
                    ),
                    RpcCall("XBMC.GetInfoLabels", Json.obj("labels" to MediaInfo.LABELS + PLAY_SPEED)),
                    RpcCall("XBMC.GetInfoBooleans", Json.obj("booleans" to listOf(CACHING, MediaInfo.HW_DECODER))),
                    RpcCall("Player.GetChapters", Json.obj("playerid" to playerId)),
                    RpcCall("Player.GetAudioDelay"),
                    RpcCall("Player.GetSubtitleDelay"),
                ),
            )
        val active = activePlayer(r[0].getOrNull())
        if (active < 0) return applyNoPlayer(seq)
        if (active != playerId) {
            if (retry) refreshFull(seq, active, retry = false)
            return
        }
        val props = r[1].getOrNull() as? JSONObject ?: return
        val p = PlayerProperties.parse(props)
        val labels = r[3].getOrNull() as? JSONObject
        val booleans = r[4].getOrNull() as? JSONObject
        val caching = booleans?.optBoolean(CACHING) == true
        val item = (r[2].getOrNull() as? JSONObject)?.optJSONObject("item")?.let { KodiItem.parse(it) }
        val chapters =
            Json.run { (r[5].getOrNull() as? JSONArray).objects() }.map {
                Chapter(it.optInt("index"), it.optString("title"), (it.optDouble("time", 0.0) * 1000).toLong())
            }
        val audioDelay = (r[6].getOrNull() as? JSONObject)?.optDouble("offset", 0.0)
        val subtitleDelay = (r[7].getOrNull() as? JSONObject)?.optDouble("offset", 0.0)
        applyRefresh(seq, p, labels, caching) {
            it.copy(
                item = item ?: it.item,
                isLive = p.isLive,
                audioStreams = p.audioStreams,
                currentAudioStream = p.currentAudioStream,
                subtitles = p.subtitles,
                currentSubtitle = p.currentSubtitle,
                subtitlesEnabled = p.subtitlesEnabled,
                videoStreams = p.videoStreams,
                currentVideoStream = p.currentVideoStream,
                chapters = chapters,
                mediaInfo =
                    if (labels != null &&
                        avStarted
                    ) {
                        MediaInfo.parse(labels, booleans?.optBoolean(MediaInfo.HW_DECODER) == true)
                    } else {
                        it.mediaInfo
                    },
                audioDelay = audioDelay ?: it.audioDelay,
                subtitleDelay = subtitleDelay ?: it.subtitleDelay,
                repeat = p.repeat,
                shuffled = p.shuffled,
                playlistId = p.playlistId,
                playlistPosition = p.playlistPosition,
            )
        }
    }

    private suspend fun refreshPosition(
        seq: Long,
        playerId: Int,
    ) {
        val r =
            client.batch(
                listOf(
                    RpcCall(
                        "Player.GetProperties",
                        Json.obj("playerid" to playerId, "properties" to POSITION_PROPERTIES),
                    ),
                    RpcCall("XBMC.GetInfoLabels", Json.obj("labels" to listOf(PLAY_SPEED))),
                    RpcCall("XBMC.GetInfoBooleans", Json.obj("booleans" to listOf(CACHING))),
                ),
            )
        val props = r[0].getOrNull() as? JSONObject
        if (props == null) {
            // No such player (any more): find out what plays.
            request(FULL)
            return
        }
        val labels = r[1].getOrNull() as? JSONObject
        val caching = (r[2].getOrNull() as? JSONObject)?.optBoolean(CACHING) == true
        applyRefresh(seq, PlayerProperties.parse(props), labels, caching) { it }
    }

    /** Applies the playback values of a refresh, unless a notification changed the state meanwhile. */
    private fun applyRefresh(
        seq: Long,
        p: PlayerProperties,
        labels: JSONObject?,
        caching: Boolean,
        details: (PlayerState) -> PlayerState,
    ) {
        synchronized(transitionLock) {
            if (events.get() != seq) return
            val now = SystemClock.elapsedRealtime()
            if (!avStarted) {
                // Without Player.OnAVStart (an engine that reconnected), playback that moves has started.
                val first = firstPositionMs
                if (first < 0) {
                    firstPositionMs = p.positionMs
                } else if (p.speed != 0 && p.positionMs - first > STARTED_POSITION_MS) {
                    avStarted = true
                }
            }
            val playSpeed = labels?.optString(PLAY_SPEED)?.replace(',', '.')?.toDoubleOrNull()
            val next = details(state.value)
            val status =
                when {
                    next.status == PlaybackStatus.ERROR -> PlaybackStatus.ERROR
                    p.speed == 0 -> PlaybackStatus.PAUSED
                    !avStarted -> PlaybackStatus.OPENING
                    caching -> PlaybackStatus.BUFFERING
                    else -> PlaybackStatus.PLAYING
                }
            set(
                next.copy(
                    status = status,
                    type = p.type ?: next.type,
                    positionMs = p.positionMs,
                    durationMs = p.durationMs,
                    speed = p.speed,
                    tempo = if (p.speed == 1 && playSpeed != null && playSpeed > 0) playSpeed else next.tempo,
                    cachePercentage = p.cachePercentage,
                    canSeek = p.canSeek,
                    isLive = p.isLive,
                    positionTimestamp = now,
                ),
            )
        }
    }

    private fun applyNoPlayer(seq: Long) {
        synchronized(transitionLock) {
            if (events.get() != seq) return
            val cur = state.value
            when {
                cur.status == PlaybackStatus.OPENING && openPendingSince != 0L -> {
                    if (SystemClock.elapsedRealtime() - openPendingSince > OPEN_TIMEOUT_MS) {
                        openPendingSince = 0
                        holdPaused = false
                        onPlaybackStarted = null
                        set(PlayerState.IDLE.copy(status = PlaybackStatus.ERROR, error = "Kodi did not start playing"))
                    }
                }
                cur.status == PlaybackStatus.ERROR ||
                    cur.status == PlaybackStatus.ENDED ||
                    cur.status == PlaybackStatus.IDLE -> Unit
                else -> {
                    // Playback ended without a notification (for example while the engine restarted).
                    avStarted = false
                    firstPositionMs = -1
                    set(PlayerState.IDLE)
                }
            }
        }
    }

    private fun activePlayer(result: Any?): Int {
        val players = Json.run { (result as? JSONArray).objects() }
        val byType = players.associateBy { it.optString("type") }
        val chosen = byType["video"] ?: byType["audio"] ?: players.firstOrNull()
        return chosen?.optInt("playerid", -1) ?: -1
    }

    private fun set(newState: PlayerState) {
        state.value = newState
        dispatch()
    }

    private var dispatched: PlayerState? = null

    /** Tells the listeners on the main thread about a changed state. */
    private fun dispatch() {
        if (listeners.isEmpty()) return
        main.post {
            val s = state.value
            if (s == dispatched) return@post
            dispatched = s
            listeners.forEach { it.onPlayerState(s) }
        }
    }

    companion object {
        private const val TAG = "KodiLib"
        const val POSITION = 1
        const val FULL = 2
        private const val POLL_MS = 500L
        private const val POLL_PAUSED_MS = 2000L
        private const val HOLD_TIMEOUT_MS = 10_000L
        private const val HOLD_RETRY_MS = 40L
        private const val OPEN_TIMEOUT_MS = 60_000L
        private const val STARTED_POSITION_MS = 500L
        private const val PLAY_SPEED = "Player.PlaySpeed"
        private const val CACHING = "Player.Caching"
        private val POSITION_PROPERTIES =
            listOf("type", "time", "totaltime", "percentage", "speed", "cachepercentage", "canseek", "live")
    }
}
