package app.gyrolet.kodilib.internal

import app.gyrolet.kodilib.settings.Setting
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSettingsTest {
    @Test
    fun engineDefaults() {
        val xml = EngineSettings.advancedSettings(null, debugLogging = false)
        assertTrue(xml, xml.contains("<splash>false</splash>"))
        assertTrue(xml, xml.contains("<maxtempo>2.1</maxtempo>"))
        assertFalse(xml, xml.contains("<loglevel"))
    }

    @Test
    fun clientElementsMergeAndWin() {
        val xml =
            EngineSettings.advancedSettings(
                "<video><maxtempo>1.8</maxtempo><subsdelayrange>20</subsdelayrange></video><splash>true</splash>" +
                    "<cache><memorysize>104857600</memorysize></cache>",
                debugLogging = true,
            )
        assertTrue(xml, xml.contains("<maxtempo>1.8</maxtempo>"))
        assertTrue(xml, xml.contains("<subsdelayrange>20</subsdelayrange>"))
        assertTrue(xml, xml.contains("<memorysize>104857600</memorysize>"))
        assertTrue(xml, xml.contains("<loglevel hide=\"false\">1</loglevel>"))
        // Kodi would draw its splash screen into the application's Surface.
        assertTrue(xml, xml.contains("<splash>false</splash>"))
        assertFalse(xml, xml.contains("<splash>true</splash>"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidXml() {
        EngineSettings.advancedSettings("<video>", debugLogging = false)
    }

    @Test
    fun requiredSettingsWin() {
        val config =
            EngineConfig(mapOf("lookandfeel.skin" to "skin.estuary", "audiooutput.passthrough" to true), null, false)
        val settings = EngineSettings.effectiveSettings(config)
        assertEquals(EngineSettings.HEADLESS_SKIN, settings["lookandfeel.skin"])
        assertEquals(true, settings["audiooutput.passthrough"])
    }

    @Test
    fun configRoundTripsWithNumberTypes() {
        val config =
            EngineConfig(mapOf("subtitles.marginvertical" to 5.0, "c" to listOf(0, 1), "d" to "x"), "<cache/>", true)
        val parsed = EngineConfig.parse(config.toJson())
        // A whole number setting must reach Kodi as a number, not an integer.
        assertEquals("5.0", Json.write(parsed.settings["subtitles.marginvertical"]))
        assertEquals(listOf(0, 1), Json.plain(parsed.settings["c"]))
        assertEquals("<cache/>", parsed.advancedSettings)
        assertTrue(parsed.debugLogging)
    }

    @Test
    fun parsesSettings() {
        val s =
            Setting.parse(
                JSONObject(
                    """
                    {"id":"videoplayer.allowedhdrformats","label":"Allowed HDR formats","type":"list","enabled":true,
                     "level":"advanced","value":[0,1],"default":[0,1],
                     "options":[{"label":"Dolby Vision","value":0},{"label":"HDR10+","value":1}]}
                    """.trimIndent(),
                ),
            )
        assertEquals(listOf(0, 1), s.value)
        assertEquals(2, s.options.size)
        assertEquals(1, s.options[1].value)
        assertNull(s.parent)
    }
}
