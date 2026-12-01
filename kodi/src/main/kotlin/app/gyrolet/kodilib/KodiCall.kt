package app.gyrolet.kodilib

import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A request to Kodi, already on its way when you get it: calls reach Kodi in the order they were
 * made, whether or not anyone waits for them. Use the result in whichever way suits the caller:
 *
 * - Kotlin: `val props = KodiLib.player.properties().await()`
 * - Java: `KodiLib.getPlayer().properties().then(callback)` (main thread), or `get()` on a worker
 *   thread
 * - Ignore it: `KodiLib.player.pause()`. A failure nobody waits for is logged.
 *
 * Failures are [KodiException]s: [KodiRpcException] when Kodi rejected the request,
 * [KodiEngineException] when the engine is not running.
 */
public class KodiCall<T> internal constructor(
    private val deferred: Deferred<T>,
) {
    private val observed = AtomicBoolean()

    init {
        deferred.invokeOnCompletion { cause ->
            if (cause != null && cause !is CancellationException && !observed.get()) {
                Log.w(TAG, cause.message ?: cause.toString())
            }
        }
    }

    /** Whether the call has finished. */
    public val isDone: Boolean get() = deferred.isCompleted

    /** Waits for the result without blocking a thread. */
    public suspend fun await(): T {
        observed.set(true)
        return deferred.await()
    }

    /**
     * Blocks the calling thread until the result is there; not on the main thread.
     *
     * @throws KodiException when the call failed or took longer than [timeoutMs]
     */
    @JvmOverloads
    @Throws(KodiException::class)
    public fun get(timeoutMs: Long = 0): T {
        check(Looper.myLooper() != Looper.getMainLooper()) {
            "KodiCall.get() must not block the main thread; use then() or await()"
        }
        observed.set(true)
        return runBlocking {
            try {
                if (timeoutMs > 0) withTimeout(timeoutMs) { deferred.await() } else deferred.await()
            } catch (e: TimeoutCancellationException) {
                throw KodiException("no answer from Kodi within $timeoutMs ms", e)
            }
        }
    }

    /** Delivers the result or the failure to [callback] on the main thread. */
    public fun then(callback: KodiCallback<T>): KodiCall<T> =
        then(onError = { callback.onError(it) }, onResult = { callback.onResult(it) })

    /** Delivers the result to [onResult], or the failure to [onError], on the main thread. */
    @OptIn(ExperimentalCoroutinesApi::class)
    public fun then(
        onError: ((KodiException) -> Unit)? = null,
        onResult: (T) -> Unit,
    ): KodiCall<T> {
        if (onError != null) observed.set(true)
        deferred.invokeOnCompletion { cause ->
            when {
                cause == null -> {
                    val result = deferred.getCompleted()
                    main.post { onResult(result) }
                }
                onError != null && cause !is CancellationException -> {
                    val error = cause as? KodiException ?: KodiException(cause.message ?: cause.toString(), cause)
                    main.post { onError(error) }
                }
            }
        }
        return this
    }

    internal companion object {
        private const val TAG = "KodiLib"
        private val main by lazy { Handler(Looper.getMainLooper()) }
    }
}
