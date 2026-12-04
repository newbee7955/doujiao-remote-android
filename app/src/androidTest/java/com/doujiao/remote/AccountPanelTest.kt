package com.doujiao.remote

import androidx.compose.material3.MaterialTheme
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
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
    // These fixtures use real background HTTP and Keystore work. Use the Android
    // UI dispatcher and Choreographer for the fixture when those calls return.
    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    private fun showAccount(content: @Composable () -> Unit) {
        val activity = compose.activity
        activity.setContent(activity.window.decorView.createLifecycleAwareWindowRecomposer(), content)
    }
    private fun clickEnabled(text: String) {
        val ready = hasText(text) and isEnabled()
        compose.waitUntil(8000) { compose.onAllNodes(ready).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(ready).performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test fun signUpAndRecoveryCanBeOpenedWithoutAttachingThePhone() {
        compose.runOnUiThread { showAccount { MaterialTheme {
            AccountPanel("wss://account-ui.invalid/ws", "", true, AccountArea.Settings, {}, { _, _, _ -> })
        } } }
        clickEnabled("注册")
        compose.waitUntil(8000) { compose.onNodeWithText("发送验证码").isDisplayed() && compose.onNodeWithText("邀请码（如需）").isDisplayed() }
        clickEnabled("找回密码")
        compose.waitUntil(8000) { compose.onNodeWithText("重置密码").isDisplayed() }
        compose.onNodeWithText("邀请码（如需）").assertDoesNotExist()
    }
    @Test fun onlyGrantedActionsAppearForBothFullKeysAndAttendedRemainsAvailable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val phone = DeviceIdentity.load(context)
        val pc = DeviceIdentity.generate()
        val another = DeviceIdentity.generate()
        val permission = java.util.concurrent.atomic.AtomicReference("view")
        fun row(id: DeviceIdentity, kind: String, name: String) =
            """{"deviceCode":"${id.code}","publicKey":"${id.publicKey}","kind":"$kind","online":true,"name":"$name","lastSeenAt":null}"""
        val server = LoopbackServer { _, path, _, _ -> HttpReply(200, when (path.substringAfterLast('/')) {
            "me" -> """{"email":"owner@example.invalid"}"""
            "challenge" -> """{"challenge":"0123456789abcdef0123456789abcdef"}"""
            "devices" -> """{"devices":[${row(phone,"android","手机")},${row(pc,"windows","书房")},${row(another,"windows","客厅")}]}"""
            "grants" -> """{"grants":[{"grantId":"g","controllerKey":"${phone.publicKey}","targetKey":"${pc.publicKey}","permission":"${permission.get()}"}]}"""
            else -> "{}"
        }) }
        val signal = "ws://127.0.0.1:${server.port}/signal"
        val vault = AccountVault(context)
        val origin = requireNotNull(accountOrigin(signal, true))
        var selected = ""
        val attended = mutableListOf<Triple<String, String, Boolean>>()
        try {
            vault.save(origin,"fixture")
            compose.runOnUiThread { showAccount {
                MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
                    AccountPanel(signal, phone.code, true, AccountArea.Devices, {}, { item, pair, ctrl ->
                        attended += Triple(item.publicKey, pair, ctrl)
                    }) { _, _, item, _, ctrl ->
                        selected = item.publicKey + ctrl
                    }
                } }
            } }
            compose.waitUntil(8000) { compose.onAllNodesWithText("免确认查看").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("请求协助…").assertCountEquals(2)
            compose.onNodeWithText("免确认控制").assertDoesNotExist()
            compose.onAllNodesWithText("请求协助…")[1].performScrollTo().performClick()
            compose.onNodeWithText("客厅 · ${another.code}").assertExists()
            compose.onNodeWithText("仅查看").assertIsSelected()
            compose.runOnIdle { assertTrue(attended.isEmpty()) }
            clickEnabled("取消")
            compose.onAllNodesWithText("请求协助…")[0].performScrollTo().performClick()
            compose.onNodeWithText("书房 · ${pc.code}").assertExists()
            compose.onNodeWithText("一次性配对码（选填）").performTextInput("12")
            clickEnabled("发送请求")
            compose.onNodeWithText("配对码需要 6 位数字，也可以留空").assertExists()
            compose.runOnIdle { assertTrue(attended.isEmpty()) }
            compose.onNodeWithText("一次性配对码（选填）").performTextReplacement("123456")
            compose.onNodeWithText("键鼠控制").performScrollTo().performClick()
            clickEnabled("发送请求")
            compose.runOnIdle { assertEquals(listOf(Triple(pc.publicKey, "123456", true)), attended) }
            clickEnabled("免确认查看")
            compose.runOnIdle { assertEquals(pc.publicKey + false, selected) }

            permission.set("control")
            clickEnabled("刷新设备")
            clickEnabled("免确认控制")
            compose.runOnIdle { assertEquals(pc.publicKey + true, selected) }
        } finally { vault.forget(origin); server.close() }
    }

    @Test fun offlineDeviceAndGrantManagementRequireNamedConfirmation() {
        val phone = AccountDevice("123456789","phone","旅行手机","android",true,null)
        val pc = AccountDevice("987654321","pc","书房电脑","windows",false,1234)
        val acts = mutableListOf<String>()
        compose.runOnUiThread { showAccount {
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
            compose.runOnUiThread { showAccount {
                MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) { AccountPanel(signal,"",true,AccountArea.Settings, {}, { _, _, _ -> }) } }
            } }
            compose.onNodeWithText("邮箱").performTextInput("owner@example.invalid")
            compose.onNodeWithText("密码").performTextInput("example-password")
            clickEnabled("登录账号")
            compose.waitUntil(8000) { compose.onAllNodesWithText("打开人机验证页面").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("登录账号").assertIsNotEnabled()
            compose.onNodeWithText("一次性人机凭证（24 位）").performScrollTo().performTextInput(voucher)
            clickEnabled("登录账号")
            compose.waitUntil(8000) { compose.onAllNodesWithText("退出登录").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { assertEquals(2,calls.get()) }
            clickEnabled("退出登录")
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
            compose.runOnUiThread { showAccount { MaterialTheme {
                AccountPanel(signal,"",true,AccountArea.Settings, {}, { _, _, _ -> })
            } } }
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
