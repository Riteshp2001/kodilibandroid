package app.gyrolet.kodilib

/**
 * Where Kodi places the video layer ([KodiLib.attachVideoSurface]), in pixels of the GUI layer's
 * Surface ([guiWidth] x [guiHeight]). MediaCodec scales the video to the whole video Surface, so the
 * application moves and sizes that Surface to this rectangle (KodiVideoView does). Empty while Kodi
 * does not use the video layer.
 */
public data class VideoRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val guiWidth: Int,
    val guiHeight: Int,
) {
    val isEmpty: Boolean get() = right <= left || bottom <= top

    public companion object {
        @JvmField
        public val EMPTY: VideoRect = VideoRect(0, 0, 0, 0, 0, 0)
    }
}
