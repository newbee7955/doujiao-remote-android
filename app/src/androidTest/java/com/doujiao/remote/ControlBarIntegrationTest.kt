package com.doujiao.remote

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.MouseMode
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.doujiao.remote.input.ImeView
import com.doujiao.remote.ui.ControlBar
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ControlBarIntegrationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private val keys = mutableListOf<String>()
    private val transfers = mutableListOf<String>()
    private val open = mutableStateOf(false)

    @Before fun showToolbar() {
        val sender = InputSender({ true }, { "42" }, { raw, _ ->
            val event = JsonParser.parseString(raw).asJsonObject
            if (event["type"]?.asString == "text") transfers.add(event["text"].asString)
            if (event["pressed"]?.asBoolean == true) keys.add(event["code"].asString)
            true
        }, { _, _ -> {} })
        rule.runOnUiThread {
            rule.activity.setContent {
                MaterialTheme {
                    ControlBar(sender, MouseMode.DIRECT, true, open.value, { open.value = it }) {}
                }
            }
        }
    }

    private fun tap(title: String) = rule.onNodeWithText(title).assertIsDisplayed().performClick()

    @Test fun shortcutsSendOneChordAndReleaseModifiers() {
        tap("快捷键")
        tap("Alt+Tab")
        tap("Win+D")
        tap("组合")
        tap("Ctrl")
        tap("A")
        tap("B")
        rule.runOnIdle {
            assertEquals(listOf("AltLeft", "Tab", "MetaLeft", "KeyD", "ControlLeft", "KeyA", "KeyB"), keys)
        }
    }

    @Test fun keyboardHasNoEditorAndSendsOnlyCommittedText() {
        rule.onNodeWithText("平移").assertDoesNotExist()
        tap("键盘")
        rule.onNode(hasSetTextAction()).assertDoesNotExist()
        rule.onNodeWithText("收起").assertIsDisplayed()
        rule.runOnIdle {
            val target = rule.activity.currentFocus as ImeView
            val ime = target.onCreateInputConnection(EditorInfo())
            ime.setComposingText("ni", 1)
            ime.setComposingText("nihao", 1)
            assertTrue(transfers.isEmpty())
            ime.commitText("你好🙂", 1)
            ime.finishComposingText()
            assertEquals(0, android.text.Selection.getSelectionStart(ime.editable))
            assertEquals(-1, android.view.inputmethod.BaseInputConnection.getComposingSpanStart(requireNotNull(ime.editable)))
            ime.setComposingText("zhong", 1)
            ime.commitText("中", 1)
            ime.finishComposingText()
            ime.setComposingText("测试", 1)
            ime.finishComposingText()
            ime.deleteSurroundingText(1, 0)
            ime.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ime.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            assertEquals(listOf("你好🙂", "中", "测试"), transfers)
            assertEquals(listOf("Backspace", "Enter"), keys)
        }
    }

    @Test fun focusHintOpensKeyboardAndClosingDropsDraft() {
        rule.runOnIdle { open.value = true }
        rule.onNodeWithText("收起").assertIsDisplayed()
        val connection = rule.runOnIdle {
            val ime = (rule.activity.currentFocus as ImeView).onCreateInputConnection(EditorInfo())
            ime.setComposingText("unfinished", 1)
            ime
        }
        tap("收起")
        rule.runOnIdle {
            assertFalse(connection.commitText("late", 1))
            assertTrue(keys.isEmpty())
            assertTrue(transfers.isEmpty())
        }
    }
}
