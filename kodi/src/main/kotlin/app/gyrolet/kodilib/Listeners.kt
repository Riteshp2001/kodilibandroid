package app.gyrolet.kodilib

import app.gyrolet.kodilib.player.PlayerState

/** Receives Kodi's notifications on the main thread. */
public fun interface KodiNotificationListener {
    public fun onNotification(notification: KodiNotification)
}

/** Receives Kodi's log on the main thread, see [KodiLib.setLogLevel]. */
public fun interface KodiLogListener {
    public fun onLog(message: KodiLogMessage)
}

/** Receives engine state changes on the main thread. */
public fun interface EngineStateListener {
    public fun onEngineState(state: EngineState)
}

/** Receives the video layer's placement on the main thread. */
public fun interface VideoRectListener {
    public fun onVideoRect(rect: VideoRect)
}

/** Receives player state changes on the main thread. */
public fun interface PlayerStateListener {
    public fun onPlayerState(state: PlayerState)
}

/** Result of an asynchronous call, delivered on the main thread (for Java; Kotlin uses suspend functions). */
public interface KodiCallback<T> {
    public fun onResult(result: T)

    public fun onError(error: KodiException)
}
