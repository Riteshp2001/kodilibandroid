package app.gyrolet.kodilib.internal

import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.io.IOException

private const val INLINE_LIMIT = 16_384 // At most 32 KiB of UTF-16 in the shared Binder buffer.

internal fun packRpcPayload(
    text: String,
    cacheDir: File,
): RpcPayload =
    RpcPayload().apply {
        if (text.length <= INLINE_LIMIT) {
            this.text = text
        } else {
            val file = File.createTempFile("kodilib-rpc-", ".tmp", cacheDir)
            try {
                file.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
                fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            } finally {
                // Binder transfers the open descriptor, not the name. No file is needed after this.
                if (!file.delete()) Log.w("KodiLib", "Could not remove a temporary JSON-RPC file")
            }
        }
    }

internal fun RpcPayload.readRpcText(): String =
    fd?.let { ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader(Charsets.UTF_8).use { it.readText() } }
        ?: text
        ?: throw IOException("Missing JSON-RPC payload")
