package app.gyrolet.kodilib.addons

import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json
import app.gyrolet.kodilib.internal.Json.objects
import org.json.JSONObject

/** An add-on, from Addons.GetAddons and Addons.GetAddonDetails. Other fields are in [raw]. */
public data class AddonInfo(
    val addonId: String,
    /** Kodi's add-on type: "xbmc.python.pluginsource", "inputstream", "xbmc.subtitle.module", ... */
    val type: String,
    val name: String,
    val version: String,
    val summary: String,
    val description: String,
    val author: String,
    val path: String,
    val thumbnail: String,
    val fanart: String,
    val enabled: Boolean,
    val installed: Boolean,
    /** Why the add-on is broken, null when it is not. */
    val broken: String?,
    val raw: JSONObject,
) {
    internal companion object {
        fun parse(o: JSONObject): AddonInfo {
            val broken = o.opt("broken")
            return AddonInfo(
                addonId = o.optString("addonid"),
                type = o.optString("type"),
                name = o.optString("name"),
                version = o.optString("version"),
                summary = o.optString("summary"),
                description = o.optString("description"),
                author = o.optString("author"),
                path = o.optString("path"),
                thumbnail = o.optString("thumbnail"),
                fanart = o.optString("fanart"),
                enabled = o.optBoolean("enabled"),
                installed = o.optBoolean("installed", true),
                broken = (broken as? String)?.takeIf { it.isNotEmpty() },
                raw = o,
            )
        }
    }
}

/**
 * Kodi's add-ons (JSON-RPC `Addons.*`): installed add-ons, enabling them and running them. Kodi's
 * video add-ons play through `plugin://` URLs: list one with `KodiLib.files.directory("plugin://<id>/")`
 * and open its playable entries with `KodiLib.player.open(...)`. Add-ons are installed into the
 * engine's data directory (`<files>/kodilib/.kodi/addons`).
 */
public class KodiAddons internal constructor(
    private val client: EngineClient,
) {
    /**
     * The add-ons of a [type] ("xbmc.python.pluginsource", "inputstream", ... or null for all),
     * optionally only those providing [content] ("video", "audio", "image", "executable"); [enabled]
     * and [installed] filter when not null.
     */
    @JvmOverloads
    public fun addons(
        type: String? = null,
        content: String? = null,
        enabled: Boolean? = null,
        installed: Boolean? = true,
        properties: List<String> = DEFAULT_PROPERTIES,
    ): KodiCall<List<AddonInfo>> =
        client.launch {
            val params =
                Json.obj(
                    "type" to type,
                    "content" to content,
                    "enabled" to (enabled ?: "all"),
                    "installed" to (installed ?: "all"),
                    "properties" to properties,
                )
            val result = client.call("Addons.GetAddons", params) as? JSONObject
            Json.run { result?.optJSONArray("addons").objects() }.map { AddonInfo.parse(it) }
        }

    @JvmOverloads
    public fun details(
        addonId: String,
        properties: List<String> = DEFAULT_PROPERTIES,
    ): KodiCall<AddonInfo> =
        client.launch {
            val result =
                client.call(
                    "Addons.GetAddonDetails",
                    Json.obj("addonid" to addonId, "properties" to properties),
                ) as JSONObject
            AddonInfo.parse(result.optJSONObject("addon") ?: JSONObject())
        }

    public fun setEnabled(
        addonId: String,
        enabled: Boolean,
    ): KodiCall<Unit> =
        client.launch {
            client.call("Addons.SetAddonEnabled", Json.obj("addonid" to addonId, "enabled" to enabled))
        }

    /** Runs an add-on (a script or plugin) with parameters; [wait] until it has finished. */
    @JvmOverloads
    public fun execute(
        addonId: String,
        params: Map<String, String> = emptyMap(),
        wait: Boolean = false,
    ): KodiCall<Unit> =
        client.launch {
            client.call(
                "Addons.ExecuteAddon",
                Json.obj(
                    "addonid" to addonId,
                    "params" to params,
                    "wait" to wait,
                ),
            )
        }

    public companion object {
        @JvmField
        public val DEFAULT_PROPERTIES: List<String> =
            listOf(
                "name",
                "version",
                "summary",
                "description",
                "author",
                "path",
                "thumbnail",
                "fanart",
                "enabled",
                "installed",
                "broken",
            )
    }
}
