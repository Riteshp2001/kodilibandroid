package app.gyrolet.kodilib.internal;

/** Engine events for the client, delivered in order. */
oneway interface IKodiEngineListener {
    /** 1 starting, 2 ready, 3 failed (message says why). */
    void onState(int state, String message);

    /** A Kodi notification: the JSON of a JSON-RPC notification. */
    void onNotification(String json);

    void onLog(int level, String message);

    /**
     * Where Kodi places the video layer, in pixels of the GUI layer (guiWidth x guiHeight); an
     * empty rectangle when Kodi does not use the video layer.
     */
    void onVideoRect(int left, int top, int right, int bottom, int guiWidth, int guiHeight);
}
