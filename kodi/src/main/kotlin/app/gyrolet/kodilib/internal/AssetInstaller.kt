package app.gyrolet.kodilib.internal

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import org.xbmc.kodi.KodiHost
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Extracts Kodi's assets archive to `<cacheDir>/apk/assets`, where libkodi.so expects them
 * (KODI_HOME; Kodi also derives PYTHONHOME from it).
 */
internal object AssetInstaller {
    private const val TAG = "KodiLib"
    private const val STAMP = ".kodilib-assets"

    fun root(context: Context): File = File(context.cacheDir, "apk")

    /** Returns false when the assets were already in place. */
    fun install(context: Context): Boolean {
        val root = root(context)
        val stamp = File(root, STAMP)
        val key = stampKey(context)
        if (stamp.readTextOrNull() == key && File(root, "assets/system").isDirectory) return false

        val start = SystemClock.elapsedRealtime()
        Log.i(TAG, "extracting Kodi's assets to $root")
        root.deleteRecursively()
        if (!root.mkdirs()) throw IOException("cannot create $root")
        val rootPath = root.canonicalPath + File.separator
        val buffer = ByteArray(1 shl 16)
        var count = 0
        ZipInputStream(BufferedInputStream(context.assets.open(KodiHost.ASSETS_ZIP), 1 shl 16)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val out = File(root, entry.name)
                if (!out.canonicalPath.startsWith(rootPath)) throw IOException("unexpected archive entry ${entry.name}")
                if (entry.isDirectory) {
                    out.mkdirs()
                    continue
                }
                val parent = out.parentFile
                if (parent != null &&
                    !parent.isDirectory &&
                    !parent.mkdirs()
                ) {
                    throw IOException("cannot create $parent")
                }
                out.outputStream().use { os ->
                    while (true) {
                        val n = zip.read(buffer)
                        if (n <= 0) break
                        os.write(buffer, 0, n)
                    }
                }
                count++
            }
        }
        stamp.writeText(key)
        Log.i(TAG, "extracted $count files in ${SystemClock.elapsedRealtime() - start} ms")
        return true
    }

    /**
     * The archive's checksum: an app update that keeps Kodi's assets does not extract them again
     * (about 4000 files). The archive is reproducible, so it only changes with its contents.
     */
    private fun stampKey(context: Context): String {
        val checksum = KodiHost.assetChecksum(context)
        if (checksum.isNotEmpty()) return checksum
        val updated =
            try {
                context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            } catch (_: PackageManager.NameNotFoundException) {
                0L
            }
        return "updated:$updated"
    }

    private fun File.readTextOrNull(): String? = if (isFile) runCatching { readText() }.getOrNull() else null
}
