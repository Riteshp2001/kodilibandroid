package app.gyrolet.kodilib

import org.json.JSONObject

/**
 * An item of Kodi (List.Item.All): the playing item, a playlist entry, a library item. [label]
 * and [file] are there for every item; library items also have their metadata (title, year, plot,
 * art, ...), all of which is in [raw].
 */
public data class KodiItem(
    /** Kodi's item type: "unknown" for files, else "movie", "episode", "song", "channel", ... */
    val type: String,
    val label: String,
    val title: String,
    val file: String,
    /** Library id, -1 for files. */
    val id: Int,
    /** Art URLs by type (thumb, poster, fanart, ...); `image://` URLs are Kodi's texture cache. */
    val art: Map<String, String>,
    val raw: JSONObject,
) {
    public companion object {
        /** The fields KodiLib asks for by default (Kodi's List.Fields.All has many more). */
        @JvmField
        public val DEFAULT_PROPERTIES: List<String> =
            listOf(
                "title",
                "file",
                "art",
                "showtitle",
                "season",
                "episode",
                "year",
                "plot",
                "duration",
                "streamdetails",
            )

        internal fun parse(o: JSONObject): KodiItem {
            val art = o.optJSONObject("art")
            return KodiItem(
                type = o.optString("type", "unknown"),
                label = o.optString("label"),
                title = o.optString("title"),
                file = o.optString("file"),
                id = o.optInt("id", -1),
                art = art?.keys()?.asSequence()?.associateWith { art.optString(it) } ?: emptyMap(),
                raw = o,
            )
        }
    }
}
