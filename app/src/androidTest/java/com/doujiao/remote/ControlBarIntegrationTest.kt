package com.doujiao.remote

import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.MouseMode
import com.doujiao.remote.ui.ControlBar
import com.doujiao.remote.ui.REMOTE_INPUT_TAG
import com.doujiao.remote.ui.REMOTE_SEND_TAG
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

    @Test fun liveInputBarSendsEnglishAndChineseImmediatelyAndAccessoryKeysWork() {
        tap("键盘")
        rule.onNodeWithText("收起").assertIsDisplayed()
        rule.onNodeWithTag(REMOTE_INPUT_TAG).assertIsDisplayed()
        rule.onNodeWithTag(REMOTE_INPUT_TAG).performTextInput("hello")
        rule.onNodeWithTag(REMOTE_INPUT_TAG).performTextInput("你好🙂")
        tap("退格")
        tap("回车")
        rule.runOnIdle {
            assertEquals("hello你好🙂", transfers.joinToString(""))
            assertEquals(listOf("Backspace", "Enter"), keys)
        }
    }

    @Test fun bufferModeHoldsDraftUntilSendButtonPressedAndClosingDropsDraft() {
        tap("键盘")
        tap("直输") // switch to buffer mode ("整句")
        rule.onNodeWithText("整句").assertIsDisplayed()
        rule.onNodeWithTag(REMOTE_INPUT_TAG).performTextInput("整句中文123")
        rule.runOnIdle { assertTrue(transfers.isEmpty()) }
        rule.onNodeWithTag(REMOTE_SEND_TAG).performClick()
        rule.runOnIdle { assertEquals(listOf("整句中文123"), transfers) }

        rule.onNodeWithTag(REMOTE_INPUT_TAG).performTextInput("未发送草稿")
        tap("收起")
        rule.runOnIdle {
            assertEquals(listOf("整句中文123"), transfers)
        }
    }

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

    @Test fun focusHintOpensKeyboardAndAccessoryCtrlCombinesWithLetter() {
        rule.runOnIdle { open.value = true }
        rule.onNodeWithText("收起").assertIsDisplayed()
        tap("Ctrl")
        rule.onNodeWithTag(REMOTE_INPUT_TAG).performTextInput("c")
        rule.runOnIdle {
            assertTrue(transfers.isEmpty())
            assertEquals(listOf("ControlLeft", "KeyC"), keys)
        }
    }
}
