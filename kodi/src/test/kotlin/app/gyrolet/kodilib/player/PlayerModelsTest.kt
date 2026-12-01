package app.gyrolet.kodilib.player

import app.gyrolet.kodilib.internal.Json
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerModelsTest {
    @Test
    fun headersAreEncodedForKodi() {
        val url =
            MediaResolver.withHeaders(
                "https://h/f.mkv",
                linkedMapOf(
                    "User-Agent" to "My App/1.0",
                    "Cookie" to "a=b&c",
                ),
            )
        assertEquals("https://h/f.mkv|User-Agent=My%20App%2F1.0&Cookie=a%3Db%26c", url)
        assertEquals("https://h/f.mkv", MediaResolver.withHeaders("https://h/f.mkv", emptyMap()))
        assertEquals("u|A=1&B=2", MediaResolver.withHeaders("u|A=1", mapOf("B" to "2")))
    }

    @Test
    fun openOptions() {
        val at = mediaItem("/sdcard/a.mkv") { startPositionMs = 61_500 }
        assertEquals("""{"resume":{"hours":0,"minutes":1,"seconds":1,"milliseconds":500}}""", Json.write(at.options()))
        val percent = mediaItem("/sdcard/a.mkv") { startPercentage = 50.0 }
        assertEquals("""{"resume":50.0}""", Json.write(percent.options()))
        val resume = mediaItem("/sdcard/a.mkv") { resume = true }
        assertEquals(
            """{"resume":true,"repeat":"all"}""",
            Json.write(
                resume
                    .buildUpon()
                    .repeat(RepeatMode.ALL)
                    .build()
                    .options(),
            ),
        )
        assertEquals("{}", Json.write(MediaItem.fromUri("/a").options()))
    }

    @Test
    fun targetsAsKodiItems() {
        assertEquals("""{"file":"/resolved"}""", Json.write(MediaTarget.File("content://x").toJson("/resolved")))
        assertEquals("""{"movieid":7}""", Json.write(MediaTarget.LibraryItem(LibraryKind.MOVIE, 7).toJson()))
        assertEquals("""{"playlistid":1,"position":3}""", Json.write(MediaTarget.Playlist(1, 3).toJson()))
        assertEquals("""{"directory":"/m","recursive":true}""", Json.write(MediaTarget.Directory("/m", true).toJson()))
        assertEquals("""{"channelid":4}""", Json.write(MediaTarget.Pvr(PvrKind.CHANNEL, 4).toJson()))
    }

    @Test
    fun builderKeepsHeadersOfTheTarget() {
        val item = mediaItem(MediaTarget.File("https://h/f", mapOf("A" to "1"))) { header("B", "2") }
        assertEquals(mapOf("A" to "1", "B" to "2"), (item.target as MediaTarget.File).headers)
    }

    @Test
    fun parsesPlayerProperties() {
        val o =
            JSONObject(
                """
                {"type":"video","speed":1,"time":{"hours":0,"minutes":2,"seconds":3,"milliseconds":4},
                 "totaltime":{"hours":1,"minutes":0,"seconds":0,"milliseconds":0},"percentage":3.4,
                 "playlistid":1,"position":0,"repeat":"one","shuffled":false,"canseek":true,"live":false,
                 "audiostreams":[{"index":0,"name":"AC3 5.1","language":"eng","codec":"ac3","bitrate":448000,
                   "channels":6,"samplerate":48000,"isdefault":true,"isoriginal":false,"isimpaired":false}],
                 "currentaudiostream":{"index":0,"name":"AC3 5.1","language":"eng","codec":"ac3","bitrate":448000,
                   "channels":6,"samplerate":48000,"isdefault":true,"isoriginal":false,"isimpaired":false},
                 "subtitles":[{"index":0,"name":"","language":"ger","isdefault":false,"isforced":true,"isimpaired":false}],
                 "currentsubtitle":{},"subtitleenabled":false,
                 "videostreams":[{"index":0,"name":"","language":"","codec":"hevc","width":3840,"height":2160}],
                 "currentvideostream":{"index":0,"name":"","language":"","codec":"hevc","width":3840,"height":2160},
                 "cachepercentage":12.5}
                """.trimIndent(),
            )
        val p = PlayerProperties.parse(o)
        assertEquals(PlayerType.VIDEO, p.type)
        assertEquals(123_004L, p.positionMs)
        assertEquals(3_600_000L, p.durationMs)
        assertEquals(RepeatMode.ONE, p.repeat)
        assertEquals(6, p.audioStreams.single().channels)
        assertEquals("ac3", p.currentAudioStream!!.codec)
        assertTrue(p.subtitles.single().isForced)
        assertNull(p.currentSubtitle)
        assertFalse(p.subtitlesEnabled)
        assertEquals(3840, p.currentVideoStream!!.width)
        assertEquals(12.5, p.cachePercentage, 0.0)
    }

    @Test
    fun parsesMediaInfo() {
        val labels =
            JSONObject()
                .put("Player.Process(videodecoder)", "c2.android.hevc.decoder")
                .put("Player.Process(videowidth)", "3,840")
                .put("Player.Process(videoheight)", "2160")
                .put("Player.Process(videofps)", "23,976")
                .put("VideoPlayer.HdrType", "dolbyvision")
                .put("Player.Process(audiosamplerate)", "48.000")
        val info = MediaInfo.parse(labels, hardwareDecoded = true)
        assertTrue(info.isHardwareDecoded)
        assertEquals(3840, info.videoWidth)
        assertEquals(2160, info.videoHeight)
        assertEquals(23.976, info.frameRate, 1e-9)
        assertEquals(HdrType.DOLBY_VISION, info.hdrType)
        assertEquals(48000, info.audioSampleRate)
    }

    @Test
    fun videoSettingsUpdateSendsOnlyChanges() {
        val update =
            VideoSettingsUpdate().apply {
                viewMode = ViewMode.ZOOM
                brightness = 55.0
            }
        assertEquals("""{"brightness":55.0,"viewmode":1}""", Json.write(update.toJson()))
    }

    @Test
    fun viewModesByNameAndId() {
        assertEquals(ViewMode.STRETCH_16X9_NONLINEAR, ViewMode.of("stretch16x9nonlin"))
        assertEquals(ViewMode.CUSTOM, ViewMode.of(6))
        assertEquals(ViewMode.NORMAL, ViewMode.of("unknown"))
    }
}
