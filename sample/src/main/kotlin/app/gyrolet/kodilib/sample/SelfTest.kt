package app.gyrolet.kodilib.sample

import android.content.Context
import android.net.Uri
import android.util.Log
import app.gyrolet.kodilib.EngineState
import app.gyrolet.kodilib.KodiLib
import app.gyrolet.kodilib.KodiLogLevel
import app.gyrolet.kodilib.KodiNotifications
import app.gyrolet.kodilib.KodiRpcException
import app.gyrolet.kodilib.files.FileMedia
import app.gyrolet.kodilib.player.MediaTarget
import app.gyrolet.kodilib.player.PlaybackStatus
import app.gyrolet.kodilib.player.PlayerState
import app.gyrolet.kodilib.player.RepeatMode
import app.gyrolet.kodilib.player.ViewMode
import app.gyrolet.kodilib.player.mediaItem
import app.gyrolet.kodilib.playlist.KodiPlaylist
import app.gyrolet.kodilib.settings.KodiSettingIds
import app.gyrolet.kodilib.settings.SettingLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs
import kotlin.random.Random

/**
 * Exercises KodiLib's API on a media file and logs a line per step (tag KodiLibSelfTest):
 *
 * `adb shell am start -n app.gyrolet.kodilib.sample/.MainActivity --es selftest /sdcard/Movies/film.mkv`
 */
