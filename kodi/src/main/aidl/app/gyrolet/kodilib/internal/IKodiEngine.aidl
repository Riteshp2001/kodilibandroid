package app.gyrolet.kodilib.internal;

import android.os.ParcelFileDescriptor;
import android.view.Surface;
import app.gyrolet.kodilib.internal.IKodiEngineListener;
import app.gyrolet.kodilib.internal.RpcPayload;

/** The Kodi engine in the host application's :kodi process. Applications use KodiLib. */
interface IKodiEngine {
    /**
     * Sets the client's listener (replacing an earlier one) and starts Kodi unless it runs.
     * config is KodiConfig as JSON; it takes effect when Kodi starts. Returns the protocol version.
     */
    int start(String config, IKodiEngineListener listener);

    /** Runs a JSON-RPC request (or batch) in Kodi; returns the response, or null before Kodi is ready. */
    @nullable RpcPayload call(in RpcPayload request);

    /**
     * Sets (or with a null surface removes) the Surface of a layer, 0 GUI or 1 video. Returns once
     * Kodi no longer renders to the previous Surface.
     */
    void setSurface(int layer, in Surface surface, int width, int height);

    oneway void resizeSurface(int layer, int width, int height);

    /** Serves a descriptor of the client to Kodi over loopback HTTP; returns its URL, or null. */
    String serveFile(in ParcelFileDescriptor fd, String name);

    oneway void releaseFile(String url);

    /** Forwards Kodi's log messages of this level (KodiLogLevel) and above; -1 stops. */
    oneway void setLogLevel(int level);

    /** Stops playback and ends the engine process. */
    oneway void quit();
}
