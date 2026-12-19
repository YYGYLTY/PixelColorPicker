package com.pixelcolorpicker.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pixelcolorpicker.model.PixelArt
import com.pixelcolorpicker.ui.theme.CheckerAvg
import com.pixelcolorpicker.ui.theme.CheckerDark
import com.pixelcolorpicker.ui.theme.CheckerLight
import com.pixelcolorpicker.ui.theme.SelectionRing
import kotlin.math.abs

/**
 * 画布视图状态持有者（缩放/平移/同步簿记）。
 *
 * 全屏编辑把持有者放在 ViewModel 里：打开取色器切页、进出全屏
 * 都会销毁 PixelCanvas 的组合，状态若只存在 remember 里，
 * 回来就重置为 1 倍居中——正是「缩放有时候跳回整张画布中心」。
 * 持有者按 instanceId 校验，换画布自动重置，不串图。
 */
class PixelCanvasViewState {
    var instanceId: Int = Int.MIN_VALUE
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
    var initialized by mutableStateOf(false)
    var lastExternalScale by mutableStateOf<Float?>(null)
    /** 最近一次回报给外部的倍数：外部原样传回 = 回声，不重新应用。 */
    var lastReportedScale: Float? = null
    var lastExternalOffset by mutableStateOf<Offset?>(null)
    var lastCanvasSize by mutableStateOf(Size.Zero)

    fun resetFor(id: Int) {
        if (instanceId == id) return
        instanceId = id
        scale = 1f
        offset = Offset.Zero
        initialized = false
        lastExternalScale = null
        lastReportedScale = null
        lastExternalOffset = null
        lastCanvasSize = Size.Zero
    }
}

/**
 * 可交互的像素画布（支持任意 W×H）：
 *  - 单指：绘制（拖动自动插值不漏格；点击即画一格）
 *  - 双指：缩放（1~16x）+ 平移
 *  - 撤销按整笔合并（onStrokeStart / onStrokeEnd）
 */
