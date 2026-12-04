package com.doujiao.remote

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.doujiao.remote.session.RecentComputer
import com.doujiao.remote.ui.RecentComputers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RecentComputersTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun selectExpandForgetAndConfirmClear() {
        val initial = List(3) { RecentComputer("wss://test.invalid", "12345678$it", 100L + it) }
        val items = mutableStateOf(initial)
        var selected: RecentComputer? = null
        rule.runOnUiThread {
            rule.activity.setContent {
                MaterialTheme {
                    Column(Modifier.safeDrawingPadding()) {
                        RecentComputers(items.value, true, { items.value -= it },
                            { items.value = emptyList() }) { selected = it }
                    }
                }
            }
        }
        rule.onNodeWithText("123 456 782").assertDoesNotExist()
        rule.onNodeWithText("全部（3）").performClick()
        rule.onNodeWithText("123 456 782").performClick()
        rule.runOnIdle { assertEquals(initial.last(), selected) }
        rule.onAllNodesWithText("移除")[0].performClick()
        rule.onNodeWithText("123 456 780").assertDoesNotExist()
        rule.onNodeWithText("清空").performClick()
        rule.onNodeWithText("取消").performClick()
        rule.runOnIdle { assertEquals(2, items.value.size) }
        rule.onNodeWithText("清空").performClick()
        rule.onNodeWithText("确认清空").performClick()
        rule.onNodeWithText("历史连接").assertDoesNotExist()
    }
}
