package com.pixelcolorpicker.ui.components

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln

/**
 * 像素画布的纯坐标映射（无 Compose / Android 依赖，可单测）。
 *
 * 约定：offset 是「内容左上角在容器坐标系中的位置」（px），
 * cell 是单格边长（px），内容尺寸 = gridW*cell × gridH*cell。
 * 绘制与触摸必须共用这里的函数，否则显示与落点会对不上。
 */
object PixelCanvasMapping {

    /**
     * 视图缩放倍数统一量程：双指捏合、外部滑杆、回报同步必须用同一
     * 上下限。旧实现捏合夹 0.05~400、滑杆 0.1~50、回报再夹 0.1~50，
     * 捏过 50 倍后松手，回报的 50 被当成外部命令重新应用，画面
     * 突然缩回并以中心为锚——正是「有时候跳到画布中心」之一。
     */
    const val SCALE_MIN = 0.1f
    const val SCALE_MAX = 50f

    fun clampScale(scale: Float): Float =
        if (scale.isFinite()) scale.coerceIn(SCALE_MIN, SCALE_MAX) else 1f

    /**
     * 缩放滑杆位置（0~1）→ 倍数，对数映射。
     * 旧滑杆是 0.1~50 线性：1 倍只占行程 1.8%，手指挪一点倍数
     * 就从 2 跳到 10+，画面猛地以中心为锚放大，看起来像跳中心。
     * 对数映射下等距滑动 = 等比例缩放，全程手感均匀。
     */
    fun scaleForSliderFraction(fraction: Float): Float {
        val f = fraction.coerceIn(0f, 1f)
        return exp(ln(SCALE_MIN) + f * (ln(SCALE_MAX) - ln(SCALE_MIN)))
    }

    /** 倍数 → 缩放滑杆位置（0~1），[scaleForSliderFraction] 的逆。 */
    fun sliderFractionForScale(scale: Float): Float {
        val s = clampScale(scale)
        return ((ln(s) - ln(SCALE_MIN)) / (ln(SCALE_MAX) - ln(SCALE_MIN)))
            .coerceIn(0f, 1f)
    }

    /**
     * 双指变换的这一帧能不能应用 calculateZoom/calculatePan。
     *
     * 手指数量变化的那一帧（第二指落下、或双指抬起一指）不能应用：
     * calculatePan 是「质心位移」，质心从单指位置跳到双指中点
     * （或反之），位移等于半个指距，是假平移——画面会无故跳一下，
     * 再被 clamp 夹向居中，看起来像跳回画布中心。这是前两轮
     * 没查到的真根因：锚点数学一直是对的，跳的是手势首尾帧。
     * 遮挡状态变化（手指进出色板区）同理，变化帧跳过。
     */
    fun shouldApplyTransform(
        prevPressedCount: Int,
        pressedCount: Int,
        prevBlocked: Boolean,
        blocked: Boolean,
    ): Boolean = pressedCount >= 1 &&
        prevPressedCount == pressedCount &&
        prevBlocked == blocked

    /** 长边/短边超过此值视为极端比例（如 1×999、999×1）。 */
    const val EXTREME_RATIO = 6f

    fun isExtremeRatio(gridW: Int, gridH: Int): Boolean {
        val short = minOf(gridW, gridH)
        if (short <= 0) return false
        return maxOf(gridW, gridH).toFloat() / short.toFloat() > EXTREME_RATIO
    }

    /**
     * 基础格子边长（px，缩放倍数 = 1 时）。
     *
     * - 常规比例：整幅 contain 进容器。
     * - 极端比例：**不能**用 contain（1×999 会被压成 1px 宽的一条线，
     *   手指根本点不中那一列——这正是「极端尺寸画不了」的根因之一；
     *   旧实现按长边算 min(容器)/999 再夹到 12px，1 列只有 12px 宽）。
     *   改为：格子至少 [minExtremeCellPx]（约 28dp，可点中），
     *   同时短边方向的内容不超过容器短边方向的尺寸
     *   （如 100×999 时让 100 列正好铺满容器宽，纵向滚动浏览），
     *   长边方向超出容器的部分靠平移/滚动滑块浏览。
     * - 1×1 等极小画布：格子可以放大到铺满容器短边（旧上限 512px
     *   会让 1×1 只占屏幕中间一小块）。
     */
    fun baseCell(
        containerW: Float,
        containerH: Float,
        gridW: Int,
        gridH: Int,
        minExtremeCellPx: Float,
    ): Float {
        if (containerW <= 0f || containerH <= 0f || gridW <= 0 || gridH <= 0) return 0f
        val contain = minOf(containerW / gridW, containerH / gridH)
        val cap = maxOf(512f, minOf(containerW, containerH))
        if (!isExtremeRatio(gridW, gridH)) {
            return contain.coerceIn(1f, cap)
        }
        // 短边方向铺满容器时的格子大小（上限，避免 1 列宽到离谱）
        val shortAxisCell = if (gridW <= gridH) containerW / gridW else containerH / gridH
        // [修「1×999 进编辑器像空白」] 只给 28dp 最小格时，1 列在近千 px 宽的
        // 画布框里只是一条细线，颜色又淡时看起来就是空白画布。
        // 极端比例初始格子至少占容器短边的 1/5（仍受短边铺满上限约束，
        // 如 100×999 不受影响），内容一眼可见；想看更多行/列可缩小滑块/双指。
        val target = maxOf(
            contain,
            minExtremeCellPx,
            minOf(containerW, containerH) / 5f,
        )
        return minOf(shortAxisCell, target).coerceIn(1f, cap)
    }

