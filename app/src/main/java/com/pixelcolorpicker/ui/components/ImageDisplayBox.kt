package com.pixelcolorpicker.ui.components

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pixelcolorpicker.ui.MainViewModel
import com.pixelcolorpicker.ui.theme.CheckerAvg
import com.pixelcolorpicker.ui.theme.CheckerDark
import com.pixelcolorpicker.ui.theme.CheckerLight
import com.pixelcolorpicker.ui.theme.PcpColors
import com.pixelcolorpicker.ui.theme.PcpDecelerate
import com.pixelcolorpicker.ui.theme.glowCardBorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 首页展示框（复刻旧版预览区）。
 *
 * 结构（与旧版 content_home 的 previewOuter 一致）：
 *   外层：发光细边框卡片（渐变光边 + 圆角 16dp）
 *   内层：深色卡片（#0B0C12，圆角 12dp，四周留 10dp）
 *   内容：图片 / 像素化预览 / 欢迎动画 / 网格覆盖
 *
 * 高度按画布比例做 400ms 动画（复刻旧版 animatePreviewAspect）。
 */
@Composable
fun ImageDisplayBox(
    viewModel: MainViewModel,
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cropped = viewModel.croppedBitmap
    val preview = viewModel.pixelPreview
    val isPixelated = viewModel.isPixelated
    val gridEnabled = viewModel.gridEnabled

    val croppedBitmap = remember(cropped) { cropped?.asImageBitmap() }
    val previewBitmap = remember(preview) { preview?.asImageBitmap() }
    // 缓存底层 Bitmap 引用（避免每帧转换）
    val croppedAndroid = remember(croppedBitmap) { croppedBitmap?.asAndroidBitmap() }
    val previewAndroid = remember(previewBitmap) { previewBitmap?.asAndroidBitmap() }
    // 复用绘制对象（避免每帧分配，减少 GC 卡顿）
    val paintNearest = remember {
        Paint().apply {
            isFilterBitmap = false
            isAntiAlias = false
        }
    }
    val paintSmooth = remember {
        Paint().apply {
            isFilterBitmap = true
            isAntiAlias = true
        }
    }
    val drawMatrix = remember { Matrix() }
    // [v14 根因修复] 以前这里另存了一份 fastBitmap，只有手势回调会写它，
    // 而按钮（方向键/缩放/旋转）走 computePreviewFastSync 只更新 ViewModel 里的
    // reusableFastPreview → 绘制时 fastBitmap 为 null 就回退到 previewAndroid（旧图），
    // 于是「按钮没反应，动一下拖拽才正常」。
    // 现在统一只从 ViewModel 取 fast 预览图，不再有第二份来源。
    // 但后台线程仍需保留（避免在主线程 pixelate 卡 UI）。
    val fastExecutor = remember { java.util.concurrent.Executors.newSingleThreadExecutor() }
    // [性能] 拖动期间的「需要重算」标记 + 常驻消费循环。
    // 用原子变量保证：无论手势触发多少次，队列里最多只有 1 个在跑、1 个待跑。
    val fastDirty = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val fastRunning = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    // 局部函数：标脏后确保循环在跑
    fun fastRenderLoop() {
        if (!fastRunning.compareAndSet(false, true)) return
        fastExecutor.execute {
            try {
                // 只要还有脏标记就继续算；算完立刻清标记，
                // 期间新的手势又标脏的话会再算一轮（合并了中间所有中间态）。
                while (fastDirty.compareAndSet(true, false)) {
                    if (viewModel.computePreviewFastSync()) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            viewModel.bumpPreviewFrame()
                        }
                    }
                }
            } finally {
                fastRunning.set(false)
            }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { fastExecutor.shutdownNow() }
    }

    // 目标高度：按画布宽高比计算（复刻旧版逻辑，限制 40dp ~ 400dp / 屏高 60%）
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenHeightDp = configuration.screenHeightDp.dp
    val maxHeightByScreen = screenHeightDp * 0.6f
    val maxHeight = minOf(400.dp, maxHeightByScreen)
    val minHeight = 40.dp

    var containerWidthPx by remember {
        // 用屏幕宽度估算初始容器宽度（页面左右各 16dp padding），
        // 避免首帧从 40dp 到目标高度的"展开"过程（旧版 immediate 无动画）
        val estimated = (configuration.screenWidthDp.dp - 32.dp)
        mutableStateOf(with(density) { estimated.toPx() })
    }
    val containerWidthDp = with(density) { containerWidthPx.toDp() }
    // 展示框跟随旋转改变比例：displayCanvas 尺寸已随旋转 90°/270°
    // 互换（见 GeneratedCanvas.effectiveSize），这里直接用 高/宽 即可，
    // 不要再手动取倒数（旧版手动倒数 + 输出尺寸不互换，位图被拉伸变形）。
    // 已生成时用生成尺寸快照：改画布尺寸（未重新裁剪）展示框比例不变。
    val rotQuarter = com.pixelcolorpicker.ui.GeneratedCanvas.isQuarterTurn(viewModel.rotation)
    val ratio = viewModel.displayCanvasHeight.toFloat() /
        viewModel.displayCanvasWidth.coerceAtLeast(1)
    val targetHeight: Dp = remember(containerWidthDp, ratio, maxHeight, minHeight) {
        if (containerWidthDp.value <= 0f) {
            minHeight
        } else {
            // 极端比例兜底：保证至少有一条可见的细条（不小于 96dp），同时不超过屏幕 60%
            (containerWidthDp * ratio)
                .coerceIn(maxOf(minHeight, 96.dp), maxHeight)
        }
    }

    // 高度动画（复刻旧版 animatePreviewAspect）：
    // - 初始：从内容高度展开到目标高度（400ms 减速动画）—— 旧版初始就是展开动画
    // - 无图时改画布尺寸：400ms 减速动画
    // - 有图时改画布尺寸：高度保持不变（旧版 imageLoaded && !immediate → return）
    // - 换新图（裁剪回来）：立即设置新高度（旧版 resetPreviewOnNewImage immediate=true）
    // - 动画值在 Modifier.layout 中读取（布局阶段），避免每帧重组
    val heightAnim = remember { Animatable(INITIAL_PREVIEW_HEIGHT.value) }
    var heightInitialized by remember { mutableStateOf(false) }
    // 上一次的旋转方向（横/竖）：旋转导致目标高度变化时框要跟着动画，
    // 不能被「有图时高度保持不变」的旧规则挡住（旧版旋完框还是横的）。
    var lastRotQuarter by remember { mutableStateOf(rotQuarter) }

    LaunchedEffect(targetHeight) {
        if (!heightInitialized) {
            heightInitialized = true
            // [修选图后控制键无效] 已经有图时，直接 snap 到目标高度。
            // 旧版这里跑 400ms 展开动画，期间 Canvas 高度只有 84dp 起步，
            // 拖动/缩放的视觉变化极小，看起来“所有控制键都没用”。
            if (cropped != null) {
                lastRotQuarter = rotQuarter
                heightAnim.snapTo(targetHeight.value)
                viewModel.homeIntroPlayed = true
            } else if (!viewModel.homeIntroPlayed) {
                // 首次进入：从内容高度展开（复刻旧版初始的 400ms 展开动画）
                viewModel.homeIntroPlayed = true
                heightAnim.animateTo(
                    targetValue = targetHeight.value,
                    animationSpec = tween(400, easing = PcpDecelerate),
                )
            } else {
                // 切 tab 回来（已播过）：直接显示（复刻旧版 Fragment 不重建行为）
                heightAnim.snapTo(targetHeight.value)
            }
        } else if (cropped != null && rotQuarter != lastRotQuarter) {
            // 旋转 90°/270°：框高动画到新比例，画面跟着转
            lastRotQuarter = rotQuarter
            heightAnim.animateTo(
                targetValue = targetHeight.value,
                animationSpec = tween(400, easing = PcpDecelerate),
            )
        } else if (cropped == null) {
            // 无图：改画布尺寸 → 400ms 动画
            val diff = kotlin.math.abs(targetHeight.value - heightAnim.value)
            if (diff < 2f) {
                // 宽度测量修正（<2dp）：动画中不打断，否则直接设置
                if (!heightAnim.isRunning) {
                    heightAnim.snapTo(targetHeight.value)
                }
            } else {
                heightAnim.animateTo(
                    targetValue = targetHeight.value,
                    animationSpec = tween(400, easing = PcpDecelerate),
                )
            }
        }
        // 有图：高度保持不变（不处理）
    }

    // 换新图：立即设置高度（复刻旧版 resetPreviewOnNewImage）
    LaunchedEffect(cropped) {
        // [修选图后控制键无效] 换图时无条件 snap 到正确高度，
        // 不再依赖 heightInitialized（它可能因首帧时序还是 false）。
        if (cropped != null) {
            heightInitialized = true
            lastRotQuarter = rotQuarter
            heightAnim.snapTo(targetHeight.value)
        }
    }

    // ---------- 首次进入的开场动效（淡入 + 边框光晕脉冲 + 斜向流光） ----------
    val isFirstEntry = remember { !viewModel.homeIntroPlayed }
    val appearAlpha = remember { Animatable(if (isFirstEntry) 0f else 1f) }
    val glowPulse = remember { Animatable(0f) }
    val shine = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (isFirstEntry) {
            // 1) 淡入
            launch { appearAlpha.animateTo(1f, tween(420, easing = PcpDecelerate)) }
            // 2) 边框光晕脉冲（展开完成后亮起再熄灭）
            launch {
                delay(320)
                glowPulse.animateTo(1f, tween(240, easing = PcpDecelerate))
                glowPulse.animateTo(0f, tween(640, easing = PcpDecelerate))
            }
            // 3) 斜向流光扫过
            launch {
                delay(430)
                shine.animateTo(1f, tween(820, easing = FastOutSlowInEasing))
            }
        }
    }

    val boxSizeHolder = remember { SizeHolder() }
    val outerShape = RoundedCornerShape(16.dp)
    val innerShape = RoundedCornerShape(12.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = appearAlpha.value }
            .layout { measurable, constraints ->
                // 在布局阶段读取动画值：只触发布局，不触发重组
                val hPx = heightAnim.value.dp.roundToPx().coerceAtLeast(0)
                val placeable = measurable.measure(
                    constraints.copy(minHeight = hPx, maxHeight = hPx)
                )
                layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, 0)
                }
            }
            .onSizeChanged { containerWidthPx = it.width.toFloat() }
            .clip(outerShape)
            .glowCardBorder(
                radius = 16.dp,
                backgroundColor = PcpColors.BgCardPrimary,
                // 拖拽调整模式：内描边天依蓝提示
                accentStroke = if (viewModel.dragAdjustEnabled && cropped != null) PcpColors.AccentPurple else null,
            )
            .drawWithContent {
                drawContent()
                // 边框光晕脉冲（首次进入开场动效）
                if (glowPulse.value > 0.01f) {
                    drawRoundRect(
                        color = PcpColors.AccentPurple.copy(alpha = 0.55f * glowPulse.value),
                        cornerRadius = CornerRadius(16.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
                // 斜向流光（首次进入开场动效）
                if (shine.value > 0f && shine.value < 1f) {
                    val w = size.width
                    val cx = -0.35f * w + shine.value * 1.7f * w
                    clipRect {
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = 0.13f),
                                    Color.Transparent,
                                ),
                                start = Offset(cx - 0.3f * w, 0f),
                                end = Offset(cx + 0.3f * w, size.height),
                            ),
                        )
                    }
                }
            }
            .padding(10.dp)
            .clip(innerShape)
            .background(PcpColors.BgCardSecondary)
            .pointerInput(cropped, viewModel.dragAdjustEnabled) {
                when {
                    cropped == null -> detectTapGestures { onPick() }
                    viewModel.dragAdjustEnabled -> detectTransformGestures { _, pan, zoom, _ ->
                        // 拖拽调整模式：单指拖动 = 平移区域；双指捏合 = 缩放区域
                        var changed = false
                        if (zoom != 1f) changed = viewModel.dragAdjustZoom(zoom) || changed
                        if (pan != Offset.Zero) {
                            changed = viewModel.dragAdjustBy(
                                pan.x,
                                pan.y,
                                size.width.toFloat(),
                                size.height.toFloat(),
                            ) || changed
                        }
                        // [修「动一下就变糊」] 参数没变（无可移动空间/已到边界）时
                        // 绝不跑 fast 通道：旧逻辑无条件算 256px 图覆盖 1024 全质量图，
                        // 位置没动画面却糊了。参数变了才走 fast，停手后 VM 防抖升级回全质量。
                        if (changed) {
                            fastDirty.set(true)
                            fastRenderLoop()
                        }
                    }
                    // 有图片（未开拖拽调整）：不拦截任何手势（单指 / 双指都交给首页滚动）
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { boxSizeHolder.value = Size(it.width.toFloat(), it.height.toFloat()) }
        ) {
            val w = size.width
            val h = size.height
            // [v14] 只读 viewModel.previewFrame：
            // 手势 fast 通道和按钮（方向键/缩放/旋转）现在都通过 bumpPreviewFrame() 触发重绘。
            @Suppress("UNUSED_EXPRESSION") viewModel.previewFrame
            if (w <= 0f || h <= 0f) return@Canvas

            if (cropped != null) {
                // 内容区比例：
                //  - 未像素化：按原图比例（裁剪结果）
                //  - 已像素化：按**画布**比例（画面尺寸 = canvasWidth × canvasHeight）
                // 之前一律用原图比例，画布比例与原图不一致时（尤其极端尺寸）画面会被拉伸。
                // 已像素化：displayCanvas 已随旋转互换，比例直接用它，
                // 预览位图尺寸与内容矩形同比例，不再拉伸。
                // 未像素化：按裁剪图比例，旋转 90°/270° 时取倒数。
                val rotQuarter = com.pixelcolorpicker.ui.GeneratedCanvas
                    .isQuarterTurn(viewModel.rotation)
                val imageAspect = if (isPixelated) {
                    viewModel.displayCanvasWidth.toFloat() /
                        viewModel.displayCanvasHeight.coerceAtLeast(1)
                } else {
                    val cropAspect = cropped.width.toFloat() / cropped.height.toFloat()
                    if (rotQuarter) 1f / cropAspect else cropAspect
                }
                // [极端比例不变形] 真比例 contain：短边不做最小厚度兜底。
                // 旧版 minThickness=4dp 会把 1×999 的真宽（约 0.4dp）强行撑到 4dp，
                // drawBitmap 再把位图拉满这个矩形 → 横向拉伸约 10 倍（999×1 纵向同理），
                // 棋盘格/网格也跟着变成非正方形格子。现在只保留 1 物理像素的发丝线下限
                // 防光栅化消失（典型密度下 1×999 真宽已 >1px，实际不触发），
                // 画面居中、比例真实；框高被钳制（96dp~400dp/屏高60%）造成的留白是 contain 的正常结果。
                val contentRect = fitRect(w, h, imageAspect)

                // [v14 根因修复] 统一走 ViewModel 的 fast 预览图：
                // computePreviewFastSync() 是原地 setPixels 复用同一个 Bitmap，
                // 所以参数一变内容就是最新的，绘制时拿到的就是新画面。
                // 以前这里优先读组件自己的 fastBitmap[0]（只有手势回调会写），
                // 导致按钮操作永远绘制旧的 previewAndroid。
                val fastBmp = viewModel.fastPreviewBitmap()?.takeIf { !it.isRecycled }
                val drawBmp = fastBmp ?: previewAndroid
                if (isPixelated && drawBmp != null) {
                    // 稳定版：直接铺满 contentRect，只有 dispRot 时绕中心旋转。
                    val dispRot = viewModel.previewRotation - viewModel.rotation
                    drawCheckerFill(contentRect, viewModel.displayCanvasWidth, viewModel.displayCanvasHeight)
                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        if (dispRot == 0f) {
                            nc.drawBitmap(drawBmp, null, contentRect, paintNearest)
                        } else {
                            // [第10项] 旋转 90°/270° 时，位图在屏幕上占的矩形是「宽高互换」的。
                            // 原来直接把原 contentRect 转着画，画布是长方形时会被裁掉两头。
                            // 这里先算一个以 contentRect 中心为中心、宽高互换的目标矩形，
                            // 旋转后再按它铺，长边短边都不会被切。
                            nc.save()
                            nc.rotate(dispRot, contentRect.centerX(), contentRect.centerY())
                            val cx = contentRect.centerX()
                            val cy = contentRect.centerY()
                            val swappedW = contentRect.height()
                            val swappedH = contentRect.width()
                            val dst = RectF(
                                cx - swappedW / 2f, cy - swappedH / 2f,
                                cx + swappedW / 2f, cy + swappedH / 2f,
                            )
                            nc.drawBitmap(drawBmp, null, dst, paintNearest)
                            nc.restore()
                        }
                    }
                } else if (croppedAndroid != null) {
                    // 原图 + 变换矩阵。旋转 90°/270° 时位图在屏幕上的
                    // 宽高互换，缩放系数要按内容矩形高 / 源宽算，
                    // 否则画面只占矩形一小块（旧版按宽算，旋转后不铺满）。
                    val k = if (rotQuarter) {
                        contentRect.height() / cropped.width
                    } else {
                        contentRect.width() / cropped.width
                    }
                    drawMatrix.reset()
                    drawMatrix.postTranslate(
                        -(cropped.width / 2f + viewModel.offsetX * cropped.width),
                        -(cropped.height / 2f + viewModel.offsetY * cropped.height),
                    )
                    drawMatrix.postScale(viewModel.scale * k, viewModel.scale * k)
                    drawMatrix.postRotate(viewModel.rotation)
                    drawMatrix.postTranslate(contentRect.centerX(), contentRect.centerY())

                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawBitmap(
                            croppedAndroid,
                            drawMatrix,
                            paintSmooth,
                        )
                    }
                }

                // 网格覆盖：任意尺寸都画（用户记得旧版大尺寸也有网格）。
                // 上一轮为修「展示框变灰」加了 ≤160 门槛，结果大尺寸网格
                // 整个消失。变灰的真正原因是 999×999 逐格画 1px 线、线距
                // 约 1px、alpha 0.33，覆盖率近 1/3 糊成整片灰；现在格子
                // 太密时抽线（线距约 3.5px）+ 降低 alpha（见 drawGridOverlay），
                // 网格是细纹理、底色仍是画面本身，不洗灰。
                if (gridEnabled) {
                    // displayCanvas 已含冻结快照 + 旋转互换，网格与画面严格对齐
                    val gw = viewModel.displayCanvasWidth
                    val gh = viewModel.displayCanvasHeight
                    if (gw >= 1 && gh >= 1) {
                        drawGridOverlay(contentRect, gw, gh)
                    }
                }
            } else {
                // 无图：展示框保持原来的黑色背景，欢迎文字清晰可见。
                // 格子够大时画空画布棋盘格 + 网格线（原版行为）；
                // 大画布只画淡淡的浅色抽线网格（不铺棋盘灰底），
                // 既能看到网格、又不会把黑底洗成灰色。
                if (gridEnabled) {
                    val gw = viewModel.canvasWidth
                    val gh = viewModel.canvasHeight
                    if (gw >= 1 && gh >= 1) {
                        val emptyRect = fitRect(w, h, gw.toFloat() / gh)
                        if (gw in 1..160 && gh in 1..160 &&
                            emptyRect.width() / gw >= 2.5f &&
                            emptyRect.height() / gh >= 2.5f
                        ) {
                            drawCheckerFill(emptyRect, gw, gh)
                            drawGridOverlay(emptyRect, gw, gh)
                        } else {
                            drawGridOverlay(emptyRect, gw, gh, onDark = true)
                        }
                    }
                }
            }
        }

        // 空状态：欢迎动画
        if (cropped == null) {
            WelcomeAnimation(
                played = viewModel.homeWelcomePlayed,
                startDelayMs = if (isFirstEntry) 360L else 0L,
                onPlayed = { viewModel.homeWelcomePlayed = true },
            )
        }
    }
}

