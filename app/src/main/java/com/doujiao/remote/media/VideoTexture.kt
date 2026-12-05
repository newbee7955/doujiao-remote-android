package com.doujiao.remote.media

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import org.webrtc.EglBase
import org.webrtc.EglRenderer
import org.webrtc.GlRectDrawer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink

/** The decoder draws into a video-sized buffer. Gesture updates move the composited view. */
internal class VideoTexture(context: Context) : TextureView(context), VideoSink, TextureView.SurfaceTextureListener {
    private val egl = EglRenderer("Desktop")
    private val fitMatrix = Matrix()
    private var fitWidth = -1
    private var fitHeight = -1
    private var fittedVideoWidth = -1f
    private var fittedVideoHeight = -1f
    private var active = false
    private var notifySize: ((Int, Int) -> Unit)? = null
    private var videoWidth = 0
    private var videoHeight = 0
    // Accessed only on the video sink thread.
    private var lastWidth = 0
    private var lastHeight = 0

    var viewport: Viewport? = null
        set(value) {
            field = value
            applyTransform()
        }

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun initialize(shared: EglBase.Context, onSize: (Int, Int) -> Unit) {
        egl.init(shared, EglBase.CONFIG_PLAIN, GlRectDrawer())
        active = true
        notifySize = onSize
        surfaceTexture?.let { onSurfaceTextureAvailable(it, width, height) }
    }

    override fun onFrame(frame: VideoFrame) {
        val w = frame.rotatedWidth
        val h = frame.rotatedHeight
        if (lastWidth != w || lastHeight != h) {
            lastWidth = w
            lastHeight = h
            post {
                if (active && w > 0 && h > 0) {
                    videoWidth = w
                    videoHeight = h
                    surfaceTexture?.setDefaultBufferSize(w, h)
                    notifySize?.invoke(w, h)
                }
            }
        }
        egl.onFrame(frame)
    }

    fun afterDraw(callback: () -> Unit) = egl.addFrameListener({ callback() }, 0f)

    private fun applyTransform() {
        val v = viewport ?: return
        if (width <= 0 || height <= 0 || v.renderedWidth <= 0 || v.renderedHeight <= 0) return
        if (fitWidth != width || fitHeight != height ||
            fittedVideoWidth != v.baseWidth || fittedVideoHeight != v.baseHeight) {
            fitWidth = width
            fitHeight = height
            fittedVideoWidth = v.baseWidth
            fittedVideoHeight = v.baseHeight
            fitMatrix.setScale(v.baseWidth / width, v.baseHeight / height)
            fitMatrix.postTranslate((width - v.baseWidth) / 2, (height - v.baseHeight) / 2)
            setTransform(fitMatrix)
        }
        scaleX = v.zoom
        scaleY = v.zoom
        translationX = v.dx
        translationY = v.dy
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyTransform()
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        if (!active) return
        onSurfaceTextureSizeChanged(texture, width, height)
        egl.createEglSurface(texture)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        if (videoWidth > 0 && videoHeight > 0) texture.setDefaultBufferSize(videoWidth, videoHeight)
        applyTransform()
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        if (!active) return true
        egl.releaseEglSurface { texture.release() }
        return false
    }

    // Never unhide a retired texture. A fresh authorized interval creates a fresh EGL surface.
    fun retireFrame() { alpha = 0f }

    fun release() {
        active = false
        notifySize = null
        egl.release()
    }
}