@Composable
fun PixelCanvas(
    pixelArt: PixelArt,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    contentDescription: String,
    onPixelTouched: (x: Int, y: Int) -> Unit,
    onPixelSelected: (x: Int, y: Int) -> Unit,
    onStrokeStart: () -> Unit = {},
    onStrokeEnd: () -> Unit = {},
    /** 外部缩放控制（滑块）：非 null 时由外部驱动视图缩放（以当前画面中心为锚点）。 */
    externalScale: Float? = null,
    /** 外部平移控制（滑块）：非 null 时由外部驱动视图平移（0~1 滚动比例，0=左/上端）。 */
    externalOffset: Offset? = null,
    /**
     * 视图变化回报（缩放倍数 + 0~1 滚动比例）：双指缩放/平移、外部缩放
     * 引起的滚动比例变化都会回报，外部滑块据此同步，不会互相打架
     * （回报值与当前视图一致时，外部再传回来会被识别为回声并忽略）。
     */
    onViewChanged: ((scale: Float, scroll: Offset) -> Unit)? = null,
    /** true 时画布撑满可用高度（极端比例画布用：避免被 aspectRatio 压成一条线）。 */
    fillHeight: Boolean = false,
    /** 外部持有的视图状态（全屏用，存 ViewModel 以跨切页保留缩放/平移）。 */
    viewState: PixelCanvasViewState? = null,
    /** [第7项] 画笔/橡皮大小（1~8），选中框按这个尺寸绘制，跟随笔刷大小变化。 */
    brushSize: Int = 1,
    /**
     * 左侧被覆盖层遮挡的宽度（px，画布坐标）：落点 x 小于它时整段手势忽略。
     * 全屏色板侧栏唤起时传入面板宽度——面板只有背景、空区域不消费触摸，
     * 且本画布 awaitFirstDown(requireUnconsumed=false)，触摸会穿透面板
     * 点到下面的画布（用户反馈「被遮住的地方下面还能点」）。
     * 靠消费拦截不可靠（兄弟层 Main pass 顺序画布先于面板），
     * 按几何区域忽略落点最确定；未遮挡区域照常绘制。
     */
    blockedStartPx: Float = 0f,
) {
    val width = pixelArt.width
    val height = pixelArt.height
    val version = pixelArt.version
    val instanceId = pixelArt.instanceId

    // 全分辨率位图（缩放时清晰；画一格重建成本低）
    // key 含 instanceId：不同画布实例（即使宽高相同）也必须重建，避免复用旧位图导致显示空白/旧内容
    val fullBitmap = remember(instanceId, version, width, height) {
        try {
            android.graphics.Bitmap.createBitmap(
                pixelArt.snapshot(), width, height, android.graphics.Bitmap.Config.ARGB_8888,
            )
        } catch (t: Throwable) {
            null
        }
    }

    var canvasSize by remember { mutableStateOf(Size.Zero) }
    val density = LocalDensity.current
    // 极端比例时格子的最小可点尺寸（约 28dp）：1×999 的那一列至少这么宽。
    val minExtremeCellPx = with(density) { 28.dp.toPx() }

    // 视图缩放 / 平移（双指手势 + 外部滑块共用同一份状态，单一事实来源）。
    // 有外部持有者（全屏）时用它，跨切页/进出全屏不丢；否则按
    // instanceId 记忆，换一张画布时视图重置，不会带着旧画布的偏移。
    val holder = viewState ?: remember(instanceId) { PixelCanvasViewState() }
    holder.resetFor(instanceId)
    var viewScale by holder::scale
    var viewOffset by holder::offset

    // 画布是否含透明像素（决定是否需要棋盘底）：不透明画布跳过棋盘绘制，避免缩放卡顿
    val hasTransparent = remember(instanceId, version) {
        pixelArt.snapshot().any { (it ushr 24) and 0xFF == 0 }
    }

    fun computeBaseCell(container: Size): Float = PixelCanvasMapping.baseCell(
        container.width, container.height, width, height, minExtremeCellPx,
    )

    /**
     * 统一计算「最终格子边长（px）」：基础格 × 缩放倍数。
     * 绘制与触摸映射必须共用此函数，否则两者不一致会导致落点错位。
     */
    fun computeCell(container: Size, scale: Float): Float =
        PixelCanvasMapping.cellSize(computeBaseCell(container), scale)

    /** 当前实际绘制偏移（夹取后）；触摸映射用同一份，保证所见即所点。 */
    fun currentDrawOffset(container: Size): Offset {
        val cell = computeCell(container, viewScale)
        if (cell <= 0f) return Offset.Zero
        return clampViewOffset(viewOffset, container, width * cell, height * cell)
    }

    val currentOnViewChanged by rememberUpdatedState(onViewChanged)

    /** 把当前缩放/滚动比例回报给外部滑块同步。 */
    fun reportView() {
        val callback = currentOnViewChanged ?: return
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return
        val cell = computeCell(canvasSize, viewScale)
        if (cell <= 0f) return
        val (fx, fy) = PixelCanvasMapping.scrollFraction(
            canvasSize.width, canvasSize.height,
            width * cell, height * cell,
            viewOffset.x, viewOffset.y,
        )
        holder.lastReportedScale = viewScale
        callback(viewScale, Offset(fx, fy))
    }

    // 外部滑块与内部视图的同步：
    // - 外部缩放变化 → 以当前画面中心为锚点缩放（旧实现按滚动比例 0/0.5
    //   重算偏移，缩放时会跳回顶部/正中间，这正是「缩放跳顶」的根因）；
    // - 外部滚动比例变化 → 按比例定位，但忽略自己回报引起的回声；
    // - 容器尺寸变化（旋转等）→ 保持中心内容点不动，再夹取。
    var viewInitialized by holder::initialized
    var lastExternalScale by holder::lastExternalScale
    var lastExternalOffset by holder::lastExternalOffset
    var lastCanvasSize by holder::lastCanvasSize
    LaunchedEffect(externalScale, externalOffset, canvasSize, instanceId) {
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return@LaunchedEffect
        if (!viewInitialized) {
            // 首次量到容器尺寸：采用外部缩放/滚动（极端比例滑块的初始值），
            // 没有外部控制时放得下居中、放不下从左/上端开始。
            viewScale = PixelCanvasMapping.clampScale(externalScale ?: 1f)
            val cell = computeCell(canvasSize, viewScale)
            val (ox, oy) = if (externalOffset != null) {
                PixelCanvasMapping.offsetForScrollFraction(
                    canvasSize.width, canvasSize.height,
                    width * cell, height * cell,
                    externalOffset.x, externalOffset.y,
                )
            } else {
                PixelCanvasMapping.initialOffset(
                    canvasSize.width, canvasSize.height, width * cell, height * cell,
                )
            }
            viewOffset = clampViewOffset(Offset(ox, oy), canvasSize, width * cell, height * cell)
            viewInitialized = true
            lastExternalScale = externalScale
            lastExternalOffset = externalOffset
            lastCanvasSize = canvasSize
            return@LaunchedEffect
        }

        var changed = false

        // 容器尺寸变化：中心内容点保持对准新中心。
        // 必须按新旧格子比例换算（baseCell 随容器变），只加尺寸差/2
        // 会让中心点漂移再被 clamp 夹回居中 =「跳回整张画布中心」。
        if (lastCanvasSize != Size.Zero && lastCanvasSize != canvasSize) {
            val oldCell = computeCell(lastCanvasSize, viewScale)
            val newCell = computeCell(canvasSize, viewScale)
            val (rx, ry) = PixelCanvasMapping.resizeAnchoredOffset(
                viewOffset.x, viewOffset.y,
                lastCanvasSize.width, lastCanvasSize.height,
                canvasSize.width, canvasSize.height,
                oldCell, newCell,
            )
            viewOffset = Offset(rx, ry)
        }
        lastCanvasSize = canvasSize

        // 外部缩放：中心锚定（与双指捏合完全一致）
        // 回声防护：外部传回的正是我们刚回报的倍数时不重新应用
        // （量程不一致时回报被夹过的旧实现会在这里把画面拽回中心）
        val isEcho = externalScale != null &&
            holder.lastReportedScale != null &&
            abs(externalScale - holder.lastReportedScale!!) <= 0.0001f &&
            abs(externalScale - viewScale) <= 0.0001f
        if (externalScale != null && externalScale != lastExternalScale && !isEcho) {
            val newScale = PixelCanvasMapping.clampScale(externalScale)
            if (abs(newScale - viewScale) > 0.0001f) {
                val oldCell = computeCell(canvasSize, viewScale)
                val newCell = computeCell(canvasSize, newScale)
                val (ox, oy) = PixelCanvasMapping.centerAnchoredOffset(
                    viewOffset.x, viewOffset.y,
                    canvasSize.width, canvasSize.height,
                    oldCell, newCell,
                )
                viewOffset = clampViewOffset(
                    Offset(ox, oy), canvasSize, width * newCell, height * newCell,
                )
                viewScale = newScale
                changed = true
            }
        }
        lastExternalScale = externalScale

        // 外部滚动比例：与当前比例相同说明是自己回报的回声，忽略
        if (externalOffset != null && externalOffset != lastExternalOffset) {
            val cell = computeCell(canvasSize, viewScale)
            val (fx, fy) = PixelCanvasMapping.scrollFraction(
                canvasSize.width, canvasSize.height,
                width * cell, height * cell,
                viewOffset.x, viewOffset.y,
            )
            if (abs(externalOffset.x - fx) > 0.001f || abs(externalOffset.y - fy) > 0.001f) {
                val (ox, oy) = PixelCanvasMapping.offsetForScrollFraction(
                    canvasSize.width, canvasSize.height,
                    width * cell, height * cell,
                    externalOffset.x, externalOffset.y,
                )
                // 内容放得下的轴没有滚动语义：保持当前偏移，不许被
                // offsetForScrollFraction 的居中值拽回中心（小画布自由停留）。
                val keepX = if (width * cell <= canvasSize.width) viewOffset.x else ox
                val keepY = if (height * cell <= canvasSize.height) viewOffset.y else oy
                viewOffset = clampViewOffset(
                    Offset(keepX, keepY), canvasSize, width * cell, height * cell,
                )
                changed = true
            }
        }
        lastExternalOffset = externalOffset

        // 兜底夹取（宽松边界，不强制居中）
        val cell = computeCell(canvasSize, viewScale)
        viewOffset = clampViewOffset(viewOffset, canvasSize, width * cell, height * cell)
        if (changed) reportView()
        com.pixelcolorpicker.util.DebugLog.log(
            "canvas: size=${canvasSize.width.toInt()}x${canvasSize.height.toInt()} " +
                "grid=${width}x$height baseCell=${computeBaseCell(canvasSize).toInt()} " +
                "scale=$viewScale viewOffset=${viewOffset.x.toInt()},${viewOffset.y.toInt()}",
        )
    }

    val currentBlockedStart by rememberUpdatedState(blockedStartPx)
    val currentTouch by rememberUpdatedState(onPixelTouched)
    val currentSelect by rememberUpdatedState(onPixelSelected)
    val currentStrokeStart by rememberUpdatedState(onStrokeStart)
    val currentStrokeEnd by rememberUpdatedState(onStrokeEnd)

    val gridStroke = with(density) { 0.5.dp.toPx() }
    val selectionStroke = with(density) { 2.dp.toPx() }

    fun toPixel(offset: Offset): Pair<Int, Int>? {
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return null
        // 与绘制共用 computeCell + currentDrawOffset，保证所见即所点。
        // 注意：这里读的全是快照状态（canvasSize/viewScale/viewOffset），
        // 手势协程里读到的是最新值；旧实现还捕获了组合期的 baseCell
        // 普通变量，首次组合时它为 0，pointerInput 又不因它重启，
        // 会导致触摸映射一直返回 null、怎么点都画不上。
        val cell = computeCell(canvasSize, viewScale)
        val drawOffset = currentDrawOffset(canvasSize)
        return PixelCanvasMapping.touchToCell(
            offset.x, offset.y, drawOffset.x, drawOffset.y, cell, width, height,
        )
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (fillHeight) {
                    // 极端比例：撑满可用高度（内部按 viewScale/offset 自行缩放绘制）
                    Modifier.fillMaxHeight()
                } else {
                    // 比例夹取：防止极端画布（如 1×999）在固定宽度下产生超限高度，导致 Constraints 溢出崩溃
                    // [修闪退] height 为 0 时 width/height 是 Infinity，aspectRatio 会抛
                    // IllegalArgumentException（"aspectRatio must be positive"）。
                    // 先算出安全比例，用 isFinite 兜住。
                    val rawAspect = if (height > 0) width.toFloat() / height.toFloat() else 1f
                    val safeAspect = if (rawAspect.isFinite() && rawAspect > 0f) {
                        rawAspect.coerceIn(1f / 20f, 20f)
                    } else 1f
                    Modifier.aspectRatio(safeAspect)
                },
            )
            .onSizeChanged { canvasSize = Size(it.width.toFloat(), it.height.toFloat()) }
            .semantics { this.contentDescription = contentDescription }
            .pointerInput(width, height, instanceId, minExtremeCellPx) {
                awaitEachGesture {
                    var isTransform = false
                    var lastPixel: Pair<Int, Int>? = null
                    // [修双指误画] 首指落下时先不画，只记下位置。
                    // 等确认「没有第二根手指加入」后才落笔，避免双指捏合时留下一颗像素点。
                    var pendingFirst: Pair<Int, Int>? = null
                    var drawn = false
                    // 上一帧的手指数/遮挡状态：变化帧的质心位移是假平移，必须跳过
                    var prevPressedCount = 1
                    var prevBlocked = false
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // 落点在覆盖层（全屏色板）遮挡区内：整段手势忽略，
                    // 等手指全部抬起，不落笔、不缩放、不选中。
                    if (down.position.x < currentBlockedStart) {
                        down.consume()
                        do {
                            val e = awaitPointerEvent()
                            e.changes.forEach { it.consume() }
                        } while (e.changes.any { it.pressed })
                        return@awaitEachGesture
                    }
                    currentStrokeStart()
                    try {
                        val p0 = toPixel(down.position)
                        if (p0 != null) {
                            // [修双指缩放时选择框跟手] 首指落下先不选中，
                            // 等确认是单指操作（没有第二指加入）后才选中。
                            pendingFirst = p0
                        }

                        do {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount >= 2) isTransform = true
                            if (isTransform) {
                                // 有手指落在遮挡区（色板）内时不做缩放/平移，
                                // 避免隔着面板捏合还动画面。
                                val blockedNow = event.changes.any {
                                    it.pressed && it.position.x < currentBlockedStart
                                }
                                if (blockedNow) {
                                    event.changes.forEach { if (it.pressed) it.consume() }
                                    prevPressedCount = pressedCount
                                    prevBlocked = true
                                    continue
                                }
                                // 手指数变化帧（第二指落下/抬起一指）或刚出
                                // 遮挡区的那一帧：calculatePan 的质心跳变
                                // 等于半个指距的假平移，跳过不应用，
                                // 否则画面无故跳一下再被夹向居中。
                                if (!PixelCanvasMapping.shouldApplyTransform(
                                        prevPressedCount, pressedCount,
                                        prevBlocked, false,
                                    )
                                ) {
                                    prevPressedCount = pressedCount
                                    prevBlocked = false
                                    event.changes.forEach { if (it.pressed) it.consume() }
                                    continue
                                }
                                prevPressedCount = pressedCount
                                prevBlocked = false
                                // 双指：以当前画面中心为锚点缩放 + 平移
                                // （中心对准的内容点不跳走，与外部缩放滑块一致）
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                if (zoom != 1f || pan != Offset.Zero) {
                                    val newScale = PixelCanvasMapping.clampScale(viewScale * zoom)
                                    val oldCell = computeCell(canvasSize, viewScale)
                                    val newCell = computeCell(canvasSize, newScale)
                                    val (ox, oy) = PixelCanvasMapping.centerAnchoredOffset(
                                        viewOffset.x, viewOffset.y,
                                        canvasSize.width, canvasSize.height,
                                        oldCell, newCell, pan.x, pan.y,
                                    )
                                    viewScale = newScale
                                    viewOffset = clampViewOffset(
                                        Offset(ox, oy), canvasSize,
                                        width * newCell, height * newCell,
                                    )
                                }
                                event.changes.forEach { if (it.pressed) it.consume() }
                            } else if (pressedCount == 1) {
                                // 单指：绘制（插值补格，避免快速拖动漏格）
                                val change = event.changes.firstOrNull { it.pressed } ?: continue
                                // 确认只有一根手指 → 现在才落下第一笔
                                if (!drawn) {
                                    drawn = true
                                    val f = pendingFirst ?: toPixel(down.position)
                                    if (f != null) {
                                        // 确认单指后才选中 + 落笔
                                        currentSelect(f.first, f.second)
                                        currentTouch(f.first, f.second)
                                        lastPixel = f
                                    }
                                    pendingFirst = null
                                }
                                // 拖进遮挡区（色板下面）不落笔，拖出来继续
                                val pixel = if (change.position.x < currentBlockedStart) {
                                    null
                                } else {
                                    toPixel(change.position)
                                }
                                if (pixel != null) {
                                    val from = lastPixel
                                    if (from == null) {
                                        currentTouch(pixel.first, pixel.second)
                                    } else if (from.first != pixel.first || from.second != pixel.second) {
                                        forEachLine(from.first, from.second, pixel.first, pixel.second) { x, y ->
                                            currentTouch(x, y)
                                        }
                                    }
                                    lastPixel = pixel
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                        // [修双指误画] 若全程只有一根手指且没画过（用户只是轻点一下），
                        // 这里补画一次，保证「点击即画一格」的行为不丢
                        if (!drawn && !isTransform) {
                            pendingFirst?.let {
                                currentSelect(it.first, it.second)
                                currentTouch(it.first, it.second)
                            }
                        }
                    } finally {
                        pendingFirst = null
                        // 双指变换结束后回报视图，让外部滑块跟上
                        if (isTransform) reportView()
                        currentStrokeEnd()
                    }
                }
            }
    ) {
        @Suppress("UNUSED_EXPRESSION")
        version

        // 绘制偏移与触摸映射共用 currentDrawOffset（单一事实来源）：
        // 旧实现外部滑块模式下绘制按滑块重算、触摸却用 viewOffset，
        // 双指捏合后两者不一致，点的位置和画的位置对不上。
        val drawOffset = try {
            currentDrawOffset(Size(size.width, size.height))
        } catch (t: Throwable) {
            com.pixelcolorpicker.util.DebugLog.log("draw-err: ${t.message}")
            Offset.Zero
        }

        withTransform({
            translate(drawOffset.x, drawOffset.y)
        }) {
            // 格子尺寸：与触摸映射共用 computeCell，保证两者一致
            val cell = computeCell(Size(size.width, size.height), viewScale)

            // 可见格子范围（画布坐标，含 1 格边距；floor 计算，见 Mapping）
            if (cell <= 0f) return@withTransform
            val xRange = PixelCanvasMapping.visibleCellRange(
                drawOffset.x, this.size.width, cell, width,
            )
            val yRange = PixelCanvasMapping.visibleCellRange(
                drawOffset.y, this.size.height, cell, height,
            )
            if (xRange.isEmpty() || yRange.isEmpty()) return@withTransform
            val x0 = xRange.first
            val y0 = yRange.first
            val x1 = xRange.last
            val y1 = yRange.last
            val visibleCount = (x1 - x0 + 1).toLong() * (y1 - y0 + 1)

            // 1) 底色：棋盘平均色（只画可见区域，避免极端比例放大后绘制尺寸超限导致空白）
            drawRect(
                color = CheckerAvg,
                topLeft = Offset(x0 * cell, y0 * cell),
                size = Size(
                    (x1 - x0 + 1) * cell,
                    (y1 - y0 + 1) * cell,
                ),
            )

            // 1b) 棋盘格（逐格精确对齐；仅可见格数少 + 有透明像素时叠加，且随缩放渐显，避免明暗突变）
            if (hasTransparent && visibleCount <= 6000) {
                val appear = ((cell - 16f) / 4f).coerceIn(0f, 1f)
                if (appear > 0.02f) {
                    val lightC = lerp(CheckerAvg, CheckerLight, appear)
                    val darkC = lerp(CheckerAvg, CheckerDark, appear)
                    // [性能 + 对齐修复]
                    // 旧实现每格 4 次 drawRect（6000 格 = 24000 次），一放大就卡；
                    // 用 shader 又因为 cell 是小数、位图是整数像素而错位。
                    // 折中：每格只画 1 次 drawRect（对齐精确），并且用 see-through 交替色，
                    // 偶数格跳过（底色即浅色），所以最多 3000 次 drawRect。
                    for (y in y0..y1) {
                        for (x in x0..x1) {
                            if (((x + y) and 1) == 0) continue
                            drawRect(
                                color = darkC,
                                topLeft = Offset(x * cell, y * cell),
                                size = Size(cell, cell),
                            )
                        }
                    }
                    // 浅色格用半透明覆盖（只影响有透明像素的区域，视觉上构成棋盘）
                    for (y in y0..y1) {
                        for (x in x0..x1) {
                            if (((x + y) and 1) != 0) continue
                            drawRect(
                                color = lightC,
                                topLeft = Offset(x * cell, y * cell),
                                size = Size(cell, cell),
                            )
                        }
                    }
                }
            }
            // 2) 像素层（只绘制可见区域对应的位图切片，避免极端比例放大后目标尺寸超限导致空白）
            if (fullBitmap != null && x1 >= x0 && y1 >= y0) {
                drawIntoCanvas { canvas ->
                    val paint = android.graphics.Paint().apply {
                        isFilterBitmap = false
                        isAntiAlias = false
                    }
                    val src = android.graphics.Rect(
                        x0, y0, x1 + 1, y1 + 1,
                    )
                    val dst = android.graphics.RectF(
                        x0 * cell, y0 * cell,
                        (x1 + 1) * cell, (y1 + 1) * cell,
                    )
                    canvas.nativeCanvas.drawBitmap(fullBitmap, src, dst, paint)
                }
            } else if (fullBitmap == null && visibleCount <= 20000) {
                // [兜底] 位图创建失败（极端尺寸/内存）时逐格画可见区域，
                // 不能只剩棋盘底色看起来像空白画布。
                for (y in y0..y1) {
                    for (x in x0..x1) {
                        val c = pixelArt.get(x, y)
                        if (((c ushr 24) and 0xFF) == 0) continue
                        drawRect(
                            color = Color(c),
                            topLeft = Offset(x * cell, y * cell),
                            size = Size(cell, cell),
                        )
                    }
                }
            }

            // 3) 网格线（线宽自适应；中灰配色；覆盖当前可见区域，缩放后不会消失）
            if (cell >= 3f) {
                val strokeW = minOf(gridStroke, cell / 8f)
                val lineColor = Color(0x50808080)
                // 可见区域在「内容坐标」中的范围（否则放大平移后线会画到看不见的地方）
                val visTop = -drawOffset.y
                val visBottom = visTop + this.size.height
                val visLeft = -drawOffset.x
                val visRight = visLeft + this.size.width
                for (i in x0..x1 + 1) {
                    val pos = i * cell
                    drawLine(
                        color = lineColor,
                        start = Offset(pos, visTop),
                        end = Offset(pos, visBottom),
                        strokeWidth = strokeW,
                    )
                }
                for (i in y0..y1 + 1) {
                    val pos = i * cell
                    drawLine(
                        color = lineColor,
                        start = Offset(visLeft, pos),
                        end = Offset(visRight, pos),
                        strokeWidth = strokeW,
                    )
                }
            }

            // 4) 选中高亮（描边宽度自适应，视觉恒定）
            // [第7项] 按画笔大小显示 n×n 的框：与 paintBrush 的落笔范围完全一致
            // （paintBrush 用 half=n/2，覆盖 x-half .. x-half+n-1），所以这里同样以
            // 选中格为中心反推出左上角，保证「框」和「实际涂到的格子」严丝合缝。
            if (selectedIndex in 0 until width * height) {
                val sx = selectedIndex % width
                val sy = selectedIndex / width
                val n = brushSize.coerceAtLeast(1)
                val half = n / 2
                // 笔刷左上角格（可能是负数，交给 Canvas 自己裁剪）
                val left = (sx - half).toFloat() * cell
                val top = (sy - half).toFloat() * cell
                // 只画笔刷范围的外框（大笔刷不再在中心格叠一圈小框；
                // 笔刷=1 时这就是原来的单格框）
                drawRect(
                    color = SelectionRing,
                    topLeft = Offset(left, top),
                    size = Size(n * cell, n * cell),
                    style = Stroke(width = selectionStroke),
                )
            }
        }
    }
}

/** 限制平移范围（实现见 [PixelCanvasMapping.clampOffset]，宽松边界、小画布可自由停留）。 */
private fun clampViewOffset(offset: Offset, canvas: Size, contentW: Float, contentH: Float): Offset {
    val (x, y) = PixelCanvasMapping.clampOffset(
        offset.x, offset.y, canvas.width, canvas.height, contentW, contentH,
    )
    return Offset(x, y)
}

/** Bresenham 直线遍历（拖动插值，避免漏格）。 */
private fun forEachLine(x0: Int, y0: Int, x1: Int, y1: Int, action: (Int, Int) -> Unit) {
    var cx = x0
    var cy = y0
    val dx = abs(x1 - x0)
    val dy = -abs(y1 - y0)
    val sx = if (x0 < x1) 1 else -1
    val sy = if (y0 < y1) 1 else -1
    var err = dx + dy
    while (true) {
        action(cx, cy)
        if (cx == x1 && cy == y1) return
        val e2 = 2 * err
        if (e2 >= dy) {
            err += dy
            cx += sx
        }
        if (e2 <= dx) {
            err += dx
            cy += sy
        }
    }
}

/** 棋盘格背景（平铺位图，O(1) 绘制，任意大画布都不卡）。 */
internal fun DrawScope.drawCheckerboard(cell: Float, width: Int, height: Int) {
    val tile = checkerTileFor(cell) ?: return
    val paint = android.graphics.Paint().apply {
        shader = android.graphics.BitmapShader(
            tile,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT,
        )
    }
    drawIntoCanvas { canvas ->
        canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
    }
}

private val checkerTiles = HashMap<Int, android.graphics.Bitmap>()

/**
 * 按格子尺寸生成「一格 2x2」的平铺 Shader（缓存）。
 * 用于把 N 次 drawRect 降为 1 次。
 */
private val checkerShaderCache = HashMap<Long, android.graphics.BitmapShader>()

private fun checkerCellShader(
    cell: Float,
    lightArgb: Int,
    darkArgb: Int,
): android.graphics.BitmapShader? {
    val half = (cell / 2f).toInt()
    if (half < 2) return null
    val sub = half.coerceIn(2, 128)
    // key = sub + 颜色（颜色随 appear 变化，但只有渐变两端，缓存量很小）
    val key = (sub.toLong() shl 33) xor
        ((lightArgb.toLong() and 0xFFFFFFFFL) shl 1) xor
        (darkArgb.toLong() and 0xFFFFFFFFL)
    checkerShaderCache[key]?.let { return it }
    // 缓存上限，避免 appear 动画期间无限增长
    if (checkerShaderCache.size > 64) checkerShaderCache.clear()
    return try {
        val size = sub * 2
        val bmp = android.graphics.Bitmap.createBitmap(
            size, size, android.graphics.Bitmap.Config.ARGB_8888,
        )
        val px = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val isLight = ((x / sub) + (y / sub)) % 2 == 0
                px[y * size + x] = if (isLight) lightArgb else darkArgb
            }
        }
        bmp.setPixels(px, 0, size, 0, 0, size, size)
        val shader = android.graphics.BitmapShader(
            bmp,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT,
        )
        // 对齐到格子原点，保证棋盘与像素格严格对齐
        shader.setLocalMatrix(android.graphics.Matrix().apply { setScale(1f, 1f) })
        checkerShaderCache[key] = shader
        shader
    } catch (t: Throwable) {
        null
    }
}

