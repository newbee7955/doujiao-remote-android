package com.doujiao.remote.input

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class InputSenderTest {
    private var allowed = true
    private var display: String? = "-7"
    private var blocked = false
    private var rejectedKey: String? = null
    private val sent = mutableListOf<JsonObject>()
    private val timers = mutableListOf<() -> Unit>()
    private fun sender() = InputSender({ allowed }, { display }, { json, motion ->
        val event = JsonParser.parseString(json).asJsonObject
        assertEquals(event["type"]?.asString == "pointer-move", motion)
        assertEquals("-7", event["displayId"].asString)
        assertFalse(event.has("sessionId")) // Assigned by the host's session window.
        if (motion && blocked || rejectedKey != null && event["code"]?.asString == rejectedKey) false
        else sent.add(event)
    }, { delay, callback ->
        assertEquals(8L, delay)
        timers.add(callback)
        val cancel: () -> Unit = { timers.remove(callback) }
        cancel
    })
    private val input = sender()

    @Test fun unicodeCommitsRespectGateAndNeverSplitSurrogatePairs() {
        val text = "中".repeat(255) + "🙂\n你好"
        assertTrue(input.commitText(text, true))
        assertEquals(2, sent.size)
        assertTrue(sent.all { it["type"].asString == "text" && it["text"].asString.length <= 256 })
        assertEquals(255, sent[0]["text"].asString.length)
        assertEquals(text, sent.joinToString("") { it["text"].asString })
        assertFalse(input.commitText("中文", false))
        assertFalse(input.commitText("a\u0000", true))
        allowed = false
        assertFalse(input.commitText("新", true))
        assertEquals(2, sent.size)
    }

    @Test fun onlyTheLastCompletedTapCanOpenTheImeOnce() {
        input.button(.2f, .3f, true)
        input.button(.2f, .3f, false, keyboardHint = true)
        assertTrue(sent.last()["keyboardHint"].asBoolean)
        assertFalse(input.acceptFocusHint(1L))
        assertTrue(input.acceptFocusHint(2L))
        assertFalse(input.acceptFocusHint(2L))
        input.button(.4f, .3f, true)
        input.button(.4f, .3f, false, keyboardHint = true)
        input.release()
        assertFalse(input.acceptFocusHint(4L))
    }

    @Test fun shortcutsSupportWinAndReportFailures() {
        assertTrue(input.chord("KeyD", setOf("Win")))
        assertEquals(listOf("MetaLeft", "KeyD", "KeyD", "MetaLeft"), sent.map { it["code"].asString })
        assertEquals(listOf(true, true, false, false), sent.map { it["pressed"].asBoolean })
        assertFalse(input.chord("KeyD", setOf("Unknown")))
        allowed = false
        assertFalse(input.chord("KeyV", setOf("Control")))
        assertEquals(4, sent.size)
    }

    @Test fun committedTextWithoutHeldKeysDoesNotRequireAFatalReleaseOnFocusLoss() {
        var failed = false
        var focused = true
        val sender = InputSender({ focused }, { "42" }, { _, _ -> true }, { _, _ -> {} }, { failed = true })
        assertTrue(sender.commitText("你好", true))
        focused = false
        sender.release()
        assertFalse(failed)
        focused = true
        sender.button(.3f, .5f, true)
        sender.button(.3f, .5f, false, keyboardHint = true)
        assertTrue(sender.commitText("选词", true))
        focused = false
        sender.release()
        assertFalse(failed)
        focused = true
        assertTrue(sender.commitText("继续", true))
    }

    @Test fun failedReleaseDisablesInputAndEndsSession() {
        var failed = 0
        var sends = 0
        val test = InputSender({ true }, { "42" }, { _, _ -> ++sends == 1 },
            { _, _ -> {} }, { failed++ })
        test.button(0.5f, 0.5f, true)
        test.button(0.5f, 0.5f, false)
        test.chord("Enter")
        assertEquals(1, failed)
        assertEquals(3, sends)
    }

    @Test fun modeSwitchDiscardsMotionBeforeRetry() {
        blocked = true
        input.move(0.2f, 0.3f)
        val previous = timers.single()
        input.cancelMotion()
        blocked = false
        previous()
        assertTrue(sent.isEmpty())
    }

    @Test fun disabledMissingScreenOrInvalidPointCannotSend() {
        allowed = false
        input.move(.1f, .2f)
        input.button(0f, 0f, true)
        input.wheel(0f, 0f, 0f, 1f)
        input.chord("KeyA")
        assertFalse(input.typeText("Hi"))
        input.release()
        allowed = true
        display = null
        input.move(0f, 0f)
        display = "invalid"
        input.chord("Enter")
        display = "-7"
        input.move(Float.NaN, 0f)
        input.button(1.1f, 0f, true)
        input.wheel(0f, 0f, 1f, Float.POSITIVE_INFINITY)
        assertTrue(sent.isEmpty())
        assertTrue(timers.isEmpty())
    }

    @Test fun onlyLatestBlockedMotionSurvivesAndButtonsSupersedeIt() {
        blocked = true
        input.move(.1f, .3f)
        input.move(.2f, .4f)
        input.move(.8f, .9f)
        assertTrue(sent.isEmpty())
        blocked = false
        timers.single().also { timers.clear() }.invoke()
        assertEquals(.8f, sent.single()["x"].asFloat)
        input.move(.2f, .4f)
        val old = timers.single()
        input.button(.5f, .6f, true, right = true)
        input.button(.5f, .6f, false, right = true)
        old()
        input.wheel(.7f, .8f, -1500f, 5f)
        assertEquals(listOf("pointer-move", "pointer-button", "pointer-button", "wheel"), sent.map { it["type"].asString })
        assertEquals("right", sent[1]["button"].asString)
        assertTrue(sent[1]["pressed"].asBoolean)
        assertFalse(sent[2]["pressed"].asBoolean)
        assertEquals(.7f, sent.last()["x"].asFloat)
        assertEquals(-1000f, sent.last()["deltaX"].asFloat)
        assertEquals(5f, sent.last()["deltaY"].asFloat)
        assertTrue(sent.zipWithNext().all { (a, b) -> a["seq"].asLong < b["seq"].asLong })
    }

    @Test fun shortcutsPressAndReleaseInReverseWithBrowserModifiers() {
        input.chord("KeyA", setOf("Control", "Shift"))
        assertEquals(listOf("ControlLeft", "ShiftLeft", "KeyA", "KeyA", "ShiftLeft", "ControlLeft"),
            sent.map { it["code"].asString })
        assertEquals(listOf(true, true, true, false, false, false), sent.map { it["pressed"].asBoolean })
        assertEquals(listOf("Control", "Shift"), sent[2].getAsJsonArray("modifiers").map { it.asString })
        assertTrue(sent.drop(3).all { it.getAsJsonArray("modifiers").size() == 0 })
        assertTrue(sent.all { it["type"].asString == "key" })
        input.chord("Unknown")
        input.chord("KeyA", setOf("Unknown"))
        assertEquals(6, sent.size)
    }

    @Test fun textValidationIsAtomicAndCoversUsKeyboard() {
        assertFalse(input.typeText("a中"))
        assertFalse(input.typeText("x".repeat(33)))
        assertTrue(sent.isEmpty())
        assertTrue(input.typeText("aA! \t\r\n\b"))
        assertEquals(listOf("KeyA", "ShiftLeft", "KeyA", "ShiftLeft", "Digit1", "Space", "Tab", "Enter", "Backspace"),
            sent.filter { it["pressed"].asBoolean }.map { it["code"].asString })
        for (char in ' '..'~') assertTrue(char.toString(), input.typeText(char.toString()))
    }

    @Test fun interruptedChordReleasesModifiers() {
        rejectedKey = "KeyA"
        input.chord("KeyA", setOf("ControlLeft"))
        assertEquals("release-input", sent.last()["action"].asString)
    }

    @Test fun releaseAndCloseInvalidateEvenAlreadyDispatchedMotion() {
        input.button(0f, 1f, true)
        input.move(.3f, .4f)
        input.move(.6f, .7f)
        val stale = timers.single()
        input.release()
        assertTrue(timers.isEmpty())
        assertEquals("control", sent.last()["kind"].asString)
        assertEquals("release-input", sent.last()["action"].asString)
        val count = sent.size
        allowed = false
        stale()
        input.close()
        allowed = true
        input.chord("KeyA")
        input.button(.1f, .3f, false)
        stale()
        assertEquals(count, sent.size)
        sender().chord("Enter")
        assertEquals(1L, sent[count]["seq"].asLong)
    }

    @Test fun timerCannotSendAfterGateClosesOrDisplayChanges() {
        blocked = true
        input.move(0f, 1f)
        blocked = false
        allowed = false
        timers.single().also { timers.clear() }.invoke()
        assertTrue(sent.isEmpty())
        allowed = true
        display = "2"
        input.chord("KeyA")
        assertTrue(sent.isEmpty())
    }
}
