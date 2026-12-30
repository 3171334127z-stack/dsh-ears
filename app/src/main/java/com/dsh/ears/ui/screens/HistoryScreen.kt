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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import com.dsh.ears.data.db.TranscriptEntity
import com.dsh.ears.ui.theme.DshColors

@Composable
fun HistoryScreen(
    entries: List<TranscriptEntity>,
    searchQuery: String,
    languageFilter: String,
    rollingSummary: String,
    onSearchChange: (String) -> Unit,
    onLanguageFilterChange: (String) -> Unit,
    onCopyContextJson: () -> Unit,
    onDeleteEntry: (String) -> Unit,
    onClearAll: () -> Unit,
    onCopyToast: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var showClearDialog by remember { mutableStateOf(false) }

    val filtered = remember(entries, searchQuery, languageFilter) {
        entries.filter { item ->
            val matchLang = languageFilter == "all" || item.language.equals(languageFilter, ignoreCase = true)
            val matchQuery = searchQuery.isBlank() || item.text.contains(searchQuery.trim(), ignoreCase = true)
            matchLang && matchQuery
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "转写历史与上下文",
                        style = MaterialTheme.typography.headlineSmall,
                        color = DshColors.TextPrimary,
                    )
                    Text(
                        text = "共 ${entries.size} 条本地记录（仅文本，无原始音频）",
                        style = MaterialTheme.typography.bodySmall,
                        color = DshColors.TextSecondary,
                    )
                }
                if (entries.isNotEmpty()) {
                    TextButton(onClick = { showClearDialog = true }) {
                        Text("清空", color = DshColors.Coral)
                    }
                }
            }
        }

        // Export JSON context action
        item {
            OutlinedButton(
                onClick = onCopyContextJson,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, DshColors.Sky.copy(alpha = 0.45f)),
            ) {
                Icon(
                    imageVector = Icons.Outlined.DataObject,
                    contentDescription = null,
                    tint = DshColors.Sky,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text("复制当前 Context Store JSON", color = DshColors.Sky)
            }
        }

        if (rollingSummary.isNotBlank()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DshColors.SurfaceElevated.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, DshColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("当前滚动摘要", style = MaterialTheme.typography.labelSmall, color = DshColors.Mint)
                        Text(rollingSummary, style = MaterialTheme.typography.bodySmall, color = DshColors.TextSecondary)
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("搜索转写内容…", color = DshColors.TextMuted) },
                leadingIcon = {
                    Icon(Icons.Outlined.Search, contentDescription = null, tint = DshColors.TextMuted)
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = DshColors.Mint,
                    unfocusedBorderColor = DshColors.Border,
                    focusedContainerColor = DshColors.Surface,
                    unfocusedContainerColor = DshColors.Surface,
                ),
            )
        }

        item {
            val filters = listOf("all" to "全部", "zh" to "中文", "en" to "EN", "ja" to "日本語")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                filters.forEach { (code, label) ->
                    FilterChip(
                        selected = languageFilter == code,
                        onClick = { onLanguageFilterChange(code) },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = DshColors.MintDim,
                            selectedLabelColor = DshColors.Mint,
                        ),
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = DshColors.Surface,
                    border = BorderStroke(1.dp, DshColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = if (entries.isEmpty()) "暂无保存的转写记录" else "无匹配结果",
                        style = MaterialTheme.typography.bodyMedium,
                        color = DshColors.TextMuted,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
        } else {
            items(filtered, key = { it.id }) { item ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = DshColors.Surface,
                    border = BorderStroke(1.dp, DshColors.Border),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = formatTimestamp(item.timestamp),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = DshColors.TextMuted,
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = DshColors.SkyDim,
                                ) {
                                    Text(
                                        text = item.language.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = DshColors.Sky,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                }
                            }
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = DshColors.TextPrimary,
                            )
                        }
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(item.text))
                                onCopyToast("已复制文本")
                            }
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = "复制",
                                tint = DshColors.TextMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        IconButton(onClick = { onDeleteEntry(item.id) }) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = "删除",
                                tint = DshColors.Coral.copy(alpha = 0.85f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = DshColors.SurfaceElevated,
            title = { Text("清空转写历史？") },
            text = { Text("此操作将永久删除本地数据库中的所有转写文本。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        onClearAll()
                    }
                ) { Text("确认清空", color = DshColors.Coral) }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("取消") }
            },
        )
    }
}
