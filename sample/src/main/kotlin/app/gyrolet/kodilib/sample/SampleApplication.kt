package app.gyrolet.kodilib.sample

import android.app.Application
import app.gyrolet.kodilib.KodiConfig
import app.gyrolet.kodilib.KodiLib
import app.gyrolet.kodilib.kodiConfig

class SampleApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // Android runs this class in Kodi's ":kodi" process too; the engine sets itself up there.
        if (KodiLib.isEngineProcess()) return
    }

    companion object {
        val CONFIG: KodiConfig =
            kodiConfig {
                // Bigger read cache for network streams (bytes).
                advancedSettings("<cache><memorysize>104857600</memorysize></cache>")
            }
    }
}