/** 棋盘格底纹（透明区域指示；用于像素画预览）。底色始终铺满 rect 与画面对齐，
 *  格纹只在格子足够大时画（极端比例下格子是发丝宽，画了只会糊成一片）。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCheckerFill(rect: RectF, gw: Int, gh: Int) {
    if (gw < 1 || gh < 1 || rect.width() <= 0f || rect.height() <= 0f) return
    drawRect(
        color = CheckerAvg,
        topLeft = Offset(rect.left, rect.top),
        size = Size(rect.width(), rect.height()),
    )
    val cellW = rect.width() / gw
    val cellH = rect.height() / gh
    if (cellW < 2.5f || cellH < 2.5f) return
    if (gw.toLong() * gh <= 6000) {
        val halfW = cellW / 2f
        val halfH = cellH / 2f
        for (y in 0 until gh) {
            for (x in 0 until gw) {
                val left = rect.left + x * cellW
                val top = rect.top + y * cellH
                for (dy in 0..1) {
                    for (dx in 0..1) {
                        val light = ((x * 2 + dx) + (y * 2 + dy)) % 2 == 0
                        drawRect(
                            color = if (light) CheckerLight else CheckerDark,
                            topLeft = Offset(left + dx * halfW, top + dy * halfH),
                            size = Size(halfW, halfH),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 网格抽线步长：格子够大（≥2.5px）逐格画（步长 1，与旧版一致）；
 * 格子太密时抽线到线距约 3.5px，避免 999×999 逐格线糊成整片灰。
 * 纯函数，可单测。
 */
