package com.doujiao.remote

import androidx.compose.material3.MaterialTheme
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.platform.app.InstrumentationRegistry
import com.doujiao.remote.account.AccountPanel
import com.doujiao.remote.account.AccountVault
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AccountPanelTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun signUpAndRecoveryCanBeOpenedWithoutAttachingThePhone() {
        compose.runOnUiThread { compose.activity.setContent { MaterialTheme {
            AccountPanel("wss://account-ui.invalid/ws", "", true, { _, _ -> })
        } } }
        compose.onNodeWithText("账号与我的设备").performClick()
        compose.onNodeWithText("注册").performClick()
        compose.onNodeWithText("发送验证码").assertIsDisplayed()
        compose.onNodeWithText("邀请码（如需）").assertIsDisplayed()
        compose.onNodeWithText("找回密码").performClick()
        compose.onNodeWithText("重置密码").assertIsDisplayed()
        compose.onNodeWithText("邀请码（如需）").assertDoesNotExist()
    }
    @Test fun keystoreKeepsLoginsSeparateAcrossOriginsAndRemovesOnlyOne() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val one = "https://token-one.invalid"
        val two = "https://token-two.invalid"
        val store = AccountVault(context)
        try {
            store.save(one,"token-one"); store.save(two,"token-two")
            assertEquals("token-one",AccountVault(context).read(one))
            store.forget(one)
            assertNull(store.read(one)); assertEquals("token-two",store.read(two))
        } finally { store.forget(one); store.forget(two) }
    }
}
