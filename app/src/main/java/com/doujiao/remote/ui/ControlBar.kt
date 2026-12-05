package com.doujiao.remote.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.doujiao.remote.input.InputSender
import com.doujiao.remote.input.KeyMapper
import com.doujiao.remote.input.MouseMode
import kotlinx.coroutines.delay

private enum class Panel { KEYS, HELP }

internal const val REMOTE_INPUT_TAG = "remote_text_input"
internal const val REMOTE_SEND_TAG = "remote_text_send"

/**
 * Pure dispatcher for the visible remote keyboard input bar.
 * Sends committed text immediately in live mode, or keeps composing/buffered text visible
 * until committed or explicitly flushed by the user.
 */
internal fun dispatchRemoteDraft(
    next: TextFieldValue,
    liveMode: Boolean,
    unicode: Boolean,
    stickyModifiers: Set<String>,
    sender: InputSender
): Pair<TextFieldValue, DispatchResult> {
    if (!liveMode || next.composition != null || next.text.isEmpty()) {
        return next to DispatchResult.Kept
    }
    return flushRemoteText(next, unicode, stickyModifiers, sender)
}

internal fun flushRemoteText(
    current: TextFieldValue,
    unicode: Boolean,
    stickyModifiers: Set<String>,
    sender: InputSender
): Pair<TextFieldValue, DispatchResult> {
    val text = current.text
    if (text.isEmpty()) return current to DispatchResult.Kept
    if (stickyModifiers.isNotEmpty() && text.length == 1) {
        val stroke = KeyMapper.stroke(text[0])
        if (stroke != null) {
            val mods = if (stroke.shift) stickyModifiers + "Shift" else stickyModifiers
            val ok = sender.chord(stroke.code, mods)
            return if (ok) TextFieldValue("") to DispatchResult.SentWithModifiers
            else current to DispatchResult.Failed
        }
    }
    val ok = sender.commitText(text, unicode)
    return if (ok) TextFieldValue("") to DispatchResult.Sent
    else current to DispatchResult.Failed
}

