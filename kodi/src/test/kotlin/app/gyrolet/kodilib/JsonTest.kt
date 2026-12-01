package app.gyrolet.kodilib

import app.gyrolet.kodilib.internal.Json
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class JsonTest {
    @Test
    fun doublesKeepTheirFraction() {
        // Kodi rejects 2 where it takes a number (Player.SetTempo, Player.SetAudioDelay, number settings).
        assertEquals(
            """{"tempo":2.0,"offset":-0.025,"speed":2}""",
            Json.write(
                mapOf(
                    "tempo" to 2.0,
                    "offset" to -0.025,
                    "speed" to 2,
                ),
            ),
        )
        assertEquals("[1.5,0.0,3]", Json.write(listOf(1.5f, 0.0, 3L)))
    }

    @Test
    fun parsedDecimalsStayDecimals() {
        // org.json outside Android parses 2.0 as BigDecimal, Android's as Double.
        assertEquals("[2.0,2.5,7]", Json.write(listOf(BigDecimal("2.0"), BigDecimal("2.50"), BigDecimal("7"))))
        assertEquals("""{"v":5.0}""", Json.write(JSONObject("""{"v":5.0}""")))
    }

    @Test
    fun writesNestedValuesAndEscapes() {
        val o = JSONObject().put("a", JSONArray().put(true).put(JSONObject.NULL))
        assertEquals(
            """{"m":{"a":[true,null]},"s":"x\"y","n":null}""",
            Json.write(
                mapOf(
                    "m" to o,
                    "s" to "x\"y",
                    "n" to null,
                ),
            ),
        )
    }

    @Test
    fun objKeepsOrderAndDropsNulls() {
        val o = Json.obj("b" to 1, "skip" to null, "a" to listOf("x"))
        assertEquals(listOf("b", "a"), o.keys.toList())
        assertEquals("""{"b":1,"a":["x"]}""", Json.write(o))
    }

    @Test
    fun timeRoundTrips() {
        val ms = 3_723_456L
        val t = Json.time(ms)
        assertEquals("""{"hours":1,"minutes":2,"seconds":3,"milliseconds":456}""", Json.write(t))
        assertEquals(ms, Json.millis(JSONObject(Json.write(t))))
        assertEquals(0L, Json.time(-5).values.sum())
        assertEquals(0L, Json.millis(null))
    }

    @Test
    fun plainTurnsArraysIntoLists() {
        assertEquals(listOf(0, 1), Json.plain(JSONArray().put(0).put(1)))
        assertNull(Json.plain(JSONObject.NULL))
        assertEquals("x", Json.plain("x"))
    }
}
