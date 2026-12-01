package app.gyrolet.kodilib

import app.gyrolet.kodilib.internal.KodiLogFormat

/** Kodi's log levels. */
public enum class KodiLogLevel(
    public val value: Int,
) {
    DEBUG(0),
    INFO(1),
    WARNING(2),
    ERROR(3),
    FATAL(4),
    ;

    internal companion object {
        fun of(value: Int): KodiLogLevel = entries.firstOrNull { it.value == value } ?: INFO
    }
}

/** An entry of Kodi's log (a line with the lines that continue it). */
public data class KodiLogMessage(
    val level: KodiLogLevel,
    /** Kodi's timestamp, `2026-12-01 06:37:41.934`. */
    val time: String,
    /** Id of the thread that logged it. */
    val threadId: Long,
    /** Kodi's log component, usually `general`. */
    val component: String,
    val text: String,
    /** The entry as Kodi wrote it. */
    val raw: String,
) {
    internal companion object {
        fun parse(
            level: Int,
            raw: String,
        ): KodiLogMessage {
            val match = KodiLogFormat.LINE.find(raw)
            return if (match != null) {
                val g = match.groupValues
                KodiLogMessage(KodiLogLevel.of(level), g[1], g[2].toLongOrNull() ?: 0, g[4], g[5], raw)
            } else {
                KodiLogMessage(KodiLogLevel.of(level), "", 0, "", raw, raw)
            }
        }
    }
}
