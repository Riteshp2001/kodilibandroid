package app.gyrolet.kodilib

/** Lifecycle of the Kodi engine, see [KodiLib.state]. */
public sealed class EngineState {
    /** Not created, or destroyed. */
    public data object Stopped : EngineState()

    /** The engine process starts Kodi (the first start also extracts Kodi's assets). */
    public data object Starting : EngineState()

    /** Kodi runs and accepts requests. */
    public data object Ready : EngineState()

    /**
     * Kodi failed to start, or its process died. A process that died is started again while the
     * application stays connected; the state then returns to [Starting].
     */
    public data class Failed(
        val message: String,
    ) : EngineState()
}
