package app.gyrolet.kodilib.settings

import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.KodiException
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json
import app.gyrolet.kodilib.internal.Json.objects
import org.json.JSONObject

/** Kodi's setting levels: each level shows the settings of the levels before it too. */
public enum class SettingLevel {
    BASIC,
    STANDARD,
    ADVANCED,
    EXPERT,
    ;

    internal val kodiName: String get() = name.lowercase()
}

/** An option of an integer or string setting with a fixed choice. */
public data class SettingOption(
    val label: String,
    /** Int or String. */
    val value: Any,
)

/**
 * A setting of Kodi, from Settings.GetSettings. [value] and [defaultValue] are Boolean, Int,
 * Double, String or List (list settings), as [type] says: "boolean", "integer", "number",
 * "string", "list", "path", "addon", "date", "time" or "action".
 */
public data class Setting(
    val id: String,
    val label: String,
    val help: String,
    val type: String,
    val enabled: Boolean,
    val level: String,
    /** The setting this one depends on, if any. */
    val parent: String?,
    val value: Any?,
    val defaultValue: Any?,
    val options: List<SettingOption>,
    val minimum: Number?,
    val maximum: Number?,
    val step: Number?,
    val raw: JSONObject,
) {
    internal companion object {
        fun parse(o: JSONObject): Setting =
            Setting(
                id = o.optString("id"),
                label = o.optString("label"),
                help = o.optString("help"),
                type = o.optString("type"),
                enabled = o.optBoolean("enabled", true),
                level = o.optString("level"),
                parent = o.optString("parent").takeIf { it.isNotEmpty() },
                value = Json.plain(o.opt("value")),
                defaultValue = Json.plain(o.opt("default")),
                options =
                    Json.run { o.optJSONArray("options").objects() }.mapNotNull { opt ->
                        opt.opt("value")?.let { SettingOption(opt.optString("label"), Json.plain(it) ?: it) }
                    },
                minimum = o.opt("minimum") as? Number,
                maximum = o.opt("maximum") as? Number,
                step = o.opt("step") as? Number,
                raw = o,
            )
    }
}

/** A section (System, Player, Media, ...) or a category of the settings. */
public data class SettingGroup(
    val id: String,
    val label: String,
    val help: String,
)

/**
 * Kodi's settings (JSON-RPC `Settings.*`), by the ids of [KodiSettingIds] or of [settings]. Kodi
 * saves changes in its guisettings.xml, so they last across engine starts; [KodiConfig] settings
 * are applied again at every start.
 */
public class KodiSettings internal constructor(
    private val client: EngineClient,
) {
    /** A setting's value: Boolean, Int, Double, String or List. */
    public fun get(id: String): KodiCall<Any?> =
        client.launch {
            Json.plain(
                (client.call("Settings.GetSettingValue", Json.obj("setting" to id)) as? JSONObject)?.opt("value"),
            )
        }

    public fun getBoolean(id: String): KodiCall<Boolean> = typed(id) { it as? Boolean }

    public fun getInt(id: String): KodiCall<Int> = typed(id) { (it as? Number)?.toInt() }

    public fun getDouble(id: String): KodiCall<Double> = typed(id) { (it as? Number)?.toDouble() }

    public fun getString(id: String): KodiCall<String> = typed(id) { it as? String }

    public fun getList(id: String): KodiCall<List<Any?>> = typed(id) { it as? List<*> }

    /**
     * Sets a setting; [value] is Boolean, Int, Long, Double, String or List, matching the
     * setting's type (Double for "number" settings). Returns whether Kodi took it.
     */
    public fun set(
        id: String,
        value: Any,
    ): KodiCall<Boolean> =
        client.launch {
            val v = if (value is Float) value.toDouble() else value
            client.call("Settings.SetSettingValue", Json.obj("setting" to id, "value" to v)) as? Boolean ?: false
        }

    /** Resets a setting to its default. */
    public fun reset(id: String): KodiCall<Unit> =
        client.launch {
            client.call("Settings.ResetSettingValue", Json.obj("setting" to id))
        }

    /** The settings up to [level], all of them or those of a [section]'s [category]. */
    @JvmOverloads
    public fun settings(
        level: SettingLevel = SettingLevel.EXPERT,
        section: String? = null,
        category: String? = null,
    ): KodiCall<List<Setting>> =
        client.launch {
            val filter =
                if (section != null &&
                    category != null
                ) {
                    Json.obj("section" to section, "category" to category)
                } else {
                    null
                }
            val result =
                client.call(
                    "Settings.GetSettings",
                    Json.obj("level" to level.kodiName, "filter" to filter),
                ) as? JSONObject
            Json.run { result?.optJSONArray("settings").objects() }.map { Setting.parse(it) }
        }

    /** A setting's details, null when Kodi has no such setting at [level]. */
    @JvmOverloads
    public fun setting(
        id: String,
        level: SettingLevel = SettingLevel.EXPERT,
    ): KodiCall<Setting?> =
        client.launch {
            val result = client.call("Settings.GetSettings", Json.obj("level" to level.kodiName)) as? JSONObject
            Json
                .run {
                    result?.optJSONArray("settings").objects()
                }.firstOrNull { it.optString("id") == id }
                ?.let { Setting.parse(it) }
        }

    @JvmOverloads
    public fun sections(level: SettingLevel = SettingLevel.EXPERT): KodiCall<List<SettingGroup>> =
        client.launch {
            val result = client.call("Settings.GetSections", Json.obj("level" to level.kodiName)) as? JSONObject
            Json
                .run {
                    result?.optJSONArray("sections").objects()
                }.map { SettingGroup(it.optString("id"), it.optString("label"), it.optString("help")) }
        }

    /** The categories of a section (all sections when null). */
    @JvmOverloads
    public fun categories(
        section: String? = null,
        level: SettingLevel = SettingLevel.EXPERT,
    ): KodiCall<List<SettingGroup>> =
        client.launch {
            val result =
                client.call(
                    "Settings.GetCategories",
                    Json.obj("level" to level.kodiName, "section" to section),
                ) as? JSONObject
            Json
                .run {
                    result?.optJSONArray("categories").objects()
                }.map { SettingGroup(it.optString("id"), it.optString("label"), it.optString("help")) }
        }

    private fun <T> typed(
        id: String,
        convert: (Any?) -> T?,
    ): KodiCall<T> =
        client.launch {
            val value =
                Json.plain(
                    (client.call("Settings.GetSettingValue", Json.obj("setting" to id)) as? JSONObject)?.opt("value"),
                )
            convert(value) ?: throw KodiException("$id has no such value: $value")
        }
}
