package app.gyrolet.kodilib.internal;

import android.os.ParcelFileDescriptor;

/** JSON-RPC text is inline for small payloads, or UTF-8 in a read-only descriptor. */
parcelable RpcPayload {
    @nullable String text;
    @nullable ParcelFileDescriptor fd;
}
