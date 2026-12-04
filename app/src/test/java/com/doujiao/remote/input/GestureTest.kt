package com.doujiao.remote.input

import org.junit.Assert.*
import org.junit.Test

class GestureTest {
    @Test fun slowScrollingAccumulatesFractionalSteps() {
        val wheel = ScrollRemainder()
        assertEquals(0f to 0f, wheel.add(.75f, -.25f))
        assertEquals(1f to -1f, wheel.add(.75f, -.9f))
        assertEquals(1f to 0f, wheel.add(.5f, 0f))
    }
    @Test fun pinchDoesNotTurnIntoWheel() {
        val lock = TwoFingerLock()
        assertEquals(TwoFinger.NONE, lock.decide(0f, 0f, 1f, 8f))
        assertEquals(TwoFinger.ZOOM, lock.decide(12f, 10f, 15f, 8f))
        assertEquals(TwoFinger.ZOOM, lock.decide(0f, 45f, 2f, 8f))
    }

    @Test fun scrollDirectionLocksUntilLift() {
        val lock = TwoFingerLock()
        assertEquals(TwoFinger.SCROLL, lock.decide(1f, 24f, 9f, 8f))
        assertEquals(TwoFinger.SCROLL, lock.decide(0f, 0f, 30f, 8f))
    }

    @Test fun trackpadCannotMoveCursorOffscreen() {
        assertEquals(1f to 0f, moveCursor(0.7f to 0.4f, 800f, -1000f, 1080f, 750f))
        assertEquals(0.5f to 0.5f, moveCursor(0.5f to 0.5f, 10f, 10f, 0f, 0f))
    }
}