    /** 最终格子边长 = 基础格 × 缩放倍数（夹取避免极端值）。 */
    fun cellSize(baseCell: Float, scale: Float): Float {
        if (baseCell <= 0f) return 0f
        return (baseCell * scale).coerceIn(0.02f, 4000f)
    }

    /**
     * 触摸点（容器坐标）→ 格子坐标；点在画布内容之外返回 null。
     *
     * 必须用 floor 而不是 toInt() 截断：截断会把内容左/上边缘外侧
     * 不足一格的触摸误映射到第 0 列/行。
     */
    fun touchToCell(
        touchX: Float,
        touchY: Float,
        offsetX: Float,
        offsetY: Float,
        cell: Float,
        gridW: Int,
        gridH: Int,
    ): Pair<Int, Int>? {
        if (cell <= 0f || gridW <= 0 || gridH <= 0) return null
        val x = floor((touchX - offsetX) / cell).toInt()
        val y = floor((touchY - offsetY) / cell).toInt()
        if (x !in 0 until gridW || y !in 0 until gridH) return null
        return x to y
    }

    /**
     * 限制平移范围：只保证画布不被完全拖出容器，不强制居中。
     *
     * 旧实现对「内容小于容器的轴」直接返回居中偏移：画布缩小到
     * 比容器小的一瞬间，位置被拽回正中心（拉条/捏合缩放都会跳），
     * 且小画布根本没法上下左右自由移动——用户实测指出的正是这点。
     * 现在大小内容用同一套宽松边界：至少保留 keepVisible 长度的
     * 内容在容器内（小内容 keepVisible = 内容本身，即整幅必须可见，
     * 但可以在容器内任意位置停留；大内容保留约 15% 容器长，
     * 最边上的格子也能拖到屏幕中间画）。缩放跨过「内容=容器」
     * 阈值时边界连续变化，锚点偏移不会被突然改写，无跳变。
     */
    fun clampOffset(
        offsetX: Float,
        offsetY: Float,
        containerW: Float,
        containerH: Float,
        contentW: Float,
        contentH: Float,
    ): Pair<Float, Float> {
        if (containerW <= 0f || containerH <= 0f) return offsetX to offsetY
        fun clampAxis(offset: Float, container: Float, content: Float): Float {
            if (content <= 0f) return offset
            val keepVisible = minOf(content, maxOf(48f, container * 0.15f))
            val lo = keepVisible - content
            val hi = container - keepVisible
            return if (lo <= hi) offset.coerceIn(lo, hi) else offset
        }
        return clampAxis(offsetX, containerW, contentW) to
            clampAxis(offsetY, containerH, contentH)
    }

    /** 初始偏移：放得下的轴居中，放不下的轴从头（左/上）开始。 */
    fun initialOffset(
        containerW: Float,
        containerH: Float,
        contentW: Float,
        contentH: Float,
    ): Pair<Float, Float> {
        val x = if (contentW <= containerW) (containerW - contentW) / 2f else 0f
        val y = if (contentH <= containerH) (containerH - contentH) / 2f else 0f
        return x to y
    }

    /**
     * 以「当前容器中心」为锚点缩放：缩放前后，容器中心对准的
     * 内容点保持不变（不会跳回顶部/左上角），再叠加双指平移量。
     *
     * 推导：中心内容点 p = (center - offset) / oldCell，
     * 新 offset' = center - p * newCell = center - (center - offset) * ratio。
     */
    fun centerAnchoredOffset(
        offsetX: Float,
        offsetY: Float,
        containerW: Float,
        containerH: Float,
        oldCell: Float,
        newCell: Float,
        panX: Float = 0f,
        panY: Float = 0f,
    ): Pair<Float, Float> {
        if (oldCell <= 0f || newCell <= 0f) return (offsetX + panX) to (offsetY + panY)
        val ratio = newCell / oldCell
        val cx = containerW / 2f
        val cy = containerH / 2f
        return (cx - (cx - offsetX) * ratio + panX) to
            (cy - (cy - offsetY) * ratio + panY)
    }

