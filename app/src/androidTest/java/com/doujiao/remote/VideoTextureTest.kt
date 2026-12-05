package com.doujiao.remote

import android.graphics.RectF
import android.view.View
import androidx.test.core.app.ActivityScenario
import com.doujiao.remote.media.VideoTexture
import com.doujiao.remote.media.Viewport
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoTextureTest {
    @Test fun consecutivePanFramesReuseTheSameVideoTextureTransform() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val video = VideoTexture(activity)
                video.layout(0, 0, 800, 600)
                var viewport = Viewport.fit(800, 600, 1920, 1080).centerZoom(3f)
                video.viewport = viewport
                val initial = video.getTransform(null)
                repeat(100) {
                    viewport = viewport.pan(2f, 1f)
                    video.viewport = viewport
                    assertEquals(initial, video.getTransform(null))
                    assertEquals(viewport.dx, video.translationX, .01f)
                    assertEquals(viewport.dy, video.translationY, .01f)
                }
            }
        }
    }

    @Test fun retiringTextureImmediatelyHidesAnyPreviouslyDrawnNativeBuffer() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val video = VideoTexture(activity)
                video.retireFrame()
                assertEquals(0f, video.alpha, 0f)
            }
        }
    }
    @Test fun textureAndTouchCoordinatesShareOneTransformWithoutResizing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val video = VideoTexture(activity)
                val width = 924
                val height = 2001
                fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
                video.measure(exact(width), exact(height))
                video.layout(0, 0, width, height)
                val fit = Viewport.fit(width, height, 960, 540)
                for (zoom in listOf(1f, 2f, 4f, 2f, 1f)) {
                    val crop = fit.centerZoom(zoom).pan(120f, -14f)
                    video.viewport = crop
                    val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
                    video.getTransform(null).mapRect(rect)
                    video.matrix.mapRect(rect)
                    assertEquals(width, video.width)
                    assertEquals(height, video.height)
                    assertEquals(crop.left, rect.left, .01f)
                    assertEquals(crop.top, rect.top, .01f)
                    assertEquals(crop.renderedWidth, rect.width(), .01f)
                    assertEquals(crop.renderedHeight, rect.height(), .01f)
                    val point = requireNotNull(crop.toRemote(width / 2f, height / 2f))
                    assertEquals(width / 2f, rect.left + rect.width() * point.first, .01f)
                    assertEquals(height / 2f, rect.top + rect.height() * point.second, .01f)
                }
            }
        }
    }
}
