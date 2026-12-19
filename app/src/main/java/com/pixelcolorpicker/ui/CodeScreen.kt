package com.pixelcolorpicker.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixelcolorpicker.R
import com.pixelcolorpicker.codec.PaletteCodec
import com.pixelcolorpicker.model.PixelGrid
import com.pixelcolorpicker.ui.components.EmptyState
import com.pixelcolorpicker.ui.components.QuickBar
import kotlinx.coroutines.launch
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.sp
import com.pixelcolorpicker.ui.theme.PcpColors
import kotlin.math.roundToInt
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import com.pixelcolorpicker.ui.theme.inputBoxBorder

/**
 * 编码页：按列生成「18 色板码」（16 个取样像素 + 2 个白色），
 * 与旧版 PixelColorPicker 的 `exportColumn` 完全兼容。
 */
@Composable
fun CodeScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    LaunchedEffect(viewModel.isPixelated, viewModel.gridDirty) {
        if (viewModel.isPixelated) {
            viewModel.ensurePixelGrid()
        }
    }

    val grid = viewModel.pixelGrid

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.code_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(4.dp))
        // [说明文案随模式/方向变化] 特殊16色 → 16+2白；通用18色 → 区间实际色数
        val hintRes = when {
            viewModel.columnMode == com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.SPECIAL_16 &&
                viewModel.sampleAxis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN ->
                R.string.code_hint_col16
            viewModel.columnMode == com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.SPECIAL_16 ->
                R.string.code_hint_row16
            viewModel.sampleAxis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN ->
                R.string.code_hint_col18
            else -> R.string.code_hint_row18
        }
        Text(
            text = stringResource(hintRes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(8.dp))
        // [第5项] 编码模式与每列格数设置
        ColumnCodeSettings(
            mode = viewModel.columnMode,
            startCell = viewModel.columnStartCell,
            endCell = viewModel.columnEndCell,
            axis = viewModel.sampleAxis,
            lineLength = if (viewModel.sampleAxis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN)
                viewModel.displayCanvasHeight else viewModel.displayCanvasWidth,
            onModeChange = { viewModel.updateColumnMode(it) },
            onRangeChange = { a, b -> viewModel.updateColumnRange(a, b) },
            onAxisChange = { viewModel.updateSampleAxis(it) },
            onJumpNext = { viewModel.jumpRangeNext() },
            onJumpPrev = { viewModel.jumpRangePrev() },
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(10.dp))

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                !viewModel.isPixelated -> {
                    EmptyState(
                        icon = ImageVector.vectorResource(R.drawable.old_ic_code),
                        title = stringResource(R.string.empty_title),
                        hint = stringResource(R.string.empty_hint),
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                viewModel.computingGrid || grid == null -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.generating))
                    }
                }
                else -> {
                    val listState = rememberLazyListState()
                    val scope = rememberCoroutineScope()
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                start = 16.dp, end = 44.dp, bottom = 96.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(viewModel.codeLineCount) { line ->
                                ColumnCard(
                                    grid = grid,
                                    column = line,
                                    axis = viewModel.sampleAxis,
                                    mode = viewModel.columnMode,
                                    startCell = viewModel.columnStartCell,
                                    endCell = viewModel.columnEndCell,
                                    onCopy = {
                                        // [第3项] 按当前方向 + 模式 + 格区间编码
                                        val code = PaletteCodec.encodeLine(
                                            pixels = grid.pixels,
                                            width = grid.width,
                                            height = grid.height,
                                            line = line,
                                            mode = viewModel.columnMode,
                                            startCell = viewModel.columnStartCell,
                                            endCell = viewModel.columnEndCell,
                                            axis = viewModel.sampleAxis,
                                        )
                                        copyToClipboard(context, code)
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.code_copied, line + 1),
                                            Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                                )
                            }
                        }
                        // 右侧快速定位滑块
                        // [修「小滑杆拖不动」] 三处问题叠加：
                        // 1) 总数写死 grid.width：按行模式条数是 grid.height，
                        //    矩形/极端画布（如 1×999 按行）seek 永远落到第 0 条；
                        // 2) 每次拖动事件都新 launch 一个 scrollToItem，多个
                        //    协程互相取消/抢滚动互斥锁，拖动中列表基本不动；
                        // 3) seek 映射 ratio*(total-1) 与 fraction 的
                        //    firstVisible/(total-visible) 不互逆，thumb 跳位。
                        // 修法：总数用 codeLineCount；seek 只保留最新一个任务；
                        // seek 与 fraction 用同一套 maxFirst 映射互逆。
                        var seekJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                        QuickBar(
                            fraction = {
                                val info = listState.layoutInfo
                                val total = info.totalItemsCount
                                val visible = info.visibleItemsInfo.size
                                val maxFirst = (total - visible).coerceAtLeast(0)
                                if (maxFirst <= 0) 0f
                                else (listState.firstVisibleItemIndex.toFloat() / maxFirst).coerceIn(0f, 1f)
                            },
                            thumbFraction = {
                                val total = viewModel.codeLineCount
                                val visible = listState.layoutInfo.visibleItemsInfo.size
                                if (total <= 0) 1f else (visible.toFloat() / total).coerceIn(0.05f, 1f)
                            },
                            onSeek = { ratio ->
                                val total = viewModel.codeLineCount.coerceAtLeast(1)
                                val visible = listState.layoutInfo.visibleItemsInfo.size
                                    .coerceAtLeast(1)
                                val maxFirst = (total - visible).coerceAtLeast(0)
                                // 拖到最底直接去最后一条（列表自动收敛到真实底部，
                                // 含底部留白）；其余位置与 fraction 互逆映射。
                                val target = if (ratio >= 0.999f) {
                                    total - 1
                                } else {
                                    (ratio * maxFirst).roundToInt().coerceIn(0, maxFirst)
                                }
                                seekJob?.cancel()
                                seekJob = scope.launch {
                                    listState.scrollToItem(target)
                                }
                            },
                            vertical = true,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .fillMaxHeight()
                                .width(20.dp)
                                .padding(top = 4.dp, bottom = 110.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnCard(
    grid: PixelGrid,
    column: Int,
    axis: com.pixelcolorpicker.codec.PaletteCodec.SampleAxis,
    mode: com.pixelcolorpicker.codec.PaletteCodec.ColumnMode,
    startCell: Int,
    endCell: Int,
    onCopy: () -> Unit,
) {
    // 按方向 + 模式取色：特殊模式取 16 格 + 2 白；通用模式取区间内格
    val colors = androidx.compose.runtime.remember(grid, column, axis, mode, startCell, endCell) {
        val range = PaletteCodec.sampleRange(
            grid.pixels, grid.width, grid.height, column, startCell, endCell, axis,
        )
        if (mode == com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.SPECIAL_16) {
            val cells = if (range.size == 16) range
                        else PaletteCodec.sampleLineUniform(
                            grid.pixels, grid.width, grid.height, column, 16, axis,
                        )
            cells + intArrayOf(0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt())
        } else range
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (axis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN) {
                    stringResource(R.string.code_column, column + 1)
                } else {
                    stringResource(R.string.code_row, column + 1)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            // 取样颜色小方块（数量随模式变化，尺寸自适应）
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                val boxSize = if (colors.size > 18) 10.dp else 13.dp
                colors.forEach { c ->
                    Box(
                        modifier = Modifier
                            .size(boxSize)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(c)),
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Button(
            onClick = onCopy,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.height(42.dp),
        ) {
            Text(stringResource(R.string.code_copy))
        }
    }
}

@Composable
private fun remember16(grid: PixelGrid, column: Int): IntArray {
    return androidx.compose.runtime.remember(grid, column) {
        PaletteCodec.sampleColumnColors(grid.pixels, grid.width, grid.height, column)
    }
}

/**
 * [第5项] 编码列设置：特殊 16 色 / 通用 18 色切换 + 每列格数。
 */
@Composable
private fun ColumnCodeSettings(
    mode: com.pixelcolorpicker.codec.PaletteCodec.ColumnMode,
    startCell: Int,
    endCell: Int,
    axis: com.pixelcolorpicker.codec.PaletteCodec.SampleAxis,
    lineLength: Int,
    onModeChange: (com.pixelcolorpicker.codec.PaletteCodec.ColumnMode) -> Unit,
    onRangeChange: (Int, Int) -> Unit,
    onAxisChange: (com.pixelcolorpicker.codec.PaletteCodec.SampleAxis) -> Unit,
    onJumpNext: () -> Unit,
    onJumpPrev: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        // ---------- 折叠头（点击展开/收起下方全部设置） ----------
        var expanded by rememberSaveable { mutableStateOf(true) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(vertical = 6.dp),
        ) {
            Text(
                text = stringResource(R.string.code_settings_title),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            // 收起时把当前配置简要显示出来，不用展开也知道现状
            if (!expanded) {
                val modeText = if (mode == com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.SPECIAL_16) {
                    stringResource(R.string.code_mode_special16)
                } else {
                    stringResource(R.string.code_mode_common18)
                }
                val axisText = if (axis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN) {
                    stringResource(R.string.code_axis_column)
                } else {
                    stringResource(R.string.code_axis_row)
                }
                Text(
                    text = "$modeText · $axisText · $startCell~$endCell",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = stringResource(R.string.code_settings_title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }

        if (!expanded) return@Column

        // ---------- 编码模式 ----------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.code_mode_title),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            ModeChip(
                text = stringResource(R.string.code_mode_special16),
                selected = mode == com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.SPECIAL_16,
                onClick = { onModeChange(com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.SPECIAL_16) },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            ModeChip(
                text = stringResource(R.string.code_mode_common18),
                selected = mode == com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.COMMON_18,
                onClick = { onModeChange(com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.COMMON_18) },
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(6.dp))

        // ---------- [第3项] 按列 / 按行 ----------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.code_axis_title),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            // [交换顺序] 按行在前，按列在后
            AxisChip(
                text = stringResource(R.string.code_axis_row),
                selected = axis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.ROW,
                onClick = { onAxisChange(com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.ROW) },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            AxisChip(
                text = stringResource(R.string.code_axis_column),
                selected = axis == com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN,
                onClick = { onAxisChange(com.pixelcolorpicker.codec.PaletteCodec.SampleAxis.COLUMN) },
                modifier = Modifier.weight(1f),
            )
        }

        // ---------- 起止格 + 自动跳转（三行严格对齐） ----------
        // 行结构（左右同高，才能保证「起」对「← 上一段」、「止」对「← 下一段」）：
        //   行1：起止格（共 N 色）      自动跳转
        //   行2：起 − [475] +          ← 上一段
        //   行3：止 − [492] +          ← 下一段
        if (mode == com.pixelcolorpicker.codec.PaletteCodec.ColumnMode.COMMON_18) {
            Spacer(Modifier.height(8.dp))

            val rowH = 34.dp
            val gapH = 8.dp

            // [布局] 左半：起止格（占满一半）；右半：自动跳转（占满另一半）
            // 右侧标题的起始位置要和左侧标题一致：左侧标题前没有间距，
            // 所以右侧标题也要从「右半区起点」开始，且与行2的 Spacer 宽度对齐。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.code_range_title, endCell - startCell + 1),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.code_auto_jump),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(gapH))

            // 行2：「起」对「← 上一段」
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.code_range_from),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.width(22.dp),
                    )
                    StepBtn("−") { onRangeChange((startCell - 1).coerceAtLeast(1), endCell) }
                    NumberField(
                        value = startCell,
                        max = lineLength,
                        onCommit = { onRangeChange(it, endCell) },
                        modifier = Modifier.weight(1f),
                    )
                    StepBtn("+") { onRangeChange((startCell + 1).coerceAtMost(lineLength), endCell) }
                }
                Spacer(Modifier.width(10.dp))
                JumpBtn(
                    text = "← " + stringResource(R.string.code_jump_prev_short),
                    onClick = onJumpPrev,
                    modifier = Modifier.weight(1f).height(rowH),
                )
            }
            Spacer(Modifier.height(gapH))

            // 行3：「止」对「← 下一段」
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.code_range_to),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.width(22.dp),
                    )
                    StepBtn("−") { onRangeChange(startCell, (endCell - 1).coerceAtLeast(startCell)) }
                    NumberField(
                        value = endCell,
                        max = lineLength,
                        onCommit = { onRangeChange(startCell, it) },
                        modifier = Modifier.weight(1f),
                    )
                    StepBtn("+") { onRangeChange(startCell, (endCell + 1).coerceAtMost(lineLength)) }
                }
                Spacer(Modifier.width(10.dp))
                JumpBtn(
                    text = "→ " + stringResource(R.string.code_jump_next_short),
                    onClick = onJumpNext,
                    modifier = Modifier.weight(1f).height(rowH),
                )
            }
        }
    }
}