class SelfTest(
    private val activity: MainActivity,
) {
    private val context: Context = activity.applicationContext
    private var pass = 0
    private var fail = 0
    private val notifications = mutableListOf<String>()

    suspend fun run(media: String) =
        coroutineScope {
            log("START $media")
            val collector =
                launch {
                    KodiLib.notifications.collect { n ->
                        Log.d(TAG, "notification ${n.method}")
                        synchronized(notifications) { notifications += n.method }
                    }
                }
            api(media)
            collector.cancel()
            log("DONE pass=$pass fail=$fail")
        }

    private suspend fun api(media: String) {
        step("engine ready") {
            KodiLib.awaitReady().await()
            KodiLib.engineState
        }
        step("application") {
            val p = KodiLib.application.properties().await()
            check(p.version.major >= 21) { "version ${p.version}" }
            "${p.name} ${p.version} (${p.version.revision}), JSON-RPC ${KodiLib.application.apiVersion().await()}"
        }
        step("raw call") { check(KodiLib.call("JSONRPC.Ping").await() == "pong") }
        step("raw batch") {
            val batch =
                """[{"jsonrpc":"2.0","id":1,"method":"JSONRPC.Ping"},""" +
                    """{"jsonrpc":"2.0","id":2,"method":"JSONRPC.Version"}]"""
            val text = KodiLib.request(batch).await()
            check(text.contains("pong") && text.contains("version")) { text }
        }
        step("large JSON-RPC request and response") {
            val id = "x".repeat(600_000) + "\u03c0"
            val request = """{"jsonrpc":"2.0","id":"$id","method":"JSONRPC.Ping"}"""
            val reply = JSONObject(KodiLib.request(request).await())
            check(reply.optString("id") == id && reply.optString("result") == "pong")
            "round-tripped ${id.length} ID characters"
        }
        step("large reply to a small JSON-RPC request") {
            val batch =
                (1..12).joinToString(prefix = "[", postfix = "]") {
                    """{"jsonrpc":"2.0","id":$it,"method":"JSONRPC.Introspect"}"""
                }
            val text = KodiLib.request(batch).await()
            check(text.length > 524_288) { "reply was only ${text.length} characters" }
            val replies = JSONArray(text)
            check(replies.length() == 12)
            check(
                replies
                    .getJSONObject(11)
                    .getJSONObject("result")
                    .getJSONObject("methods")
                    .has("Player.Open"),
            )
            check(KodiLib.call("JSONRPC.Ping").await() == "pong" && KodiLib.engineState == EngineState.Ready)
            "${text.length} reply characters"
        }
        step("number setting") {
            val id = KodiSettingIds.SUBTITLES_MARGIN_VERTICAL
            val before = KodiLib.settings.getDouble(id).await()
            check(KodiLib.settings.set(id, 5.0).await()) { "not set" }
            val now = KodiLib.settings.getDouble(id).await()
            KodiLib.settings.set(id, before).await()
            check(now == 5.0) { "read $now" }
            "was $before"
        }
        step("settings catalogue") {
            val all = KodiLib.settings.settings(SettingLevel.EXPERT).await()
            val hdr = all.firstOrNull { it.id == KodiSettingIds.VIDEO_ALLOWED_HDR_FORMATS }
            check(all.size > 100) { "${all.size} settings" }
            "${all.size} settings, ${KodiSettingIds.VIDEO_ALLOWED_HDR_FORMATS}=${hdr?.value}"
        }
        step("info labels") {
            val labels = KodiLib.info.labels(listOf("System.BuildVersion", "System.FriendlyName")).await()
            check(labels.getValue("System.BuildVersion").isNotEmpty()) { labels.toString() }
            labels
        }
        step("addons") { "${KodiLib.addons.addons().await().size} add-ons" }
        val file = File(media)
        if (file.isAbsolute) {
            step("files") {
                val entries = KodiLib.files.directory(file.parent!!, FileMedia.VIDEO).await()
                check(entries.any { it.file.endsWith(file.name) }) { entries.map { it.label }.toString() }
                "${entries.size} entries"
            }
        }

        // ---- Playback ----
        step("open at 5 s") {
            KodiLib.player.open(mediaItem(media) { startPositionMs = 5_000 }).await()
            val s = waitState(30_000) { it.status == PlaybackStatus.PLAYING }
            check(s.durationMs > 0) { "no duration" }
            check(s.positionMs >= 4_000) { "at ${s.positionMs}" }
            "duration ${s.durationMs} ms, at ${s.positionMs} ms"
        }
        step("notifications") {
            awaitNotification(KodiNotifications.PLAYER_ON_AV_START)
            val seen = synchronized(notifications) { notifications.toList() }
            check(KodiNotifications.PLAYER_ON_PLAY in seen) { seen.toString() }
            seen.distinct()
        }
        step("media info") {
            val info = KodiLib.player.mediaInfo().await()
            check(info.videoWidth > 0 && info.videoDecoder.isNotEmpty()) { info.toString() }
            "${info.videoDecoder} hw=${info.isHardwareDecoded} ${info.videoWidth}x${info.videoHeight} " +
                "${info.frameRate} fps ${info.hdrType}, ${info.audioDecoder} ${info.audioChannels}"
        }
        step("state details") {
            val s = waitState(5_000) { it.mediaInfo != null && it.audioStreams.isNotEmpty() }
            "item=${s.item?.label} audio=${s.audioStreams.size} subs=${s.subtitles.size} " +
                "video=${s.videoStreams.size} chapters=${s.chapters.size}"
        }
        step("pause") {
            KodiLib.player.pause().await()
            waitState(5_000) { it.status == PlaybackStatus.PAUSED }.status
        }
        step("seek while paused") {
            KodiLib.player.seekTo(60_000).await()
            val s = waitState(5_000) { abs(it.positionMs - 60_000) < 2_000 }
            "at ${s.positionMs} ms"
        }
        step("play") {
            KodiLib.player.play().await()
            waitState(5_000) { it.status == PlaybackStatus.PLAYING }.status
        }
        step("tempo 1.5") {
            KodiLib.player.setTempo(1.5).await()
            waitState(5_000) { it.tempo == 1.5 }
            delay(1_000)
            val from =
                KodiLib.player
                    .properties()
                    .await()
                    .positionMs
            delay(4_000)
            val to =
                KodiLib.player
                    .properties()
                    .await()
                    .positionMs
            KodiLib.player.setTempo(1.0).await()
            val rate = (to - from) / 4_000.0
            check(rate in 1.3..1.7) { "played at $rate" }
            "played at %.2fx".format(rate)
        }
        step("audio delay") {
            val set = KodiLib.player.setAudioDelay(0.1).await()
            val read = KodiLib.player.audioDelay().await()
            KodiLib.player.setAudioDelay(0.0).await()
            check(abs(set - 0.1) < 0.001 && abs(read - 0.1) < 0.001) { "set $set, read $read" }
        }
        step("subtitle delay") {
            val set = KodiLib.player.setSubtitleDelay(0.5).await()
            val read = KodiLib.player.subtitleDelay().await()
            KodiLib.player.setSubtitleDelay(0.0).await()
            check(abs(set - 0.5) < 0.001 && abs(read - 0.5) < 0.001) { "set $set, read $read" }
        }
        step("audio stream") {
            val current = KodiLib.player.currentState.currentAudioStream ?: error("no audio stream")
            KodiLib.player.selectAudioStream(current.index).await()
            current.name
        }
        val srt =
            File(context.cacheDir, "selftest.en.srt").apply {
                writeText("1\n00:00:00,000 --> 99:00:00,000\nKodiLib self-test\n")
            }
        step("add subtitle file") {
            val before = KodiLib.player.currentState.subtitles.size
            KodiLib.player.addSubtitle(srt.path).await()
            val s = waitState(5_000) { it.subtitles.size > before && it.subtitlesEnabled }
            s.currentSubtitle
        }
        step("add content:// subtitle") {
            val before = KodiLib.player.currentState.subtitles.size
            KodiLib.player.addSubtitle(SelfTestProvider.uriFor(srt.path)).await()
            waitState(5_000) { it.subtitles.size > before }.currentSubtitle
        }
        step("subtitles off") {
            KodiLib.player.setSubtitlesEnabled(false).await()
            waitState(5_000) { !it.subtitlesEnabled }.subtitlesEnabled
        }
        step("video settings") {
            val before = KodiLib.player.videoSettings().await()
            val changed = KodiLib.player.setVideoSettings { brightness = 55.0 }.await()
            KodiLib.player.setVideoSettings { brightness = before.brightness }.await()
            check(changed.brightness == 55.0) { changed.toString() }
            "supports ${before.supports}"
        }
        step("view mode") {
            KodiLib.player.setViewMode(ViewMode.ZOOM).await()
            val mode =
                KodiLib.player
                    .viewMode()
                    .await()
                    .mode
            KodiLib.player.setViewMode(ViewMode.NORMAL).await()
            check(mode == ViewMode.ZOOM) { "mode $mode" }
        }
        step("chapters") { "${KodiLib.player.chapters().await().size} chapters" }
        step("volume") {
            val v = KodiLib.application.setVolume(50).await()
            KodiLib.application.setVolume(100).await()
            check(v == 50) { "volume $v" }
        }
        step("playlist") {
            KodiLib.playlist.clear(KodiPlaylist.VIDEO).await()
            KodiLib.playlist.add(KodiPlaylist.VIDEO, MediaTarget.File(media)).await()
            val size = KodiLib.playlist.size(KodiPlaylist.VIDEO).await()
            val items = KodiLib.playlist.items(KodiPlaylist.VIDEO).await()
            KodiLib.playlist.clear(KodiPlaylist.VIDEO).await()
            check(size == 1 && items.size == 1) { "size $size, items $items" }
        }
        step("stop") {
            KodiLib.player.stop().await()
            awaitNotification(KodiNotifications.PLAYER_ON_STOP)
            waitState(10_000) { it.status == PlaybackStatus.IDLE || it.status == PlaybackStatus.ENDED }.status
        }
        if (file.isAbsolute) {
            val uri = SelfTestProvider.uriFor(media).toString()
            step("content:// media (served)") {
                KodiLib.player.open(mediaItem(uri) { subtitle(SelfTestProvider.uriFor(srt.path)) }).await()
                val s =
                    waitState(30_000) {
                        it.status == PlaybackStatus.PLAYING &&
                            it.subtitlesEnabled &&
                            it.item != null
                    }
                checkServed(requireNotNull(s.item).file)
            }
            step("rejected open leaves the current descriptor and playback intact") {
                val before = KodiLib.player.currentState
                val url = requireNotNull(before.item).file
                val rejected = rejectMissingFile()
                check(
                    KodiLib.player.currentState.item
                        ?.file == url,
                )
                delay(5_500)
                checkServed(url)
                val after = KodiLib.player.currentState
                check(after.isPlaying && after.positionMs > before.positionMs && after.subtitlesEnabled)
                rejected.message
            }
            step("repeat keeps the same served media readable") {
                val s = KodiLib.player.currentState
                val url = requireNotNull(s.item).file
                KodiLib.player.setRepeat(RepeatMode.ONE).await()
                check(
                    KodiLib.player
                        .properties()
                        .await()
                        .repeat == RepeatMode.ONE,
                )
                synchronized(notifications) { notifications.clear() }
                KodiLib.player.seekTo(s.durationMs - 2_000).await()
                awaitNotification(KodiNotifications.PLAYER_ON_STOP)
                awaitNotification(KodiNotifications.PLAYER_ON_AV_START)
                delay(5_500)
                checkServed(url)
                check(KodiLib.player.currentState.isPlaying)
                check(
                    KodiLib.player
                        .properties()
                        .await()
                        .positionMs < s.durationMs / 2,
                )
            }
            step("rapid opens keep the latest descriptor readable") {
                val first = KodiLib.player.open(uri)
                val second = KodiLib.player.open(mediaItem(uri) { startPositionMs = 45_000 })
                first.await()
                second.await()
                val s = waitState(30_000) { it.isPlaying && it.positionMs >= 40_000 && it.item != null }
                delay(5_500)
                checkServed(requireNotNull(s.item).file)
                check(KodiLib.player.currentState.isPlaying)
            }
            step("stop releases the served descriptor") {
                val url = requireNotNull(KodiLib.player.currentState.item).file
                KodiLib.player.stop().await()
                waitState(10_000) { !it.isActive }
                withTimeout(10_000) {
                    while (servedStatus(url) != 404) delay(100)
                }
            }
        }
        step("start paused") {
            KodiLib.player.open(mediaItem(media) { startPaused = true }).await()
            val s = waitState(30_000) { it.status == PlaybackStatus.PAUSED && it.durationMs > 0 }
            delay(2_000)
            val later = KodiLib.player.properties().await()
            synchronized(notifications) { notifications.clear() }
            KodiLib.player.stop().await()
            awaitNotification(KodiNotifications.PLAYER_ON_STOP)
            waitState(10_000) { it.status == PlaybackStatus.IDLE }
            check(later.speed == 0 && later.positionMs < 3_000) { "speed ${later.speed} at ${later.positionMs}" }
            "paused at ${s.positionMs} ms"
        }
        step("missing file is refused") {
            val rejected = rejectMissingFile()
            check(KodiLib.player.currentState.status == PlaybackStatus.IDLE) { "a rejected open changed idle state" }
            rejected.message
        }
        val junk = File(context.cacheDir, "selftest-junk.mkv").apply { writeBytes(Random(1).nextBytes(256 * 1024)) }
        step("unplayable file: Player.OnError") {
            synchronized(notifications) { notifications.clear() }
            KodiLib.player.open(junk.path).await()
            awaitNotification(KodiNotifications.PLAYER_ON_ERROR)
            waitState(30_000) { it.status == PlaybackStatus.ERROR }.error
        }
        step("log") {
            KodiLib.setLogLevel(KodiLogLevel.INFO)
            val entry = withTimeout(10_000) { KodiLib.logs.first() }
            KodiLib.setLogLevel(null)
            entry.text.take(80)
        }
        step("restart engine") {
            val videoSurfaceSetting = KodiSettingIds.VIDEO_USE_MEDIACODEC_SURFACE
            check(KodiLib.settings.getBoolean(videoSurfaceSetting).await())
            KodiLib.destroy()
            check(KodiLib.engineState == EngineState.Stopped) { "${KodiLib.engineState}" }
            KodiLib.create(context, SampleApplication.CONFIG)
            KodiLib.awaitReady().await()
            check(KodiLib.settings.getBoolean(videoSurfaceSetting).await()) { "video surface was not restored" }
            KodiLib.application
                .properties()
                .await()
                .version
        }
        step("play after restart") {
            KodiLib.player.open(media).await()
            val s = waitState(30_000) { it.status == PlaybackStatus.PLAYING }
            KodiLib.player.stop().await()
            waitState(10_000) { !it.isActive }
            "played at ${s.positionMs} ms"
        }
    }

    private suspend fun rejectMissingFile(): KodiRpcException =
        try {
            KodiLib.player.open(File(context.cacheDir, "kodilib-does-not-exist.mkv").path).await()
            error("opened a missing file")
        } catch (e: KodiRpcException) {
            e
        }

    private suspend fun checkServed(url: String) {
        check(servedStatus(url) == 206) { "the media descriptor is no longer readable" }
    }

    private suspend fun servedStatus(url: String): Int =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(url)
            check(uri.scheme == "http" && uri.host == "127.0.0.1") { "media was not served over loopback" }
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", uri.port), 2_000)
                socket.soTimeout = 2_000
                val request = "GET ${uri.encodedPath} HTTP/1.1\r\nHost: 127.0.0.1\r\nRange: bytes=0-0\r\n\r\n"
                socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
                val status = socket.getInputStream().bufferedReader(Charsets.US_ASCII).readLine()
                status?.split(' ', limit = 3)?.getOrNull(1)?.toIntOrNull() ?: error("missing HTTP status")
            }
        }

    private suspend fun awaitNotification(
        method: String,
        timeoutMs: Long = 10_000,
    ) {
        try {
            withTimeout(timeoutMs) {
                while (synchronized(notifications) { method !in notifications }) delay(50)
            }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("no $method in ${synchronized(notifications) { notifications.toList() }}", e)
        }
    }

    private suspend fun waitState(
        timeoutMs: Long,
        predicate: (PlayerState) -> Boolean,
    ): PlayerState =
        try {
            withTimeout(timeoutMs) { KodiLib.player.state.first(predicate) }
        } catch (e: TimeoutCancellationException) {
            throw IllegalStateException("timed out in ${KodiLib.player.currentState}", e)
        }

    private suspend fun step(
        name: String,
        block: suspend () -> Any?,
    ) {
        try {
            val detail = withTimeout(STEP_TIMEOUT_MS) { block() }
            pass++
            log("PASS $name${detail?.takeIf { it != Unit }?.let { ": $it" } ?: ""}")
        } catch (e: TimeoutCancellationException) {
            fail++
            Log.e(TAG, "FAIL $name: timed out")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            fail++
            Log.e(TAG, "FAIL $name: $e", e)
        }
    }

    private fun log(message: String) {
        Log.i(TAG, message)
    }

    private companion object {
        const val TAG = "KodiLibSelfTest"
        const val STEP_TIMEOUT_MS = 60_000L
    }
}
