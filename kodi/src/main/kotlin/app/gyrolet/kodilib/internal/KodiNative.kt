package app.gyrolet.kodilib.internal

import android.content.res.AssetManager
import android.view.Surface

/** JNI bridge to libkodiengine.so, which starts libkodi.so without an Activity. */
internal object KodiNative {
    const val EVENT_START = 1
    const val EVENT_RESUME = 2
    const val EVENT_PAUSE = 3
    const val EVENT_STOP = 4
    const val EVENT_DESTROY = 5
    const val EVENT_FOCUS = 6

    @Volatile
    private var finishListener: (() -> Unit)? = null

    /** Whether the natives below can be called. */
    @Volatile
    var isLoaded: Boolean = false
        private set

    fun load() {
        // libkodi.so first: its JNI_OnLoad registers natives on org.xbmc.kodi classes, which only
        // resolve through the class loader of the caller of System.loadLibrary().
        System.loadLibrary("kodi")
        System.loadLibrary("kodiengine")
        isLoaded = true
    }

    fun setFinishListener(listener: (() -> Unit)?) {
        finishListener = listener
    }

    /** Called by libkodiengine.so when Kodi asks to finish its (virtual) activity. */
    @JvmStatic
    fun onFinishRequested() {
        finishListener?.invoke()
    }

    /** Main thread only. */
    @JvmStatic
    external fun nativeCreate(
        host: Any,
        assets: AssetManager,
        internalPath: String,
        externalPath: String,
        obbPath: String,
        sdkVersion: Int,
    ): Boolean

    @JvmStatic
    external fun nativeLifecycle(
        event: Int,
        arg: Int,
    )

    /** Default buffer size of [surface] as (width shl 32 or height), or 0. */
    @JvmStatic
    external fun nativeSurfaceSize(surface: Surface): Long
}
