package com.doujiao.remote.account

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.doujiao.remote.ui.AuroraColors
import java.text.DateFormat
import java.util.Date

private fun AccountDevice.description() = "$name（${deviceCode.chunked(3).joinToString(" ")}）"
private sealed interface Removal {
    class Device(val item: AccountDevice) : Removal
    class Grant(val item: AccountGrant, val label: String) : Removal
}

@Composable
internal fun AccountManagement(
    devices: List<AccountDevice>,
    grants: List<AccountGrant>,
    enabled: Boolean,
    unbind: (AccountDevice) -> Unit,
    revoke: (AccountGrant) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Removal?>(null) }
    OutlinedButton(
        onClick = { open = !open },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {
        Text(if (open) "收起设备与授权" else "管理设备与授权")
    }
    if (!open) return
    val time = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "已绑定设备（${devices.size}）",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = AuroraColors.TextMuted
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = AuroraColors.Surface,
            border = BorderStroke(1.dp, AuroraColors.Border)
        ) {
            Column {
                devices.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider(color = AuroraColors.Border)
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(item.name, fontWeight = FontWeight.SemiBold, color = AuroraColors.TextPrimary)
                            val kind = when (item.kind) { "windows" -> "电脑"; "android" -> "手机"; else -> "设备" }
                            Text(
                                "$kind · ${item.deviceCode.chunked(3).joinToString(" ")} · ${if (item.online) "在线" else "离线"}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = if (item.online) AuroraColors.Success else AuroraColors.TextMuted
                            )
                            if (!item.online && item.lastSeenAt != null) {
                                Text(
                                    "上次在线  ${time.format(Date(item.lastSeenAt))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AuroraColors.TextMuted
                                )
                            }
                        }
                        TextButton(enabled = enabled, onClick = { pending = Removal.Device(item) }) {
                            Text("解绑", color = AuroraColors.Danger)
                        }
                    }
                }
            }
        }

        Text(
            "免确认授权（${grants.size}）",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = AuroraColors.TextMuted
        )
        if (grants.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = AuroraColors.SurfaceAlt,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "当前没有免确认授权。需要时可在电脑上为指定设备授权。",
                    Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = AuroraColors.TextMuted
                )
            }
        } else {
            val byKey = devices.associateBy { it.publicKey }
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = AuroraColors.Surface,
                border = BorderStroke(1.dp, AuroraColors.Border)
            ) {
                Column {
                    grants.forEachIndexed { index, grant ->
                        if (index > 0) HorizontalDivider(color = AuroraColors.Border)
                        val from = byKey[grant.controllerKey]?.description() ?: "已移除的设备"
                        val to = byKey[grant.targetKey]?.description() ?: "已移除的电脑"
                        val permission = when (grant.permission) { "view" -> "仅查看"; "control" -> "键鼠控制"; else -> "未知权限" }
                        val label = "$from → $to · $permission"
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                label,
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = AuroraColors.TextPrimary
                            )
                            TextButton(enabled = enabled, onClick = { pending = Removal.Grant(grant, label) }) {
                                Text("撤销授权", color = AuroraColors.Danger)
                            }
                        }
                    }
                }
            }
        }
    }

    val removal = pending ?: return
    AlertDialog(
        onDismissRequest = { pending = null },
        title = { Text(if (removal is Removal.Device) "解绑这台设备？" else "撤销这项授权？", fontWeight = FontWeight.Bold) },
        text = {
            Text(when (removal) {
                is Removal.Device -> "将从账号中移除${removal.item.description()}。与它有关的免确认授权和连接会失效。"
                is Removal.Grant -> "${removal.label}。正在使用这项授权的免确认连接会结束。"
            })
        },
        dismissButton = { TextButton(onClick = { pending = null }) { Text("取消") } },
        confirmButton = {
            TextButton(enabled = enabled, onClick = {
                pending = null
                when (removal) {
                    is Removal.Device -> unbind(removal.item)
                    is Removal.Grant -> revoke(removal.item)
                }
            }) {
                Text(
                    if (removal is Removal.Device) "确认解绑" else "确认撤销",
                    color = AuroraColors.Danger,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}
