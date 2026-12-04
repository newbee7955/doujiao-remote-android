package com.doujiao.remote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import com.doujiao.remote.session.RemoteModel
import com.doujiao.remote.ui.ViewerScreen
import com.doujiao.remote.ui.RecentComputers
import com.doujiao.remote.account.AccountPanel
import com.doujiao.remote.account.AccountArea
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect

private val palette = lightColorScheme(
    primary = Color(0xFF006753), onPrimary = Color.White,
    primaryContainer = Color(0xFFD9F5E8), onPrimaryContainer = Color(0xFF005444),
    background = Color(0xFFF3F7F5), onBackground = Color(0xFF142F29),
    surface = Color.White, onSurface = Color(0xFF142F29),
    onSurfaceVariant = Color(0xFF506760), outline = Color(0xFF849A93)
)

class MainActivity : ComponentActivity() {
    private val model by viewModels<RemoteModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = palette) {
                val peer = model.peer
                if (peer == null) ConnectionScreen(model) else ViewerScreen(model, peer)
            }
        }
    }

    override fun onStop() {
        if (!isChangingConfigurations) model.onBackground()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!isDestroyed) model.focus(hasFocus)
    }

    override fun onPause() {
        model.pauseTrustedVisibility()
        model.focus(false)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        model.onForeground()
        model.focus(hasWindowFocus())
    }
}

private enum class HomePage(val label: String) {
    Devices("设备"), Manual("手动连接"), Settings("账号与设置")
}

