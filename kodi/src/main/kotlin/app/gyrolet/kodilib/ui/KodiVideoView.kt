package app.gyrolet.kodilib.ui

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.util.AttributeSet
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import app.gyrolet.kodilib.KodiLib
import app.gyrolet.kodilib.VideoRect
import app.gyrolet.kodilib.VideoRectListener

/**
 * A view Kodi plays in: the video layer (a SurfaceView MediaCodec decodes to, placed where Kodi
 * puts the picture) below the GUI layer (a translucent SurfaceView for subtitles, and the video
 * when Kodi renders it with GL). Both stay behind the window, so the application's controls can
 * go on top of this view.
 *
 * The view hands its Surfaces to [KodiLib]; one KodiVideoView at a time.
 */
public class KodiVideoView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0,
    ) : FrameLayout(context, attrs, defStyleAttr) {
        /** The video layer. */
        public val videoSurfaceView: SurfaceView = SurfaceView(context)

        /** The GUI layer. */
        public val guiSurfaceView: SurfaceView =
            SurfaceView(context).apply {
                setZOrderMediaOverlay(true)
                holder.setFormat(PixelFormat.TRANSLUCENT)
            }

        private var rect = VideoRect.EMPTY
        private var videoLayerAttached = false
        private val rectListener =
            VideoRectListener {
                if (it != rect) {
                    rect = it
                    requestLayout()
                }
            }

        /**
         * Whether MediaCodec renders the video on the video layer (HDR, Dolby Vision, lowest
         * power), the default. Off, Kodi renders it in its GL layer, where Kodi's picture
         * settings, deinterlacing and scaling methods apply; Kodi switches at the next file.
         */
        public var directVideo: Boolean = true
            set(value) {
                if (field == value) return
                field = value
                val holder = videoSurfaceView.holder
                val surface = holder.surface
                if (value && surface != null && surface.isValid) {
                    val frame = holder.surfaceFrame
                    attachVideo(surface, frame.width(), frame.height())
                } else if (!value && videoLayerAttached) {
                    videoLayerAttached = false
                    KodiLib.detachVideoSurface()
                }
            }

        init {
            setBackgroundColor(Color.BLACK)
            addView(videoSurfaceView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(guiSurfaceView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            guiSurfaceView.holder.addCallback(
                object : SurfaceHolder.Callback {
                    private var attached: Any? = null

                    override fun surfaceCreated(holder: SurfaceHolder) = Unit

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int,
                    ) {
                        if (attached !== holder.surface) {
                            attached = holder.surface
                            KodiLib.attachSurface(holder.surface, width, height)
                        } else {
                            KodiLib.setSurfaceSize(width, height)
                        }
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        attached = null
                        KodiLib.detachSurface()
                    }
                },
            )
            videoSurfaceView.holder.addCallback(
                object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = Unit

                    override fun surfaceChanged(
                        holder: SurfaceHolder,
                        format: Int,
                        width: Int,
                        height: Int,
                    ) {
                        if (!directVideo) return
                        if (!videoLayerAttached) {
                            attachVideo(
                                holder.surface,
                                width,
                                height,
                            )
                        } else {
                            KodiLib.setVideoSurfaceSize(width, height)
                        }
                    }

                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        if (!videoLayerAttached) return
                        videoLayerAttached = false
                        KodiLib.detachVideoSurface()
                    }
                },
            )
        }

        private fun attachVideo(
            surface: android.view.Surface,
            width: Int,
            height: Int,
        ) {
            videoLayerAttached = true
            KodiLib.attachVideoSurface(surface, width, height)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            rect = KodiLib.videoRect.value
            KodiLib.addVideoRectListener(rectListener)
        }

        override fun onDetachedFromWindow() {
            KodiLib.removeVideoRectListener(rectListener)
            super.onDetachedFromWindow()
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val (l, t, r, b) = videoBounds(measuredWidth, measuredHeight)
            videoSurfaceView.measure(
                MeasureSpec.makeMeasureSpec(r - l, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(
                    b - t,
                    MeasureSpec.EXACTLY,
                ),
            )
        }

        override fun onLayout(
            changed: Boolean,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
        ) {
            val w = right - left
            val h = bottom - top
            guiSurfaceView.layout(0, 0, w, h)
            val (l, t, r, b) = videoBounds(w, h)
            videoSurfaceView.layout(l, t, r, b)
        }

        /** The video layer: the picture's rectangle scaled from GUI pixels to this view, or all of it. */
        private fun videoBounds(
            width: Int,
            height: Int,
        ): IntArray {
            val r = rect
            if (r.isEmpty ||
                r.guiWidth <= 0 ||
                r.guiHeight <= 0 ||
                width <= 0 ||
                height <= 0
            ) {
                return intArrayOf(0, 0, width, height)
            }
            val sx = width.toDouble() / r.guiWidth
            val sy = height.toDouble() / r.guiHeight
            val l = (r.left * sx).toInt().coerceIn(0, width - 1)
            val t = (r.top * sy).toInt().coerceIn(0, height - 1)
            val rr = (r.right * sx).toInt().coerceIn(l + 1, width)
            val b = (r.bottom * sy).toInt().coerceIn(t + 1, height)
            return intArrayOf(l, t, rr, b)
        }
    }
