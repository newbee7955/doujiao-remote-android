package com.doujiao.remote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.MouseMode
import androidx.compose.ui.viewinterop.AndroidView
import com.doujiao.remote.input.ImeView

private enum class Panel { KEYS, HELP }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlBar(
    sender: InputSender, mode: MouseMode, unicode: Boolean, keyboardOpen: Boolean,
    keyboard: (Boolean) -> Unit, onMode: (MouseMode) -> Unit
) = key(sender) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    var error by remember { mutableStateOf(false) }
    BackHandler(enabled = keyboardOpen || panel != null) {
        if (keyboardOpen) keyboard(false) else panel = null
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            MouseMode.entries.forEach { option ->
                ToolKey(option.title, mode == option) {
                    keyboard(false)
                    panel = null
                    onMode(option)
                }
            }
            ToolKey("快捷键", !keyboardOpen && panel == Panel.KEYS) {
                keyboard(false)
                panel = Panel.KEYS.takeUnless { panel == it && !keyboardOpen }
            }
            ToolKey(if (keyboardOpen) "收起" else "键盘", keyboardOpen) {
                panel = null
                keyboard(!keyboardOpen)
            }
            ToolKey("手势", !keyboardOpen && panel == Panel.HELP) {
                keyboard(false)
                panel = Panel.HELP.takeUnless { panel == it && !keyboardOpen }
            }
        }
        if (keyboardOpen) {
            val imeVisible = WindowInsets.isImeVisible
            var shown by remember { mutableStateOf(false) }
            LaunchedEffect(imeVisible) {
                if (imeVisible) shown = true else if (shown) keyboard(false)
            }
            LaunchedEffect(Unit) { panel = null; error = false }
            AndroidView(
                factory = { context -> ImeView(context, sender, unicode) { error = true } },
                modifier = Modifier.size(1.dp),
                onRelease = { it.dismiss() }
            )
            if (!unicode) Hint("电脑端版本较旧，仅支持英文按键。升级电脑端可直接输入中文。")
            else if (error) Hint("部分文字未能发送，请检查连接或分段输入。")
        } else {
            key(panel) {
                Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    when (panel) {
                        Panel.KEYS -> Shortcuts(sender)
                        Panel.HELP -> Hint("点按模式下，轻点左击，单指滑动平移，长按右击，双击后按住拖动。双指捏合以画面中心缩放，同向滑动滚动电脑窗口。点输入框弹出键盘，未弹出时点「键盘」。")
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