/**
 * 起止格数值框：点击弹出「滑杆 + 数字输入」对话框（与画布尺寸的修改方式一致）。
 */
@Composable
private fun NumberField(
    value: Int,
    max: Int,
    onCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showDialog by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(34.dp)
            .padding(horizontal = 6.dp)
            .clip(RoundedCornerShape(9.dp))
            .inputBoxBorder(radius = 9.dp)
            .clickable { showDialog = true },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center,
        )
    }

    if (showDialog) {
        RangeValueDialog(
            initial = value,
            max = max.coerceAtLeast(1),
            onDismiss = { showDialog = false },
            onConfirm = {
                onCommit(it)
                showDialog = false
            },
        )
    }
}

/** 滑杆 + 可输入的数字框（复刻画布尺寸的修改体验）。 */
@Composable
private fun RangeValueDialog(
    initial: Int,
    max: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var sliderValue by remember { mutableStateOf(initial.coerceIn(1, max).toFloat()) }
    var text by remember { mutableStateOf(initial.coerceIn(1, max).toString()) }
    val upper = max.coerceAtLeast(1)
    // 画布很大时步进会太多，滑杆步长按范围自适应
    val steps = (upper - 2).coerceIn(0, 60)

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.code_cell_value_title)) },
        text = {
            Column {
                Text(
                    text = "1 - $upper",
                    fontSize = 12.sp,
                    color = PcpColors.TextSecondary,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { raw ->
                        text = raw.filter { it.isDigit() }.take(3)
                        text.toIntOrNull()?.let { v ->
                            if (v in 1..upper) sliderValue = v.toFloat()
                        }
                    },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                    ),
                )
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.Slider(
                    value = sliderValue.coerceIn(1f, upper.toFloat()),
                    onValueChange = { v ->
                        sliderValue = v
                        text = v.roundToInt().coerceIn(1, upper).toString()
                    },
                    valueRange = 1f..upper.toFloat(),
                    steps = steps,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val v = text.toIntOrNull()
                    if (v != null) onConfirm(v.coerceIn(1, upper))
                },
            ) { Text(stringResource(R.string.action_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}


/** 取样方向按钮：与「特殊16色 / 通用18色」同尺寸。 */
@Composable
private fun AxisChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary
             else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary
             else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = fg,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp, horizontal = 4.dp),
    )
}

/** 自动跳转按钮。 */
@Composable
private fun JumpBtn(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .inputBoxBorder(radius = 10.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

@Composable
private fun ModeChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary
             else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary
             else MaterialTheme.colorScheme.onSurfaceVariant
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = fg,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp, horizontal = 4.dp),
    )
}

@Composable
private fun StepBtn(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .wrapContentHeight(Alignment.CenterVertically),
    )
}
