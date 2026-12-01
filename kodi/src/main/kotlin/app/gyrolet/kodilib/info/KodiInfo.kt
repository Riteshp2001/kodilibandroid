package app.gyrolet.kodilib.info

import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json
import org.json.JSONObject

/**
 * Kodi's info labels and booleans (JSON-RPC `XBMC.GetInfoLabels` and `XBMC.GetInfoBooleans`):
 * everything Kodi's skins display, such as `VideoPlayer.VideoCodec`, `VideoPlayer.HdrType`,
 * `Player.Process(videofps)`, `System.CpuUsage`, `System.FreeMemory` or
 * `Player.ChapterName`; conditions such as `Player.HasVideo` or `VideoPlayer.IsStereoscopic`.
 * See kodi.wiki "InfoLabels" and "List of boolean conditions".
 */
public class KodiInfo internal constructor(
    private val client: EngineClient,
) {
    /** The values of info labels, by label. */
    public fun labels(labels: List<String>): KodiCall<Map<String, String>> =
        client.launch {
            if (labels.isEmpty()) return@launch emptyMap()
            val o = client.call("XBMC.GetInfoLabels", Json.obj("labels" to labels)) as? JSONObject ?: JSONObject()
            labels.associateWith { o.optString(it) }
        }

    public fun label(label: String): KodiCall<String> =
        client.launch {
            (
                client.call(
                    "XBMC.GetInfoLabels",
                    Json.obj("labels" to listOf(label)),
                ) as? JSONObject
            )?.optString(label).orEmpty()
        }

    /** The values of boolean conditions, by condition. */
    public fun booleans(conditions: List<String>): KodiCall<Map<String, Boolean>> =
        client.launch {
            if (conditions.isEmpty()) return@launch emptyMap()
            val o =
                client.call("XBMC.GetInfoBooleans", Json.obj("booleans" to conditions)) as? JSONObject ?: JSONObject()
            conditions.associateWith { o.optBoolean(it) }
        }

    public fun boolean(condition: String): KodiCall<Boolean> =
        client.launch {
            (
                client.call(
                    "XBMC.GetInfoBooleans",
                    Json.obj("booleans" to listOf(condition)),
                ) as? JSONObject
            )?.optBoolean(condition) ==
                true
        }
}
