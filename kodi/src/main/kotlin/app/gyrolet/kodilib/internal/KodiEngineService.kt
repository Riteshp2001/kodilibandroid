package app.gyrolet.kodilib.internal

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import java.io.IOException

/** Hosts the Kodi engine in the ":kodi" process; applications connect through KodiLib. */
internal class KodiEngineService : Service() {
    private lateinit var runtime: EngineRuntime

    private val binder =
        object : IKodiEngine.Stub() {
            override fun start(
                config: String?,
                listener: IKodiEngineListener,
            ): Int = runtime.start(config, listener)

            override fun call(request: RpcPayload): RpcPayload? =
                try {
                    runtime.call(request.readRpcText())?.let { packRpcPayload(it, cacheDir) }
                } catch (e: IOException) {
                    Log.e("KodiLib", "Could not transfer the JSON-RPC payload", e)
                    throw IllegalStateException("Could not transfer the JSON-RPC payload", e)
                }

            override fun setSurface(
                layer: Int,
                surface: Surface?,
                width: Int,
                height: Int,
            ) = runtime.setSurface(layer, surface, width, height)

            override fun resizeSurface(
                layer: Int,
                width: Int,
                height: Int,
            ) = runtime.resizeSurface(layer, width, height)

            override fun serveFile(
                fd: ParcelFileDescriptor,
                name: String?,
            ): String? = runtime.serveFile(fd, name)

            override fun releaseFile(url: String?) = runtime.releaseFile(url)

            override fun setLogLevel(level: Int) = runtime.setLogLevel(level)

            override fun quit() = runtime.quit()
        }

    override fun onCreate() {
        super.onCreate()
        runtime = EngineRuntime.get(this)
    }

    override fun onBind(intent: Intent): IBinder = binder

    /** The last client unbound: no one can control playback any more. */
    override fun onDestroy() {
        runtime.quit()
        super.onDestroy()
    }
}
