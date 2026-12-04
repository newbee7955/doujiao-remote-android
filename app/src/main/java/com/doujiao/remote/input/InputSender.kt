package com.doujiao.remote.input

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** One per approved session. All caller actions and scheduled callbacks are serialized on the UI thread. */
class InputSender(
    private val enabled: () -> Boolean,
    private val display: () -> String?,
    private val send: (String, Boolean) -> Boolean,
    private val schedule: (Long, () -> Unit) -> () -> Unit,
    private val failedRelease: () -> Unit = {}
) {
    private var closed = false
    private var screen: String? = null
    private var sequence = 0L
    private var focusSeq: Long? = null
    private var focusDeadline = 0L
    private var needsRelease = false
    private val pressedButtons = mutableSetOf<String>()
    private val pressedKeys = mutableSetOf<String>()
    private var latest: Pair<Float, Float>? = null
    private var cancelTimer: (() -> Unit)? = null
    private var timerGeneration = 0L

    private fun target(): String? {
        if (closed || !enabled()) return null
        val id = display()?.takeIf(DISPLAY_ID::matches) ?: return null
        if (screen == null) screen = id
        return id.takeIf { it == screen }
    }

    private fun emit(motion: Boolean = false, fields: JsonObject.() -> Unit): Boolean {
        val id = target() ?: return false
        val message = JsonObject().apply {
            fields()
            addProperty("displayId", id)
            addProperty("seq", ++sequence)
        }
        return send(message.toString(), motion)
    }

    private fun JsonObject.position(type: String, x: Float, y: Float) {
        addProperty("type", type)
        addProperty("x", x)
        addProperty("y", y)
    }

    fun move(x: Float, y: Float) {
        if (target() == null || !validPoint(x, y)) {
            cancelMotion()
            return
        }
        latest = x to y
        if (cancelTimer == null) flushMotion()
    }

    // An immediate first position, then at most one per 8 ms. Only motion can be coalesced.
    private fun flushMotion() {
        val point = latest ?: return
        latest = null
        if (target() == null) return
        val token = ++timerGeneration
        val accepted = emit(motion = true) { position("pointer-move", point.first, point.second) }
        if (token != timerGeneration || target() == null) return
        if (!accepted) latest = point
        cancelTimer = schedule(8L) {
            if (token == timerGeneration) {
                cancelTimer = null
                flushMotion()
            }
        }
    }

    fun cancelMotion() {
        timerGeneration++
        latest = null
        cancelTimer?.invoke()
        cancelTimer = null
    }

    fun button(x: Float, y: Float, pressed: Boolean, right: Boolean = false, keyboardHint: Boolean = false) {
        focusSeq = null
        cancelMotion()
        val name = if (right) "right" else "left"
        if (pressed == (name in pressedButtons)) return
        if (!validPoint(x, y)) {
            if (!pressed) release()
            return
        }
        val sent = emit {
            position("pointer-button", x, y)
            addProperty("button", name)
            addProperty("pressed", pressed)
            if (keyboardHint && !right && !pressed) addProperty("keyboardHint", true)
        }
        if (sent) {
            needsRelease = true
            if (keyboardHint && !right && !pressed) {
                focusSeq = sequence
                focusDeadline = System.nanoTime() + 2_000_000_000L
            }
            if (pressed) pressedButtons.add(name) else pressedButtons.remove(name)
        } else if (!pressed) release()
    }

    fun acceptFocusHint(seq: Long): Boolean {
        if (focusSeq != seq || target() == null || System.nanoTime() > focusDeadline) return false
        focusSeq = null
        return true
    }

    fun commitText(value: String, unicode: Boolean): Boolean {
        if (target() == null || value.length !in 1..8192 || !Charsets.UTF_8.newEncoder().canEncode(value) ||
            value.any { (it < ' ' && it !in "\t\n\r") || it == '\u007f' }) return false
        val text = value.replace("\r\n", "\n")
        if (text == "\n" || text == "\r") return chord("Enter")
        if (!unicode) return typeText(text)
        var start = 0
        while (start < text.length) {
            var end = minOf(start + 256, text.length)
            if (text[end - 1].isHighSurrogate()) --end
            if (!emit {
                addProperty("type", "text")
                addProperty("text", text.substring(start, end))
            }) return false
            start = end
        }
        return true
    }

    fun wheel(x: Float, y: Float, dx: Float, dy: Float) {
        cancelMotion()
        if (!validPoint(x, y) || !dx.isFinite() || !dy.isFinite() || (dx == 0f && dy == 0f)) return
        emit {
            position("wheel", x, y)
            addProperty("deltaX", dx.coerceIn(-1000f, 1000f))
            addProperty("deltaY", dy.coerceIn(-1000f, 1000f))
        }
    }

    fun chord(code: String, modifiers: Set<String> = emptySet()): Boolean {
        val names = modifiers.map { KeyMapper.modifier(it) ?: return false }.toSet()
        return sendChord(code, names)
    }

    private fun key(code: String, pressed: Boolean, modifiers: List<String> = emptyList()) = emit {
        addProperty("type", "key")
        addProperty("code", code)
        addProperty("pressed", pressed)
        add("modifiers", JsonArray().apply { modifiers.forEach { add(it) } })
    }.also { sent ->
        if (sent) {
            needsRelease = true
            if (pressed) pressedKeys.add(code) else pressedKeys.remove(code)
        }
    }

    private fun sendChord(code: String, names: Set<String>): Boolean {
        if (!KeyMapper.supported(code) || target() == null) return false
        val modifiers = MODIFIERS.filter { it in names && code != it + "Left" && code != it + "Right" }
        val keys = modifiers.map { it + "Left" } + code
        for ((index, current) in keys.withIndex()) {
            if (!key(current, true, modifiers.take(index + 1))) {
                release()
                return false
            }
        }
        for (current in keys.asReversed()) {
            if (!key(current, false)) {
                release()
                return false
            }
        }
        return true
    }

    /** Validate the entire edit before sending any part. No clipboard or deferred typing. */
    fun typeText(text: String): Boolean {
        if (text.length > MAX_TEXT_LENGTH || target() == null) return false
        val strokes = text.replace("\r\n", "\n").map { KeyMapper.stroke(it) ?: return false }
        return strokes.all { sendChord(it.code, if (it.shift) setOf("Shift") else emptySet()) }
    }

    /** Invoke before revoking the gate. The host releases every held key and button atomically. */
    fun release() {
        focusSeq = null
        cancelMotion()
        if (!needsRelease) return
        val held = pressedButtons.isNotEmpty() || pressedKeys.isNotEmpty()
        pressedButtons.clear()
        pressedKeys.clear()
        val released = emit {
            addProperty("kind", "control")
            addProperty("action", "release-input")
        }
        needsRelease = false
        // An IME focus transition can close the gate after a complete click or key chord.
        // Only a missing key/button up leaves the remote desktop in an unsafe state.
        if (!released && held && !closed) {
            closed = true
            failedRelease()
        }
    }

    fun close() {
        if (closed) return
        release()
        closed = true
        screen = null
    }

    companion object {
        const val MAX_TEXT_LENGTH = 32
        private val DISPLAY_ID = Regex("-?[0-9]{1,15}")
        private val MODIFIERS = listOf("Control", "Shift", "Alt", "Meta")
        private fun validPoint(x: Float, y: Float) = x in 0f..1f && y in 0f..1f
    }
}
