package com.doujiao.remote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.doujiao.remote.account.AccountArea
import com.doujiao.remote.account.AccountPanel
import com.doujiao.remote.media.VideoProfile
import com.doujiao.remote.session.RemoteModel
import com.doujiao.remote.ui.AuroraCard
import com.doujiao.remote.ui.AuroraColors
import com.doujiao.remote.ui.AuroraLightScheme
import com.doujiao.remote.ui.RecentComputers
import com.doujiao.remote.ui.RemoteIcons
import com.doujiao.remote.ui.StatusPill
import com.doujiao.remote.ui.ViewerScreen

class MainActivity : ComponentActivity() {
    private val model by viewModels<RemoteModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = AuroraLightScheme) {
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
    val clipboard = LocalClipboardManager.current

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

    Scaffold(
        containerColor = AuroraColors.Bg,
        contentWindowInsets = WindowInsets.safeDrawing.union(WindowInsets.ime),
        bottomBar = {
            NavigationBar(
                containerColor = AuroraColors.Surface,
                tonalElevation = 0.dp
            ) {
                HomePage.entries.forEach { to ->
                    val icon = when (to) {
                        HomePage.Devices -> RemoteIcons.Monitor
                        HomePage.Manual -> RemoteIcons.Link
                        HomePage.Settings -> RemoteIcons.Person
                    }
                    NavigationBarItem(
                        selected = page == to,
                        onClick = { navigate(to) },
                        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(21.dp)) },
                        label = {
                            Text(
                                to.label,
                                fontWeight = if (page == to) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AuroraColors.PrimaryDark,
                            selectedTextColor = AuroraColors.PrimaryDark,
                            indicatorColor = AuroraColors.PrimaryContainer,
                            unselectedIconColor = AuroraColors.TextMuted,
                            unselectedTextColor = AuroraColors.TextMuted
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Crisp Aurora Brand Header
            Row(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AuroraColors.PrimaryContainer,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Image(
                            painterResource(R.drawable.remote),
                            contentDescription = null,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                Column(Modifier.padding(start = 11.dp).weight(1f)) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AuroraColors.TextPrimary
                    )
                    if (online && model.savedUrl.isNotBlank()) {
                        Text(
                            model.savedUrl.removePrefix("wss://").removePrefix("ws://").substringBefore('/'),
                            style = MaterialTheme.typography.labelSmall,
                            color = AuroraColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                StatusPill(
                    label = if (online) "信令在线" else if (model.registering) "连接中" else "信令未连接",
                    dotColor = if (online) AuroraColors.Success else if (model.registering) AuroraColors.Warning else AuroraColors.Danger,
                    containerColor = if (online) AuroraColors.SuccessContainer else if (model.registering) AuroraColors.WarningContainer else AuroraColors.DangerContainer,
                    contentColor = if (online) AuroraColors.Success else if (model.registering) AuroraColors.Warning else AuroraColors.Danger
                )
            }

            if (model.status.isNotBlank() || busy) {
                Surface(
                    color = AuroraColors.PrimaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            model.status,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = AuroraColors.PrimaryDark,
                            fontWeight = FontWeight.Medium
                        )
                        if (busy) {
                            TextButton(
                                onClick = model::disconnect,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            ) {
                                Text("取消请求", color = AuroraColors.Danger, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(scroll)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (page) {
                    HomePage.Devices -> Heading("我的在线电脑", "选择电脑发起协助，或使用这部手机已有的免确认授权。")
                    HomePage.Manual -> Heading("用设备码连接", "向电脑使用者索取设备码，对方确认后开始共享。")
                    HomePage.Settings -> Heading("信令服务", "手机和电脑需要连接同一信令服务。")
                }

                if (page == HomePage.Settings) {
                    AuroraCard {
                        if (online) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("当前信令地址", style = MaterialTheme.typography.labelMedium, color = AuroraColors.TextMuted)
                                TextButton(
                                    onClick = { clipboard.setText(AnnotatedString(model.savedUrl)) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) { Text("复制地址", fontSize = 12.sp) }
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = AuroraColors.Bg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    model.savedUrl,
                                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = AuroraColors.TextPrimary
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("本机设备码  ${model.localCode}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                                TextButton(
                                    onClick = { clipboard.setText(AnnotatedString(model.localCode.replace(" ", ""))) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) { Text("复制", fontSize = 12.sp) }
                            }
                            OutlinedButton(
                                enabled = !busy,
                                onClick = { model.shutdown(); url = model.savedUrl },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("断开信令") }
                        } else {
                            OutlinedTextField(
                                value = url,
                                onValueChange = { url = it; device = "" },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !model.registering,
                                label = { Text("信令地址") },
                                placeholder = { Text("wss://服务器地址/v1/signal") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                            )
                            Button(
                                onClick = {
                                    focus.clearFocus()
                                    if (model.registering) model.shutdown() else model.register(url)
                                },
                                enabled = model.registering || url.isNotBlank(),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Text(
                                    if (model.registering) "取消连接" else "连接信令服务",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    VideoQualityCard(
                        profile = model.videoProfile,
                        fps = model.videoFps,
                        onSelect = model::setVideoQuality
                    )
                    Text(
                        "账号",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = AuroraColors.TextPrimary,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                    )
                } else if (!online) {
                    AuroraCard(containerColor = AuroraColors.WarningContainer.copy(alpha = 0.55f)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("信令服务未连接", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (url.isBlank()) "先配置信令服务器地址" else "连接后即可发起远程协助",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AuroraColors.TextMuted
                                )
                            }
                            Button(
                                onClick = {
                                    if (url.isBlank()) navigate(HomePage.Settings) else model.register(url)
                                },
                                enabled = !model.registering,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    if (model.registering) "正在连接信令服务…" else if (url.isBlank()) "设置信令地址" else "连接信令服务",
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }

                AccountPanel(
                    signal = if (online) model.savedUrl else url,
                    localCode = model.localCode,
                    enabled = enabled,
                    area = when (page) {
                        HomePage.Devices -> AccountArea.Devices
                        HomePage.Settings -> AccountArea.Settings
                        HomePage.Manual -> AccountArea.Hidden
                    },
                    openSettings = { navigate(HomePage.Settings) },
                    connect = { pc, code, requestedControl ->
                        focus.clearFocus()
                        model.request(pc.deviceCode, code, requestedControl, pc.publicKey)
                    },
                    quickConnect = { api, auth, pc, grant, requestedControl ->
                        focus.clearFocus()
                        model.requestTrusted(api, auth, pc, grant, requestedControl)
                    }
                )

                if (page == HomePage.Manual) {
                    val issue = if (checked) validateForm(device, pairing) else null
                    AuroraCard {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("目标电脑", style = MaterialTheme.typography.labelLarge, color = AuroraColors.TextMuted)
                            TextButton(
                                onClick = {
                                    val clip = clipboard.getText()?.text.orEmpty().filter { it.isDigit() }.take(9)
                                    if (clip.isNotEmpty()) {
                                        device = clip.chunked(3).joinToString(" ")
                                        checked = false
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) { Text("粘贴设备码", fontSize = 12.sp) }
                        }
                        OutlinedTextField(
                            value = device,
                            onValueChange = { device = it; checked = false },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            label = { Text("电脑设备码") },
                            placeholder = { Text("输入 9 位数字") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            textStyle = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 2.sp,
                                textAlign = TextAlign.Center
                            ),
                            isError = issue == FormIssue.DEVICE,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                        if (issue == FormIssue.DEVICE) ErrorHint("设备码需要 9 位数字，可用空格分组")
                        AssistanceOptions(
                            pairing, { pairing = it; checked = false },
                            control, { control = it },
                            !busy, issue == FormIssue.PAIRING
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = AuroraColors.Surface,
                        border = BorderStroke(1.dp, AuroraColors.Border)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                RemoteIcons.Shield,
                                contentDescription = null,
                                tint = AuroraColors.Primary,
                                modifier = Modifier.size(18.dp).padding(top = 1.dp)
                            )
                            Text(
                                "连接由电脑使用者逐次确认。文件与剪贴板默认关闭，切到后台自动暂停输入。",
                                style = MaterialTheme.typography.bodySmall,
                                color = AuroraColors.TextMuted
                            )
                        }
                    }

                    Button(
                        onClick = {
                            focus.clearFocus()
                            checked = true
                            if (validateForm(device, pairing) == null) {
                                model.request(device, pairing, control)
                                pairing = ""
                                control = false
                            }
                        },
                        enabled = online && !busy,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                    ) {
                        Text("发送请求", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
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
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(horizontal = 4.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = AuroraColors.TextPrimary
        )
        Text(
            description,
            style = MaterialTheme.typography.bodyMedium,
            color = AuroraColors.TextMuted
        )
    }
}

@Composable
internal fun AssistanceOptions(
    pairing: String,
    changePairing: (String) -> Unit,
    control: Boolean,
    changeControl: (Boolean) -> Unit,
    enabled: Boolean,
    pairingError: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = pairing,
            onValueChange = changePairing,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text("一次性配对码（选填）") },
            placeholder = { Text("输入 6 位数字") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            visualTransformation = PasswordVisualTransformation(),
            isError = pairingError,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
        )
        if (pairingError) ErrorHint("配对码需要 6 位数字，也可以留空")
        Text("协助模式", style = MaterialTheme.typography.labelLarge, color = AuroraColors.TextMuted)
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            for (mode in listOf(false, true)) {
                val selected = control == mode
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (selected) AuroraColors.PrimaryContainer else AuroraColors.Bg,
                    border = BorderStroke(
                        if (selected) 1.5.dp else 1.dp,
                        if (selected) AuroraColors.Primary else AuroraColors.Border
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            enabled = enabled,
                            onClick = { changeControl(mode) }
                        )
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            if (mode) "键鼠控制" else "仅查看",
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) AuroraColors.PrimaryDark else AuroraColors.TextPrimary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            if (mode) "可点击与输入" else "只看不控键鼠",
                            style = MaterialTheme.typography.bodySmall,
                            color = AuroraColors.TextMuted
                        )
                    }
                }
            }
        }
        if (control) {
            Text(
                "对方允许后可操作键鼠。切到后台会暂停输入。",
                style = MaterialTheme.typography.bodySmall,
                color = AuroraColors.TextMuted
            )
        }
    }
}

@Composable
private fun VideoQualityCard(
    profile: VideoProfile,
    fps: Int,
    onSelect: (VideoProfile, Int) -> Unit
) {
    AuroraCard {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("默认画质与帧率", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "连接电脑时自动应用，控屏顶部栏也可随时切换。",
                style = MaterialTheme.typography.bodySmall,
                color = AuroraColors.TextMuted
            )
        }
        Text("分辨率", style = MaterialTheme.typography.labelLarge, color = AuroraColors.TextMuted)
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VideoProfile.entries.forEach { option ->
                val selected = option == profile
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) AuroraColors.Primary else AuroraColors.Bg,
                    border = BorderStroke(
                        if (selected) 1.5.dp else 1.dp,
                        if (selected) AuroraColors.Primary else AuroraColors.Border
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { onSelect(option, fps) }
                        )
                ) {
                    Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(
                            option.label,
                            color = if (selected) Color.White else AuroraColors.TextPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }
        Text("帧率上限", style = MaterialTheme.typography.labelLarge, color = AuroraColors.TextMuted)
        Row(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VideoProfile.ALLOWED_FPS.forEach { option ->
                val selected = option == fps
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) AuroraColors.Primary else AuroraColors.Bg,
                    border = BorderStroke(
                        if (selected) 1.5.dp else 1.dp,
                        if (selected) AuroraColors.Primary else AuroraColors.Border
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { onSelect(profile, option) }
                        )
                ) {
                    Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "${option} fps",
                            color = if (selected) Color.White else AuroraColors.TextPrimary,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorHint(message: String) {
    Text(message, color = AuroraColors.Danger, style = MaterialTheme.typography.bodySmall)
}
