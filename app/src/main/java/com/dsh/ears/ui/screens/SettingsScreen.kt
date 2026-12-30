package com.dsh.ears.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dsh.ears.bridge.BridgeStatus
import com.dsh.ears.data.prefs.EarsSettings
import com.dsh.ears.ui.theme.DshColors

@Composable
fun SettingsScreen(
    settings: EarsSettings,
    bridgeStatus: BridgeStatus,
    onLanguageChange: (String) -> Unit,
    onSaveHistoryChange: (Boolean) -> Unit,
    onBridgeEnabledChange: (Boolean) -> Unit,
    onRegenerateToken: () -> Unit,
    onVadThresholdChange: (Float) -> Unit,
    onNumThreadsChange: (Int) -> Unit,
    onCopyToast: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var revealToken by remember { mutableStateOf(false) }

    val httpUrl = "http://${bridgeStatus.host}:${settings.bridgePort}/context"
    val wsUrl = "ws://${bridgeStatus.host}:${settings.bridgePort}/ws"

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "设置与 Local Bridge",
                    style = MaterialTheme.typography.headlineSmall,
                    color = DshColors.TextPrimary,
                )
                Text(
                    text = "本地服务仅绑定 127.0.0.1 回环接口，绝不暴露至局域网或公网。",
                    style = MaterialTheme.typography.bodySmall,
                    color = DshColors.TextSecondary,
                )
            }
        }

        // Local Bridge Card
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = DshColors.Surface,
                border = BorderStroke(
                    1.dp,
                    if (bridgeStatus.isRunning) DshColors.Mint.copy(alpha = 0.4f) else DshColors.Border,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Local Bridge（127.0.0.1）",
                                style = MaterialTheme.typography.titleMedium,
                                color = DshColors.TextPrimary,
                            )
                            Text(
                                text = if (bridgeStatus.isRunning) {
                                    "运行中 · 端口 ${bridgeStatus.port} · WS 客户端 ${bridgeStatus.connectedClients}"
                                } else {
                                    bridgeStatus.lastError ?: "已关闭"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = if (bridgeStatus.isRunning) DshColors.Mint else DshColors.TextMuted,
                            )
                        }
                        Switch(
                            checked = settings.bridgeEnabled,
                            onCheckedChange = onBridgeEnabledChange,
                            colors = SwitchDefaults.colors(checkedTrackColor = DshColors.Mint),
                        )
                    }

                    EndpointCopyRow("HTTP", httpUrl) {
                        clipboard.setText(AnnotatedString(httpUrl))
                        onCopyToast("已复制 HTTP 地址")
                    }
                    EndpointCopyRow("WS", wsUrl) {
                        clipboard.setText(AnnotatedString(wsUrl))
                        onCopyToast("已复制 WebSocket 地址")
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = DshColors.SurfaceElevated,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Bearer Token",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DshColors.TextMuted,
                                )
                                Text(
                                    text = when {
                                        settings.bridgeToken.isBlank() -> "生成中…"
                                        revealToken -> settings.bridgeToken
                                        else -> "${settings.bridgeToken.take(6)}••••••••••••"
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = DshColors.TextPrimary,
                                )
                            }
                            IconButton(onClick = { revealToken = !revealToken }) {
                                Icon(
                                    if (revealToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "显示或隐藏 Token",
                                    tint = DshColors.TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(settings.bridgeToken))
                                    onCopyToast("已复制 Token")
                                }
                            ) {
                                Icon(
                                    Icons.Outlined.ContentCopy,
                                    contentDescription = "复制 Token",
                                    tint = DshColors.TextSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            IconButton(onClick = onRegenerateToken) {
                                Icon(
                                    Icons.Outlined.Refresh,
                                    contentDescription = "重新生成 Token",
                                    tint = DshColors.Amber,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Recognition Preferences Card
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = DshColors.Surface,
                border = BorderStroke(1.dp, DshColors.Border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "识别参数",
                        style = MaterialTheme.typography.titleMedium,
                        color = DshColors.TextPrimary,
                    )

                    Text(
                        text = "目标语种（SenseVoice 支持自动检测与指定语种）",
                        style = MaterialTheme.typography.bodySmall,
                        color = DshColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("auto" to "自动", "zh" to "中文", "en" to "EN", "ja" to "日本語").forEach { (code, label) ->
                            FilterChip(
                                selected = settings.language == code,
                                onClick = { onLanguageChange(code) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = DshColors.SkyDim,
                                    selectedLabelColor = DshColors.Sky,
                                ),
                            )
                        }
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Silero VAD 语音阈值",
                                style = MaterialTheme.typography.bodySmall,
                                color = DshColors.TextSecondary,
                            )
                            Text(
                                text = "%.2f".format(settings.vadThreshold),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = DshColors.Mint,
                            )
                        }
                        Slider(
                            value = settings.vadThreshold,
                            onValueChange = onVadThresholdChange,
                            valueRange = 0.25f..0.85f,
                            colors = SliderDefaults.colors(thumbColor = DshColors.Mint, activeTrackColor = DshColors.Mint),
                        )
                        Text(
                            text = "提高阈值可进一步抑制背景音乐误触发（下次启动监听生效）。",
                            style = MaterialTheme.typography.labelSmall,
                            color = DshColors.TextMuted,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "端侧推理线程数（当前 ${settings.numThreads}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = DshColors.TextSecondary,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2, 3, 4).forEach { count ->
                                FilterChip(
                                    selected = settings.numThreads == count,
                                    onClick = { onNumThreadsChange(count) },
                                    label = { Text("$count 线程") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = DshColors.MintDim,
                                        selectedLabelColor = DshColors.Mint,
                                    ),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "保存转写历史到 Room 数据库",
                                style = MaterialTheme.typography.bodyMedium,
                                color = DshColors.TextPrimary,
                            )
                            Text(
                                text = "关闭后仅在内存中保留当前滑动上下文",
                                style = MaterialTheme.typography.labelSmall,
                                color = DshColors.TextMuted,
                            )
                        }
                        Switch(
                            checked = settings.saveHistory,
                            onCheckedChange = onSaveHistoryChange,
                            colors = SwitchDefaults.colors(checkedTrackColor = DshColors.Mint),
                        )
                    }
                }
            }
        }

        // Privacy & Platform Constraints Card
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = DshColors.MintDim.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, DshColors.Mint.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Outlined.Shield, contentDescription = null, tint = DshColors.Mint, modifier = Modifier.size(18.dp))
                        Text(
                            text = "隐私承诺与系统限制说明",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = DshColors.Mint,
                        )
                    }
                    Text(
                        text = "• 不保存任何原始音频文件；\n" +
                            "• 不上传转写文本或音频至任何外部服务器；\n" +
                            "• allowBackup=false，禁用云备份与明文外部网络；\n" +
                            "• 严格遵循 Android 14–16 MediaProjection 授权规范，每次新会话均需用户确认；\n" +
                            "• 无法捕获通话音频、DRM 受保护流或声明 allowAudioPlaybackCapture=\"false\" 的应用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = DshColors.TextPrimary.copy(alpha = 0.9f),
                    )
                }
            }
        }
    }
}

@Composable
private fun EndpointCopyRow(
    label: String,
    url: String,
    onCopy: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = DshColors.SurfaceElevated,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = DshColors.Sky,
                modifier = Modifier.width(38.dp),
            )
            Text(
                text = url,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = DshColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onCopy) {
                Icon(
                    Icons.Outlined.ContentCopy,
                    contentDescription = "复制",
                    tint = DshColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
