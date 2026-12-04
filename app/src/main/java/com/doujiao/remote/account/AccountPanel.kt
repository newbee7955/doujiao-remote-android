package com.doujiao.remote.account

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.doujiao.remote.BuildConfig
import com.doujiao.remote.AssistanceOptions
import com.doujiao.remote.validateForm
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.doujiao.remote.identity.DeviceIdentity
import com.doujiao.remote.normalizeDeviceCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AccountMode(val label: String, val purpose: HumanPurpose) {
    Login("登录", HumanPurpose.Login), Register("注册", HumanPurpose.Register), Reset("找回密码", HumanPurpose.Reset)
}

internal enum class AccountArea { Devices, Settings, Hidden }

@Composable
internal fun AccountPanel(signal: String, localCode: String, enabled: Boolean, area: AccountArea, openSettings: () -> Unit,
    connect: (AccountDevice, String, Boolean) -> Unit,
    quickConnect: ((AccountApi, String, AccountDevice, AccountGrant, Boolean) -> Unit)? = null) {
    val origin = remember(signal) { accountOrigin(signal, BuildConfig.DEBUG) }
    if (origin == null) {
        when (area) {
            AccountArea.Devices -> Text("完成信令设置并登录账号后，即可在这里看到你的在线电脑。")
            AccountArea.Settings -> Text("填写有效的 WSS 信令地址后即可登录。")
            AccountArea.Hidden -> Unit
        }
        return
    }
    key(origin) {
        val api = remember { AccountApi(signal, BuildConfig.DEBUG) }
        AccountContent(api, localCode, enabled, area, openSettings, connect, quickConnect)
    }
}

