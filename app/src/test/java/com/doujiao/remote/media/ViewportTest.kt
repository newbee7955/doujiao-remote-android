package com.doujiao.remote.media

import org.junit.Assert.*
import org.junit.Test

class ViewportTest {
    @Test fun trackpadCursorCannotLeaveVisibleCrop() {
        val original = Viewport.fit(1000, 600, 1000, 600)
        val left = original.centerZoom(5f).pan(5000f, 5000f)
        val clamped = left.visible(0.5f to 0.5f)
        assertTrue(clamped.first in 0f..0.2f)
        assertTrue(clamped.second in 0f..0.2f)
        assertEquals(0.1f to 0.1f, left.visible(0.1f to 0.1f))
        val right = left.pan(-5000f, -5000f)
        assertTrue(right.visible(clamped).first in 0.8f..1f)
        assertTrue(right.visible(clamped).second in 0.8f..1f)
        assertEquals(0.5f to 0.5f, Viewport.fit(0, 0, 0, 0).visible(0.5f to 0.5f))
    }
    @Test fun ignoresBarsAndUnmeasuredSurface() {
        val v = Viewport.fit(1080, 2400, 1920, 1080)
        assertNull(v.toRemote(540f, 100f))
        assertEquals(0.5f to 0.5f, v.toRemote(540f, 1200f))
        assertNull(Viewport.fit(0, 0, 0, 0).toRemote(0f, 0f))
        assertNull(v.toRemote(Float.NaN, 30f))
    }

    @Test fun offCenterPinchKeepsCurrentCenterEvenAfterPanningAndKeyboardResize() {
        val base = Viewport.fit(1200, 800, 1200, 800)
        val bigger = base.centerZoom(2f)
        val panned = bigger.pan(120f, -80f)
        val center = panned.toRemote(600f, 400f)
        assertEquals(center, panned.centerZoom(1.5f).toRemote(600f, 400f))
        val resized = panned.refit(Viewport.fit(900, 600, 1200, 800))
        assertEquals(center, resized.toRemote(450f, 300f))
        assertEquals(2f, resized.zoom)
        assertEquals(0f to 0f, bigger.pan(10000f, 10000f).toRemote(0f, 0f))
        assertEquals(1f to 1f, bigger.pan(-10000f, -10000f).toRemote(1200f, 800f))
        assertEquals(base, panned.centerZoom(0.1f))
    }

    @Test fun landscapeAdaptsToPortraitVideo() {
        val view = Viewport.fit(2400, 1080, 1080, 1920)
        assertNull(view.toRemote(10f, 540f))
        assertEquals(0.5f to 0.5f, view.toRemote(1200f, 540f))
    }
}
