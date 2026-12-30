package com.dsh.ears.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dsh.ears.asr.ModelSpec
import com.dsh.ears.context.AudioContextSnapshot
import com.dsh.ears.context.ConversationEntry
import com.dsh.ears.service.LiveTelemetry
import com.dsh.ears.state.ListeningState
import com.dsh.ears.state.ListeningStatusSnapshot
import com.dsh.ears.ui.theme.DshColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

@Composable
fun ListenScreen(
    statusSnapshot: ListeningStatusSnapshot,
    contextSnapshot: AudioContextSnapshot,
    telemetry: LiveTelemetry,
    selectedModel: ModelSpec?,
    isModelReady: Boolean,
    onStartClick: () -> Unit,
    onPauseClick: () -> Unit,
    onResumeClick: () -> Unit,
    onStopClick: () -> Unit,
    onResetError: () -> Unit,
    onNavigateToModels: () -> Unit,
    onCopyToast: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val state = statusSnapshot.state
    val partial = contextSnapshot.conversationContext.lastOrNull { !it.isFinal }
    val finals = contextSnapshot.conversationContext.filter { it.isFinal }.asReversed()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "DSH Ears",
                        style = MaterialTheme.typography.headlineSmall,
                        color = DshColors.TextPrimary,
                    )
                    Text(
                        text = "系统播放音频 · 静默端侧听觉助手",
                        style = MaterialTheme.typography.bodySmall,
                        color = DshColors.TextSecondary,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = DshColors.MintDim,
                    border = BorderStroke(1.dp, DshColors.Mint.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Shield,
                            contentDescription = null,
                            tint = DshColors.Mint,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "本地隐私",
                            style = MaterialTheme.typography.labelSmall,
                            color = DshColors.Mint,
                        )
                    }
                }
            }
        }

        // Main status & control hero card
        item {
            HeroControlCard(
                statusSnapshot = statusSnapshot,
                telemetry = telemetry,
                selectedModel = selectedModel,
                isModelReady = isModelReady,
                language = contextSnapshot.language,
                onStartClick = onStartClick,
                onPauseClick = onPauseClick,
                onResumeClick = onResumeClick,
                onStopClick = onStopClick,
                onResetError = onResetError,
                onNavigateToModels = onNavigateToModels,
            )
        }

        // Missing model onboarding notice
        if (!isModelReady && state == ListeningState.IDLE) {
            item {
                NoticeBanner(
                    iconColor = DshColors.Sky,
                    bgColor = DshColors.SkyDim.copy(alpha = 0.7f),
                    title = "尚未安装识别模型",
                    message = "内置 Silero VAD 已就绪。请前往「模型」页下载或从本地导入 ASR 模型后再开始监听。",
                    actionLabel = "去配置模型",
                    onAction = onNavigateToModels,
                )
            }
        }

        // Error card
        if (state == ListeningState.ERROR && !statusSnapshot.errorMessage.isNullOrBlank()) {
            item {
                NoticeBanner(
                    iconColor = DshColors.Coral,
                    bgColor = DshColors.CoralDim,
                    title = "状态异常",
                    message = statusSnapshot.errorMessage,
                    actionLabel = "重置为待机",
                    onAction = onResetError,
                )
            }
        }

        // Gentle >5s silence hint (Module A)
        if (state == ListeningState.LISTENING && telemetry.audioLevel.showSilenceWarning) {
            item {
                NoticeBanner(
                    iconColor = DshColors.Amber,
                    bgColor = DshColors.AmberDim,
                    title = "当前无音频输出，或播放应用禁止捕获",
                    message = "系统限制：无法捕获通话音频或声明 allowAudioPlaybackCapture=\"false\" / DRM 保护的应用声音。",
                )
            }
        }

        // Live partial caption
        if (partial != null || state == ListeningState.LISTENING) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = DshColors.Surface,
                    border = BorderStroke(
                        1.dp,
                        if (partial != null) DshColors.Mint.copy(alpha = 0.55f) else DshColors.Border,
                    ),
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
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (telemetry.isSpeechDetected) DshColors.Mint else DshColors.TextMuted)
                            )
                            Text(
                                text = "实时字幕预览",
                                style = MaterialTheme.typography.labelSmall,
                                color = DshColors.TextSecondary,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = "VAD ${(telemetry.vadProbability * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = if (telemetry.isSpeechDetected) DshColors.Mint else DshColors.TextMuted,
                            )
                        }
                        Text(
                            text = partial?.text ?: "等待系统播放人声…",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = if (partial != null) DshColors.TextPrimary else DshColors.TextMuted,
                        )
                    }
                }
            }
        }

        // Rolling summary snippet
        if (contextSnapshot.rollingSummary.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = DshColors.SurfaceElevated.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, DshColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "滚动上下文摘要（本地）",
                            style = MaterialTheme.typography.labelSmall,
                            color = DshColors.Sky,
                        )
                        Text(
                            text = contextSnapshot.rollingSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = DshColors.TextSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Section header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "当前会话转写（${finals.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    color = DshColors.TextPrimary,
                )
                Text(
                    text = "不保存原始音频",
                    style = MaterialTheme.typography.labelSmall,
                    color = DshColors.TextMuted,
                )
            }
        }

        if (finals.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = DshColors.Surface,
                    border = BorderStroke(1.dp, DshColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.GraphicEq,
                            contentDescription = null,
                            tint = DshColors.TextMuted,
                            modifier = Modifier.size(30.dp),
                        )
                        Text(
                            text = "暂无转写内容",
                            style = MaterialTheme.typography.bodyMedium,
                            color = DshColors.TextSecondary,
                        )
                        Text(
                            text = "点击「开始监听」并完成系统授权后，播放的视频、播客或语音将在这里实时呈现。",
                            style = MaterialTheme.typography.bodySmall,
                            color = DshColors.TextMuted,
                        )
                    }
                }
            }
        } else {
            items(finals, key = { it.id }) { entry ->
                TranscriptRowCard(
                    entry = entry,
                    onCopy = {
                        clipboard.setText(AnnotatedString(entry.text))
                        onCopyToast("已复制文本")
                    },
                )
            }
        }
    }
}

