package com.doujiao.remote

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class ConnectionNavigationTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun devicesAreHomeAndConfigurationHasItsOwnPage() {
        rule.onNodeWithText("设备").assertIsSelected()
        rule.onNodeWithText("我的在线电脑").assertIsDisplayed()
        rule.onNodeWithText("信令地址").assertDoesNotExist()
        rule.onNodeWithText("手动连接").performClick().assertIsSelected()
        rule.onNodeWithText("电脑设备码").assertExists()
        rule.onNodeWithText("我的在线电脑").assertDoesNotExist()
        rule.onNodeWithText("账号与设置").performClick().assertIsSelected()
        rule.onNodeWithText("信令地址").assertExists()
        rule.onNodeWithText("电脑设备码").assertDoesNotExist()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("设备").assertIsSelected()
    }
}
