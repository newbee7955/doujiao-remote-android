package com.doujiao.remote.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.doujiao.remote.input.InputSender
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class RemoteTextDispatcherTest {
    private fun makeSender(accept: Boolean = true): Triple<InputSender, MutableList<String>, MutableList<String>> {
        val texts = mutableListOf<String>()
        val keys = mutableListOf<String>()
        val sender = InputSender(
            enabled = { true },
            display = { "42" },
            send = { raw, _ ->
                if (!accept) return@InputSender false
                val obj = JsonParser.parseString(raw).asJsonObject
                if (obj["type"]?.asString == "text") texts += obj["text"].asString
                if (obj["pressed"]?.asBoolean == true) keys += obj["code"].asString
                true
            },
            schedule = { _, _ -> {} }
        )
        return Triple(sender, texts, keys)
    }

    @Test fun liveModeHoldsComposingTextAndSendsOnCommit() {
        val (sender, texts, _) = makeSender()
        val composing = TextFieldValue("nihao", TextRange(5), composition = TextRange(0, 5))
        val (kept, r1) = dispatchRemoteDraft(composing, liveMode = true, unicode = true, emptySet(), sender)
        assertEquals(DispatchResult.Kept, r1)
        assertEquals("nihao", kept.text)
        assertTrue(texts.isEmpty())

        val committed = TextFieldValue("你好hello", TextRange(7), composition = null)
        val (cleared, r2) = dispatchRemoteDraft(committed, liveMode = true, unicode = true, emptySet(), sender)
        assertEquals(DispatchResult.Sent, r2)
        assertEquals("", cleared.text)
        assertEquals(listOf("你好hello"), texts)
    }

    @Test fun bufferModeWaitsForExplicitFlushEvenWithoutComposition() {
        val (sender, texts, _) = makeSender()
        val typed = TextFieldValue("整句测试", TextRange(4), composition = null)
        val (kept, r1) = dispatchRemoteDraft(typed, liveMode = false, unicode = true, emptySet(), sender)
        assertEquals(DispatchResult.Kept, r1)
        assertEquals("整句测试", kept.text)
        assertTrue(texts.isEmpty())

        val (cleared, r2) = flushRemoteText(kept, unicode = true, emptySet(), sender)
        assertEquals(DispatchResult.Sent, r2)
        assertEquals("", cleared.text)
        assertEquals(listOf("整句测试"), texts)
    }

    @Test fun stickyModifierTurnsSingleAsciiIntoShortcutChord() {
        val (sender, texts, keys) = makeSender()
        val (cleared, result) = dispatchRemoteDraft(
            TextFieldValue("c", TextRange(1)),
            liveMode = true,
            unicode = true,
            stickyModifiers = setOf("Ctrl"),
            sender = sender
        )
        assertEquals(DispatchResult.SentWithModifiers, result)
        assertEquals("", cleared.text)
        assertTrue(texts.isEmpty())
        assertEquals(listOf("ControlLeft", "KeyC"), keys)
    }

    @Test fun failedSendPreservesDraftForRetry() {
        val (sender, texts, _) = makeSender(accept = false)
        val (kept, result) = flushRemoteText(TextFieldValue("未发出的文字", TextRange(6)), unicode = true, emptySet(), sender)
        assertEquals(DispatchResult.Failed, result)
        assertEquals("未发出的文字", kept.text)
        assertTrue(texts.isEmpty())
    }
}