@Composable
private fun AccountContent(api: AccountApi, localCode: String, enabled: Boolean, area: AccountArea, openSettings: () -> Unit,
    connect: (AccountDevice, String, Boolean) -> Unit,
    quickConnect: ((AccountApi, String, AccountDevice, AccountGrant, Boolean) -> Unit)?) {
    val context = LocalContext.current.applicationContext
    val vault = remember { AccountVault(context) }
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(AccountMode.Login) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var challenge by remember { mutableStateOf(false) }
    var proof by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var token by remember { mutableStateOf<String?>(null) }
    var account by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf(emptyList<AccountDevice>()) }
    var explicitBindingRequired by remember { mutableStateOf(false) }
    var verifiedBinding by remember { mutableStateOf(false) }
    var grants by remember { mutableStateOf(emptyList<AccountGrant>()) }
    var ownKey by remember { mutableStateOf("") }
    LaunchedEffect(localCode) {
        ownKey = if (localCode.isBlank()) "" else withContext(Dispatchers.IO) { runCatching { DeviceIdentity.load(context).publicKey }.getOrDefault("") }
    }
    var busy by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf("") }

    fun clearSession() { token = null; account = ""; devices = emptyList(); grants = emptyList(); verifiedBinding = false; explicitBindingRequired = false }
    suspend fun handleFailure(e: Exception) {
        if (e is CancellationException) throw e
        if (e is AccountFailure && e.needsHuman && token == null) {
            challenge = true; proof = ""
            note = "服务器要求人机验证。完成验证后，把一次性凭证粘贴到下方，再提交同一操作。"
            return
        }
        val authenticated = token != null
        if (e is AccountFailure && authenticated && e.status == 401) {
            clearSession()
            withContext(Dispatchers.IO) { vault.forget(api.origin) }
        }
        note = when ((e as? AccountFailure)?.status) {
            400, 422 -> "请检查邮箱、密码和验证码，验证码可能已过期。"
            401 -> if (authenticated) "登录已失效，请重新登录。" else "邮箱或密码有误。"
            403 -> if (authenticated) "服务器未允许此次操作，请刷新设备并检查授权。" else "服务器未允许此次操作，请检查注册策略或邀请码。"
            404, 503 -> "此信令服务器尚未启用账号服务，或邮件服务暂不可用。"
            409 -> "邮箱已注册，或设备已绑定其他账号。"
            429 -> "操作过于频繁，请稍后再试。"
            else -> "账号服务暂时无法访问，请检查网络、证书和服务器配置。"
        }
    }
    fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        note = ""
        scope.launch {
            try { block() } catch (e: Exception) { handleFailure(e) }
            finally { busy = false }
        }
    }
    suspend fun refresh(auth: String) {
        account = withContext(Dispatchers.IO) { api.me(auth) }
        grants = emptyList()
        devices = withContext(Dispatchers.IO) { api.devices(auth) }
        if (!verifiedBinding && !explicitBindingRequired && devices.any { it.kind == "android" }) {
            val owned = devices
            try {
                verifiedBinding = withContext(Dispatchers.IO) { api.resumeBinding(auth, DeviceIdentity.load(context), owned) }
            } catch (e: AccountFailure) {
                if (e.status != 409 || e.apiCode != "DEVICE_UNAVAILABLE") throw e
                explicitBindingRequired = true
                devices = withContext(Dispatchers.IO) { api.devices(auth) }
                note = "这部手机的绑定已变更，需要使用时请手动绑定。"
            }
        }
        grants = withContext(Dispatchers.IO) {
            try { api.grants(auth) } catch (e: AccountFailure) {
                if (e.status in setOf(403,404)) emptyList() else throw e
            }
        }
    }
    LaunchedEffect(api) {
        try {
            token = withContext(Dispatchers.IO) { vault.read(api.origin) }
            token?.let { refresh(it) }
        } catch (e: Exception) { handleFailure(e) }
        finally { busy = false }
    }
    LifecycleStartEffect(Unit) {
        onStopOrDispose { password = ""; code = ""; invite = ""; proof = "" }
    }
    LaunchedEffect(area) {
        if (area != AccountArea.Settings) { password = ""; code = ""; invite = ""; proof = "" }
    }
    if (area == AccountArea.Hidden) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val auth = token
        val bound = localCode.isNotEmpty() && devices.any { it.kind == "android" && it.publicKey == ownKey && it.deviceCode == normalizeDeviceCode(localCode) }
        if (area == AccountArea.Devices) {
            if (auth == null) {
                if (!busy) {
                    Text("登录账号即可查看已绑定的电脑。没有账号也可以用设备码连接。")
                    OutlinedButton(onClick = openSettings) { Text("前往账号登录") }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(account.ifBlank { "已保存的登录" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(enabled = !busy && enabled, onClick = { act { refresh(auth) } }) { Text("刷新设备") }
                }
                if (localCode.isBlank()) Text("连接信令服务后即可发起协助。")
                if (!busy && devices.none { it.availableComputer }) Text("当前没有在线电脑，请在电脑端登录同一账号并绑定。")
                OnlineComputers(devices.filter { it.availableComputer }, grants, ownKey, bound && verifiedBinding,
                    enabled && !busy && localCode.isNotBlank() && account.isNotBlank(), connect,
                    quickConnect?.let { quick -> { pc, grant, control -> quick(api, auth, pc, grant, control) } })
                if (localCode.isNotBlank() && !busy && !bound) {
                    TextButton(onClick = openSettings) { Text("前往绑定这部手机") }
                }
            }
        } else if (auth == null) {
            Text("账号服务  ${api.origin}", style = MaterialTheme.typography.bodySmall)
            Row {
                AccountMode.entries.forEach { target ->
                    TextButton(enabled = !busy && target != mode, onClick = {
                        mode = target; password = ""; code = ""; invite = ""; note = ""; challenge = false; proof = ""
                    }) { Text(target.label) }
                }
            }
            AccountField(email, { email = it }, "邮箱", KeyboardType.Email, !busy)
            if (mode == AccountMode.Register) AccountField(invite, { invite = it }, "邀请码（如需）", KeyboardType.Password, !busy)
            if (challenge) {
                Text("在浏览器验证后，请回到当前页面填写凭证。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(enabled = !busy, onClick = {
                    // The API can signal a challenge but cannot supply the browser URL or any browser headers.
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(api.humanUrl(mode.purpose)))
                        .addCategory(android.content.Intent.CATEGORY_BROWSABLE).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { context.startActivity(intent) } catch (_: android.content.ActivityNotFoundException) { note = "系统没有可打开验证页面的浏览器。" }
                }) { Text("打开人机验证页面") }
                AccountField(proof, { proof = it }, "一次性人机凭证（24 位）", KeyboardType.Password, !busy)
            }
            if (mode != AccountMode.Login) {
                AccountField(code, { code = it }, "邮箱验证码", KeyboardType.NumberPassword, !busy)
                OutlinedButton(enabled = !busy && email.isNotBlank() && (!challenge || validVoucher(proof)), onClick = {
                    val mail = email; val reset = mode == AccountMode.Reset; val invitation = invite
                    val voucher = proof.takeIf { challenge }; proof = ""
                    act {
                        withContext(Dispatchers.IO) { api.sendCode(mail, reset, invitation, voucher) }
                        challenge = false
                        note = "请求已提交。请到邮箱查看验证码，也请检查垃圾邮件。"
                    }
                }) { Text("发送验证码") }
            }
            AccountField(password, { password = it }, if (mode == AccountMode.Login) "密码" else "新密码",
                KeyboardType.Password, !busy)
            if (mode != AccountMode.Login) Text("新密码至少 15 个字符，建议使用长口令。", style = MaterialTheme.typography.bodySmall)
            Button(enabled = !busy && email.isNotBlank() && password.isNotEmpty() &&
                (if (mode == AccountMode.Login) !challenge || validVoucher(proof) else code.isNotBlank() && password.codePointCount(0,password.length) >= 15), onClick = {
                val mail = email; val secret = password; val verification = code; val action = mode
                val voucher = proof.takeIf { challenge && action == AccountMode.Login }; proof = ""
                act {
                    if (action == AccountMode.Login) {
                        val result = withContext(Dispatchers.IO) {
                            val result = api.login(mail, secret, voucher)
                            try { vault.save(api.origin, result.token) }
                            catch (e: Exception) { runCatching { api.logout(result.token) }; throw e }
                            result
                        }
                        challenge = false; token = result.token; account = result.email; password = ""; code = ""; invite = ""
                        refresh(result.token)
                    } else {
                        withContext(Dispatchers.IO) { api.complete(mail, verification, secret, action == AccountMode.Reset) }
                        password = ""; code = ""; invite = ""; challenge = false; mode = AccountMode.Login
                        note = if (action == AccountMode.Reset) "密码已重置，请重新登录。" else "邮箱已验证，请登录。"
                    }
                }
            }) { Text(when (mode) { AccountMode.Login -> "登录账号"; AccountMode.Register -> "完成注册"; AccountMode.Reset -> "重置密码" }) }
        } else {
            Text(account.ifBlank { "已保存的登录" }, style = MaterialTheme.typography.titleMedium)
            Row {
                TextButton(enabled = !busy, onClick = { act { refresh(auth) } }) { Text("刷新设备") }
                TextButton(enabled = !busy && enabled, onClick = {
                    act {
                        val revoked = withContext(Dispatchers.IO) {
                            try { api.logout(auth); true }
                            catch (e: Exception) { e is AccountFailure && e.status == 401 }
                            finally { vault.forget(api.origin) }
                        }
                        clearSession()
                        note = if (revoked) "已退出登录。" else "本机已退出。服务器暂不可达，原会话可能仍有效。"
                    }
                }) { Text("退出登录") }
            }
            OutlinedButton(enabled = !busy && enabled && localCode.isNotBlank(), onClick = {
                act {
                    withContext(Dispatchers.IO) { api.bind(auth, DeviceIdentity.load(context), Build.MODEL.orEmpty().ifBlank { "Android 手机" }.take(64)) }
                    explicitBindingRequired = false
                    verifiedBinding = true
                    refresh(auth)
                    note = "这部手机已绑定。"
                }
            }) { Text(if (bound) "重新验证这部手机" else "绑定这部手机") }
            AccountManagement(devices, grants, !busy && enabled, unbind = { item ->
                act {
                    withContext(Dispatchers.IO) { api.unbind(auth, item.publicKey) }
                    if (item.publicKey == ownKey) verifiedBinding = false
                    devices = devices.filterNot { it.publicKey == item.publicKey }
                    grants = grants.filterNot { it.targetKey == item.publicKey || it.controllerKey == item.publicKey }
                    refresh(auth)
                    note = "设备已解绑。"
                }
            }, revoke = { grant ->
                act {
                    withContext(Dispatchers.IO) { api.revoke(auth, grant.id) }
                    grants = grants.filterNot { it.id == grant.id }
                    refresh(auth)
                    note = "授权已撤销。"
                }
            })
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun OnlineComputers(computers: List<AccountDevice>, grants: List<AccountGrant>, ownKey: String,
    verifiedPhone: Boolean, enabled: Boolean, connect: (AccountDevice, String, Boolean) -> Unit,
    quickConnect: ((AccountDevice, AccountGrant, Boolean) -> Unit)?) {
    var selectedKey by remember { mutableStateOf<String?>(null) }
    val selected = computers.firstOrNull { it.publicKey == selectedKey }
    computers.forEach { pc ->
        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(pc.name, style = MaterialTheme.typography.titleMedium)
                        Text(pc.deviceCode.chunked(3).joinToString(" "), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(enabled = enabled, onClick = { selectedKey = pc.publicKey }) { Text("请求协助…") }
                }
                val grant = grants.firstOrNull { it.allows(ownKey, pc.publicKey, "view") }
                if (quickConnect != null && grant != null && verifiedPhone) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(enabled = enabled, onClick = { quickConnect(pc, grant, false) }) { Text("免确认查看") }
                        if (grant.permission == "control") OutlinedButton(enabled = enabled,
                            onClick = { quickConnect(pc, grant, true) }) { Text("免确认控制") }
                    }
                }
            }
        }
    }
    if (selected != null && enabled) key(selected.publicKey) {
        var pairing by remember { mutableStateOf("") }
        var control by remember { mutableStateOf(false) }
        var checked by remember { mutableStateOf(false) }
        LifecycleStartEffect(Unit) { onStopOrDispose { pairing = "" } }
        AlertDialog(onDismissRequest = { selectedKey = null }, title = { Text("请求远程协助") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${selected.name} · ${selected.deviceCode.chunked(3).joinToString(" ")}")
                    Text("发送后，由这台电脑的使用者确认本次权限。")
                    AssistanceOptions(pairing, { pairing = it; checked = false }, control, { control = it }, true,
                        checked && validateForm(selected.deviceCode, pairing) != null)
                }
            }, dismissButton = { TextButton(onClick = { selectedKey = null }) { Text("取消") } },
            confirmButton = { Button(onClick = {
                checked = true
                if (validateForm(selected.deviceCode, pairing) == null) {
                    selectedKey = null
                    connect(selected, pairing.trim(), control)
                    pairing = ""
                }
            }) { Text("发送请求") } })
    }
}

@Composable
private fun AccountField(value: String, change: (String) -> Unit, label: String, type: KeyboardType, enabled: Boolean) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) },
        singleLine = true, enabled = enabled, keyboardOptions = KeyboardOptions(keyboardType = type),
        visualTransformation = if (type == KeyboardType.Password || type == KeyboardType.NumberPassword)
            PasswordVisualTransformation() else VisualTransformation.None)
}
