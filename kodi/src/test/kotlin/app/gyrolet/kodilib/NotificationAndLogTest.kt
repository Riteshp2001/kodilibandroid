package app.gyrolet.kodilib

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAndLogTest {
    @Test
    fun parsesNotifications() {
        val json =
            """{"jsonrpc":"2.0","method":"Player.OnStop","params":{"data":{"item":{"type":"unknown"},"end":true},"sender":"xbmc"}}"""
        val n = KodiNotification.parse(json)!!
        assertEquals(KodiNotifications.PLAYER_ON_STOP, n.method)
        assertEquals("Player", n.namespace)
        assertEquals("xbmc", n.sender)
        assertEquals(true, n.dataObject!!.getBoolean("end"))
        assertEquals(json, n.json)
    }

    @Test
    fun notificationWithoutData() {
        val n =
            KodiNotification.parse(
                """{"jsonrpc":"2.0","method":"Player.OnError","params":{"data":null,"sender":"xbmc"}}""",
            )!!
        assertNull(n.data)
        assertNull(n.dataObject)
    }

    @Test
    fun responsesAreNoNotifications() {
        assertNull(KodiNotification.parse("""{"jsonrpc":"2.0","id":1,"result":"OK"}"""))
        assertNull(KodiNotification.parse("not json"))
    }

    @Test
    fun parsesLogEntries() {
        val raw =
            "2026-12-01 06:37:41.934 T:4242    error <general>: CVideoPlayer::OpenInputStream - error opening [x]" +
                "\nsecond line"
        val m = KodiLogMessage.parse(3, raw)
        assertEquals(KodiLogLevel.ERROR, m.level)
        assertEquals("2026-12-01 06:37:41.934", m.time)
        assertEquals(4242L, m.threadId)
        assertEquals("general", m.component)
        assertTrue(m.text.startsWith("CVideoPlayer::OpenInputStream"))
        assertTrue(m.text.endsWith("second line"))
        assertEquals(raw, m.raw)
    }

    @Test
    fun keepsUnformattedLogText() {
        val m = KodiLogMessage.parse(1, "free text")
        assertEquals("free text", m.text)
        assertEquals(KodiLogLevel.INFO, m.level)
    }
}
