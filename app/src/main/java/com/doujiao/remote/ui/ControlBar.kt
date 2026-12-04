package com.doujiao.remote.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.MouseMode

@Composable
fun ControlBar(sender: InputSender, mode: MouseMode, onMode: (MouseMode) -> Unit) {
    var keyboard by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf(false) }
    Column {
        if (hint) Text(
            "轻点左击，长按松开右击，双击后按住拖动。双指滑动滚动，捏合缩放。平移模式只移动本地画面。",
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp), color = Color.White,
            style = MaterialTheme.typography.bodySmall
        )
        if (keyboard) KeyboardPanel(sender)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            MouseMode.entries.forEach { option ->
                ToolKey(option.title, mode == option) { onMode(option) }
            }
            ToolKey("键盘", keyboard) { keyboard = !keyboard }
            ToolKey("手势", hint) { hint = !hint }
        }
    }
}

@Composable
private fun ToolKey(label: String, selected: Boolean = false, press: () -> Unit) {
    TextButton(onClick = press, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (selected) Color(0xFFB5FFDF) else Color.White,
            containerColor = if (selected) Color(0xFF175344) else Color.Transparent
        )
    ) { Text(label, maxLines = 1) }
}

@Composable
private fun KeyboardPanel(sender: InputSender) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var modifiers by remember { mutableStateOf(emptySet<String>()) }
    fun key(code: String) {
        sender.chord(code, modifiers)
        modifiers = emptySet()
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextField(value = text, onValueChange = { text = it; error = false },
            singleLine = true, modifier = Modifier.weight(1f), isError = error,
            placeholder = { Text("英文、数字和符号，最多 32 字符") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))
        ToolKey("发送") {
            error = text.isEmpty() || !sender.typeText(text)
            if (!error) text = ""
            modifiers = emptySet()
        }
    }
    if (error) Text("请检查连接并输入 1–32 个英文、数字或半角符号", Modifier.padding(horizontal = 10.dp),
        color = Color(0xFFFFC7C7), style = MaterialTheme.typography.bodySmall)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        for ((title, name) in listOf("Ctrl" to "Control", "Alt" to "Alt", "Shift" to "Shift")) {
            ToolKey(title, name in modifiers) {
                modifiers = if (name in modifiers) modifiers - name else modifiers + name
            }
        }
        for (letter in "ACVZ") {
            ToolKey("Ctrl+$letter") { sender.chord("Key$letter", setOf("Control")); modifiers = emptySet() }
        }
        for ((title, code) in listOf("Esc" to "Escape", "Tab" to "Tab", "回车" to "Enter",
            "退格" to "Backspace", "←" to "ArrowLeft", "↑" to "ArrowUp", "↓" to "ArrowDown",
            "→" to "ArrowRight", "Del" to "Delete", "空格" to "Space")) {
            ToolKey(title) { key(code) }
        }
        for (letter in 'A'..'Z') ToolKey(letter.toString()) { key("Key$letter") }
        for (number in 1..12) ToolKey("F$number") { key("F$number") }
    }
}
