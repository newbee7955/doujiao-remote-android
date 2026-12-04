package com.doujiao.remote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.viewModels
import com.doujiao.remote.session.RemoteModel
import com.doujiao.remote.ui.ViewerScreen
import com.doujiao.remote.ui.RecentComputers
import kotlinx.coroutines.launch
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
import androidx.compose.ui.unit.sp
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

@Composable
private fun ConnectionScreen(model: RemoteModel) {
    var url by remember { mutableStateOf(model.savedUrl) }
    val online = model.localCode.isNotEmpty()
    val busy = model.waiting
    BackHandler(busy) { model.disconnect() }
    var device by rememberSaveable { mutableStateOf("") }
    var pairing by remember(model.localCode) { mutableStateOf("") }
    var control by remember(model.localCode) { mutableStateOf(false) }
    LaunchedEffect(busy) { if (!busy) control = false }
    var checked by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val issue = if (checked) validateForm(device, pairing) else null
    LifecycleStartEffect(Unit) {
        onStopOrDispose { pairing = ""; checked = false }
    }

    Surface(Modifier.fillMaxSize(), color = palette.background) {
        Column(
            Modifier.safeDrawingPadding().imePadding().verticalScroll(scroll)
                .padding(horizontal = 22.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 500.dp).fillMaxWidth()) form@{
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.remote), contentDescription = null)
                    Text(stringResource(R.string.app_name), Modifier.padding(start = 12.dp).weight(1f),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(if (online) "信令在线" else if (model.registering) "连接中" else "未连接", Modifier.background(palette.primaryContainer, RoundedCornerShape(30.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp), color = palette.onPrimaryContainer, fontSize = 13.sp)
                }
                Spacer(Modifier.height(20.dp))
                Text("连接电脑", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("手机和电脑需使用同一信令地址。", Modifier.padding(top = 6.dp, bottom = 12.dp),
                    color = palette.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                if (!online) {
                    OutlinedTextField(
                        value = url, onValueChange = { url = it; device = "" }, enabled = !model.registering,
                        modifier = Modifier.fillMaxWidth(), label = { Text("信令地址") },
                        placeholder = { Text("wss://服务器地址/v1/signal") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = RoundedCornerShape(12.dp)
                    )
                    Button(onClick = {
                        focus.clearFocus()
                        if (model.registering) model.shutdown() else model.register(url)
                    }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 48.dp)) {
                        Text(if (model.registering) "取消连接" else "连接信令服务")
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("本机  " + model.localCode, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { model.shutdown(); url = model.savedUrl }, enabled = !busy) { Text("断开信令") }
                    }
                }
                if (model.status.isNotEmpty()) {
                    Text(model.status, Modifier.padding(vertical = 10.dp), color = palette.primary)
                }
                if (!online && device.isNotBlank()) {
                    Text("已选择电脑  " + device.chunked(3).joinToString(" "), Modifier.padding(top = 10.dp))
                }
                com.doujiao.remote.account.AccountPanel(if (online) model.savedUrl else url,
                    model.localCode, !busy && !model.registering, connect = { code, publicKey ->
                    focus.clearFocus()
                    device = code
                    pairing = ""
                    checked = false
                    model.request(code, "", control, publicKey)
                }, quickConnect = { api, auth, pc, grant, requestedControl ->
                    focus.clearFocus()
                    model.requestTrusted(api, auth, pc, grant, requestedControl)
                })
                val computers = if (online) model.recent.filter { it.address == model.savedUrl } else model.recent
                RecentComputers(computers, !busy && !model.registering, model::forget,
                    if (online) null else model::clearHistory) {
                    focus.clearFocus()
                    url = it.address
                    device = it.device
                    pairing = ""
                    checked = false
                    control = false
                    scope.launch { scroll.animateScrollTo(0) }
                }
                if (!online) return@form
                Surface(shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(20.dp)) {
                        Text("电脑设备码", fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = device, enabled = !busy, onValueChange = { device = it; checked = false },
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            placeholder = { Text("输入 9 位数字") }, singleLine = true,
                            textStyle = MaterialTheme.typography.titleLarge.copy(letterSpacing = 2.sp),
                            shape = RoundedCornerShape(12.dp), isError = issue == FormIssue.DEVICE,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        if (issue == FormIssue.DEVICE) ErrorHint("设备码需要 9 位数字，可用空格分组")
                        Spacer(Modifier.height(20.dp))
                        Text("一次性配对码（选填）", fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = pairing, enabled = !busy, onValueChange = { pairing = it; checked = false },
                            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                            placeholder = { Text("输入 6 位数字") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            shape = RoundedCornerShape(12.dp), isError = issue == FormIssue.PAIRING,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                        )
                        if (issue == FormIssue.PAIRING) ErrorHint("配对码需要 6 位数字，也可以留空")
                        Spacer(Modifier.height(24.dp))
                        Text("协助模式", fontWeight = FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth().selectableGroup().padding(vertical = 8.dp)) {
                            for (mode in listOf(false, true)) {
                                Row(Modifier.weight(1f).heightIn(min = 52.dp).selectable(
                                    selected = control == mode, role = Role.RadioButton, enabled = !busy,
                                    onClick = { control = mode; checked = false }
                                ), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = control == mode, enabled = !busy, onClick = null)
                                    Text(if (mode) "键鼠控制" else "仅查看", Modifier.padding(start = 8.dp),
                                        fontSize = 15.sp)
                                }
                            }
                        }
                        if (control) Text(
                            "点电脑上的输入框即可打字。切到后台会暂停输入，返回后继续控制。",
                            Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodySmall
                        )
                        Button(
                            onClick = {
                                focus.clearFocus()
                                if (busy) model.disconnect() else {
                                    checked = true
                                    if (validateForm(device, pairing) == null) {
                                        model.request(device, pairing, control)
                                        pairing = ""
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text(if (busy) "取消请求" else "请求协助", fontSize = 17.sp, fontWeight = FontWeight.Bold) }
                    }
                }
                Text("本次权限由电脑使用者确认", Modifier.padding(top = 18.dp).align(Alignment.CenterHorizontally),
                    color = palette.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ErrorHint(message: String) {
    Text(message, Modifier.padding(top = 6.dp), color = palette.error, style = MaterialTheme.typography.bodySmall)
}