internal fun gridLineStep(cellPx: Float, count: Int): Int {
    if (count < 1) return 1
    if (cellPx >= 2.5f || cellPx <= 0f) return 1
    return kotlin.math.ceil(3.5f / cellPx).toInt().coerceIn(1, count)
}

/** 网格线 alpha：逐格时 0.33（旧版）；抽线时降到 0.20，只留细纹理不洗灰。 */
internal fun gridLineAlpha(cellPx: Float): Float =
    if (cellPx >= 2.5f) 0.33f else 0.20f

/**
 * 网格覆盖：线条严格落在 [rect] 内与画面对齐，任意尺寸都画。
 * 格子太密（大画布 / 极端比例）时抽线 + 低 alpha（见 [gridLineStep]），
 * 但四边边框必画，画面范围始终可辨。
 * [onDark] 用于无图黑底：改用浅色线（黑线在黑底上看不见），alpha 再减半，
 * 保证「点击选择图片」等欢迎文字清晰。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGridOverlay(
    rect: RectF,
    gw: Int,
    gh: Int,
    onDark: Boolean = false,
) {
    if (gw < 1 || gh < 1 || rect.width() <= 0f || rect.height() <= 0f) return
    val cellW = rect.width() / gw
    val cellH = rect.height() / gh
    val stepX = gridLineStep(cellW, gw)
    val stepY = gridLineStep(cellH, gh)
    val alpha = gridLineAlpha(minOf(cellW, cellH)) * if (onDark) 0.45f else 1f
    val gridColor = if (onDark) Color.White.copy(alpha = alpha)
    else Color.Black.copy(alpha = alpha)
    var i = 0
    while (i <= gw) {
        val x = rect.left + i * cellW
        drawLine(gridColor, Offset(x, rect.top), Offset(x, rect.bottom), 1f)
        if (i == gw) break
        i = minOf(i + stepX, gw)
    }
    var j = 0
    while (j <= gh) {
        val y = rect.top + j * cellH
        drawLine(gridColor, Offset(rect.left, y), Offset(rect.right, y), 1f)
        if (j == gh) break
        j = minOf(j + stepY, gh)
    }
}

/**
 * 真比例 contain 的内容矩形边界 [left, top, right, bottom]（居中，不拉伸）。
 *
 * 极端比例（1×999 / 999×1）下短边只有约 1 物理像素——这就是真实比例，
 * 旧版给短边兜 4dp 最小厚度等于把画面拉伸约 10 倍，是变形的根因。
 * 这里只保留 1px 发丝线下限防光栅化完全消失；长边始终铺满容器对应边，
 * 因此矩形宽高比恒等于 [aspect]（下限触发时偏差 <1px）。
 * 纯函数（不依赖 Android RectF），可单测。
 */