    /**
     * 容器尺寸变化（旋转、缩放滑杆展开挤压画布框等）时保持
     * 「旧容器中心对准的内容点」对准新容器中心。
     *
     * 旧实现只做 offset += 尺寸差/2，默认格子大小不变；但 baseCell
     * 随容器尺寸变化（contain 按短边算），格子变了中心内容点就漂移，
     * 再被 clamp 夹回居中，看起来像「跳回整张画布中心」。
     * 这里按新旧格子比例换算：p = (旧中心 - offset) / oldCell，
     * 新 offset = 新中心 - p * newCell。
     */
    fun resizeAnchoredOffset(
        offsetX: Float,
        offsetY: Float,
        oldContainerW: Float,
        oldContainerH: Float,
        newContainerW: Float,
        newContainerH: Float,
        oldCell: Float,
        newCell: Float,
    ): Pair<Float, Float> {
        if (oldCell <= 0f || newCell <= 0f ||
            oldContainerW <= 0f || oldContainerH <= 0f ||
            newContainerW <= 0f || newContainerH <= 0f
        ) {
            return offsetX to offsetY
        }
        val ratio = newCell / oldCell
        val x = newContainerW / 2f - (oldContainerW / 2f - offsetX) * ratio
        val y = newContainerH / 2f - (oldContainerH / 2f - offsetY) * ratio
        return x to y
    }

    /**
     * 滚动比例（0=左/上端，1=右/下端）→ offset。
     * 内容放得下的轴居中（比例无意义）。
     */
    fun offsetForScrollFraction(
        containerW: Float,
        containerH: Float,
        contentW: Float,
        contentH: Float,
        fractionX: Float,
        fractionY: Float,
    ): Pair<Float, Float> {
        val maxScrollX = (contentW - containerW).coerceAtLeast(0f)
        val maxScrollY = (contentH - containerH).coerceAtLeast(0f)
        val x = if (maxScrollX <= 0f) {
            (containerW - contentW) / 2f
        } else {
            -fractionX.coerceIn(0f, 1f) * maxScrollX
        }
        val y = if (maxScrollY <= 0f) {
            (containerH - contentH) / 2f
        } else {
            -fractionY.coerceIn(0f, 1f) * maxScrollY
        }
        return x to y
    }

    /**
     * 某一轴上当前可见的格子下标范围（含两端，含 1 格边距）。
     *
     * [offset] 为内容左/上边缘在容器坐标中的位置，[container] 为容器
     * 该轴尺寸。必须用 floor：旧绘制代码用 toInt() 截断，负偏移时
     * 范围会少算一格；极端比例（1×999）短边只有 1 格时更不能算错。
     * 内容完全在容器外时返回空范围（first > last）。
     */
    fun visibleCellRange(
        offset: Float,
        container: Float,
        cell: Float,
        count: Int,
    ): IntRange {
        if (cell <= 0f || count <= 0 || container <= 0f) return IntRange.EMPTY
        val first = floor(-offset / cell).toInt() - 1
        val last = floor((container - offset) / cell).toInt() + 1
        val lo = first.coerceIn(0, count - 1)
        val hi = last.coerceIn(0, count - 1)
        // 内容整体在容器外（偏移被拖到半屏余量之外等异常情况）→ 空
        if (last < 0 || first > count - 1) return IntRange.EMPTY
        return if (lo <= hi) lo..hi else IntRange.EMPTY
    }

    /** offset → 滚动比例（[offsetForScrollFraction] 的逆；放得下的轴返回 0）。 */
    fun scrollFraction(
        containerW: Float,
        containerH: Float,
        contentW: Float,
        contentH: Float,
        offsetX: Float,
        offsetY: Float,
    ): Pair<Float, Float> {
        val maxScrollX = (contentW - containerW).coerceAtLeast(0f)
        val maxScrollY = (contentH - containerH).coerceAtLeast(0f)
        val fx = if (maxScrollX <= 0f) 0f else (-offsetX / maxScrollX).coerceIn(0f, 1f)
        val fy = if (maxScrollY <= 0f) 0f else (-offsetY / maxScrollY).coerceIn(0f, 1f)
        return fx to fy
    }
}
