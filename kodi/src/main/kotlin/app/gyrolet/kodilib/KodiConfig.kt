package app.gyrolet.kodilib

import app.gyrolet.kodilib.internal.EngineConfig

/**
 * How Kodi starts, given to [KodiLib.create]. It takes effect when the engine process starts Kodi;
 * a running engine keeps the configuration it started with.
 *
 * ```
 * KodiLib.create(context, kodiConfig {
 *     setting(KodiSettingIds.AUDIO_PASSTHROUGH, true)
 *     advancedSettings("<cache><memorysize>104857600</memorysize></cache>")
 * })
 * ```
 */
public class KodiConfig private constructor(
    /**
     * Kodi settings, by the ids of `Settings.GetSettings` (see [KodiSettingIds]), applied whenever
     * Kodi starts. Values are Boolean, Int, Long, Double, String or List (list settings).
     */
    public val settings: Map<String, Any>,
    /**
     * Elements for Kodi's advancedsettings.xml (or a whole `<advancedsettings>` document), merged
     * with the engine's own: buffering (`<cache>`), network timeouts, `<video>` limits, and more.
     */
    public val advancedSettings: String?,
    /** Kodi logs at debug level (see [KodiLib.setLogLevel] to receive its log). */
    public val debugLogging: Boolean,
) {
    public class Builder {
        private val settings = LinkedHashMap<String, Any>()
        private var advancedSettings: String? = null
        private var debugLogging = false

        public fun setting(
            id: String,
            value: Boolean,
        ): Builder = apply { settings[id] = value }

        public fun setting(
            id: String,
            value: Int,
        ): Builder = apply { settings[id] = value }

        public fun setting(
            id: String,
            value: Long,
        ): Builder = apply { settings[id] = value }

        public fun setting(
            id: String,
            value: Double,
        ): Builder = apply { settings[id] = value }

        public fun setting(
            id: String,
            value: String,
        ): Builder = apply { settings[id] = value }

        /** A list setting, for example `videoplayer.allowedhdrformats`. */
        public fun setting(
            id: String,
            value: List<Any>,
        ): Builder = apply { settings[id] = value.toList() }

        public fun advancedSettings(xml: String?): Builder = apply { advancedSettings = xml }

        public fun debugLogging(enabled: Boolean): Builder = apply { debugLogging = enabled }

        public fun build(): KodiConfig = KodiConfig(LinkedHashMap(settings), advancedSettings, debugLogging)
    }

    internal fun toJson(): String = EngineConfig(settings, advancedSettings, debugLogging).toJson()

    public companion object {
        @JvmField
        public val DEFAULT: KodiConfig = Builder().build()

        @JvmStatic
        public fun builder(): Builder = Builder()
    }
}

/** Builds a [KodiConfig]. */
public fun kodiConfig(block: KodiConfig.Builder.() -> Unit): KodiConfig = KodiConfig.Builder().apply(block).build()
