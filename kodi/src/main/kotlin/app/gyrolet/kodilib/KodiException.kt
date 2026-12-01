package app.gyrolet.kodilib

/** Base of the errors KodiLib reports. */
public open class KodiException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Kodi answered a JSON-RPC request with an error.
 *
 * [code] is the JSON-RPC error code (-32602 invalid params, -32601 method not found, -32100 failed
 * to execute, ...); [data] holds Kodi's details (for invalid parameters, which one and why).
 */
public class KodiRpcException(
    public val method: String,
    public val code: Int,
    message: String,
    public val data: Any?,
) : KodiException("$method failed ($code): $message" + if (data != null) " $data" else "")

/** The engine is not running: not created, destroyed, failed to start, or its process died. */
public class KodiEngineException(
    message: String,
    cause: Throwable? = null,
) : KodiException(message, cause)
