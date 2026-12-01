package app.gyrolet.kodilib.playlist

import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.KodiItem
import app.gyrolet.kodilib.internal.EngineClient
import app.gyrolet.kodilib.internal.Json
import app.gyrolet.kodilib.internal.Json.objects
import app.gyrolet.kodilib.player.MediaResolver
import app.gyrolet.kodilib.player.MediaTarget
import org.json.JSONArray
import org.json.JSONObject

/** A playlist of Kodi, from Playlist.GetPlaylists. */
public data class PlaylistInfo(
    val playlistId: Int,
    /** "audio", "video", "picture", "mixed" or "unknown". */
    val type: String,
)

/**
 * Kodi's playlists (JSON-RPC `Playlist.*`): [AUDIO], [VIDEO] and [PICTURE]. Play one with
 * `KodiLib.player.open(MediaItem.fromTarget(MediaTarget.Playlist(KodiPlaylist.VIDEO, 0)))`; the
 * player then goes on with the next item by itself, see `KodiPlayer.next()`, `setRepeat()` and
 * `setShuffle()`.
 *
 * Descriptors served for `content://` items stay open until the playlist is cleared with [clear].
 */
public class KodiPlaylist internal constructor(
    private val client: EngineClient,
) {
    private val resolver = MediaResolver(client)
    private val served = HashMap<Int, MutableList<String>>()

    public fun playlists(): KodiCall<List<PlaylistInfo>> =
        client.launch {
            Json.run { (client.call("Playlist.GetPlaylists") as? JSONArray).objects() }.map {
                PlaylistInfo(it.optInt("playlistid"), it.optString("type"))
            }
        }

    /** The items of a playlist, with the List.Fields.All [properties] of each. */
    @JvmOverloads
    public fun items(
        playlistId: Int,
        properties: List<String> = KodiItem.DEFAULT_PROPERTIES,
    ): KodiCall<List<KodiItem>> =
        client.launch {
            val result =
                client.call(
                    "Playlist.GetItems",
                    Json.obj(
                        "playlistid" to playlistId,
                        "properties" to properties,
                    ),
                ) as? JSONObject
            Json.run { result?.optJSONArray("items").objects() }.map { KodiItem.parse(it) }
        }

    public fun size(playlistId: Int): KodiCall<Int> =
        client.launch {
            (
                client.call(
                    "Playlist.GetProperties",
                    Json.obj("playlistid" to playlistId, "properties" to listOf("size")),
                ) as? JSONObject
            )?.optInt("size") ?: 0
        }

    /** Appends files, directories or library items. */
    public fun add(
        playlistId: Int,
        targets: List<MediaTarget>,
    ): KodiCall<Unit> =
        client.launch {
            client.ordered { rpc ->
                rpc.call("Playlist.Add", Json.obj("playlistid" to playlistId, "item" to items(playlistId, targets)))
            }
        }

    public fun add(
        playlistId: Int,
        target: MediaTarget,
    ): KodiCall<Unit> = add(playlistId, listOf(target))

    /** Inserts files, directories or library items at [position]. */
    public fun insert(
        playlistId: Int,
        position: Int,
        targets: List<MediaTarget>,
    ): KodiCall<Unit> =
        client.launch {
            client.ordered { rpc ->
                rpc.call(
                    "Playlist.Insert",
                    Json.obj(
                        "playlistid" to playlistId,
                        "position" to position,
                        "item" to items(playlistId, targets),
                    ),
                )
            }
        }

    public fun remove(
        playlistId: Int,
        position: Int,
    ): KodiCall<Unit> =
        client.launch {
            client.call("Playlist.Remove", Json.obj("playlistid" to playlistId, "position" to position))
        }

    public fun swap(
        playlistId: Int,
        position1: Int,
        position2: Int,
    ): KodiCall<Unit> =
        client.launch {
            client.call(
                "Playlist.Swap",
                Json.obj(
                    "playlistid" to playlistId,
                    "position1" to position1,
                    "position2" to position2,
                ),
            )
        }

    public fun clear(playlistId: Int): KodiCall<Unit> =
        client.launch {
            client.call("Playlist.Clear", Json.obj("playlistid" to playlistId))
            synchronized(served) { served.remove(playlistId) }?.forEach(client::releaseFile)
        }

    private suspend fun items(
        playlistId: Int,
        targets: List<MediaTarget>,
    ): List<Map<String, Any?>> =
        targets.map { target ->
            require(target !is MediaTarget.Playlist && target !is MediaTarget.PartyMode && target !is MediaTarget.Pvr) {
                "playlists take files, directories and library items, not $target"
            }
            if (target is MediaTarget.File) {
                val urls = mutableListOf<String>()
                val path = resolver.resolve(target, urls)
                if (urls.isNotEmpty()) {
                    synchronized(
                        served,
                    ) { served.getOrPut(playlistId) { mutableListOf() }.addAll(urls) }
                }
                target.toJson(path)
            } else {
                target.toJson()
            }
        }

    public companion object {
        public const val AUDIO: Int = 0
        public const val VIDEO: Int = 1
        public const val PICTURE: Int = 2
    }
}
