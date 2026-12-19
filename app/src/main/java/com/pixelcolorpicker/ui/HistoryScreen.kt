package com.pixelcolorpicker.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixelcolorpicker.R
import com.pixelcolorpicker.ui.theme.PcpColors
import com.pixelcolorpicker.ui.theme.glowCardBorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 保存历史界面：展示保存时间 + 预览图；可删除、点击进入编辑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<HistoryEntry?>(null) }
    // 载入到首页的二次确认
    var pendingImport by remember { mutableStateOf<HistoryEntry?>(null) }

    // ---------- 多选删除 ----------
    // 进入：顶栏「多选」按钮，或长按任意一条（长按的那条自动选中）。
    // 多选模式下点按切换选中（不再载入/看详情/单删），底部栏批量删除（二次确认）。
    var selectionMode by remember { mutableStateOf(false) }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    val entries = viewModel.historyEntries
    val allSelected = entries.isNotEmpty() &&
        entries.all { it.file.absolutePath in selectedPaths }

    fun exitSelection() {
        selectionMode = false
        selectedPaths = emptySet()
    }
    fun toggleSelected(entry: HistoryEntry) {
        val path = entry.file.absolutePath
        selectedPaths = if (path in selectedPaths) selectedPaths - path else selectedPaths + path
    }

    // 列表变化（删除/刷新）后剔除已不存在的选中项；列表空了自动退出多选
    LaunchedEffect(entries.map { it.file.absolutePath }) {
        val alive = entries.mapTo(HashSet()) { it.file.absolutePath }
        if (selectedPaths.any { it !in alive }) {
            selectedPaths = selectedPaths.intersect(alive)
        }
        if (entries.isEmpty() && selectionMode) exitSelection()
    }
    // 多选模式下按返回键先退出多选，而不是离开历史页
    BackHandler(enabled = selectionMode) { exitSelection() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (selectionMode) {
                            stringResource(R.string.history_selected_count, selectedPaths.size)
                        } else {
                            stringResource(R.string.editor_history)
                        }
                    )
                },
                navigationIcon = {
                    if (selectionMode) {
                        IconButton(onClick = { exitSelection() }) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource(R.string.action_cancel),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    } else {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.action_back),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                },
                actions = {
                    if (selectionMode) {
                        TextButton(onClick = {
                            selectedPaths = if (allSelected) {
                                emptySet()
                            } else {
                                entries.mapTo(HashSet()) { it.file.absolutePath }
                            }
                        }) {
                            Text(
                                stringResource(
                                    if (allSelected) R.string.history_deselect_all
                                    else R.string.history_select_all
                                )
                            )
                        }
                    } else if (entries.isNotEmpty()) {
                        TextButton(onClick = { selectionMode = true }) {
                            Text(stringResource(R.string.history_select))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            if (selectionMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { exitSelection() },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(
                        onClick = { showBatchDeleteConfirm = true },
                        enabled = selectedPaths.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (selectedPaths.isEmpty()) {
                                stringResource(R.string.history_delete_selected)
                            } else {
                                stringResource(
                                    R.string.history_delete_selected_count,
                                    selectedPaths.size,
                                )
                            }
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.editor_history_empty),
                    color = PcpColors.TextSecondary,
                    fontSize = 14.sp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(entries, key = { it.file.absolutePath }) { entry ->
                    HistoryItemCard(
                        entry = entry,
                        selectionMode = selectionMode,
                        selected = entry.file.absolutePath in selectedPaths,
                        onClick = {
                            if (selectionMode) toggleSelected(entry) else pendingImport = entry
                        },
                        onLongClick = {
                            if (!selectionMode) {
                                selectionMode = true
                                selectedPaths = setOf(entry.file.absolutePath)
                            } else {
                                toggleSelected(entry)
                            }
                        },
                        onDelete = { pendingDelete = entry },
                        onShowDetail = { viewModel.openHistoryDetail(entry) },
                    )
                }
            }
        }
    }

    // 批量删除：二次确认（与单条删除同款文案风格，标题带数量）
    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = {
                Text(
                    stringResource(
                        R.string.history_delete_selected_title,
                        selectedPaths.size,
                    )
                )
            },
            text = { Text(stringResource(R.string.history_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    val toDelete = entries.filter { it.file.absolutePath in selectedPaths }
                    showBatchDeleteConfirm = false
                    viewModel.deleteHistoryEntries(toDelete)
                    exitSelection()
                }) {
                    Text(
                        stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (pendingDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.history_delete_title)) },
            text = { Text(stringResource(R.string.history_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete?.let { viewModel.deleteHistoryEntry(it) }
                    pendingDelete = null
                }) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    // [第4项] 历史详情：像素图 + 该条的编码
    HistoryDetailSheet(viewModel = viewModel)

    // 载入到首页：二次确认
    if (pendingImport != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.history_import_confirm_title)) },
            text = { Text(stringResource(R.string.history_import_confirm_msg)) },
            confirmButton = {
                TextButton(onClick = {
                    val e = pendingImport
                    pendingImport = null
                    if (e != null) viewModel.importHistoryToHome(e)
                }) { Text(stringResource(R.string.action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

/** [第4项] 历史详情弹窗：像素图 + 每条颜色块 + 一键复制编码。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistoryDetailSheet(viewModel: MainViewModel) {
    val entry = viewModel.historyDetail ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    val pixels = viewModel.historyDetailPixels
    val axis = viewModel.historyDetailAxis
    val lineCount = viewModel.historyDetailLineCount()

    // 像素图（最近邻放大，保持像素感）
    val imageBitmap = remember(pixels, entry.file.absolutePath) {
        pixels?.let { px ->
            try {
                android.graphics.Bitmap.createBitmap(
                    px, entry.width, entry.height, android.graphics.Bitmap.Config.ARGB_8888,
                ).asImageBitmap()
            } catch (t: Throwable) {
                null
            }
        }
    }

    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = { viewModel.closeHistoryDetail() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            // 标题行
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.history_detail),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = "${formatHistoryTime(entry.time)}  ·  ${entry.width}×${entry.height}",
                        color = PcpColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (viewModel.historyDetailLoading) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
            } else if (imageBitmap == null) {
                Text(
                    text = stringResource(R.string.history_detail_failed),
                    color = PcpColors.TextSecondary,
                    fontSize = 13.sp,
                )
            } else {
                // 像素图预览（放大 + 最近邻，能看到格子）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(PcpColors.BgCardSecondary),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.None,
                    )
                }

                Spacer(Modifier.height(12.dp))

                // 方向切换
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.code_axis_title),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                    HistoryAxisChip(
                        text = stringResource(R.string.code_axis_column),
                        selected = axis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN,
                        onClick = {
                            viewModel.updateHistoryDetailAxis(
                                com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN,
                            )
                        },
                    )
                    Spacer(Modifier.width(6.dp))
                    HistoryAxisChip(
                        text = stringResource(R.string.code_axis_row),
                        selected = axis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.ROW,
                        onClick = {
                            viewModel.updateHistoryDetailAxis(
                                com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.ROW,
                            )
                        },
                    )
                }

                Spacer(Modifier.height(8.dp))

                // 每条的颜色块 + 复制按钮
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(lineCount) { line ->
                        val colors = remember(pixels, line, axis) {
                            viewModel.historyDetailColors(line)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(PcpColors.BgCardSecondary)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (axis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN) {
                                    stringResource(R.string.code_column, line + 1)
                                } else {
                                    stringResource(R.string.code_row, line + 1)
                                },
                                color = PcpColors.TextSecondary,
                                fontSize = 11.sp,
                                modifier = Modifier.width(52.dp),
                            )
                            Row(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                colors.forEach { c ->
                                    Box(
                                        modifier = Modifier
                                            .size(11.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(Color(c)),
                                    )
                                }
                            }
                            TextButton(
                                onClick = {
                                    val code = viewModel.historyDetailEncode(line)
                                    if (code != null) {
                                        copyToClipboard(context, code)
                                        Toast.makeText(context, R.string.code_copied_simple, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            ) {
                                Text(stringResource(R.string.code_copy), fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryAxisChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary
             else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary
             else MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(text = text, color = fg, fontSize = 12.sp)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HistoryItemCard(
    entry: HistoryEntry,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onShowDetail: () -> Unit,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onLongClick: () -> Unit = {},
) {
    val thumb by produceState<ImageBitmap?>(initialValue = null, entry.file.absolutePath) {
        value = withContext(Dispatchers.IO) { loadThumbnail(entry.file) }
    }
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .glowCardBorder(
                radius = 16.dp,
                backgroundColor = if (selected) PcpColors.AlgorithmSelectedBg
                else PcpColors.BgCardPrimary,
                // 选中：天依蓝内描边（与首页强调色一致）
                accentStroke = if (selected) PcpColors.AccentPurple else null,
                accentStrokeWidth = 2.dp,
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = ripple(color = PcpColors.TextPrimary.copy(alpha = 0.10f)),
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(PcpColors.BgCardSecondary),
            contentAlignment = Alignment.Center,
        ) {
            thumb?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(2.dp),
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.None,
                )
            }
            // 多选选中：缩略图右上角对勾徽标
            if (selectionMode && selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(PcpColors.AccentPurple)
                        .border(1.dp, PcpColors.BgCardPrimary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = formatHistoryTime(entry.time),
                color = PcpColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${entry.width}×${entry.height}",
                color = PcpColors.TextSecondary,
                fontSize = 12.sp,
            )
        }
        if (selectionMode) {
            // 多选模式：复选框代替详情/单删按钮，点卡片任意处同样切换
            Checkbox(
                checked = selected,
                onCheckedChange = { onClick() },
                colors = CheckboxDefaults.colors(
                    checkedColor = PcpColors.AccentPurple,
                    checkmarkColor = Color.White,
                    uncheckedColor = PcpColors.TextSecondary,
                ),
            )
        } else {
            // [第4项] 查看像素图 + 颜色编码详情
            TextButton(onClick = onShowDetail) {
                Text(
                    text = stringResource(R.string.history_detail),
                    color = PcpColors.TextPrimary,
                    fontSize = 12.sp,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = PcpColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** 读取缩略图（采样到 ≤128px）。 */
private fun loadThumbnail(file: java.io.File): ImageBitmap? {
    return try {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > 128 || bounds.outHeight / sample > 128) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
    } catch (t: Throwable) {
        null
    }
}

private fun formatHistoryTime(time: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(time))
