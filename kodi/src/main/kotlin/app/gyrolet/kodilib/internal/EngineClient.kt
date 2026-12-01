package app.gyrolet.kodilib.internal

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.DeadObjectException
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.util.Log
import android.view.Surface
import app.gyrolet.kodilib.EngineState
import app.gyrolet.kodilib.EngineStateListener
import app.gyrolet.kodilib.KodiCall
import app.gyrolet.kodilib.KodiConfig
import app.gyrolet.kodilib.KodiEngineException
import app.gyrolet.kodilib.KodiException
import app.gyrolet.kodilib.KodiLogLevel
import app.gyrolet.kodilib.KodiLogListener
import app.gyrolet.kodilib.KodiLogMessage
import app.gyrolet.kodilib.KodiNotification
import app.gyrolet.kodilib.KodiNotificationListener
import app.gyrolet.kodilib.KodiRpcException
import app.gyrolet.kodilib.VideoRect
import app.gyrolet.kodilib.VideoRectListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** A JSON-RPC method call of a batch. */
internal class RpcCall(
    val method: String,
    val params: Any? = null,
)

/** JSON-RPC inside the ordered lane (see [EngineClient.ordered]). */
internal interface Rpc {
    suspend fun call(
        method: String,
        params: Any? = null,
    ): Any?

    suspend fun batch(calls: List<RpcCall>): List<Result<Any?>>
}

/** The application side of the engine connection; KodiLib's implementation. */
internal class EngineClient {
    private class SurfaceState(
        val surface: Surface?,
        val width: Int,
        val height: Int,
    )

    private val main = Handler(Looper.getMainLooper())
    private val worker = Handler(HandlerThread("KodiLib").apply { start() }.looper)
    private val lock = Any()
    private val rpcMutex = Mutex()

    // Bound the use of Binder's shared buffer without making playback wait for slow file queries.
    private val concurrentRpc = Semaphore(7)
    private val requestIds = AtomicLong()
    private val surfaces = arrayOf(SurfaceState(null, 0, 0), SurfaceState(null, 0, 0))
    private var context: Context? = null
    private var config = KodiConfig.DEFAULT
    private var connection: ServiceConnection? = null

    @Volatile
    private var engine: IKodiEngine? = null

    @Volatile
    private var logLevel = -1

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val state = MutableStateFlow<EngineState>(EngineState.Stopped)
    val videoRect = MutableStateFlow(VideoRect.EMPTY)
    val notifications =
        MutableSharedFlow<KodiNotification>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val logs =
        MutableSharedFlow<KodiLogMessage>(extraBufferCapacity = 1024, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val notificationHandlers = CopyOnWriteArrayList<(KodiNotification) -> Unit>()
    private val notificationListeners = CopyOnWriteArrayList<KodiNotificationListener>()
    private val logListeners = CopyOnWriteArrayList<KodiLogListener>()
    private val stateListeners = CopyOnWriteArrayList<EngineStateListener>()
    private val videoRectListeners = CopyOnWriteArrayList<VideoRectListener>()

    val isCreated: Boolean get() = synchronized(lock) { connection != null }

    /** The application's context once created (both processes share its directories). */
    val appContext: Context? get() = context

    // ---- Lifecycle ----------------------------------------------------------------------------

    fun create(
        context: Context,
        config: KodiConfig,
    ) {
        val app = context.applicationContext
        val conn: ServiceConnection
        synchronized(lock) {
            if (connection != null) return
            this.context = app
            this.config = config
            conn = newConnection()
            connection = conn
        }
        setState(EngineState.Starting)
        // On the worker, after a previous engine process has ended (see destroy()).
        worker.post { bind(app, conn) }
    }

    fun destroy() {
        val conn: ServiceConnection
        val app: Context?
        val old: IKodiEngine?
        synchronized(lock) {
            conn = connection ?: return
            connection = null
            app = context
            old = engine
            engine = null
        }
        setState(EngineState.Stopped)
        setVideoRect(VideoRect.EMPTY)
        worker.post {
            if (old != null) {
                // Kodi cannot start twice in one process: wait until this one has ended, so that the
                // next create() gets a new process.
                val ended = CountDownLatch(1)
                try {
                    old.asBinder().linkToDeath({ ended.countDown() }, 0)
                    old.quit()
                    if (!ended.await(
                            QUIT_TIMEOUT_MS,
                            TimeUnit.MILLISECONDS,
                        )
                    ) {
                        Log.w(TAG, "the engine process did not end in time")
                    }
                } catch (_: RemoteException) {
                }
            }
            runCatching { app?.unbindService(conn) }
        }
    }

    private fun bind(
        app: Context,
        conn: ServiceConnection,
    ) {
        synchronized(lock) { if (connection !== conn) return }
        val bound =
            try {
                app.bindService(
                    Intent(app, KodiEngineService::class.java),
                    conn,
                    Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT,
                )
            } catch (e: SecurityException) {
                Log.e(TAG, "cannot bind the engine service", e)
                false
            }
        if (!bound) {
            synchronized(lock) { if (connection === conn) connection = null }
            setState(
                EngineState.Failed("cannot bind ${KodiEngineService::class.java.name}; is it in the merged manifest?"),
            )
        }
    }

    private fun newConnection(): ServiceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                binder: IBinder,
            ) {
                worker.post { connected(this, IKodiEngine.Stub.asInterface(binder)) }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                // Android starts the service again while it is bound.
                worker.post { disconnected(this, "the engine process died") }
            }