/** 按当前格子尺寸取（或生成）棋盘格平铺位图；格子太小返回 null（跳过绘制）。 */
private fun checkerTileFor(cell: Float): android.graphics.Bitmap? {
    val sub = (cell / 2f).toInt()
    if (sub < 2) return null
    val s = sub.coerceIn(2, 64)
    return checkerTiles.getOrPut(s) {
        val light = CheckerLight.toArgb()
        val dark = CheckerDark.toArgb()
        val t = android.graphics.Bitmap.createBitmap(s * 2, s * 2, android.graphics.Bitmap.Config.ARGB_8888)
        for (y in 0 until s * 2) {
            for (x in 0 until s * 2) {
                val isLight = ((x / s) + (y / s)) % 2 == 0
                t.setPixel(x, y, if (isLight) light else dark)
            }
        }
        t
    }
}

/** 逐像素绘制阈值（超过则使用降采样位图）。 */
private const val LARGE_CANVAS_THRESHOLD = 65536

/** 将大画布降采样为位图（用于编辑器预览）。 */
private fun buildDownsampled(art: PixelArt, maxDim: Int): android.graphics.Bitmap? {
    return try {
        val dw = maxOf(1, minOf(maxDim, art.width))
        val dh = maxOf(1, minOf(maxDim, art.height))
        val pixels = IntArray(dw * dh)
        for (y in 0 until dh) {
            val sy = y * art.height / dh
            for (x in 0 until dw) {
                val sx = x * art.width / dw
                pixels[y * dw + x] = art.get(sx, sy)
            }
        }
        android.graphics.Bitmap.createBitmap(pixels, dw, dh, android.graphics.Bitmap.Config.ARGB_8888)
    } catch (t: Throwable) {
        null
    }
}