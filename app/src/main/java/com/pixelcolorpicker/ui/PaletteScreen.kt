package com.pixelcolorpicker.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixelcolorpicker.R
import com.pixelcolorpicker.model.PixelGrid
import com.pixelcolorpicker.ui.components.EmptyState
import com.pixelcolorpicker.ui.components.QuickBar
import com.pixelcolorpicker.ui.icons.AppIcons
import com.pixelcolorpicker.ui.theme.PcpColors
import com.pixelcolorpicker.util.ColorUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material3.Slider
import kotlin.math.floor
import kotlin.math.roundToInt
import com.pixelcolorpicker.ui.theme.inputBoxBorder
import androidx.compose.foundation.layout.aspectRatio

/**
 * 色板页：以网格展示像素化结果每一格的颜色。
 *  - 双向自由滚动（自绘虚拟化，画布再大也不卡）
 *  - 顶部 / 左侧坐标标尺（随滚动同步）
 *  - 格子圆角 + 同色计数（×N）
 *  - 右侧 / 底部快速定位滑块、坐标搜索
 *  - 点击格子复制该格颜色的 HEX
 */
@Composable
fun PaletteScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    // 进入页面时确保完整网格已计算
    LaunchedEffect(viewModel.isPixelated, viewModel.gridDirty) {
        if (viewModel.isPixelated) {
            viewModel.ensurePixelGrid()
        }
    }

    val grid = viewModel.pixelGrid
    var showSearch by remember { mutableStateOf(false) }
    // [第6项] 色板颜色上限对话框
    var showColorCapDialog by remember { mutableStateOf(false) }
    var searchTarget by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (grid != null) {
                        stringResource(R.string.palette_title, "${grid.width}×${grid.height}")
                    } else {
                        stringResource(R.string.tab_palette)
                    },
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            if (grid != null) {
                // [第6项] 色板颜色上限设置
                IconButton(onClick = { showColorCapDialog = true }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = stringResource(R.string.palette_max_colors_title),
                        tint = if (viewModel.paletteMaxColors > 0)
                            MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.palette_hint),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Spacer(Modifier.height(10.dp))

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                !viewModel.isPixelated -> {
                    EmptyState(
                        icon = AppIcons.Palette,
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
                    PaletteGrid(
                        grid = grid,
                        searchTarget = searchTarget,
                        onSearchConsumed = { searchTarget = null },
                        onCopy = { x, y ->
                            val color = grid.get(x, y)
                            val hex = ColorUtils.toHexRgb(color)
                            copyToClipboard(context, hex)
                            Toast.makeText(
                                context,
                                context.getString(R.string.palette_copied, hex),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                }
            }
        }
    }

    if (showColorCapDialog) {
        ColorCapDialog(
            current = viewModel.paletteMaxColors,
            onDismiss = { showColorCapDialog = false },
            onConfirm = {
                viewModel.updatePaletteMaxColors(it)
                showColorCapDialog = false
            },
        )
    }

}

/**
 * 虚拟化 2D 网格：
 *  - 顶部 X 标尺 + 左侧 Y 标尺（随滚动同步）
 *  - 用一个透明的"滚动占位"提供滚动范围
 *  - 覆盖层 Canvas 只绘制可视区域内的格子
 *  - 右侧 / 底部快速定位滑块
 */
@Composable
private fun PaletteGrid(
    grid: PixelGrid,
    searchTarget: Pair<Int, Int>?,
    onSearchConsumed: () -> Unit,
    onCopy: (x: Int, y: Int) -> Unit,
) {
    val density = LocalDensity.current
    // 格子尺寸统一为「999×999 时的尺寸」（不随画布比例变化）
    val cellDp = remember(density) {
        val d = density.density.coerceAtLeast(0.5f)
        (210_000f / (999f * d)).coerceIn(24f, 76f)
    }
    val cellPx = with(density) { cellDp.dp.toPx() }
    // [自由滑动 + 惯性] 不用 ScrollState（它必须挂在 scrollable 容器上才有 maxValue，
    // 而 horizontalScroll+verticalScroll 嵌套会锁死单方向手势）。
    // 改为自己维护两个偏移量：锚点 + 拖拽偏移 + 惯性动画。
    //
    // [修「滑块拉到底也到不了头」] 旧代码把内容尺寸 coerceAtMost(20000f).dp.toPx() 截断，
    // 但绘制是按 cellPx * grid.width 算的（999 格 × 46px ≈ 46000px），两者不一致：
    // maxScroll 只有真实内容的一半，滑块拉满 x=1 也只能滚到中间。
    // 现在内容尺寸直接由「真实格数 × cellPx」推导，全程 Float，不会溢出。
    val contentW = grid.width.coerceAtLeast(1) * cellPx
    val contentH = grid.height.coerceAtLeast(1) * cellPx
    // [修「滑到底最后一行被悬浮导航挡住 / 首行首列贴边被裁」]
    // 根因：旧 maxScroll = 内容尺寸 - 视口尺寸，而视口是全高绘制的，
    // 悬浮底部导航只是叠在它上面的覆盖层——滑到上限时最后一行底边正好
    // 落在屏幕最底部，必然被导航盖住，再也滑不动。
    // 修法：给内容四周加内边距并计入可滚动范围（等价于滚动容器的
    // contentPadding）：底部留出导航高度（约 74dp）+ 导航栏 inset
    // （约 17dp）+ 间距，取 116dp，滑到底时最后一行完整落在导航上方；
    // 左/上/右各留 6dp，首行首列与末列不贴边、不被标尺/滑块列裁切。
    val startPadPx = with(density) { 6.dp.toPx() }
    val topPadPx = with(density) { 6.dp.toPx() }
    val endPadPx = with(density) { 6.dp.toPx() }
    val bottomPadPx = with(density) { 116.dp.toPx() }
    val totalW = startPadPx + contentW + endPadPx
    val totalH = topPadPx + contentH + bottomPadPx
    var maxScrollX by remember { mutableFloatStateOf(0f) }
    var maxScrollY by remember { mutableFloatStateOf(0f) }
    val oxState = remember { Animatable(0f) }
    val oyState = remember { Animatable(0f) }
    val dragScope = rememberCoroutineScope()
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var highlight by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // [修「滑到底 X/Y 显示 994/991 不是 999/999」]
    // 根因：X/Y 输入框原来直接由滚动偏移推导「左上角可见格」
    // （scroll/cell+1）。滑到最底时左上角本来就是 X994/Y991
    // （视口能看见 6 列 × 9 行），所以输入框永远到不了 999，
    // 跳转到 (999,999) 时居中定位被 maxScroll 夹住也会被改回 994/991。
    // 修法：引入「锚点格」作为 X/Y 输入、高亮框、缩略图指针的共同语义：
    //  - 输入跳转 / 搜索 / 点缩略图 / 点格子：锚点 = 目标格；
    //  - 手动拖动 / 惯性 / 快速滑杆：锚点 = 视口中心格，
    //    滚到最左/上吸附第 1 格、滚到最右/下吸附最后一格（999）。
    // 这样滑到底、跳转到 (999,999) 都显示 999/999 且高亮在 (999,999)，
    // 普通滚动时输入与缩略图指针也始终指向同一格。
    var anchor by remember(grid.width, grid.height) {
        mutableStateOf(1 to 1)
    }
    fun updateAnchorFromScroll(ox: Float, oy: Float) {
        anchor = paletteAnchorCoord(
            scroll = ox, pad = startPadPx, viewport = viewportSize.width.toFloat(),
            cellPx = cellPx, maxScroll = maxScrollX, count = grid.width,
        ) to paletteAnchorCoord(
            scroll = oy, pad = topPadPx, viewport = viewportSize.height.toFloat(),
            cellPx = cellPx, maxScroll = maxScrollY, count = grid.height,
        )
    }
    // 惯性衰减动画：松手后按速度继续滑动并逐渐停下
    fun flingBy(vx: Float, vy: Float) {
        dragScope.launch {
            val decay = 0.94f
            var sx = vx
            var sy = vy
            while (kotlin.math.abs(sx) > 8f || kotlin.math.abs(sy) > 8f) {
                val nx = (oxState.value - sx).coerceIn(0f, maxScrollX)
                val ny = (oyState.value - sy).coerceIn(0f, maxScrollY)
                oxState.snapTo(nx)
                oyState.snapTo(ny)
                updateAnchorFromScroll(nx, ny)
                sx *= decay
                sy *= decay
                delay(16)
            }
        }
    }
    val scope = dragScope

    // [修 maxScroll 过期] 旧代码只在内层 Box 的 onSizeChanged 里算 maxScroll，
    // 但换网格（如 999→小画布或反之）时视口尺寸不变、回调不触发，
    // maxScroll 会停留在旧网格的值（滑不到头 / 能滑进空白）。
    // 改为内容尺寸或视口任一变化都重算。
    LaunchedEffect(totalW, totalH, viewportSize) {
        if (viewportSize.width > 0) {
            maxScrollX = (totalW - viewportSize.width).coerceAtLeast(0f)
        }
        if (viewportSize.height > 0) {
            maxScrollY = (totalH - viewportSize.height).coerceAtLeast(0f)
        }
    }
    // 网格变小 / 视口变大后，已有偏移可能超出新上限，夹回范围内
    LaunchedEffect(maxScrollX, maxScrollY) {
        if (oxState.value > maxScrollX) oxState.snapTo(maxScrollX)
        if (oyState.value > maxScrollY) oyState.snapTo(maxScrollY)
    }

    // 文字画笔
    val hexPaint = remember(density) {
        Paint().apply {
            isAntiAlias = true
            textSize = with(density) { 10f.sp.toPx() }
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
        }
    }
    val coordPaint = remember(density) {
        Paint().apply {
            isAntiAlias = true
            textSize = with(density) { 9f.sp.toPx() }
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
        }
    }

    // 标尺画笔
    val rulerColor = MaterialTheme.colorScheme.onSurfaceVariant
    val rulerPaint = remember(density, rulerColor) {
        Paint().apply {
            isAntiAlias = true
            textSize = with(density) { 8f.sp.toPx() }
            textAlign = Paint.Align.CENTER
            color = android.graphics.Color.argb(
                (rulerColor.alpha * 255).toInt(),
                (rulerColor.red * 255).toInt(),
                (rulerColor.green * 255).toInt(),
                (rulerColor.blue * 255).toInt(),
            )
        }
    }

    // 搜索跳转 + 短暂高亮
    LaunchedEffect(searchTarget) {
        val target = searchTarget ?: return@LaunchedEffect
        val vw = if (viewportSize.width > 0) viewportSize.width else 1200
        val vh = if (viewportSize.height > 0) viewportSize.height else 1600
        val cx = (startPadPx + target.first * cellPx + cellPx / 2f - vw / 2f)
        val cy = (topPadPx + target.second * cellPx + cellPx / 2f - vh / 2f)
        oxState.animateTo(cx.coerceIn(0f, maxScrollX))
        oyState.animateTo(cy.coerceIn(0f, maxScrollY))
        highlight = target
        // 搜索目标即锚点（target 为 0-based，输入框为 1-based）
        anchor = (target.first + 1).coerceIn(1, grid.width) to
            (target.second + 1).coerceIn(1, grid.height)
        onSearchConsumed()
        delay(2600)
        highlight = null
    }

    val rulerW = 28.dp
    val rulerH = 22.dp

    Column(modifier = Modifier.fillMaxSize()) {
        // ---------- 预览区：左半 = 缩略图；右半 = 说明 + 坐标定位 ----------
        Box(modifier = Modifier.padding(horizontal = 16.dp)) {
        MinimapArea(
            grid = grid,
            anchorX = anchor.first,
            anchorY = anchor.second,
            onSeek = { fx, fy ->
                // 点/拖缩略图：锚点 = 指针所指的格（右下角正好 999,999），
                // 滚动按同一比例定位，两者一致。
                anchor = (1 + (fx * (grid.width - 1)).roundToInt())
                    .coerceIn(1, grid.width) to
                    (1 + (fy * (grid.height - 1)).roundToInt())
                        .coerceIn(1, grid.height)
                highlight = (anchor.first - 1) to (anchor.second - 1)
                scope.launch {
                    oxState.snapTo((fx * maxScrollX).coerceIn(0f, maxScrollX))
                    oyState.snapTo((fy * maxScrollY).coerceIn(0f, maxScrollY))
                }
            },
            onGoTo = { x, y ->
                // 输入跳转：锚点与高亮先定为目标格（即使居中滚动被
                // maxScroll 夹住，如 (999,999)，输入也保持 999/999），
                // 再换算到滚动偏移（尽量居中显示目标格）。
                anchor = x.coerceIn(1, grid.width) to y.coerceIn(1, grid.height)
                highlight = (anchor.first - 1) to (anchor.second - 1)
                scope.launch {
                    val vw = if (viewportSize.width > 0) viewportSize.width else 1000
                    val vh = if (viewportSize.height > 0) viewportSize.height else 1000
                    val cx = startPadPx + (x - 1) * cellPx + cellPx / 2f - vw / 2f
                    val cy = topPadPx + (y - 1) * cellPx + cellPx / 2f - vh / 2f
                    oxState.snapTo(cx.coerceIn(0f, maxScrollX))
                    oyState.snapTo(cy.coerceIn(0f, maxScrollY))
                }
            },
        )
        }
        Spacer(Modifier.height(6.dp))

        // 水平快速滑块（X 标尺上方）
        QuickBar(
            fraction = {
                if (maxScrollX > 0f) (oxState.value / maxScrollX).coerceIn(0f, 1f) else 0f
            },
            thumbFraction = {
                if (totalW > 0f) (viewportSize.width / totalW).coerceIn(0.05f, 1f) else 1f
            },
            onSeek = { ratio ->
                val nx = (ratio * maxScrollX).coerceIn(0f, maxScrollX)
                highlight = null
                updateAnchorFromScroll(nx, oyState.value)
                scope.launch { oxState.snapTo(nx) }
            },
            vertical = false,
            modifier = Modifier
                .fillMaxWidth()
                .height(18.dp)
                .padding(horizontal = 28.dp), // 与网格区对齐（稍缩短）
        )
        // X 标尺行（与网格列对齐）
        Row(modifier = Modifier.fillMaxWidth().height(rulerH)) {
            Spacer(Modifier.width(rulerW))
            XRuler(
                offsetX = oxState.value,
                originPx = startPadPx,
                cellPx = cellPx,
                count = grid.width,
                paint = rulerPaint,
                modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds(),
            )
            Spacer(Modifier.width(rulerW)) // 与右侧滑块列对称
        }
        // 主体：Y 标尺 + 网格区
        Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
            YRuler(
                offsetY = oyState.value,
                originPx = topPadPx,
                cellPx = cellPx,
                count = grid.height,
                paint = rulerPaint,
                modifier = Modifier.width(rulerW).fillMaxHeight().clipToBounds(),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clipToBounds() // 防止滚动的边缘格子溢出画到标尺 / 标题区
                    .onSizeChanged { viewportSize = it }
                    .pointerInput(grid) {
                        detectTapGestures { offset ->
                            val ox = oxState.value + offset.x - startPadPx
                            val oy = oyState.value + offset.y - topPadPx
                            val x = floor(ox / cellPx).toInt()
                            val y = floor(oy / cellPx).toInt()
                            if (x in 0 until grid.width && y in 0 until grid.height) {
                                // 点格子：锚点/高亮跟到这一格，X/Y 输入同步
                                anchor = (x + 1) to (y + 1)
                                highlight = x to y
                                onCopy(x, y)
                            }
                        }
                    }
            ) {
                // [自由滑动] 偏移量由 oxState / oyState 驱动，绘制层自己裁剪，
                // 因此任意位置都不会出现「色块消失」；松手后带惯性减速。
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(grid, contentW, contentH) {
                            var vx = 0f
                            var vy = 0f
                            detectDragGestures(
                                onDragStart = { vx = 0f; vy = 0f },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    vx = dragAmount.x
                                    vy = dragAmount.y
                                    highlight = null
                                    val nx = (oxState.value - dragAmount.x)
                                        .coerceIn(0f, maxScrollX)
                                    val ny = (oyState.value - dragAmount.y)
                                        .coerceIn(0f, maxScrollY)
                                    updateAnchorFromScroll(nx, ny)
                                    dragScope.launch {
                                        oxState.snapTo(nx)
                                        oyState.snapTo(ny)
                                    }
                                },
                                onDragEnd = { flingBy(vx * 1.6f, vy * 1.6f) },
                            )
                        }
                ) {

                // 绘制层
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val viewportW = size.width
                    val viewportH = size.height

                    val ox = oxState.value
                    val oy = oyState.value

                    val firstX = floor((ox - startPadPx) / cellPx).toInt().coerceIn(0, grid.width - 1)
                    val firstY = floor((oy - topPadPx) / cellPx).toInt().coerceIn(0, grid.height - 1)
                    val lastX = floor((ox + viewportW - startPadPx) / cellPx).toInt().coerceIn(0, grid.width - 1)
                    val lastY = floor((oy + viewportH - topPadPx) / cellPx).toInt().coerceIn(0, grid.height - 1)

                    // 文字实际宽度放得下时才显示（大网格格子小，自动隐藏文字）
                    val textThreshold = maxOf(
                        hexPaint.measureText("#FFFFFF"),
                        coordPaint.measureText("(999,999)"),
                    ) + 16f
                    val showText = cellPx >= textThreshold

                    val pad = cellPx * 0.05f
                    val corner = CornerRadius(cellPx * 0.16f)

                    for (y in firstY..lastY) {
                        for (x in firstX..lastX) {
                            val left = startPadPx + x * cellPx - ox
                            val top = topPadPx + y * cellPx - oy
                            val color = grid.get(x, y)

                            // 色块（圆角）
                            drawRoundRect(
                                color = Color(color),
                                topLeft = Offset(left + pad, top + pad),
                                size = Size(cellPx - pad * 2, cellPx - pad * 2),
                                cornerRadius = corner,
                            )

                            if (showText) {
                                val hex = ColorUtils.toHexRgb(color)
                                val textColor = ColorUtils.contrastingText(color)
                                val textArgb = android.graphics.Color.argb(
                                    (textColor.alpha * 255).toInt(),
                                    (textColor.red * 255).toInt(),
                                    (textColor.green * 255).toInt(),
                                    (textColor.blue * 255).toInt(),
                                )
                                drawIntoCanvas { canvas ->
                                    val cx = left + cellPx / 2f
                                    hexPaint.color = textArgb
                                    coordPaint.color = textArgb
                                    canvas.nativeCanvas.drawText(
                                        hex,
                                        cx,
                                        top + cellPx * 0.36f,
                                        hexPaint,
                                    )
                                    canvas.nativeCanvas.drawText(
                                        "(${x + 1},${y + 1})",
                                        cx,
                                        top + cellPx * 0.56f,
                                        coordPaint,
                                    )
                                    // 同色计数（出现 ≥2 次时显示）
                                    val cnt = grid.countOf(color)
                                    if (cnt >= 2) {
                                        canvas.nativeCanvas.drawText(
                                            "×$cnt",
                                            cx,
                                            top + cellPx * 0.76f,
                                            coordPaint,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 搜索高亮框
                    highlight?.let { (hx, hy) ->
                        if (hx in firstX..lastX && hy in firstY..lastY) {
                            val l = startPadPx + hx * cellPx - ox
                            val t = topPadPx + hy * cellPx - oy
                            drawRoundRect(
                                color = PcpColors.TextPrimary,
                                topLeft = Offset(l + pad, t + pad),
                                size = Size(cellPx - pad * 2, cellPx - pad * 2),
                                cornerRadius = corner,
                                style = Stroke(width = 3.dp.toPx()),
                            )
                        }
                    }
                }
                }
            }
            // 右侧固定滑块列（与 Y 标尺对称）
            QuickBar(
                fraction = {
                    if (maxScrollY > 0f) (oyState.value / maxScrollY).coerceIn(0f, 1f) else 0f
                },
                thumbFraction = {
                    if (totalH > 0f) (viewportSize.height / totalH).coerceIn(0.05f, 1f) else 1f
                },
                onSeek = { ratio ->
                    val ny = (ratio * maxScrollY).coerceIn(0f, maxScrollY)
                    highlight = null
                    updateAnchorFromScroll(oxState.value, ny)
                    scope.launch { oyState.snapTo(ny) }
                },
                vertical = true,
                modifier = Modifier
                    .width(rulerW)
                    .fillMaxHeight()
                    .clipToBounds()
                    .padding(bottom = 110.dp), // 底部留出手势条 / 弧角区域，保证全程可拖
            )
        }
    }
}

/** X 标尺：显示列号（随水平滚动同步）。 */
@Composable
private fun XRuler(
    offsetX: Float,
    originPx: Float,
    cellPx: Float,
    count: Int,
    paint: Paint,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        if (count > 0 && cellPx > 0f) {
            val ox = offsetX
            val first = floor((ox - originPx) / cellPx).toInt().coerceIn(0, count - 1)
            val last = floor((ox + size.width - originPx) / cellPx).toInt().coerceIn(0, count - 1)
            val baseline = size.height * 0.72f
            for (x in first..last) {
                val cx = originPx + x * cellPx - ox + cellPx / 2f
                drawIntoCanvas { c ->
                    c.nativeCanvas.drawText("X${x + 1}", cx, baseline, paint)
                }
            }
        }
    }
}

/** Y 标尺：显示行号（随垂直滚动同步）。 */
@Composable
private fun YRuler(
    offsetY: Float,
    originPx: Float,
    cellPx: Float,
    count: Int,
    paint: Paint,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        if (count > 0 && cellPx > 0f) {
            val oy = offsetY
            val first = floor((oy - originPx) / cellPx).toInt().coerceIn(0, count - 1)
            val last = floor((oy + size.height - originPx) / cellPx).toInt().coerceIn(0, count - 1)
            val baselineOffset = paint.textSize * 0.36f
            for (y in first..last) {
                val cy = originPx + y * cellPx - oy + cellPx / 2f
                drawIntoCanvas { c ->
                    c.nativeCanvas.drawText("Y${y + 1}", size.width / 2f, cy + baselineOffset, paint)
                }
            }
        }
    }
}

/** 坐标搜索对话框：输入 X / Y（1-based），确认后跳转。 */
@Composable
private fun CoordinateSearchDialog(
    maxX: Int,
    maxY: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    var textX by remember { mutableStateOf("") }
    var textY by remember { mutableStateOf("") }
    val x = textX.toIntOrNull()
    val y = textY.toIntOrNull()
    val valid = x != null && y != null && x in 1..maxX && y in 1..maxY

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.palette_search_title)) },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = textX,
                    onValueChange = { textX = it.filter { c -> c.isDigit() }.take(3) },
                    label = { Text("X") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = textY,
                    onValueChange = { textY = it.filter { c -> c.isDigit() }.take(3) },
                    label = { Text("Y") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val xx = x
                    val yy = y
                    if (xx != null && yy != null && xx in 1..maxX && yy in 1..maxY) {
                        onConfirm(xx, yy)
                    }
                },
                enabled = valid,
            ) { Text(stringResource(R.string.action_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * 虚拟占位组件：向父级报告指定尺寸（用于滚动范围计算），
 * 但不通过 Modifier.size 创建 fixed Constraints，
 * 从而绕过 Compose 布局约束的 32766px 硬上限（大网格必需）。
 */
@Composable
private fun VirtualSpacer(width: Dp, height: Dp) {
    Layout(content = {}) { _, _ ->
        layout(width.roundToPx(), height.roundToPx()) {}
    }
}

/** 复制文本到剪贴板。 */
internal fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("palette", text))
}

/** [第6项] 色板颜色上限对话框。 */
@Composable
private fun ColorCapDialog(
    current: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var text by remember { mutableStateOf(if (current > 0) current.toString() else "") }
    val parsed = text.toIntOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.palette_max_colors_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.palette_max_colors_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text(stringResource(R.string.palette_max_colors_title)) },
                    placeholder = { Text(stringResource(R.string.palette_max_colors_unlimited)) },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // 空输入 = 不限制（0）
                onConfirm(parsed ?: 0)
            }) {
                Text(stringResource(R.string.action_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * 预览区：
 *   左：像素画缩略图（框按图片真实比例，无黑边；圆形指针；点击/拖动定位）
 *   右上：说明
 *   右下：X / Y 坐标（点击弹出滑杆输入）
 */
@Composable
private fun MinimapArea(
    grid: PixelGrid,
    anchorX: Int,
    anchorY: Int,
    onSeek: (fx: Float, fy: Float) -> Unit,
    onGoTo: (x: Int, y: Int) -> Unit,
) {
    val thumb = remember(grid) {
        try {
            android.graphics.Bitmap.createBitmap(
                grid.width, grid.height, android.graphics.Bitmap.Config.ARGB_8888,
            ).apply { setPixels(grid.pixels, 0, grid.width, 0, 0, grid.width, grid.height) }
        } catch (t: Throwable) { null }
    }

    // 预览框尺寸跟随图片真实比例（不再固定 1/2 宽 + 黑边）
    val boxH = 96.dp
    val aspect = grid.width.toFloat() / grid.height.coerceAtLeast(1)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(boxH),
    ) {
        // 左：缩略图（宽高按图片比例，见下方 onSizeChanged 修正）
        Box(
            modifier = Modifier
                .fillMaxHeight()
                // [修「打开色板页有概率闪退」] 根因是这里用 aspectRatio(aspect)：
                // 极端比例（如 999×1）时 aspect=999，matchHeightConstraintsFirst 会
                // 反推出 高度×999 的宽度约束 → "Can't represent a width of 1320 and
                // height of 1318680 in Constraints" 直接抛 IllegalArgumentException。
                // 改为用自定义 layout 手动算：按比例算宽高，并把结果夹紧到父级约束内，
                // 保证任何比例（1×999 / 999×1）都不会产生超限约束。
                .layout { measurable, constraints ->
                    val maxW = constraints.maxWidth.coerceAtLeast(0)
                    val maxH = constraints.maxHeight.coerceAtLeast(0)
                    val h = maxH
                    val wByH = (h * aspect).toInt()
                    // 宽度超限时反算高度（contain 语义）
                    val (w, hh) = if (maxW in 1..wByH) {
                        val w2 = maxW
                        val h2 = (w2 / aspect).toInt()
                        w2 to h2
                    } else {
                        wByH.coerceAtLeast(0) to h
                    }
                    val safeW = w.coerceIn(0, maxW)
                    val safeH = hh.coerceIn(0, maxH)
                    val placeable = measurable.measure(
                        androidx.compose.ui.unit.Constraints.fixed(safeW, safeH),
                    )
                    layout(safeW, safeH) { placeable.placeRelative(0, 0) }
                }
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, PcpColors.InputBorder, RoundedCornerShape(8.dp))
                // 单一手势处理点按+拖动（双 pointerInput 会互相竞争，
                // 与 QuickBar 同类问题）：down/move 都定位并消费。
                .pointerInput(grid) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        onSeek(
                            (down.position.x / size.width).coerceIn(0f, 1f),
                            (down.position.y / size.height).coerceIn(0f, 1f),
                        )
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes
                                .firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            change.consume()
                            onSeek(
                                (change.position.x / size.width).coerceIn(0f, 1f),
                                (change.position.y / size.height).coerceIn(0f, 1f),
                            )
                        }
                    }
                },
        ) {
            if (thumb != null) {
                Image(
                    bitmap = remember(thumb) { thumb.asImageBitmap() },
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds,   // 框已同比例，铺满即可，不会变形也不会留黑边
                    filterQuality = FilterQuality.None,
                )
            }
            // 圆形指针（小圆，表示锚点格，与 X/Y 输入、高亮框同一格）
            Canvas(Modifier.fillMaxSize()) {
                if (size.width <= 0f || size.height <= 0f) return@Canvas
                if (grid.width <= 0 || grid.height <= 0) return@Canvas
                val cxRatio = (anchorX - 0.5f) / grid.width
                val cyRatio = (anchorY - 0.5f) / grid.height
                val px = cxRatio.coerceIn(0f, 1f) * size.width
                val py = cyRatio.coerceIn(0f, 1f) * size.height
                val r = 3.dp.toPx()
                drawCircle(
                    color = Color.Black.copy(alpha = 0.35f),
                    radius = r + 0.75.dp.toPx(),
                    center = Offset(px, py),
                )
                drawCircle(
                    color = Color.White,
                    radius = r,
                    center = Offset(px, py),
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        // 右：说明 + 坐标
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.palette_preview_desc),
                style = MaterialTheme.typography.bodySmall,
                color = PcpColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "X",
                    style = MaterialTheme.typography.labelMedium,
                    color = PcpColors.TextSecondary,
                    modifier = Modifier.width(16.dp),
                )
                NumBox(
                    value = anchorX.coerceIn(1, grid.width),
                    max = grid.width,
                    onCommit = { onGoTo(it, anchorY) },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Y",
                    style = MaterialTheme.typography.labelMedium,
                    color = PcpColors.TextSecondary,
                    modifier = Modifier.width(16.dp),
                )
                NumBox(
                    value = anchorY.coerceIn(1, grid.height),
                    max = grid.height,
                    onCommit = { onGoTo(anchorX, it) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 与编码页一致的数值框：点击弹出「滑杆 + 数字」对话框。 */
@Composable
private fun NumBox(
    value: Int,
    max: Int,
    onCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var show by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .inputBoxBorder(radius = 9.dp)
            .clickable { show = true },
        contentAlignment = Alignment.Center,
    ) {
        Text(value.toString(), style = MaterialTheme.typography.labelLarge)
    }
    if (show) {
        var text by remember { mutableStateOf(value.toString()) }
        var slider by remember { mutableStateOf(value.toFloat()) }
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text("1 - $max") },
            text = {
                Column {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { raw ->
                            text = raw.filter { it.isDigit() }.take(3)
                            text.toIntOrNull()?.let { if (it in 1..max) slider = it.toFloat() }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Spacer(Modifier.height(8.dp))
                    Slider(
                        value = slider.coerceIn(1f, max.toFloat()),
                        onValueChange = {
                            slider = it
                            text = it.roundToInt().coerceIn(1, max).toString()
                        },
                        valueRange = 1f..max.toFloat(),
                        steps = (max - 2).coerceIn(0, 60),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    text.toIntOrNull()?.let { onCommit(it.coerceIn(1, max)) }
                    show = false
                }) { Text(stringResource(R.string.action_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { show = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/**
 * 手动滚动时某一轴的锚点坐标（1-based）：视口中心所在格，
 * 但滚到最左/上吸附第 1 格、滚到最右/下吸附最后一格。
 *
 * 这是「滑到底显示 999 而不是左上角的 994」的关键：中心格在
 * 末端也只是 996 左右，必须靠末端吸附才能与「已到最后一格」
 * 的用户感知一致；起始端同理吸附 1。内容放得下（maxScroll=0）
 * 时返回 1。
 */
internal fun paletteAnchorCoord(
    scroll: Float,
    pad: Float,
    viewport: Float,
    cellPx: Float,
    maxScroll: Float,
    count: Int,
): Int {
    if (count <= 1 || cellPx <= 0f) return 1
    if (maxScroll <= 0f || scroll <= 0.5f) return 1
    if (scroll >= maxScroll - 0.5f) return count
    val centerCell = floor((scroll - pad + viewport / 2f) / cellPx).toInt() + 1
    return centerCell.coerceIn(1, count)
}
