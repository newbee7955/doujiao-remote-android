package com.doujiao.remote

import androidx.compose.material3.MaterialTheme
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.platform.app.InstrumentationRegistry
import com.doujiao.remote.account.AccountPanel
import com.doujiao.remote.account.*
import com.doujiao.remote.identity.DeviceIdentity
import androidx.compose.ui.test.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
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
    @Test fun onlyGrantedActionsAppearForBothFullKeysAndAttendedRemainsAvailable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val phone = DeviceIdentity.load(context)
        val pc = DeviceIdentity.generate()
        val another = DeviceIdentity.generate()
        fun row(id: DeviceIdentity, kind: String, name: String) =
            """{"deviceCode":"${id.code}","publicKey":"${id.publicKey}","kind":"$kind","online":true,"name":"$name","lastSeenAt":null}"""
        val server = LoopbackServer { _, path, _, _ -> HttpReply(200, when (path.substringAfterLast('/')) {
            "me" -> """{"email":"owner@example.invalid"}"""
            "devices" -> """{"devices":[${row(phone,"android","手机")},${row(pc,"windows","书房")},${row(another,"windows","客厅")}]}"""
            "grants" -> """{"grants":[{"grantId":"g","controllerKey":"${phone.publicKey}","targetKey":"${pc.publicKey}","permission":"view"}]}"""
            else -> "{}"
        }) }
        val signal = "ws://127.0.0.1:${server.port}/signal"
        val vault = AccountVault(context)
        val origin = requireNotNull(accountOrigin(signal, true))
        var selected = ""
        try {
            vault.save(origin,"fixture")
            compose.runOnUiThread { compose.activity.setContent {
                MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
                    AccountPanel(signal, phone.code, true, { _, _ -> }) { _, _, item, _, ctrl ->
                        selected = item.publicKey + ctrl
                    }
                } }
            } }
            compose.onNodeWithText("账号与我的设备").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithText("免确认查看").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("请求协助").assertCountEquals(2)
            compose.onNodeWithText("免确认控制").assertDoesNotExist()
            compose.onNodeWithText("免确认查看").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(pc.publicKey + false, selected) }
        } finally { vault.forget(origin); server.close() }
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
