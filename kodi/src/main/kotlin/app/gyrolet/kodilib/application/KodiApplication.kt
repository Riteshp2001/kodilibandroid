package app.gyrolet.kodilib.application

import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json
import org.json.JSONObject

/** Kodi's version. */
public data class KodiVersion(
    val major: Int,
    val minor: Int,
    /** A revision string such as "20250420-7c6ee4e8e0". */
    val revision: String,
    /** "stable", "beta", "alpha", ... */
    val tag: String,
) {
    override fun toString(): String = "$major.$minor-$tag"
}

/** Application.GetProperties. */
public data class ApplicationProperties(
    /** 0 to 100. */
    val volume: Int,
    val muted: Boolean,
    val name: String,
    val version: KodiVersion,
    /** The GUI language, for example "en_GB". */
    val language: String,
    /** Articles Kodi ignores when sorting ("the", "a", ...). */
    val sortTokens: List<String>,
)

/** Version of Kodi's JSON-RPC API. */
public data class ApiVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
) {
    override fun toString(): String = "$major.$minor.$patch"
}

/**
 * Kodi's application (JSON-RPC `Application.*` and `JSONRPC.*`): volume and mute, versions.
 * Volume is Kodi's own: it scales the audio Kodi plays, below the device volume. Stop the engine
 * with `KodiLib.destroy()`, not with Application.Quit.
 */
public class KodiApplication internal constructor(
    private val client: EngineClient,
) {
    public fun properties(): KodiCall<ApplicationProperties> =
        client.launch {
            val o = client.call("Application.GetProperties", Json.obj("properties" to PROPERTIES)) as JSONObject
            val v = o.optJSONObject("version") ?: JSONObject()
            val tokens = o.optJSONArray("sorttokens")
            ApplicationProperties(
                volume = o.optInt("volume"),
                muted = o.optBoolean("muted"),
                name = o.optString("name"),
                version =
                    KodiVersion(
                        v.optInt("major"),
                        v.optInt("minor"),
                        v.optString("revision"),
                        v.optString("tag"),
                    ),
                language = o.optString("language"),
                sortTokens = Json.run { tokens.strings() },
            )
        }

    public fun volume(): KodiCall<Int> =
        client.launch {
            (
                client.call(
                    "Application.GetProperties",
                    Json.obj("properties" to listOf("volume")),
                ) as JSONObject
            ).optInt("volume")
        }

    /** Sets the volume (0 to 100); returns the new volume. */
    public fun setVolume(volume: Int): KodiCall<Int> = setVolumeTo(volume.coerceIn(0, 100))

    /** One volume step up (audiooutput.volumesteps); returns the new volume. */
    public fun increaseVolume(): KodiCall<Int> = setVolumeTo("increment")

    public fun decreaseVolume(): KodiCall<Int> = setVolumeTo("decrement")

    /** Mutes or unmutes; returns whether Kodi is muted. */
    public fun setMuted(muted: Boolean): KodiCall<Boolean> = mute(muted)

    public fun toggleMute(): KodiCall<Boolean> = mute("toggle")

    /** The JSON-RPC API version. */
    public fun apiVersion(): KodiCall<ApiVersion> =
        client.launch {
            val v = (client.call("JSONRPC.Version") as JSONObject).optJSONObject("version") ?: JSONObject()
            ApiVersion(v.optInt("major"), v.optInt("minor"), v.optInt("patch"))
        }

    private fun setVolumeTo(value: Any): KodiCall<Int> =
        client.launch { (client.call("Application.SetVolume", Json.obj("volume" to value)) as? Number)?.toInt() ?: 0 }

    private fun mute(value: Any): KodiCall<Boolean> =
        client.launch {
            client.call(
                "Application.SetMute",
                Json.obj(
                    "mute" to value,
                ),
            ) as? Boolean
                ?: false
        }

    private companion object {
        val PROPERTIES = listOf("volume", "muted", "name", "version", "language", "sorttokens")
    }
}