@Composable
private fun ConnectionScreen(model: RemoteModel) {
    var page by rememberSaveable { mutableStateOf(HomePage.Devices) }
    var url by remember { mutableStateOf(model.savedUrl) }
    var device by rememberSaveable { mutableStateOf("") }
    var pairing by remember(model.localCode) { mutableStateOf("") }
    var control by remember(model.localCode) { mutableStateOf(false) }
    var checked by remember { mutableStateOf(false) }
    val online = model.localCode.isNotBlank()
    val busy = model.waiting
    val enabled = !busy && !model.registering
    val focus = LocalFocusManager.current
    fun navigate(to: HomePage) {
        if (page == to) return
        focus.clearFocus()
        pairing = ""
        checked = false
        control = false
        page = to
    }
    BackHandler(enabled = busy || page != HomePage.Devices) {
        if (busy) model.disconnect() else navigate(HomePage.Devices)
    }
    LifecycleStartEffect(Unit) {
        onStopOrDispose { pairing = ""; checked = false }
    }
    val scroll = key(page) { rememberScrollState() }
    Surface(Modifier.fillMaxSize(), color = palette.background) {
        Column(Modifier.safeDrawingPadding().imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.remote), contentDescription = null, Modifier.size(36.dp))
                Text(stringResource(R.string.app_name), Modifier.padding(start = 10.dp).weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(if (online) "信令在线" else if (model.registering) "连接中" else "信令未连接",
                    Modifier.background(palette.primaryContainer, RoundedCornerShape(30.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                    color = palette.onPrimaryContainer, style = MaterialTheme.typography.labelMedium)
            }
            TabRow(selectedTabIndex = page.ordinal, modifier = Modifier.widthIn(max = 560.dp)) {
                HomePage.entries.forEach { to ->
                    Tab(selected = page == to, onClick = { navigate(to) }, text = { Text(to.label) })
                }
            }
            if (model.status.isNotBlank() || busy) {
                Surface(color = palette.primaryContainer, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                    Row(Modifier.padding(horizontal = 18.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(model.status, Modifier.weight(1f).padding(vertical = 4.dp), style = MaterialTheme.typography.bodyMedium)
                        if (busy) TextButton(onClick = model::disconnect) { Text("取消请求") }
                    }
                }
            }
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(scroll).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (page) {
                    HomePage.Devices -> Heading("我的在线电脑", "选择电脑发起协助，或使用这部手机已有的免确认授权。")
                    HomePage.Manual -> Heading("用设备码连接", "向电脑使用者索取设备码，对方确认后开始共享。")
                    HomePage.Settings -> Heading("信令服务", "手机和电脑需要连接同一信令服务。")
                }
                if (page == HomePage.Settings) {
                    if (online) {
                        Text(model.savedUrl, style = MaterialTheme.typography.bodySmall)
                        Text("本机设备码  ${model.localCode}")
                        OutlinedButton(enabled = !busy, onClick = { model.shutdown(); url = model.savedUrl }) { Text("断开信令") }
                    } else {
                        OutlinedTextField(url, { url = it; device = "" }, Modifier.fillMaxWidth(), enabled = !model.registering,
                            label = { Text("信令地址") }, placeholder = { Text("wss://服务器地址/v1/signal") },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        Button(onClick = {
                            focus.clearFocus()
                            if (model.registering) model.shutdown() else model.register(url)
                        }, enabled = model.registering || url.isNotBlank()) { Text(if (model.registering) "取消连接" else "连接信令服务") }
                    }
                    HorizontalDivider()
                    Text("账号", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                } else if (!online) {
                    OutlinedButton(onClick = {
                        if (url.isBlank()) navigate(HomePage.Settings) else model.register(url)
                    }, enabled = !model.registering) {
                        Text(if (model.registering) "正在连接信令服务…" else if (url.isBlank()) "设置信令地址" else "连接信令服务")
                    }
                }
                AccountPanel(if (online) model.savedUrl else url, model.localCode, enabled,
                    area = when (page) {
                        HomePage.Devices -> AccountArea.Devices
                        HomePage.Settings -> AccountArea.Settings
                        HomePage.Manual -> AccountArea.Hidden
                    }, openSettings = { navigate(HomePage.Settings) }, connect = { pc, code, requestedControl ->
                        focus.clearFocus()
                        model.request(pc.deviceCode, code, requestedControl, pc.publicKey)
                    }, quickConnect = { api, auth, pc, grant, requestedControl ->
                        focus.clearFocus()
                        model.requestTrusted(api, auth, pc, grant, requestedControl)
                    })
                if (page == HomePage.Manual) {
                    val issue = if (checked) validateForm(device, pairing) else null
                    OutlinedTextField(device, { device = it; checked = false }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text("电脑设备码") }, placeholder = { Text("输入 9 位数字") }, singleLine = true,
                        isError = issue == FormIssue.DEVICE, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    if (issue == FormIssue.DEVICE) ErrorHint("设备码需要 9 位数字，可用空格分组")
                    AssistanceOptions(pairing, { pairing = it; checked = false }, control, { control = it },
                        !busy, issue == FormIssue.PAIRING)
                    Button(onClick = {
                        focus.clearFocus()
                        checked = true
                        if (validateForm(device, pairing) == null) {
                            model.request(device, pairing, control)
                            pairing = ""
                            control = false
                        }
                    }, enabled = online && !busy, modifier = Modifier.fillMaxWidth()) { Text("发送请求") }
                }
                if (page == HomePage.Devices) {
                    val computers = if (online) model.recent.filter { it.address == model.savedUrl } else model.recent
                    RecentComputers(computers, enabled, model::forget, if (online) null else model::clearHistory) {
                        navigate(HomePage.Manual)
                        url = it.address
                        device = it.device
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(description, style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
    }
}

@Composable
internal fun AssistanceOptions(pairing: String, changePairing: (String) -> Unit, control: Boolean,
                               changeControl: (Boolean) -> Unit, enabled: Boolean, pairingError: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(pairing, changePairing, Modifier.fillMaxWidth(), enabled = enabled,
            label = { Text("一次性配对码（选填）") }, placeholder = { Text("输入 6 位数字") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), isError = pairingError,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
        if (pairingError) ErrorHint("配对码需要 6 位数字，也可以留空")
        Text("协助模式", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            for (mode in listOf(false, true)) {
                Row(Modifier.weight(1f).heightIn(min = 48.dp).selectable(
                    selected = control == mode, role = Role.RadioButton, enabled = enabled,
                    onClick = { changeControl(mode) }
                ), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = control == mode, enabled = enabled, onClick = null)
                    Text(if (mode) "键鼠控制" else "仅查看", Modifier.padding(start = 6.dp))
                }
            }
        }
        if (control) Text("对方允许后可操作键鼠。切到后台会暂停输入。", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ErrorHint(message: String) {
    Text(message, color = palette.error, style = MaterialTheme.typography.bodySmall)
}
