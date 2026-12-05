package com.doujiao.remote.input

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import com.doujiao.remote.media.Viewport
import kotlin.math.abs
import kotlin.math.hypot

enum class MouseMode(val title: String) { DIRECT("点按"), PAD("触控板") }
internal enum class TwoFinger { NONE, ZOOM, SCROLL }

internal class ScrollRemainder {
    private var x = 0f
    private var y = 0f
    fun add(dx: Float, dy: Float): Pair<Float, Float> {
        x += dx
        y += dy
        val step = x.toInt().toFloat() to y.toInt().toFloat()
        x -= step.first
        y -= step.second
        return step
    }
}

internal class TwoFingerLock {
    private var action = TwoFinger.NONE
    fun decide(dx: Float, dy: Float, spread: Float, slop: Float): TwoFinger {
        if (action == TwoFinger.NONE) action = when {
            abs(spread) >= slop && abs(spread) >= hypot(dx, dy) * .6f -> TwoFinger.ZOOM
            hypot(dx, dy) >= slop -> TwoFinger.SCROLL
            else -> TwoFinger.NONE
        }
        return action
    }
}

internal fun moveCursor(at: Pair<Float, Float>, dx: Float, dy: Float, w: Float, h: Float) =
    if (w <= 0 || h <= 0) at else
        (at.first + dx / w).coerceIn(0f, 1f) to (at.second + dy / h).coerceIn(0f, 1f)

/** A second finger permanently suppresses clicks until all fingers lift. */
suspend fun PointerInputScope.routeGestures(
    sender: InputSender?, mode: MouseMode, view: () -> Viewport, update: (Viewport) -> Unit,
    cursor: () -> Pair<Float, Float>, setCursor: (Pair<Float, Float>) -> Unit
) {
    val slop = viewConfiguration.touchSlop
    var lastTap = -10_000L
    var previous = Offset.Zero
    var dragging = false
    try {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            // A finger on letterboxing can still be one half of a local pinch.
            val start = view().toRemote(down.position.x, down.position.y)
            val second = down.uptimeMillis - lastTap in 0..viewConfiguration.doubleTapTimeoutMillis &&
                (down.position - previous).getDistance() <= slop * 3
            lastTap = -10_000L
            var multi = false
            var moved = false
            var pan = Offset.Zero
            var anchor = view()
            var span = 0f
            var lock = TwoFingerLock()
            val scroll = ScrollRemainder()
            var point = if (mode == MouseMode.PAD || start == null) cursor() else start
            down.consume()
            while (true) {
                val event = awaitPointerEvent()
                if (event.changes.any { it.isConsumed }) {
                    sender?.cancelMotion()
                    if (dragging) sender?.release()
                    dragging = false
                    break
                }
                val fingers = event.changes.count { it.pressed }
                val v = view()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (fingers >= 2) {
                    if (!multi) sender?.cancelMotion()
                    if (dragging) sender?.release()
                    dragging = false
                    multi = true
                    // A new pair has its own baseline. A third finger must not change the scale.
                    if (fingers != 2 || event.changes.size != 2 || event.changes.any { !it.previousPressed } || span <= 0f) {
                        anchor = v
                        span = if (fingers == 2 && event.changes.size == 2)
                            (event.changes[0].position - event.changes[1].position).getDistance() / 2 else 0f
                        pan = Offset.Zero
                        lock = TwoFingerLock()
                    } else {
                        val radius = event.calculateCentroidSize(useCurrent = true)
                        pan += event.calculatePan()
                        val growth = radius - span
                        val action = if (sender == null) TwoFinger.ZOOM else lock.decide(pan.x, pan.y, growth, slop)
                        when (action) {
                            TwoFinger.ZOOM -> update(anchor.centerZoom(radius / span))
                            TwoFinger.SCROLL -> if (start != null && sender != null) {
                                // One Windows wheel notch per 60 dp. Ignore small cross-axis jitter.
                                val dx = if (abs(pan.x) < abs(pan.y) * .25f) 0f else pan.x
                                val dy = if (abs(pan.y) < abs(pan.x) * .25f) 0f else pan.y
                                val (x, y) = scroll.add(-2f * dx / density, -2f * dy / density)
                                sender.wheel(point.first, point.second, x, y)
                            }
                            TwoFinger.NONE -> Unit
                        }
                        if (action != TwoFinger.NONE) {
                            pan = Offset.Zero
                        }
                    }
                } else if (!multi && change != null && (start != null || mode == MouseMode.DIRECT)) {
                    val travel = change.position - down.position
                    var delta = change.position - change.previousPosition
                    if (!moved && travel.getDistance() > slop) {
                        moved = true
                        delta = travel
                        if (sender != null && second && start != null) {
                            sender.button(point.first, point.second, true)
                            dragging = true
                        }
                    }
                    if (moved && delta != Offset.Zero) {
                        if (sender == null || (mode == MouseMode.DIRECT && !dragging)) {
                            update(v.pan(delta.x, delta.y))
                        } else {
                            point = if (mode == MouseMode.PAD)
                                v.visible(moveCursor(point, delta.x, delta.y, v.renderedWidth, v.renderedHeight))
                            else v.toRemote(change.position.x, change.position.y) ?: point
                            setCursor(point)
                            sender.move(point.first, point.second)
                        }
                    }
                    if (!change.pressed && sender != null) {
                        if (dragging) sender.button(point.first, point.second, false)
                        else if (!moved && start != null) {
                            val right = change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
                            setCursor(point)
                            sender.button(point.first, point.second, true, right)
                            sender.button(point.first, point.second, false, right, keyboardHint = !right)
                            if (!right) {
                                previous = down.position
                                lastTap = change.uptimeMillis
                            }
                        }
                        dragging = false
                    }
                }
                event.changes.forEach { it.consume() }
                if (fingers == 0) break
            }
        }
    } finally {
        sender?.cancelMotion()
        if (dragging) sender?.release()
    }
}
