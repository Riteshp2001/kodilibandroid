package app.gyrolet.kodilib.internal

import android.util.Log
import org.json.JSONArray
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.File
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

/** Kodi settings files written before every engine start. */
internal object EngineSettings {
    private const val TAG = "KodiLib"

    const val HEADLESS_SKIN = "skin.kodilib.headless"

    /**
     * What Kodi must use to run without a user interface, whatever the client configures: applied on
     * every start, so neither an older guisettings.xml nor a changed setting brings Kodi's GUI back.
     */
    val required: Map<String, Any> =
        linkedMapOf(
            "lookandfeel.skin" to HEADLESS_SKIN,
            "lookandfeel.enablerssfeeds" to false,
            // Screensavers, the pause dimmer and the debug overlay would draw over the video.
            "screensaver.mode" to "",
            "screensaver.usedimonpause" to false,
            "powermanagement.displaysoff" to 0,
            "powermanagement.shutdowntime" to 0,
            "debug.showloginfo" to false,
        )

    /** Engine defaults that a client may change (KodiConfig.settings or the settings API). */
    val defaults: Map<String, Any> =
        linkedMapOf(
            "musicplayer.visualisation" to "",
            // Display modes belong to the host application's window.
            "videoplayer.adjustrefreshrate" to 0,
            // Audio follows the playback clock by resampling, which playback tempos other than 1
            // need. In engine mode that clock is the system clock (patches/0006). Passthrough audio
            // cannot be resampled: clients that enable it should turn this off.
            "videoplayer.usedisplayasclock" to true,
            // No interface sounds (navigation, notifications) over the host's playback.
            "audiooutput.guisoundmode" to 0,
            "general.addonupdates" to 2,
            "general.addonnotifications" to false,
            // No network services: the host controls the engine.
            "services.zeroconf" to false,
            "services.esenabled" to false,
            "services.upnp" to false,
            "services.webserver" to false,
            "services.airplay" to false,
            "myvideos.extractflags" to false,
            "myvideos.extractthumb" to false,
        )

    /** The values Kodi starts with: [defaults], then the client's settings, then [required]. */
    fun effectiveSettings(config: EngineConfig): Map<String, Any> =
        LinkedHashMap(defaults).apply {
            putAll(config.settings)
            putAll(required)
        }

    /** Writes userdata/guisettings.xml with [settings] and userdata/advancedsettings.xml. */
    fun write(
        userdata: File,
        settings: Map<String, Any>,
        config: EngineConfig,
    ) {
        if (!userdata.isDirectory && !userdata.mkdirs()) throw IOException("cannot create $userdata")
        writeGuiSettings(File(userdata, "guisettings.xml"), settings)
        File(userdata, "advancedsettings.xml").writeText(advancedSettings(config.advancedSettings, config.debugLogging))
    }

    private fun writeGuiSettings(
        file: File,
        values: Map<String, Any>,
    ) {
        val factory = DocumentBuilderFactory.newInstance()
        var doc: Document? = null
        if (file.isFile) {
            doc =
                try {
                    factory.newDocumentBuilder().parse(file)
                } catch (e: Exception) {
                    Log.w(TAG, "replacing unreadable $file", e)
                    null
                }
        }
        if (doc?.documentElement?.tagName != "settings") {
            doc = factory.newDocumentBuilder().newDocument()
            doc.appendChild(doc.createElement("settings").apply { setAttribute("version", "2") })
        }
        val root = doc!!.documentElement
        val existing = LinkedHashMap<String, Element>()
        val nodes = root.getElementsByTagName("setting")
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as Element
            existing[e.getAttribute("id")] = e
        }
        for ((id, value) in values) {
            val e =
                existing[id] ?: doc.createElement("setting").also {
                    it.setAttribute("id", id)
                    root.appendChild(it)
                }
            e.removeAttribute("default")
            while (e.firstChild != null) e.removeChild(e.firstChild)
            val text = fileValue(value)
            if (text.isNotEmpty()) e.appendChild(doc.createTextNode(text))
        }
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use { out -> transformer().transform(DOMSource(doc), StreamResult(out)) }
        if (!tmp.renameTo(file)) throw IOException("cannot replace $file")
    }

    /** guisettings.xml keeps list settings as comma-separated values. */
    private fun fileValue(value: Any): String =
        when (value) {
            is JSONArray -> (0 until value.length()).joinToString(",") { value.get(it).toString() }
            is List<*> -> value.joinToString(",")
            else -> value.toString()
        }

    /**
     * The engine's advancedsettings.xml merged with the client's [extra] elements (the content of
     * an `<advancedsettings>` element, or a whole document). The client's values win, except that
     * Kodi never shows its splash screen: it would be drawn into the host's surface while Kodi starts.
     */
    fun advancedSettings(
        extra: String?,
        debugLogging: Boolean,
    ): String {
        val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val base =
            builder.parse(
                InputSource(
                    StringReader(
                        "<advancedsettings version=\"1.0\">" +
                            // Tempo (playback speed with audio) up to 2.1, Kodi's limit (its default is 1.55).
                            "<video><maxtempo>2.1</maxtempo></video>" +
                            (if (debugLogging) "<loglevel hide=\"false\">1</loglevel>" else "") +
                            "</advancedsettings>",
                    ),
                ),
            )
        if (extra != null) {
            val text = extra.trim()
            val wrapped =
                if (text.startsWith("<?xml") ||
                    text.startsWith("<advancedsettings")
                ) {
                    text
                } else {
                    "<advancedsettings>$text</advancedsettings>"
                }
            val user =
                try {
                    builder.parse(InputSource(StringReader(wrapped)))
                } catch (e: Exception) {
                    throw IllegalArgumentException("KodiConfig.advancedSettings is not valid XML: ${e.message}", e)
                }
            merge(base, base.documentElement, user.documentElement)
        }
        val root = base.documentElement
        for (splash in root.childElements().filter { it.tagName == "splash" }) root.removeChild(splash)
        root.insertBefore(base.createElement("splash").apply { textContent = "false" }, root.firstChild)
        return StringWriter().also { transformer().transform(DOMSource(base), StreamResult(it)) }.toString()
    }

    /** Element-wise: an element with child elements merges into its namesake, others replace it. */
    private fun merge(
        doc: Document,
        target: Element,
        source: Element,
    ) {
        for (child in source.childElements()) {
            val namesake = target.childElements().firstOrNull { it.tagName == child.tagName }
            if (namesake != null && namesake.childElements().isNotEmpty() && child.childElements().isNotEmpty()) {
                merge(doc, namesake, child)
            } else {
                val copy = doc.importNode(child, true)
                if (namesake != null) target.replaceChild(copy, namesake) else target.appendChild(copy)
            }
        }
    }

    private fun Element.childElements(): List<Element> =
        (0 until childNodes.length)
            .map {
                childNodes.item(it)
            }.filter { it.nodeType == Node.ELEMENT_NODE }
            .map { it as Element }

    private fun transformer() =
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty(OutputKeys.INDENT, "yes")
        }
}
