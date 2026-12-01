package app.gyrolet.kodilib.internal

import org.json.JSONObject

/** The client's KodiConfig as the engine receives it (JSON over Binder). */
internal class EngineConfig(
    /** Kodi setting id to value: Boolean, Int, Long, Double, String or JSONArray. */
    val settings: Map<String, Any>,
    val advancedSettings: String?,
    val debugLogging: Boolean,
) {
    fun toJson(): String =
        Json.write(
            mapOf(
                "settings" to settings,
                "advancedSettings" to advancedSettings,
                "debugLogging" to debugLogging,
            ),
        )

    companion object {
        fun parse(json: String?): EngineConfig {
            if (json.isNullOrEmpty()) return EngineConfig(emptyMap(), null, false)
            val o = JSONObject(json)
            val settings = LinkedHashMap<String, Any>()
            o.optJSONObject("settings")?.let { s ->
                for (key in s.keys()) {
                    val value = s.get(key)
                    if (value != JSONObject.NULL) settings[key] = value
                }
            }
            val advanced = if (o.isNull("advancedSettings")) null else o.optString("advancedSettings")
            return EngineConfig(settings, advanced?.takeIf { it.isNotBlank() }, o.optBoolean("debugLogging"))
        }
    }
}
