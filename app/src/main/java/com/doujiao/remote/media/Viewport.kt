package com.doujiao.remote.media

import kotlin.math.max
import kotlin.math.min

/** Physical pixels relative to the video canvas (without controls, insets or IME). */
data class Viewport(
    val width: Int, val height: Int, val baseWidth: Float, val baseHeight: Float,
    val zoom: Float = 1f, val dx: Float = 0f, val dy: Float = 0f
) {
    val renderedWidth get() = baseWidth * zoom
    val renderedHeight get() = baseHeight * zoom
    val left get() = (width - renderedWidth) / 2 + dx
    val top get() = (height - renderedHeight) / 2 + dy

    fun visible(point: Pair<Float, Float>): Pair<Float, Float> {
        if (renderedWidth <= 0f || renderedHeight <= 0f) return point
        fun axis(value: Float, offset: Float, extent: Float, limit: Int): Float {
            val low = (-offset / extent).coerceIn(0f, 1f)
            val high = ((limit - offset) / extent).coerceIn(low, 1f)
            return value.coerceIn(low, high)
        }
        return axis(point.first, left, renderedWidth, width) to
            axis(point.second, top, renderedHeight, height)
    }

    fun toRemote(x: Float, y: Float): Pair<Float, Float>? {
        if (renderedWidth <= 0 || renderedHeight <= 0 || x !in 0f..width.toFloat() || y !in 0f..height.toFloat()) return null
        val nx = (x - left) / renderedWidth
        val ny = (y - top) / renderedHeight
        return if (nx in 0f..1f && ny in 0f..1f) nx to ny else null
    }

    fun centerZoom(scale: Float) = transform(scale, 0f, 0f)
    fun pan(x: Float, y: Float) = transform(1f, x, y)

    // Opening the IME, the shortcut panel or a new video resolution must not reset the crop.
    fun refit(fit: Viewport): Viewport {
        if (renderedWidth <= 0 || renderedHeight <= 0) return fit
        val resized = fit.centerZoom(zoom)
        return resized.pan(dx / renderedWidth * resized.renderedWidth, dy / renderedHeight * resized.renderedHeight)
    }

    private fun transform(scale: Float, panX: Float, panY: Float): Viewport {
        val next = (zoom * scale).coerceIn(1f, 5f)
        val factor = next / zoom
        fun bounded(offset: Float, pan: Float, view: Int, base: Float): Float {
            val limit = max(0f, (base * next - view) / 2)
            if (limit == 0f) return 0f
            return (offset * factor + pan).coerceIn(-limit, limit)
        }
        return copy(zoom = next, dx = bounded(dx, panX, width, baseWidth),
            dy = bounded(dy, panY, height, baseHeight))
    }

    companion object {
        fun fit(width: Int, height: Int, videoWidth: Int, videoHeight: Int): Viewport {
            if (minOf(width, height, videoWidth, videoHeight) <= 0) return Viewport(width, height, 0f, 0f)
            val scale = min(width.toFloat() / videoWidth, height.toFloat() / videoHeight)
            return Viewport(width, height, videoWidth * scale, videoHeight * scale)
        }
    }
}
