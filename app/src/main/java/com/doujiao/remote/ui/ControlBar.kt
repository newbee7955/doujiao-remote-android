package com.doujiao.remote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.MouseMode
import com.doujiao.remote.media.TextState
import com.doujiao.remote.media.TextTransfer

private enum class Panel(val title: String) { KEYS("快捷键"), TEXT("文字"), HELP("手势") }

@Composable
fun ControlBar(
    sender: InputSender, mode: MouseMode, textState: TextState,
    sendText: (String) -> Boolean, onMode: (MouseMode) -> Unit
) = key(sender) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    BackHandler(enabled = panel != null) { panel = null }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        val wide = maxWidth >= 520.dp
        val compact = wide && panel == Panel.TEXT && maxHeight < 180.dp
        Column {
            if (!compact) Row(Modifier.fillMaxWidth()) {
                MouseMode.entries.forEach { option ->
                    ToolKey(option.title, mode == option) {
                        panel = null
                        onMode(option)
                    }
                }
                Panel.entries.forEach { option ->
                    ToolKey(option.title, panel == option) { panel = option.takeUnless { panel == it } }
                }
            }
            key(panel) {
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    when (panel) {
                        Panel.KEYS -> Shortcuts(sender)
                        Panel.TEXT -> TextEntry(sender, textState, sendText, wide, compact)
                        Panel.HELP -> Hint("轻点左击，长按松开右击，双击后按住拖动。双指并拢或张开缩放，同向滑动滚动电脑窗口。「平移」只移动手机上的画面。")
                        null -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ToolKey(
    label: String, selected: Boolean = false, enabled: Boolean = true, press: () -> Unit
) {
    TextButton(
        onClick = press, enabled = enabled,
        modifier = Modifier.weight(if (label.length == 3) 1.24f else 1f),
        contentPadding = PaddingValues(horizontal = 1.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (selected) Color(0xFFCBFFE9) else Color.White,
            containerColor = if (selected) Color(0xFF175344) else Color.Transparent,
            disabledContentColor = Color(0xFF94A6A2)
        )
    ) { Text(label, maxLines = 1, fontSize = 13.sp, letterSpacing = 0.sp) }
}

@Composable
private fun Hint(value: String) {
    Text(value, Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        color = Color(0xFFCEF1E5), style = MaterialTheme.typography.bodySmall)
}

private val common = listOf(
    "Ctrl+C" to "KeyC", "Ctrl+V" to "KeyV", "Ctrl+X" to "KeyX", "Ctrl+A" to "KeyA",
    "Ctrl+Z" to "KeyZ", "Ctrl+S" to "KeyS", "Alt+Tab" to "Tab", "Win+D" to "KeyD",
    "Esc" to "Escape", "Tab" to "Tab", "回车" to "Enter", "退格" to "Backspace",
    "←" to "ArrowLeft", "↑" to "ArrowUp", "↓" to "ArrowDown", "→" to "ArrowRight"
)
private val letters = (('A'..'Z').map { "$it" to "Key$it" } + ('0'..'9').map { "$it" to "Digit$it" })
private val functionKeys = (1..12).map { "F$it" to "F$it" } + listOf(
    "Home" to "Home", "End" to "End", "PgUp" to "PageUp", "PgDn" to "PageDown",
    "Del" to "Delete", "Ins" to "Insert", "空格" to "Space", "Caps" to "CapsLock"
) + common.takeLast(8)

@Composable
private fun Shortcuts(sender: InputSender) {
    var page by remember { mutableStateOf("常用") }
    var modifiers by remember { mutableStateOf(emptySet<String>()) }
    var failed by remember { mutableStateOf(false) }
    Row {
        for (name in listOf("常用", "组合", "功能键")) {
            ToolKey(name, page == name) {
                page = name
                modifiers = emptySet()
            }
        }
    }
    if (page != "常用") {
        Row {
            for (name in listOf("Ctrl", "Alt", "Shift", "Win")) {
                ToolKey(name, name in modifiers) {
                    modifiers = if (name in modifiers) modifiers - name else modifiers + name
                }
            }
        }
    }
    if (failed) Hint("按键未能完整发送，请检查连接。")
    val entries = when (page) {
        "组合" -> letters
        "功能键" -> functionKeys
        else -> common
    }
    entries.chunked(if (page == "组合") 6 else 4).forEach { row ->
        Row(Modifier.fillMaxWidth()) {
            for ((label, code) in row) {
                ToolKey(label) {
                    val combo = if ('+' in label) setOf(label.substringBefore('+')) else modifiers
                    failed = !sender.chord(code, combo)
                    modifiers = emptySet()
                }
            }
        }
    }
}

@Composable
private fun TextEntry(
    sender: InputSender, state: TextState, sendText: (String) -> Boolean, wide: Boolean, compact: Boolean
) {
    var text by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(state) {
        if (state == TextState.OFF || state == TextState.UNCONFIRMED) submitted = false
    }
    val ready = state == TextState.READY || state == TextState.DELIVERED
    val paste = submitted && state == TextState.DELIVERED
    val direct = text.length in 1..InputSender.MAX_TEXT_LENGTH && text.all { it in ' '..'~' }
    val tooLong = text.length > TextTransfer.MAX_TEXT
    val field: @Composable (Modifier) -> Unit = { modifier -> TextField(
        value = text, onValueChange = {
            text = it
            submitted = false
            error = false
        },
        modifier = modifier.focusRequester(focus), maxLines = if (wide) 2 else 3,
        placeholder = { Text("在手机上输入文字，支持中文和换行") }, isError = tooLong
    ) }
    val hint = when {
        tooLong -> "文字过长，请分段发送，每次最多 ${TextTransfer.MAX_TEXT} 个字符。"
        error -> "未能完整发送，请检查连接和电脑输入框。"
        state == TextState.SENDING -> "正在发送，请稍候…"
        state == TextState.UNCONFIRMED -> "无法确认接收，请检查电脑剪贴板，必要时重新连接。"
        state == TextState.OFF -> "短英文可直接输入。中文需重新连接，在电脑勾选「允许接收 → 剪贴板文字」。"
        paste -> "电脑已收到消息，请确认剪贴板内容和输入位置后点「粘贴」。"
        else -> "发送会覆盖电脑剪贴板。最多 32 个英文、数字或半角符号可直接输入。"
    }
    val actions: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth()) {
            ToolKey("直接输入", enabled = direct && !submitted && state != TextState.SENDING) {
                error = !sender.typeText(text)
                if (!error) {
                    text = ""
                    focusManager.clearFocus()
                }
            }
            ToolKey("发到剪贴板", selected = ready && !paste, enabled = ready && !paste && text.isNotEmpty() && !tooLong) {
                submitted = sendText(text)
                error = !submitted
            }
            ToolKey("粘贴", selected = paste, enabled = paste) {
                error = !sender.chord("KeyV", setOf("Control"))
                if (!error) {
                    text = ""
                    submitted = false
                    focusManager.clearFocus()
                }
            }
            if (compact) ToolKey("收起") { focusManager.clearFocus() }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxWidth()) {
            field(Modifier.weight(.42f))
            Column(Modifier.weight(.58f)) {
                actions()
                Hint(hint)
            }
        }
    } else {
        field(Modifier.fillMaxWidth())
        Hint(hint)
        actions()
    }
}
