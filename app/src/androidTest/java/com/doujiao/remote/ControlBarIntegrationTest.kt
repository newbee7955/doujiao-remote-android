package com.doujiao.remote

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.MouseMode
import com.doujiao.remote.media.TextState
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
    private val permission = mutableStateOf(TextState.OFF)

    @Before fun showToolbar() {
        val sender = InputSender({ true }, { "42" }, { raw, _ ->
            val event = JsonParser.parseString(raw).asJsonObject
            if (event["pressed"].asBoolean) keys.add(event["code"].asString)
            true
        }, { _, _ -> {} })
        rule.runOnUiThread {
            rule.activity.setContent {
                MaterialTheme {
                    ControlBar(sender, MouseMode.PAD, permission.value, {
                        permission.value = TextState.SENDING
                        transfers.add(it)
                    }) {}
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

    @Test fun noClipboardGrantStillAllowsShortEnglish() {
        tap("文字")
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("中文")
        rule.onNodeWithText("发到剪贴板").assertIsNotEnabled()
        rule.onNodeWithText("直接输入").assertIsNotEnabled()
        field.performTextReplacement("ab1")
        tap("直接输入")
        rule.runOnIdle {
            assertTrue(transfers.isEmpty())
            assertEquals(listOf("KeyA", "KeyB", "Digit1"), keys)
        }
    }

    @Test fun unicodeIsSentOnceAndPasteRequiresAnotherTap() {
        rule.runOnIdle { permission.value = TextState.READY }
        tap("文字")
        val text = "你好，手机🙂\n第二行"
        rule.onNode(hasSetTextAction()).performTextInput(text)
        tap("发到剪贴板")
        rule.onNodeWithText("粘贴").assertIsNotEnabled()
        rule.runOnIdle {
            assertEquals(listOf(text), transfers)
            assertTrue(keys.isEmpty())
            permission.value = TextState.DELIVERED
        }
        rule.waitForIdle()
        assertTrue(keys.isEmpty())
        tap("粘贴")
        rule.runOnIdle { assertEquals(listOf("ControlLeft", "KeyV"), keys) }
        rule.onNodeWithText("粘贴").assertIsNotEnabled()
    }

    @Test fun editedTextCannotPasteAnEarlierTransfer() {
        rule.runOnIdle { permission.value = TextState.READY }
        tap("文字")
        val field = rule.onNode(hasSetTextAction())
        field.performTextInput("第一段")
        tap("发到剪贴板")
        field.performTextReplacement("第二段")
        rule.runOnIdle { permission.value = TextState.DELIVERED }
        rule.onNodeWithText("粘贴").assertIsNotEnabled()
        rule.runOnIdle { assertTrue(keys.isEmpty()) }
    }
}
