package app.gyrolet.kodilib.internal

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.util.Log
import android.view.Display
import android.view.Surface
import org.json.JSONArray
import org.json.JSONObject
import org.xbmc.kodi.EngineBridge
import org.xbmc.kodi.Main
import org.xbmc.kodi.SurfaceHolderAdapter
import org.xbmc.kodi.XBMCMainView
import org.xbmc.kodi.XBMCVideoView
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Kodi instance of this (":kodi") process.
 *
 * Kodi starts headless: its GUI layer renders into an off-screen placeholder until the client
 * attaches a Surface. Surfaces and lifecycle changes run on one engine thread; JSON-RPC requests
 * run on the Binder thread that delivers them (Kodi's JSON-RPC handler is thread-safe).
 */
internal class EngineRuntime private constructor(
    private val context: Context,
) : XBMCVideoView.Listener {
    private enum class State { IDLE, STARTING, READY, FAILED }

    private val handler = Handler(HandlerThread("KodiEngine").apply { start() }.looper)
    private val main = Handler(Looper.getMainLooper())
    private val fdServer = FdStreamServer()
    private val mainView = XBMCMainView()
    private val dataDir = File(context.filesDir, "kodilib")
    private val logTail =
        LogTail(File(dataDir, ".kodi/temp/kodi.log")) { level, entry -> listener?.onLogSafely(level, entry) }

    @Volatile
    private var state = State.IDLE

    @Volatile
    private var listener: IKodiEngineListener? = null
    private var listenerDeath: IBinder.DeathRecipient? = null
    private var config = EngineConfig.parse(null)
    private var failure: String? = null
    private var host: Main? = null
    private var placeholder: ImageReader? = null

    @Volatile
    private var guiSurface: SurfaceHolderAdapter? = null
    private var videoSurface: SurfaceHolderAdapter? = null
    private var guiApplied = false
    private var videoApplied = false
    private var videoRect = IntArray(4)

    // ---- Client API (Binder threads) -------------------------------------------------------

    fun start(
        configJson: String?,
        client: IKodiEngineListener,
    ): Int {
        setListener(client)
        handler.post {
            when (state) {
                State.IDLE -> {
                    config =
                        try {
                            EngineConfig.parse(configJson)
                        } catch (e: Exception) {
                            fail("invalid KodiConfig: ${e.message}")
                            return@post
                        }
                    state = State.STARTING
                    client.onStateSafely(STATE_STARTING, null)
                    Thread(::startup, "KodiEngineStart").start()
                }
                State.STARTING -> client.onStateSafely(STATE_STARTING, null)
                State.READY -> {
                    client.onStateSafely(STATE_READY, null)
                    publishVideoRect()
                }
                State.FAILED -> client.onStateSafely(STATE_FAILED, failure)
            }
        }
        return PROTOCOL_VERSION
    }

    fun call(request: String): String? {
        if (state != State.READY) return null
        return try {
            EngineBridge.jsonRpc(request)
        } catch (t: Throwable) {
            Log.e(TAG, "JSON-RPC request failed", t)
            null
        }
    }

    /** Blocks until Kodi no longer uses the previous Surface of the layer (bounded). */
    fun setSurface(
        layer: Int,
        surface: Surface?,
        width: Int,
        height: Int,
    ) {
        var w = width
        var h = height
        // Before Kodi starts, the size is read when Kodi gets the Surface.
        if (surface != null && (w <= 0 || h <= 0) && KodiNative.isLoaded) {
            val size = KodiNative.nativeSurfaceSize(surface)
            w = (size ushr 32).toInt()
            h = size.toInt()
        }
        val holder =
            if (surface != null &&
                surface.isValid
            ) {
                SurfaceHolderAdapter(surface, maxOf(w, 0), maxOf(h, 0))
            } else {
                null
            }
        Log.i(
            TAG,
            "${if (layer == LAYER_VIDEO) "video" else "GUI"} layer: ${if (holder != null) "${w}x$h" else "none"}",
        )
        runAndWait {
            if (layer == LAYER_VIDEO) {
                videoSurface = holder
                if (state == State.READY) applyVideoSurface()
            } else {
                guiSurface = holder
                if (state == State.READY) applyGuiSurface()
            }
        }
    }

    fun resizeSurface(
        layer: Int,
        width: Int,
        height: Int,
    ) {
        if (width <= 0 || height <= 0) return
        handler.post {
            if (layer == LAYER_VIDEO) {
                val video = videoSurface ?: return@post
                video.setSize(width, height)
                if (videoApplied) XBMCVideoView.resizeHostSurface(width, height)
            } else {
                val gui = guiSurface ?: return@post
                if (guiApplied) {
                    mainView.resize(width, height)
                    host?.setDisplaySize(width, height)
                } else {
                    gui.setSize(width, height)
                }
            }
        }
    }

    fun serveFile(
        fd: ParcelFileDescriptor,
        name: String?,
    ): String? =
        try {
            fdServer.register(fd, name)
        } catch (e: IOException) {
            Log.e(TAG, "cannot serve a descriptor ($name)", e)
            runCatching { fd.close() }
            null
        }

    fun releaseFile(url: String?) = fdServer.release(url)

    fun setLogLevel(level: Int) = logTail.setLevel(level)

    /**
     * Stops playback and ends this process: libkodi.so cannot be restarted in a process that ran it.
     * Kodi keeps no state the client needs, so it is not asked to save any.
     */
    fun quit() {
        handler.post {
            Log.i(TAG, "quit requested")
            if (state == State.READY) stopPlayback()
            Log.i(TAG, "ending the Kodi process")
            Process.killProcess(Process.myPid())
        }
    }

    // ---- XBMCVideoView.Listener -----------------------------------------------------------------

    override fun onVideoViewActive(active: Boolean) {
        Log.d(TAG, "video layer ${if (active) "in use" else "released"}")
        if (!active) {
            videoRect = IntArray(4)
            publishVideoRect()
        }
    }

    /** Kodi moves its video view to the picture's rectangle (MediaCodec fills its whole Surface). */
    override fun onVideoRect(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) {
        videoRect = intArrayOf(left, top, right, bottom)
        publishVideoRect()
    }

    private fun publishVideoRect() {
        val gui = host?.displayRect ?: return
        val r = videoRect
        listener?.let {
            try {
                it.onVideoRect(r[0], r[1], r[2], r[3], gui.width(), gui.height())
            } catch (_: RemoteException) {
            }
        }
    }

    // ---- Startup (KodiEngineStart thread) ---------------------------------------------------

    private fun startup() {
        val begin = SystemClock.elapsedRealtime()
        try {
            AssetInstaller.install(context)

            if (!dataDir.isDirectory && !dataDir.mkdirs()) throw IllegalStateException("cannot create $dataDir")
            // Read by Kodi's SetupEnv(): $HOME, which holds .kodi/ (userdata, add-ons, databases).
            System.setProperty("xbmc.data", dataDir.absolutePath)
            setenv("KODI_ENGINE_MODE", "1")
            EngineSettings.write(File(dataDir, ".kodi/userdata"), EngineSettings.effectiveSettings(config), config)

            KodiNative.load()
            KodiNative.setFinishListener(::onKodiFinishRequested)
            EngineBridge.setNotificationListener { json -> listener?.onNotificationSafely(json) }
            XBMCVideoView.setListener(this)

            // Kodi's GUI resolution follows the Surface it starts with. Start with an off-screen
            // placeholder the size of the client's Surface (else of the display, in landscape), and
            // move to the client's Surface once Kodi is ready.
            val size = initialGuiSize()
            val reader = ImageReader.newInstance(size.x, size.y, PixelFormat.RGBA_8888, 3)
            reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, handler)
            placeholder = reader
            val placeholderHolder = SurfaceHolderAdapter(reader.surface, size.x, size.y)

            runOnMainAndWait {
                val main = Main(context)
                host = main
                main.setDisplaySize(size.x, size.y)
                val started =
                    KodiNative.nativeCreate(
                        main,
                        context.assets,
                        context.filesDir.absolutePath,
                        context.getExternalFilesDir(null)?.absolutePath ?: "",
                        context.obbDir?.absolutePath ?: "",
                        Build.VERSION.SDK_INT,
                    )
                if (!started) throw IllegalStateException("libkodi.so did not start")
                main.setFrameCallbacks(true)
                KodiNative.nativeLifecycle(KodiNative.EVENT_START, 0)
                KodiNative.nativeLifecycle(KodiNative.EVENT_RESUME, 0)
                KodiNative.nativeLifecycle(KodiNative.EVENT_FOCUS, 1)
            }
            // Kodi's main thread waits for this before it initializes.
            mainView.setSurface(placeholderHolder)

            waitUntilReady(begin)
            Log.i(TAG, "Kodi ready in ${SystemClock.elapsedRealtime() - begin} ms")
            handler.post(::onReady)
        } catch (t: Throwable) {
            Log.e(TAG, "Kodi failed to start", t)
            handler.post { fail(t.message ?: t.javaClass.simpleName) }
        }
    }

    private fun waitUntilReady(begin: Long) {
        // Kodi registers its JSON-RPC methods in name order while it starts; JSONRPC.Ping answers
        // long before Settings.* and XBMC.* exist.
        val probes =
            listOf(
                """{"jsonrpc":"2.0","id":0,"method":"JSONRPC.Ping"}""",
                """{"jsonrpc":"2.0","id":0,"method":"Settings.GetSettingValue","params":{"setting":"videoplayer.usemediacodec"}}""",
                """{"jsonrpc":"2.0","id":0,"method":"XBMC.GetInfoBooleans","params":{"booleans":["Player.HasMedia"]}}""",
            )
        while (SystemClock.elapsedRealtime() - begin < STARTUP_TIMEOUT_MS) {
            if (host?.isGuiCreated == true &&
                probes.all { EngineBridge.jsonRpc(it)?.contains("\"result\"") == true }
            ) {
                return
            }
            Thread.sleep(200)
        }
        throw IllegalStateException("Kodi did not become ready")
    }

    /** Engine thread. */
    private fun onReady() {
        state = State.READY
        // guisettings.xml had them already; Kodi validates and applies the client's here as well.
        for ((id, value) in config.settings) {
            if (id !in EngineSettings.required) setSetting(id, value)
        }
        applyGuiSurface()
        applyVideoSurface()
        listener?.onStateSafely(STATE_READY, null)
    }

    private fun fail(message: String) {
        state = State.FAILED
        failure = message
        listener?.onStateSafely(STATE_FAILED, message)
    }

    // ---- Surfaces (engine thread) -------------------------------------------------------------

    private fun applyGuiSurface() {
        val gui = guiSurface
        if (gui != null) {
            resolveSize(gui)
            mainView.setSurface(gui)
            host?.setDisplaySize(gui.width, gui.height)
            guiApplied = true
            placeholder?.close()
            placeholder = null
        } else if (guiApplied) {
            // Kodi keeps playing (audio, subtitle state) without a GUI layer.
            mainView.clearSurface()
            guiApplied = false
        }
    }

    private fun applyVideoSurface() {
        videoSurface?.let(::resolveSize)
        XBMCVideoView.setHostSurface(videoSurface)
        videoApplied = videoSurface != null
        // Kodi picks MediaCodec (Surface) only when it can get a video surface.
        setSetting("videoplayer.usemediacodecsurface", videoApplied)
    }

    /** A Surface given before Kodi started has no size yet; Kodi is running when it is applied. */
    private fun resolveSize(holder: SurfaceHolderAdapter) {
        if (holder.width > 0 && holder.height > 0) return
        val size = KodiNative.nativeSurfaceSize(holder.surface)
        holder.setSize((size ushr 32).toInt(), size.toInt())
    }

    // ---- Kodi -------------------------------------------------------------------------------

    private fun setSetting(
        id: String,
        value: Any,
    ) {
        val params = JSONObject().put("setting", id).put("value", if (value is List<*>) JSONArray(value) else value)
        val response = rpc("Settings.SetSettingValue", params)
        if (response?.has("result") != true) Log.w(TAG, "cannot set Kodi setting $id=$value: ${response?.opt("error")}")
    }

    private fun stopPlayback() {
        val players = rpc("Player.GetActivePlayers", null)?.optJSONArray("result") ?: return
        for (i in 0 until players.length()) {
            val id = players.optJSONObject(i)?.optInt("playerid", -1) ?: -1
            if (id >= 0) rpc("Player.Stop", JSONObject().put("playerid", id))
        }
    }

    private fun rpc(
        method: String,
        params: JSONObject?,
    ): JSONObject? {
        val request = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", method)
        if (params != null) request.put("params", params)
        val response = call(Json.write(request)) ?: return null
        return runCatching { JSONObject(response) }.getOrNull()
    }

    // ---- Lifecycle helpers ------------------------------------------------------------------

    private fun setListener(client: IKodiEngineListener) {
        val old = listener
        listenerDeath?.let { old?.asBinder()?.unlinkToDeath(it, 0) }
        listener = client
        listenerDeath = null
        val death =
            IBinder.DeathRecipient {
                // The host application died: nobody can control playback any more.
                Log.w(TAG, "client died, stopping Kodi")
                quit()
            }
        try {
            client.asBinder().linkToDeath(death, 0)
            listenerDeath = death
        } catch (_: RemoteException) {
            quit()
        }
    }

    /** Kodi wants to quit (it called ANativeActivity_finish). */
    private fun onKodiFinishRequested() {
        Log.i(TAG, "Kodi asked to finish")
        main.post {
            host?.setFrameCallbacks(false)
            KodiNative.nativeLifecycle(KodiNative.EVENT_FOCUS, 0)
            KodiNative.nativeLifecycle(KodiNative.EVENT_PAUSE, 0)
            KodiNative.nativeLifecycle(KodiNative.EVENT_STOP, 0)
            // Kodi exits the process once its event loop sees this.
            KodiNative.nativeLifecycle(KodiNative.EVENT_DESTROY, 0)
        }
    }

    private fun runAndWait(block: () -> Unit) {
        if (Looper.myLooper() == handler.looper) {
            block()
            return
        }
        val done = CountDownLatch(1)
        handler.post {
            try {
                block()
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
                Log.w(TAG, "engine thread busy; continuing without waiting")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun runOnMainAndWait(block: () -> Unit) {
        val done = CountDownLatch(1)
        var error: Throwable? = null
        main.post {
            try {
                block()
            } catch (t: Throwable) {
                error = t
            } finally {
                done.countDown()
            }
        }
        done.await()
        error?.let { throw it }
    }

    private fun initialGuiSize(): Point {
        val client = guiSurface
        if (client != null && client.width > 0 && client.height > 0) return Point(client.width, client.height)
        val size = Point(1920, 1080)
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        val mode = display?.mode ?: return size
        val w = mode.physicalWidth
        val h = mode.physicalHeight
        if (w > 0 && h > 0) size.set(maxOf(w, h), minOf(w, h))
        return size
    }

    private fun setenv(
        name: String,
        value: String,
    ) {
        try {
            Os.setenv(name, value, true)
        } catch (e: ErrnoException) {
            Log.w(TAG, "setenv $name", e)
        }
    }

    private fun IKodiEngineListener.onStateSafely(
        state: Int,
        message: String?,
    ) = runCatching { onState(state, message) }

    private fun IKodiEngineListener.onNotificationSafely(json: String) = runCatching { onNotification(json) }

    private fun IKodiEngineListener.onLogSafely(
        level: Int,
        entry: String,
    ) = runCatching { onLog(level, entry) }

    companion object {
        const val PROTOCOL_VERSION = 1
        const val LAYER_GUI = 0
        const val LAYER_VIDEO = 1
        const val STATE_STARTING = 1
        const val STATE_READY = 2
        const val STATE_FAILED = 3

        private const val TAG = "KodiLib"
        private const val STARTUP_TIMEOUT_MS = 180_000L
        private const val SURFACE_TIMEOUT_MS = 4000L

        @Volatile
        private var instance: EngineRuntime? = null

        fun get(context: Context): EngineRuntime =
            instance ?: synchronized(this) {
                instance ?: EngineRuntime(context.applicationContext).also { instance = it }
            }
    }
}