@Composable
private fun HeroControlCard(
    statusSnapshot: ListeningStatusSnapshot,
    telemetry: LiveTelemetry,
    selectedModel: ModelSpec?,
    isModelReady: Boolean,
    language: String,
    onStartClick: () -> Unit,
    onPauseClick: () -> Unit,
    onResumeClick: () -> Unit,
    onStopClick: () -> Unit,
    onResetError: () -> Unit,
    onNavigateToModels: () -> Unit,
) {
    val state = statusSnapshot.state
    val stateColor by animateColorAsState(
        targetValue = when (state) {
            ListeningState.LISTENING -> DshColors.Mint
            ListeningState.PAUSED -> DshColors.Amber
            ListeningState.ERROR -> DshColors.Coral
            ListeningState.REQUESTING_CONSENT, ListeningState.STOPPING -> DshColors.Sky
            ListeningState.IDLE -> DshColors.TextSecondary
        },
        label = "stateColor",
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = DshColors.Surface,
        border = BorderStroke(1.dp, stateColor.copy(alpha = if (state == ListeningState.LISTENING) 0.45f else 0.25f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(stateColor)
                    )
                    Text(
                        text = state.labelZh(),
                        style = MaterialTheme.typography.titleMedium,
                        color = stateColor,
                    )
                    Text(
                        text = state.name,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = DshColors.TextMuted,
                    )
                }
                Text(
                    text = "LANG: ${language.uppercase()}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = DshColors.TextSecondary,
                )
            }

            // Real-time audio level meter bars
            AudioMeterBar(
                rms = telemetry.audioLevel.rms,
                peak = telemetry.audioLevel.peak,
                isActive = state == ListeningState.LISTENING,
                isSpeech = telemetry.isSpeechDetected,
            )

            // Active model selector chip
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = DshColors.SurfaceElevated,
                border = BorderStroke(1.dp, DshColors.Border),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onNavigateToModels),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Memory,
                        contentDescription = null,
                        tint = if (isModelReady) DshColors.Sky else DshColors.Amber,
                        modifier = Modifier.size(16.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedModel?.displayName ?: "未选择模型",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = DshColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isModelReady) "模型已就绪 · 点击切换" else "未下载 / 未导入 · 点击配置",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isModelReady) DshColors.Mint else DshColors.Amber,
                        )
                    }
                }
            }

            // State-machine gated controls
            when (state) {
                ListeningState.IDLE, ListeningState.ERROR -> {
                    Button(
                        onClick = {
                            if (state == ListeningState.ERROR) onResetError()
                            onStartClick()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DshColors.Mint,
                            contentColor = Color(0xFF052019),
                        ),
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("开始监听系统音频", fontWeight = FontWeight.SemiBold)
                    }
                }

                ListeningState.REQUESTING_CONSENT, ListeningState.STOPPING -> {
                    OutlinedButton(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = DshColors.Sky,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (state == ListeningState.REQUESTING_CONSENT) "等待系统授权…" else "正在释放资源…")
                    }
                }

                ListeningState.LISTENING -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onPauseClick,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, DshColors.Amber.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DshColors.Amber),
                        ) {
                            Icon(Icons.Outlined.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("暂停")
                        }
                        Button(
                            onClick = onStopClick,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DshColors.CoralDim,
                                contentColor = DshColors.Coral,
                            ),
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("停止")
                        }
                    }
                }

                ListeningState.PAUSED -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onResumeClick,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DshColors.Mint,
                                contentColor = Color(0xFF052019),
                            ),
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("继续监听")
                        }
                        OutlinedButton(
                            onClick = onStopClick,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, DshColors.Coral.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = DshColors.Coral),
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("停止")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioMeterBar(
    rms: Float,
    peak: Float,
    isActive: Boolean,
    isSpeech: Boolean,
) {
    val barCount = 24
    val visualLevel = if (!isActive) 0f else min(1f, rms * 6.5f)
    val litBars = (visualLevel * barCount).toInt()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(22.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until barCount) {
            val active = i < litBars
            val color = when {
                !active -> DshColors.SurfaceElevated
                i >= 19 -> DshColors.Amber
                isSpeech -> DshColors.Mint
                else -> DshColors.Sky
            }
            val heightFrac = if (active) 0.55f + 0.45f * (1f - kotlin.math.abs(i - litBars * 0.5f) / barCount) else 0.28f
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height((22f * heightFrac).dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(color)
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (isActive) "%.2f".format(peak) else "0.00",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = DshColors.TextMuted,
        )
    }
}

@Composable
private fun NoticeBanner(
    iconColor: Color,
    bgColor: Color,
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(1.dp, iconColor.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = iconColor,
                )
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = DshColors.TextPrimary.copy(alpha = 0.9f),
            )
            if (actionLabel != null && onAction != null) {
                OutlinedButton(
                    onClick = onAction,
                    border = BorderStroke(1.dp, iconColor.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = iconColor),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun TranscriptRowCard(
    entry: ConversationEntry,
    onCopy: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = DshColors.Surface,
        border = BorderStroke(1.dp, DshColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = formatTimestamp(entry.timestamp),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = DshColors.TextMuted,
                )
                Text(
                    text = entry.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = DshColors.TextPrimary,
                )
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "复制",
                    tint = DshColors.TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

internal fun formatTimestamp(ts: Long): String {
    val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
    return fmt.format(Date(ts))
}
