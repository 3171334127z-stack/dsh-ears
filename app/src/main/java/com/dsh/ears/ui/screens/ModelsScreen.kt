package com.dsh.ears.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dsh.ears.asr.ModelCatalog
import com.dsh.ears.asr.ModelInstallState
import com.dsh.ears.asr.ModelSpec
import com.dsh.ears.ui.theme.DshColors

@Composable
fun ModelsScreen(
    vadReady: Boolean,
    modelStates: Map<String, ModelInstallState>,
    selectedModelId: String,
    onDownload: (ModelSpec) -> Unit,
    onImportLocal: (ModelSpec) -> Unit,
    onSelect: (ModelSpec) -> Unit,
    onDelete: (ModelSpec) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "端侧模型管理",
                    style = MaterialTheme.typography.headlineSmall,
                    color = DshColors.TextPrimary,
                )
                Text(
                    text = "仅在您点击「下载」时访问 GitHub Release 并执行 SHA-256 校验，默认零联网。",
                    style = MaterialTheme.typography.bodySmall,
                    color = DshColors.TextSecondary,
                )
            }
        }

        // Bundled Silero VAD card
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = DshColors.Surface,
                border = BorderStroke(
                    1.dp,
                    if (vadReady) DshColors.Mint.copy(alpha = 0.4f) else DshColors.Amber.copy(alpha = 0.4f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Verified,
                        contentDescription = null,
                        tint = if (vadReady) DshColors.Mint else DshColors.Amber,
                        modifier = Modifier.size(22.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Silero VAD 前置门控（内置）",
                            style = MaterialTheme.typography.titleMedium,
                            color = DshColors.TextPrimary,
                        )
                        Text(
                            text = "assets/silero_vad.onnx · 629 KB · SHA-256 ${if (vadReady) "已验证" else "校验失败"}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (vadReady) DshColors.Mint else DshColors.Amber,
                        )
                    }
                }
            }
        }

        items(ModelCatalog.models, key = { it.id }) { spec ->
            val state = modelStates[spec.id] ?: ModelInstallState.NotInstalled
            ModelCard(
                spec = spec,
                state = state,
                isSelected = spec.id == selectedModelId,
                onDownload = { onDownload(spec) },
                onImportLocal = { onImportLocal(spec) },
                onSelect = { onSelect(spec) },
                onDelete = { onDelete(spec) },
            )
        }
    }
}

@Composable
private fun ModelCard(
    spec: ModelSpec,
    state: ModelInstallState,
    isSelected: Boolean,
    onDownload: () -> Unit,
    onImportLocal: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val busy = state is ModelInstallState.Downloading ||
        state is ModelInstallState.Verifying ||
        state is ModelInstallState.Extracting

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = DshColors.Surface,
        border = BorderStroke(1.dp, if (isSelected) DshColors.Mint.copy(alpha = 0.55f) else DshColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = spec.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = DshColors.TextPrimary,
                        )
                        if (isSelected) {
                            Surface(
                                shape = RoundedCornerShape(99.dp),
                                color = DshColors.MintDim,
                            ) {
                                Text(
                                    text = "当前",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = DshColors.Mint,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = "${spec.engineType.displayName} · ${spec.languages} · ${formatMb(spec.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = DshColors.Sky,
                    )
                    Text(
                        text = spec.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = DshColors.TextSecondary,
                    )
                }
            }

            when (state) {
                is ModelInstallState.Downloading -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = DshColors.Mint,
                            trackColor = DshColors.SurfaceElevated,
                        )
                        Text(
                            text = "下载中 ${formatMb(state.downloadedBytes)} / ${formatMb(state.totalBytes)} (${(state.progress * 100).toInt()}%)",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            color = DshColors.TextSecondary,
                        )
                    }
                }

                is ModelInstallState.Verifying -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = DshColors.Sky,
                            trackColor = DshColors.SurfaceElevated,
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = DshColors.Sky,
                        )
                    }
                }

                is ModelInstallState.Extracting -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = DshColors.Amber,
                            trackColor = DshColors.SurfaceElevated,
                        )
                        Text(
                            text = "正在解压模型文件…（已处理 ${state.fileCount} 项）",
                            style = MaterialTheme.typography.labelSmall,
                            color = DshColors.Amber,
                        )
                    }
                }

                is ModelInstallState.Error -> {
                    Text(
                        text = "失败：${state.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = DshColors.Coral,
                    )
                }

                is ModelInstallState.Ready -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CheckCircle,
                            contentDescription = null,
                            tint = DshColors.Mint,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "已就绪 · 占用 ${formatMb(state.sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = DshColors.Mint,
                        )
                    }
                }

                ModelInstallState.NotInstalled -> Unit
            }

            // Action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state is ModelInstallState.Ready) {
                    if (!isSelected) {
                        Button(
                            onClick = onSelect,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DshColors.Mint,
                                contentColor = Color(0xFF052019),
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("设为当前模型", fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "删除模型",
                            tint = DshColors.Coral,
                        )
                    }
                } else {
                    Button(
                        onClick = onDownload,
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DshColors.Mint,
                            contentColor = Color(0xFF052019),
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("下载官方包", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = onImportLocal,
                        enabled = !busy,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, DshColors.Border),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = DshColors.TextPrimary),
                    ) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("导入目录")
                    }
                }
            }
        }
    }
}

private fun formatMb(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))
