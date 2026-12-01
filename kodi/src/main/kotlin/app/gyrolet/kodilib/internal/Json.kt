package app.gyrolet.kodilib.internal

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/** JSON for Kodi's JSON-RPC. */
internal object Json {
    /**
     * [value] as JSON text. Doubles keep their fraction: Kodi's JSON-RPC methods tell numbers apart
     * by their JSON form and reject an integer where they take a number (Player.SetTempo,
     * Player.SetAudioDelay), while org.json writes 2.0 as 2.
     */
    fun write(value: Any?): String = StringBuilder().also { write(it, value) }.toString()

    private fun write(
        sb: StringBuilder,
        value: Any?,
    ) {
        when (value) {
            null, JSONObject.NULL -> sb.append("null")
            is JSONObject -> {
                sb.append('{')
                var first = true
                for (key in value.keys()) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(JSONObject.quote(key)).append(':')
                    write(sb, value.opt(key))
                }
                sb.append('}')
            }
            is JSONArray -> {
                sb.append('[')
                for (i in 0 until value.length()) {
                    if (i > 0) sb.append(',')
                    write(sb, value.opt(i))
                }
                sb.append(']')
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    sb.append(JSONObject.quote(k.toString())).append(':')
                    write(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (v in value) {
                    if (!first) sb.append(',')
                    first = false
                    write(sb, v)
                }
                sb.append(']')
            }
            is Array<*> -> write(sb, value.asList())
            is Boolean -> sb.append(value)
            is Double -> sb.append(number(value))
            is Float -> sb.append(number(value.toDouble()))
            // org.json outside Android parses decimals as BigDecimal.
            is BigDecimal ->
                sb.append(
                    if (value.scale() >
                        0
                    ) {
                        number(value.toDouble())
                    } else {
                        value.toBigInteger().toString()
                    },
                )
            is Number -> sb.append(value.toLong())
            is Enum<*> -> sb.append(JSONObject.quote(value.name))
            else -> sb.append(JSONObject.quote(value.toString()))
        }
    }

    private fun number(d: Double): String {
        require(!d.isNaN() && !d.isInfinite()) { "JSON has no $d" }
        return if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() + ".0" else d.toString()
    }

    /** JSON-RPC parameters from pairs, in order, without the null ones (absent parameters). */
    fun obj(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
        LinkedHashMap<String, Any?>().apply {
            for ((k, v) in pairs) {
                if (v != null) put(k, v)
            }
        }

    /** Kodi's Player.Position.Time / Global.Time for [ms]. */
    fun time(ms: Long): Map<String, Long> {
        val t = maxOf(ms, 0)
        return linkedMapOf(
            "hours" to t / 3_600_000,
            "minutes" to t / 60_000 % 60,
            "seconds" to t / 1000 % 60,
            "milliseconds" to t % 1000,
        )
    }

    /** Milliseconds of a Global.Time object (0 when absent). */
    fun millis(time: JSONObject?): Long {
        if (time == null) return 0
        return time.optLong("hours") * 3_600_000 +
            time.optLong("minutes") * 60_000 +
            time.optLong("seconds") * 1000 +
            time.optLong("milliseconds")
    }

    /** A parsed JSON value: JSONObject, JSONArray, String, Boolean, Number or null. */
    fun parseValue(text: String): Any? {
        val wrapped = JSONObject("{\"v\":$text}")
        return wrapped.opt("v").takeIf { it != JSONObject.NULL }
    }

    /** [value] with JSON arrays as lists and JSON null as null; objects stay JSONObjects. */
    fun plain(value: Any?): Any? =
        when (value) {
            null, JSONObject.NULL -> null
            is JSONArray -> (0 until value.length()).map { plain(value.opt(it)) }
            else -> value
        }

    fun JSONArray?.objects(): List<JSONObject> =
        if (this ==
            null
        ) {
            emptyList()
        } else {
            (0 until length()).mapNotNull { optJSONObject(it) }
        }

    fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

    fun JSONArray?.ints(): List<Int> = if (this == null) emptyList() else (0 until length()).map { optInt(it) }
}
