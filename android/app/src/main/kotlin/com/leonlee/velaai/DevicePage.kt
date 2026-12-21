package com.leonlee.velaai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun DevicePage(
    device: DeviceState,
    state: CompanionState,
    retry: (Boolean) -> Unit,
    select: (String) -> Unit,
    synchronize: () -> Unit,
    openManager: () -> Unit,
    setGrant: (String, Boolean) -> Unit,
) {
    val selected = device.selected
    val granted = selected?.id in state.deviceGrants
    var consent by remember(selected?.id) { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val phase = device.phase
    val connected = phase == DevicePhase.CONNECTED
    val working = phase == DevicePhase.CHECKING || device.syncPhase in setOf(SyncPhase.WAITING, SyncPhase.TRANSFERRING)
    val status = when (phase) {
        DevicePhase.CHECKING -> "正在检查连接"
        DevicePhase.MANAGER_MISSING -> "未安装小米运动健康"
        DevicePhase.DISCONNECTED -> "尚未连接设备"
        DevicePhase.UNAUTHORIZED -> "等待设备授权"
        DevicePhase.WATCH_APP_MISSING -> "手表端待安装"
        DevicePhase.CONNECTED -> "已连接"
        DevicePhase.ERROR -> "连接失败"
    }
    val detail = device.error ?: when (phase) {
        DevicePhase.CHECKING -> "正在读取手表状态。"
        DevicePhase.MANAGER_MISSING -> "安装小米运动健康，在应用中通过蓝牙配对手表。"
        DevicePhase.DISCONNECTED -> "打开手机蓝牙，在小米运动健康中配对手表并保持连接。"
        DevicePhase.UNAUTHORIZED -> "保持手表通过蓝牙连接，在小米运动健康中授权后即可同步。"
        DevicePhase.WATCH_APP_MISSING -> "请在当前手表安装 VelaAI，然后重试。"
        DevicePhase.CONNECTED -> "已通过小米运动健康连接蓝牙"
        DevicePhase.ERROR -> "请检查手表连接，然后重试。"
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 15.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { PageTitle("设备", "通过小米运动健康连接手表并同步") }
        item {
            Row(
                Modifier.fillMaxWidth().background(
                    MaterialTheme.colorScheme.primaryContainer,
                    RoundedCornerShape(28.dp),
                ).padding(start = 20.dp, end = 9.dp, top = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        if (working && !connected) {
                            CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.5.dp)
                        } else {
                            Box(
                                Modifier.size(7.dp).background(
                                    if (connected) Color(0xFF2A8B60) else MaterialTheme.colorScheme.primary,
                                    CircleShape,
                                )
                            )
                        }
                        Text(
                            status,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    Text(
                        selected?.name ?: "小米穿戴设备",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(detail, color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodySmall)
                }
                WatchFigure(Modifier.size(102.dp, 113.dp))
            }
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphBox(Glyph.LINK)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("同步状态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Caption(syncDescription(device, state))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    when {
                        phase == DevicePhase.UNAUTHORIZED -> Button(onClick = { retry(true) }) { Text("请求授权") }
                        connected -> Button(onClick = synchronize, enabled = !working) { Text("立即同步") }
                        else -> Button(onClick = { retry(false) }, enabled = !working) { Text("重试连接") }
                    }
                    if (device.devices.size > 1) {
                        OutlinedButton(onClick = { choosing = true }) { Text("切换设备") }
                    } else if (phase != DevicePhase.MANAGER_MISSING && !connected) {
                        TextButton(onClick = openManager) { Text("打开小米运动健康") }
                    }
                }
            }
        }
        item {
            Panel {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphBox(Glyph.LOCK)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("同步模型和密钥", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Caption(if (selected == null) "连接手表后，可为该设备启用。" else "配置仅发送给已授权的手表。")
                    }
                    Switch(
                        checked = granted,
                        enabled = connected,
                        onCheckedChange = { enabled ->
                            if (enabled) consent = true else selected?.let { setGrant(it.id, false) }
                        },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Caption("启用后，手表可直接使用你配置的模型和搜索服务。")
            }
        }
    }

    if (consent && selected != null) {
        AlertDialog(
            onDismissRequest = { consent = false },
            title = { Text("向手表发送 API 密钥？") },
            text = { Text("启用后，VelaAI 将通过小米运动健康把聊天和搜索提供方的配置及 API 密钥发送给「${selected.name}」。手表本地存储保护有限，密钥可用于发起计费请求，建议使用专用限额密钥。") },
            confirmButton = {
                Button(onClick = { consent = false; setGrant(selected.id, true) }) { Text("授权并同步") }
            },
            dismissButton = { TextButton(onClick = { consent = false }) { Text("取消") } },
        )
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("选择手表") },
            text = {
                Column {
                    device.devices.forEach { choice ->
                        val isSelected = choice.id == selected?.id
                        Row(
                            Modifier.fillMaxWidth().clickable { select(choice.id); choosing = false },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = isSelected, onClick = null, modifier = Modifier.padding(end = 10.dp))
                            Text(choice.name, Modifier.padding(vertical = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text("关闭") } },
        )
    }
}

private fun syncDescription(device: DeviceState, state: CompanionState): String {
    val last = device.selected?.let { state.lastSync[it.id] }
    return when (device.syncPhase) {
        SyncPhase.WAITING -> "等待手表端回应"
        SyncPhase.TRANSFERRING -> "正在同步配置与历史记录"
        SyncPhase.FAILED -> device.syncError ?: "同步失败，请重试。"
        SyncPhase.COMPLETE -> "上次同步  ${last?.let(::displayTime).orEmpty()}"
        SyncPhase.IDLE -> when {
            last != null -> "上次同步  ${displayTime(last)}"
            device.phase == DevicePhase.CONNECTED -> "请打开手表上的 VelaAI。"
            else -> "连接后可同步配置与对话历史"
        }
    }
}

internal fun displayTime(timestamp: Long): String = Instant.ofEpochMilli(timestamp)
    .atZone(ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("M 月 d 日 HH:mm", Locale.SIMPLIFIED_CHINESE))

@Composable
private fun WatchFigure(modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.primaryContainer
    Canvas(modifier) {
        val u = size.width / 100f
        fun point(x: Float, y: Float) = Offset(x * u, y * u)
        fun box(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float) =
            drawRoundRect(color, point(x, y), Size(w * u, h * u), CornerRadius(r * u))
        drawCircle(accent.copy(alpha = 0.08f), 47f * u, point(51f, 56f))
        drawCircle(accent.copy(alpha = 0.08f), 38f * u, point(51f, 56f))
        box(accent.copy(alpha = 0.40f), 36f, 8f, 30f, 97f, 10f)
        box(accent, 74f, 48f, 7f, 15f, 3f)
        drawRoundRect(
            Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.65f)), point(23f, 26f), point(78f, 84f)),
            point(23f, 24f), Size(55f * u, 64f * u), CornerRadius(18f * u),
        )
        box(background, 28f, 29f, 45f, 54f, 14f)
        box(accent.copy(alpha = 0.12f), 32f, 33f, 37f, 46f, 12f)
        drawLine(accent, point(42f, 48f), point(51f, 64f), 3.5f * u, StrokeCap.Round)
        drawLine(accent, point(51f, 64f), point(60f, 48f), 3.5f * u, StrokeCap.Round)
    }
}