            override fun onBindingDied(name: ComponentName?) {
                worker.post {
                    disconnected(this, "the engine binding died")
                    rebind(this)
                }
            }
        }

    private fun connected(
        conn: ServiceConnection,
        newEngine: IKodiEngine,
    ) {
        val replay: List<Pair<Int, SurfaceState>>
        val startConfig: KodiConfig
        synchronized(lock) {
            if (connection !== conn) return
            engine = newEngine
            replay = surfaces.mapIndexed { layer, s -> layer to s }
            startConfig = config
        }
        try {
            newEngine.start(startConfig.toJson(), Listener(conn))
            for ((layer, s) in replay) {
                if (s.surface != null && s.surface.isValid) newEngine.setSurface(layer, s.surface, s.width, s.height)
            }
            if (logLevel >= 0) newEngine.setLogLevel(logLevel)
        } catch (e: RemoteException) {
            Log.w(TAG, "the engine died while connecting", e)
            disconnected(conn, "the engine process died")
        }
    }

    private fun disconnected(
        conn: ServiceConnection,
        reason: String,
    ) {
        synchronized(lock) {
            if (connection !== conn || engine == null) return
            engine = null
        }
        Log.w(TAG, "Kodi engine stopped unexpectedly: $reason")
        setVideoRect(VideoRect.EMPTY)
        setState(EngineState.Failed(reason))
    }

    private fun rebind(old: ServiceConnection) {
        val app: Context
        val conn: ServiceConnection
        synchronized(lock) {
            if (connection !== old) return
            app = context ?: return
            conn = newConnection()
            connection = conn
        }
        runCatching { app.unbindService(old) }
        setState(EngineState.Starting)
        bind(app, conn)
    }

    /** Engine events of one connection; events of an earlier connection are dropped. */
    private inner class Listener(
        private val conn: ServiceConnection,
    ) : IKodiEngineListener.Stub() {
        private fun current() = synchronized(lock) { connection === conn }

        override fun onState(
            state: Int,
            message: String?,
        ) {
            if (!current()) return
            setState(
                when (state) {
                    EngineRuntime.STATE_STARTING -> EngineState.Starting
                    EngineRuntime.STATE_READY -> EngineState.Ready
                    else -> EngineState.Failed(message ?: "Kodi failed to start")
                },
            )
        }

        override fun onNotification(json: String) {
            if (!current()) return
            val notification = KodiNotification.parse(json) ?: return
            notifications.tryEmit(notification)
            for (handler in notificationHandlers) {
                try {
                    handler(notification)
                } catch (e: RuntimeException) {
                    Log.e(TAG, "notification handler failed", e)
                }
            }
            if (notificationListeners.isNotEmpty()) {
                main.post {
                    notificationListeners.forEach {
                        it.onNotification(
                            notification,
                        )
                    }
                }
            }
        }

        override fun onLog(
            level: Int,
            message: String,
        ) {
            if (!current()) return
            val entry = KodiLogMessage.parse(level, message)
            logs.tryEmit(entry)
            if (logListeners.isNotEmpty()) main.post { logListeners.forEach { it.onLog(entry) } }
        }

        override fun onVideoRect(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            guiWidth: Int,
            guiHeight: Int,
        ) {
            if (!current()) return
            setVideoRect(VideoRect(left, top, right, bottom, guiWidth, guiHeight))
        }
    }

    private fun setState(newState: EngineState) {
        if (state.value == newState) return
        state.value = newState
        if (stateListeners.isNotEmpty()) main.post { stateListeners.forEach { it.onEngineState(newState) } }
    }

    private fun setVideoRect(rect: VideoRect) {
        if (videoRect.value == rect) return
        videoRect.value = rect
        if (videoRectListeners.isNotEmpty()) main.post { videoRectListeners.forEach { it.onVideoRect(rect) } }
    }

    // ---- Surfaces -----------------------------------------------------------------------------

    fun setSurface(
        layer: Int,
        surface: Surface?,
        width: Int,
        height: Int,
    ) {
        synchronized(lock) { surfaces[layer] = SurfaceState(surface, width, height) }
        // Surface callbacks must not return before Kodi stopped rendering to a removed Surface.
        runOnWorkerAndWait { engine?.setSurface(layer, surface, width, height) }
    }

    fun resizeSurface(
        layer: Int,
        width: Int,
        height: Int,
    ) {
        synchronized(lock) {
            val s = surfaces[layer]
            surfaces[layer] = SurfaceState(s.surface, width, height)
        }
        worker.post {
            try {
                engine?.resizeSurface(layer, width, height)
            } catch (_: RemoteException) {
            }
        }
    }

    private fun runOnWorkerAndWait(block: () -> Unit) {
        val run = {
            try {
                block()
            } catch (e: RemoteException) {
                Log.w(TAG, "engine call failed", e)
            }
        }
        if (Looper.myLooper() == worker.looper) {
            run()
            return
        }
        val done = CountDownLatch(1)
        worker.post {
            try {
                run()
            } finally {
                done.countDown()
            }
        }
        try {
            if (!done.await(
                    SURFACE_TIMEOUT_MS,
                    TimeUnit.MILLISECONDS,
                )
            ) {
                Log.w(TAG, "the engine did not release the Surface in time")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    // ---- JSON-RPC -------------------------------------------------------------------------------

    /**
     * Runs a JSON-RPC method and returns its result (Kodi answers "OK" for methods without one).
     *
     * Methods run one at a time in call order (the order matters for playback: open, seek, pause),
     * except for the library and file queries of [isConcurrent], which can take long (network
     * shares, large libraries) and run concurrently, so they don't hold up playback control.
     */
    suspend fun call(
        method: String,
        params: Any? = null,
    ): Any? =
        if (isConcurrent(method)) {
            concurrentRpc.withPermit { exchange(method, params) }
        } else {
            rpcMutex.withLock { exchange(method, params) }
        }

    /** Runs [block] in the ordered lane: no other ordered request runs before it has finished. */
    suspend fun <T> ordered(block: suspend (Rpc) -> T): T = rpcMutex.withLock { block(direct) }

    /** Sends a whole JSON-RPC request (or batch) and returns Kodi's response text, in call order. */
    suspend fun request(json: String): String = rpcMutex.withLock { transport(json) }

    /**
     * Starts [block] at once, in the caller's thread up to its first suspension: a block that
     * begins with an ordered request takes its place in the ordered lane before this returns.
     */
    fun <T> launch(block: suspend () -> T): KodiCall<T> =
        KodiCall(
            scope.async(start = CoroutineStart.UNDISPATCHED) {
                try {
                    block()
                } catch (e: KodiException) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw KodiException(e.message ?: e.toString(), e)
                }
            },
        )

    private val direct =
        object : Rpc {
            override suspend fun call(
                method: String,
                params: Any?,
            ): Any? = exchange(method, params)

            override suspend fun batch(calls: List<RpcCall>): List<Result<Any?>> = exchangeBatch(calls)
        }

    /** Runs several methods in one request, in the ordered lane; one result per call. */
    suspend fun batch(calls: List<RpcCall>): List<Result<Any?>> = rpcMutex.withLock { exchangeBatch(calls) }

    private suspend fun exchange(
        method: String,
        params: Any?,
    ): Any? {
        val text = transport(Json.write(requestOf(requestIds.incrementAndGet(), method, params)))
        val response =
            try {
                JSONObject(text)
            } catch (e: Exception) {
                throw KodiException("$method: unreadable response $text", e)
            }
        return resultOf(method, response).getOrThrow()
    }

    private suspend fun exchangeBatch(calls: List<RpcCall>): List<Result<Any?>> {
        if (calls.isEmpty()) return emptyList()
        val first = requestIds.getAndAdd(calls.size.toLong()) + 1
        val text = transport(Json.write(calls.mapIndexed { i, c -> requestOf(first + i, c.method, c.params) }))
        val responses =
            try {
                JSONArray(text)
            } catch (e: Exception) {
                throw KodiException("unreadable batch response $text", e)
            }
        val byId = HashMap<Long, JSONObject>()
        for (i in 0 until responses.length()) responses.optJSONObject(i)?.let { byId[it.optLong("id", -1)] = it }
        return calls.mapIndexed { i, c ->
            byId[first + i]?.let { resultOf(c.method, it) } ?: Result.failure(KodiException("${c.method}: no response"))
        }
    }

    private fun requestOf(
        id: Long,
        method: String,
        params: Any?,
    ): Map<String, Any?> =
        LinkedHashMap<String, Any?>().apply {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }

    private fun resultOf(
        method: String,
        response: JSONObject,
    ): Result<Any?> {
        val error = response.optJSONObject("error")
        if (error != null) {
            val data = error.opt("data").takeIf { it != JSONObject.NULL }
            return Result.failure(KodiRpcException(method, error.optInt("code"), error.optString("message"), data))
        }
        return Result.success(response.opt("result").takeIf { it != JSONObject.NULL })
    }

    private suspend fun transport(json: String): String {
        val current = awaitEngine()
        val app = appContext ?: throw KodiEngineException("call KodiLib.create() first")
        return withContext(Dispatchers.IO) {
            try {
                val request = packRpcPayload(json, app.cacheDir)
                request.fd.use {
                    current.call(request)?.readRpcText() ?: throw KodiEngineException("Kodi is not ready")
                }
            } catch (e: RemoteException) {
                throw ipcFailure(current, "JSON-RPC request", e)
            } catch (e: IOException) {
                throw KodiException("Could not transfer the JSON-RPC payload", e)
            }
        }
    }

    private fun ipcFailure(
        engine: IKodiEngine,
        operation: String,
        cause: RemoteException,
    ): KodiException =
        if (cause is DeadObjectException && !engine.asBinder().isBinderAlive) {
            KodiEngineException("the engine process died", cause)
        } else {
            KodiException("Kodi IPC failed: $operation", cause)
        }

    /** Waits until Kodi is ready; fails at once when the engine is stopped or failed. */
    suspend fun awaitEngine(): IKodiEngine {
        when (val s = state.first { it != EngineState.Starting }) {
            EngineState.Ready -> return engine ?: throw KodiEngineException("the engine process died")
            is EngineState.Failed -> throw KodiEngineException(s.message)
            else -> throw KodiEngineException("the engine is not running; call KodiLib.create() first")
        }
    }

    // ---- Files ------------------------------------------------------------------------------------

    /** Serves a descriptor (closed here) to Kodi; returns the URL Kodi reads it from. */
    suspend fun serveFile(
        pfd: ParcelFileDescriptor,
        name: String,
    ): String =
        pfd.use {
            val current = awaitEngine()
            withContext(Dispatchers.IO) {
                try {
                    current.serveFile(it, name) ?: throw KodiException("the engine cannot serve $name")
                } catch (e: RemoteException) {
                    throw ipcFailure(current, "serve file", e)
                }
            }
        }

    fun releaseFile(url: String) {
        worker.post {
            try {
                engine?.releaseFile(url)
            } catch (_: RemoteException) {
            }
        }
    }

    /** A directory both processes can use (the application's cache). */
    fun cacheDir(name: String): File {
        val dir = File(context?.cacheDir ?: throw KodiEngineException("call KodiLib.create() first"), name)
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    // ---- Logs and listeners -------------------------------------------------------------------

    fun setLogLevel(level: KodiLogLevel?) {
        logLevel = level?.value ?: -1
        val value = logLevel
        worker.post {
            try {
                engine?.setLogLevel(value)
            } catch (_: RemoteException) {
            }
        }
    }

    fun addNotificationHandler(handler: (KodiNotification) -> Unit) {
        notificationHandlers += handler
    }

    fun addNotificationListener(listener: KodiNotificationListener) {
        notificationListeners.addIfAbsent(listener)
    }

    fun removeNotificationListener(listener: KodiNotificationListener) {
        notificationListeners.remove(listener)
    }

    fun addLogListener(listener: KodiLogListener) {
        logListeners.addIfAbsent(listener)
    }

    fun removeLogListener(listener: KodiLogListener) {
        logListeners.remove(listener)
    }

    fun addStateListener(listener: EngineStateListener) {
        stateListeners.addIfAbsent(listener)
    }

    fun removeStateListener(listener: EngineStateListener) {
        stateListeners.remove(listener)
    }

    fun addVideoRectListener(listener: VideoRectListener) {
        videoRectListeners.addIfAbsent(listener)
    }

    fun removeVideoRectListener(listener: VideoRectListener) {
        videoRectListeners.remove(listener)
    }

    companion object {
        private const val TAG = "KodiLib"
        private const val SURFACE_TIMEOUT_MS = 5000L
        private const val QUIT_TIMEOUT_MS = 3000L

        /** Namespaces whose queries may take long and don't change playback: they run concurrently. */
        private val CONCURRENT_NAMESPACES =
            setOf("Files", "VideoLibrary", "AudioLibrary", "Addons", "PVR", "Textures", "Favourites", "Profiles")

        fun isConcurrent(method: String): Boolean = method.substringBefore('.') in CONCURRENT_NAMESPACES

        /** Whether this process is the engine's (":kodi"). */
        fun isEngineProcess(): Boolean = processName().endsWith(":kodi")

        private fun processName(): String =
            if (Build.VERSION.SDK_INT >= 28) {
                Application.getProcessName()
            } else {
                runCatching {
                    File(
                        "/proc/self/cmdline",
                    ).readBytes().takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8).trim()
                }.getOrDefault("")
            }
    }
}
