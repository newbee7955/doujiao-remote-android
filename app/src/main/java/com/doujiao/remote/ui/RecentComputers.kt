package com.doujiao.remote.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.doujiao.remote.session.RecentComputer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun RecentComputers(
    items: List<RecentComputer>, enabled: Boolean, onForget: (RecentComputer) -> Unit,
    onClear: (() -> Unit)?, onSelect: (RecentComputer) -> Unit
) {
    if (items.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val format = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("历史连接", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        if (items.size > 2) TextButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "收起" else "全部（${items.size}）")
        }
        if (onClear != null) TextButton(onClick = { confirm = true }, enabled = enabled) { Text("清空") }
    }
    Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.padding(bottom = 14.dp)) {
        Column {
            for ((index, item) in (if (expanded) items else items.take(2)).withIndex()) {
                if (index > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable(enabled = enabled) {
                        expanded = false
                        onSelect(item)
                    }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(item.device.chunked(3).joinToString(" "), fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary)
                        Text(format.format(Date(item.time)) + " · " + item.address.removePrefix("wss://"),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onForget(item) }, enabled = enabled) { Text("移除") }
                }
            }
        }
    }
    if (confirm && onClear != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("清空历史连接？") },
        text = { Text("将删除这台手机上记录的所有电脑。") },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; onClear() }) { Text("确认清空") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } }
    )
}
