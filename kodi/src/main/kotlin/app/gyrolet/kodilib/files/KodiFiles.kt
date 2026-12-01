package app.gyrolet.kodilib.files

import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json
import app.gyrolet.kodilib.internal.Json.objects
import org.json.JSONObject

/** Kinds of media of Files.GetDirectory and Files.GetSources, which pick the files Kodi lists. */
public enum class FileMedia {
    VIDEO,
    MUSIC,
    PICTURES,
    FILES,
    PROGRAMS,
    ;

    internal val kodiName: String get() = name.lowercase()
}

/** How Kodi sorts a listing; [method] is one of List.Sort's: "label", "date", "size", "file", "title", ... */
public data class FileSort
    @JvmOverloads
    constructor(
        val method: String,
        val ascending: Boolean = true,
        val ignoreArticle: Boolean = false,
    ) {
        internal fun toJson(): Map<String, Any?> =
            Json.obj(
                "method" to method,
                "order" to if (ascending) "ascending" else "descending",
                "ignorearticle" to ignoreArticle,
            )
    }

/** A file or directory, from Files.GetDirectory and Files.GetFileDetails. Other fields are in [raw]. */
public data class FileItem(
    val file: String,
    val label: String,
    val isDirectory: Boolean,
    /** Kodi's item type: "unknown" for plain files, else a library type. */
    val type: String,
    val size: Long,
    val mimeType: String,
    val lastModified: String,
    val title: String,
    /** Seconds, 0 when unknown. */
    val duration: Int,
    val thumbnail: String,
    val raw: JSONObject,
) {
    internal companion object {
        fun parse(o: JSONObject): FileItem =
            FileItem(
                file = o.optString("file"),
                label = o.optString("label"),
                isDirectory = o.optString("filetype") == "directory",
                type = o.optString("type", "unknown"),
                size = o.optLong("size"),
                mimeType = o.optString("mimetype"),
                lastModified = o.optString("lastmodified"),
                title = o.optString("title"),
                duration = o.optInt("duration"),
                thumbnail = o.optString("thumbnail"),
                raw = o,
            )
    }
}

/** A media source configured in Kodi (sources.xml). */
public data class FileSource(
    val label: String,
    val file: String,
)

/**
 * Kodi's virtual file system (JSON-RPC `Files.*`): listings of local folders and of everything
 * Kodi reads (smb://, nfs://, ftp://, dav://, upnp://, zip://, `plugin://` add-ons, ...), with
 * Kodi's media filters and sorting.
 */
public class KodiFiles internal constructor(
    private val client: EngineClient,
) {
    /** The entries of a directory; [properties] are fields of Kodi's List.Fields.Files. */
    @JvmOverloads
    public fun directory(
        path: String,
        media: FileMedia = FileMedia.FILES,
        properties: List<String> = DEFAULT_PROPERTIES,
        sort: FileSort? = null,
    ): KodiCall<List<FileItem>> =
        client.launch {
            val params =
                Json.obj(
                    "directory" to path,
                    "media" to media.kodiName,
                    "properties" to properties,
                    "sort" to sort?.toJson(),
                )
            val result = client.call("Files.GetDirectory", params) as? JSONObject
            Json.run { result?.optJSONArray("files").objects() }.map { FileItem.parse(it) }
        }

    @JvmOverloads
    public fun fileDetails(
        path: String,
        media: FileMedia = FileMedia.FILES,
        properties: List<String> = DEFAULT_PROPERTIES,
    ): KodiCall<FileItem> =
        client.launch {
            val result =
                client.call(
                    "Files.GetFileDetails",
                    Json.obj(
                        "file" to path,
                        "media" to media.kodiName,
                        "properties" to properties,
                    ),
                ) as JSONObject
            FileItem.parse(result.optJSONObject("filedetails") ?: JSONObject())
        }

    /** The sources configured for a kind of media. */
    public fun sources(media: FileMedia): KodiCall<List<FileSource>> =
        client.launch {
            val result = client.call("Files.GetSources", Json.obj("media" to media.kodiName)) as? JSONObject
            Json
                .run {
                    result
                        ?.optJSONArray(
                            "sources",
                        ).objects()
                }.map { FileSource(it.optString("label"), it.optString("file")) }
        }

    public companion object {
        @JvmField
        public val DEFAULT_PROPERTIES: List<String> =
            listOf("title", "size", "mimetype", "lastmodified", "duration", "thumbnail")
    }
}
