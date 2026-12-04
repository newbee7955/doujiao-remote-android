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
            "challenge" -> """{"challenge":"0123456789abcdef0123456789abcdef"}"""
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

    @Test fun offlineDeviceAndGrantManagementRequireNamedConfirmation() {
        val phone = AccountDevice("123456789","phone","旅行手机","android",true,null)
        val pc = AccountDevice("987654321","pc","书房电脑","windows",false,1234)
        val acts = mutableListOf<String>()
        compose.runOnUiThread { compose.activity.setContent {
            MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
                AccountManagement(listOf(phone,pc),listOf(AccountGrant("grant","phone","pc","view")),true,
                    { acts += "unbind-" + it.publicKey }, { acts += "revoke-" + it.id })
            } }
        } }
        compose.onNodeWithText("管理设备与授权").performClick()
        compose.onNodeWithText("书房电脑").assertExists()
        compose.onAllNodesWithText("解绑")[1].performScrollTo().performClick()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(acts.isEmpty()) }
        compose.onAllNodesWithText("解绑")[1].performScrollTo().performClick()
        compose.onNodeWithText("确认解绑").performClick()
        compose.onNodeWithText("撤销授权").performScrollTo().performClick()
        compose.onNodeWithText("确认撤销").performClick()
        compose.runOnIdle { assertEquals(listOf("unbind-pc","revoke-grant"),acts) }
    }

    @Test fun challengedLoginRequiresUserToSupplyVoucherAndRetry() {
        val voucher = "abcdef0123456789abcdef01"
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val server = LoopbackServer { _, path, _, raw -> when (path.substringAfterLast('/')) {
            "login" -> {
                calls.incrementAndGet()
                if (com.google.gson.JsonParser.parseString(raw).asJsonObject["humanProof"]?.asString == voucher)
                    HttpReply(200,"""{"email":"owner@example.invalid","token":"fixture"}""")
                else HttpReply(428,"""{"error":"HUMAN_REQUIRED","url":"https://wrong.invalid"}""")
            }
            "me" -> HttpReply(200,"""{"email":"owner@example.invalid"}""")
            "devices" -> HttpReply(200,"""{"devices":[]}""")
            else -> HttpReply(200,"""{"grants":[]}""")
        } }
        val signal = "ws://127.0.0.1:${server.port}/signal"
        val vault = AccountVault(InstrumentationRegistry.getInstrumentation().targetContext)
        val origin = requireNotNull(accountOrigin(signal, true))
        try {
            compose.runOnUiThread { compose.activity.setContent {
                MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { AccountPanel(signal,"",true,{ _, _ -> }) } }
            } }
            compose.onNodeWithText("账号与我的设备").performClick()
            compose.onNodeWithText("邮箱").performTextInput("owner@example.invalid")
            compose.onNodeWithText("密码").performTextInput("example-password")
            compose.onNodeWithText("登录账号").performScrollTo().performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithText("打开人机验证页面").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("登录账号").assertIsNotEnabled()
            compose.onNodeWithText("一次性人机凭证（24 位）").performScrollTo().performTextInput(voucher)
            compose.onNodeWithText("登录账号").performScrollTo().performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithText("退出登录").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { assertEquals(2,calls.get()) }
            compose.onNodeWithText("退出登录").performScrollTo().performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithText("已退出登录。").fetchSemanticsNodes().isNotEmpty() }
            assertNull(vault.read(origin))
        } finally { vault.forget(origin); server.close() }
    }

    @Test fun expiredSessionIsRemovedBeforeReturningToLogin() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = LoopbackServer { _, _, _, _ -> HttpReply(401, """{"error":"UNAUTHORIZED"}""") }
        val signal = "ws://127.0.0.1:${server.port}/signal"
        val vault = AccountVault(context)
        val origin = requireNotNull(accountOrigin(signal,true))
        try {
            vault.save(origin,"expired")
            compose.runOnUiThread { compose.activity.setContent { MaterialTheme {
                AccountPanel(signal,"",true,{ _, _ -> })
            } } }
            compose.onNodeWithText("账号与我的设备").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithText("登录已失效，请重新登录。").fetchSemanticsNodes().isNotEmpty() }
            assertNull(vault.read(origin))
            compose.onNodeWithText("登录账号").assertExists()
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