internal enum class DispatchResult { Kept, Sent, SentWithModifiers, Failed }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlBar(
    sender: InputSender, mode: MouseMode, unicode: Boolean, keyboardOpen: Boolean,
    keyboard: (Boolean) -> Unit, onMode: (MouseMode) -> Unit
) = key(sender) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    var error by remember { mutableStateOf(false) }
    var liveMode by remember { mutableStateOf(true) }
    var draft by remember { mutableStateOf(TextFieldValue("")) }
    var stickyMods by remember { mutableStateOf(emptySet<String>()) }

    BackHandler(enabled = keyboardOpen || panel != null) {
        if (keyboardOpen) {
            draft = TextFieldValue("")
            stickyMods = emptySet()
            keyboard(false)
        } else {
            panel = null
        }
    }

    LaunchedEffect(keyboardOpen) {
        if (!keyboardOpen) {
            draft = TextFieldValue("")
            stickyMods = emptySet()
            error = false
        } else {
            panel = null
            error = false
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(AuroraColors.ViewerCanvas)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (keyboardOpen) {
            RemoteKeyboardBar(
                sender = sender,
                unicode = unicode,
                liveMode = liveMode,
                onToggleLive = { liveMode = !liveMode },
                draft = draft,
                onDraftChange = { next ->
                    val (updated, result) = dispatchRemoteDraft(next, liveMode, unicode, stickyMods, sender)
                    draft = updated
                    if (result == DispatchResult.SentWithModifiers) stickyMods = emptySet()
                    error = result == DispatchResult.Failed
                },
                onFlush = {
                    if (draft.text.isEmpty()) {
                        error = !sender.chord("Enter", stickyMods)
                        stickyMods = emptySet()
                    } else {
                        val (updated, result) = flushRemoteText(draft, unicode, stickyMods, sender)
                        draft = updated
                        if (result == DispatchResult.SentWithModifiers) stickyMods = emptySet()
                        error = result == DispatchResult.Failed
                    }
                },
                stickyMods = stickyMods,
                onToggleMod = { mod ->
                    stickyMods = if (mod in stickyMods) stickyMods - mod else stickyMods + mod
                },
                onKey = { code ->
                    error = !sender.chord(code, stickyMods)
                    stickyMods = emptySet()
                },
                error = error,
                onDismissIme = {
                    draft = TextFieldValue("")
                    stickyMods = emptySet()
                    keyboard(false)
                }
            )
        } else if (panel != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = AuroraColors.ViewerHudBg,
                border = BorderStroke(1.dp, AuroraColors.ViewerHudBorder)
            ) {
                key(panel) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp)
                    ) {
                        when (panel) {
                            Panel.KEYS -> Shortcuts(sender)
                            Panel.HELP -> Hint("点按模式：轻点左击，单指滑动平移，长按右击，双击按住拖动。双指捏合缩放，双指同向滑动滚动电脑窗口。点「键盘」可弹出可视输入栏与快捷键条。")
                            null -> Unit
                        }
                    }
                }
            }
        }

        // Translucent dark-glass floating control dock
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = AuroraColors.ViewerHudBg,
            border = BorderStroke(1.dp, AuroraColors.ViewerHudBorder)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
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
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RemoteKeyboardBar(
    sender: InputSender,
    unicode: Boolean,
    liveMode: Boolean,
    onToggleLive: () -> Unit,
    draft: TextFieldValue,
    onDraftChange: (TextFieldValue) -> Unit,
    onFlush: () -> Unit,
    stickyMods: Set<String>,
    onToggleMod: (String) -> Unit,
    onKey: (String) -> Unit,
    error: Boolean,
    onDismissIme: () -> Unit
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    var shown by remember { mutableStateOf(false) }

    LaunchedEffect(imeVisible) {
        if (imeVisible) shown = true else if (shown) onDismissIme()
    }

    LaunchedEffect(Unit) {
        delay(40)
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    DisposableEffect(Unit) {
        onDispose { keyboardController?.hide() }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = AuroraColors.ViewerHudBg,
        border = BorderStroke(1.dp, AuroraColors.ViewerHudBorder)
    ) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Accessory key strip (Esc / Tab / Sticky Modifiers / Arrows / Backspace / Enter)
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AccessoryChip("退格", false) { onKey("Backspace") }
                AccessoryChip("Esc", false) { onKey("Escape") }
                AccessoryChip("Tab", false) { onKey("Tab") }
                for (mod in listOf("Ctrl", "Alt", "Win", "Shift")) {
                    AccessoryChip(mod, mod in stickyMods) { onToggleMod(mod) }
                }
                AccessoryChip("←", false) { onKey("ArrowLeft") }
                AccessoryChip("↑", false) { onKey("ArrowUp") }
                AccessoryChip("↓", false) { onKey("ArrowDown") }
                AccessoryChip("→", false) { onKey("ArrowRight") }
            }

            // Visible native-backed IME input field + mode chip + explicit Send button
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AccessoryChip(if (liveMode) "直输" else "整句", liveMode, onToggleLive)
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0A101B))
                        .border(1.dp, AuroraColors.ViewerAccent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (draft.text.isEmpty()) {
                        Text(
                            if (liveMode) "输入中英文自动上屏，或点发送…" else "输入整句后点发送…",
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                        cursorBrush = SolidColor(AuroraColors.ViewerAccent),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Send
                        ),
                        keyboardActions = KeyboardActions(onSend = { onFlush() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(REMOTE_INPUT_TAG)
                            .focusRequester(focusRequester)
                            .onPreviewKeyEvent { event ->
                                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                when (event.key) {
                                    Key.Backspace -> if (draft.text.isEmpty()) {
                                        onKey("Backspace")
                                        true
                                    } else false
                                    Key.Enter, Key.NumPadEnter -> {
                                        onFlush()
                                        true
                                    }
                                    else -> false
                                }
                            }
                    )
                }
                Button(
                    onClick = onFlush,
                    modifier = Modifier.height(38.dp).testTag(REMOTE_SEND_TAG),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AuroraColors.Primary,
                        contentColor = Color.White
                    )
                ) {
                    Text(if (draft.text.isEmpty()) "回车" else "发送", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (!unicode) {
                Hint("电脑端版本较旧，仅支持英文按键。升级电脑端可直接输入中文。")
            } else if (error) {
                Hint("部分文字未能发送，请确认电脑端窗口已聚焦并重试。")
            }
        }
    }
}

@Composable
private fun AccessoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) AuroraColors.Primary else Color(0x1AFFFFFF))
            .border(
                1.dp,
                if (selected) AuroraColors.ViewerAccent else Color(0x22FFFFFF),
                RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun RowScope.ToolKey(
    label: String, selected: Boolean = false, enabled: Boolean = true, press: () -> Unit
) {
    TextButton(
        onClick = press, enabled = enabled,
        modifier = Modifier.weight(if (label.length == 3) 1.24f else 1f).height(40.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 0.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (selected) Color.White else Color(0xFFE2E8F0),
            containerColor = if (selected) AuroraColors.Primary else Color.Transparent,
            disabledContentColor = Color(0xFF64748B)
        )
    ) {
        Text(
            label,
            maxLines = 1,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            letterSpacing = 0.sp
        )
    }
}

@Composable
private fun Hint(value: String) {
    Text(
        value,
        Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        color = Color(0xFFB6EFE6),
        style = MaterialTheme.typography.bodySmall
    )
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (name in listOf("常用", "组合", "功能键")) {
                ToolKey(name, page == name) {
                    page = name
                    modifiers = emptySet()
                }
            }
        }
        if (page != "常用") {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((label, code) in row) {
                    Surface(
                        onClick = {
                            val combo = if ('+' in label) setOf(label.substringBefore('+')) else modifiers
                            failed = !sender.chord(code, combo)
                            modifiers = emptySet()
                        },
                        modifier = Modifier.weight(1f).height(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0x18FFFFFF),
                        border = BorderStroke(1.dp, Color(0x1FFFFFFF))
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                label,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontFamily = if ('+' in label || label.all { it.isLetterOrDigit() }) FontFamily.Monospace else FontFamily.Default,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