internal fun containRectBounds(w: Float, h: Float, aspect: Float): FloatArray {
    if (w <= 0f || h <= 0f || aspect <= 0f || !aspect.isFinite()) {
        return floatArrayOf(0f, 0f, 0f, 0f)
    }
    val cw: Float
    val ch: Float
    if (aspect >= w / h) {
        cw = w
        ch = (w / aspect).coerceAtLeast(minOf(1f, h))
    } else {
        ch = h
        cw = (h * aspect).coerceAtLeast(minOf(1f, w))
    }
    val left = (w - cw) / 2f
    val top = (h - ch) / 2f
    return floatArrayOf(left, top, left + cw, top + ch)
}

/** 计算内容矩形（真比例 contain，居中；见 [containRectBounds]）。 */
private fun fitRect(w: Float, h: Float, aspect: Float): RectF {
    val b = containRectBounds(w, h, aspect)
    return RectF(b[0], b[1], b[2], b[3])
}

/** 非状态的尺寸持有者（避免动画期间的状态写入触发重组）。 */
private class SizeHolder {
    var value: Size = Size.Zero
}

/** 展示框初始内容高度（复刻旧版 wrap_content 内容高度≈84dp，用于初始展开动画起点）。 */
private val INITIAL_PREVIEW_HEIGHT = 84.dp