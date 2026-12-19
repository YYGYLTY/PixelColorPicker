package com.pixelcolorpicker.ui

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * 取色器坐标映射（纯逻辑，可单测）。
 *
 * 变换模型（绘制与取色共用同一套公式，保证互为逆变换）：
 *   screen = boxCenter + offset + (base - boxCenter) * scale
 * 其中 base 是 scale=1 时图片 contain 适配后的矩形坐标。
 *
 * [修「取色不准」] 旧版准星圆环被人为上移 64dp 显示，
 * 眼睛瞄准的是圆环中心、实际采样却在手指位置，必然觉得不准。
 * 现在指示器中心与采样像素中心严格重合，本文件负责保证
 * screen->pixel 与 pixel->screen 精确互逆。
 *
 * 像素坐标一律是原图（EXIF 旋转后）坐标，不是降采样显示位图的坐标；
 * 显示位图与原图之间的比例换算也在本文件（有单元测试）。
 */
object PickerMapping {

    data class BaseRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
    }

    data class Transform(val scale: Float, val offsetX: Float, val offsetY: Float)

    /** contain 适配矩形：图片完整放进 box、居中。 */
    fun fitRect(boxW: Float, boxH: Float, aspect: Float): BaseRect {
        if (boxW <= 0f || boxH <= 0f || aspect <= 0f) return BaseRect(0f, 0f, 0f, 0f)
        val ca = boxW / boxH
        return if (aspect >= ca) {
            val ch = boxW / aspect
            BaseRect(0f, (boxH - ch) / 2f, boxW, (boxH + ch) / 2f)
        } else {
            val cw = boxH * aspect
            BaseRect((boxW - cw) / 2f, 0f, (boxW + cw) / 2f, boxH)
        }
    }

    /**
     * 屏幕坐标 -> 图片像素坐标。点在图片外返回 null；
     * 恰好落在右/下边缘时夹到最后一格（边缘点仍属图片）。
     */
    fun screenToPixel(
        posX: Float, posY: Float,
        boxW: Float, boxH: Float,
        base: BaseRect,
        bmpW: Int, bmpH: Int,
        scale: Float, offsetX: Float, offsetY: Float,
    ): Pair<Int, Int>? {
        if (base.width <= 0f || base.height <= 0f || boxW <= 0f || boxH <= 0f) return null
        if (bmpW <= 0 || bmpH <= 0 || scale <= 0f) return null
        val cx = boxW / 2f
        val cy = boxH / 2f
        val bx = cx + (posX - cx - offsetX) / scale
        val by = cy + (posY - cy - offsetY) / scale
        val u = (bx - base.left) / base.width
        val v = (by - base.top) / base.height
        if (u < 0f || u > 1f || v < 0f || v > 1f) return null
        val x = floor(u * bmpW).toInt().coerceIn(0, bmpW - 1)
        val y = floor(v * bmpH).toInt().coerceIn(0, bmpH - 1)
        return x to y
    }

    /** 图片像素中心 -> 屏幕坐标（指示器就画在这里，与采样点重合）。 */
    fun pixelCenterToScreen(
        px: Int, py: Int,
        boxW: Float, boxH: Float,
        base: BaseRect,
        bmpW: Int, bmpH: Int,
        scale: Float, offsetX: Float, offsetY: Float,
    ): Pair<Float, Float> {
        val cx = boxW / 2f
        val cy = boxH / 2f
        val bx = base.left + (px + 0.5f) / bmpW * base.width
        val by = base.top + (py + 0.5f) / bmpH * base.height
        return (cx + offsetX + (bx - cx) * scale) to (cy + offsetY + (by - cy) * scale)
    }

    /** 偏移夹紧：缩放后图片比容器大才允许移动，边缘不进框内留白。 */
    fun clampOffset(
        offsetX: Float, offsetY: Float,
        boxW: Float, boxH: Float,
        baseW: Float, baseH: Float,
        scale: Float,
    ): Pair<Float, Float> {
        val maxX = ((baseW * scale - boxW) / 2f).coerceAtLeast(0f)
        val maxY = ((baseH * scale - boxH) / 2f).coerceAtLeast(0f)
        return offsetX.coerceIn(-maxX, maxX) to offsetY.coerceIn(-maxY, maxY)
    }

    /**
     * 双指一帧变换：以双指中心为锚点缩放（中心下的图片点保持不动，
     * 除非被边界夹紧），再叠加本帧 pan。
     */
    fun transformAfterGesture(
        old: Transform,
        zoomFactor: Float, panX: Float, panY: Float,
        centroidX: Float, centroidY: Float,
        boxW: Float, boxH: Float,
        baseW: Float, baseH: Float,
    ): Transform {
        val oldScale = old.scale.coerceAtLeast(1f)
        val newScale = (oldScale * zoomFactor).coerceIn(1f, 12f)
        val cx = boxW / 2f
        val cy = boxH / 2f
        val ratio = newScale / oldScale
        val nx = (centroidX - cx) - (centroidX - cx - old.offsetX) * ratio + panX
        val ny = (centroidY - cy) - (centroidY - cy - old.offsetY) * ratio + panY
        val (ox, oy) = clampOffset(nx, ny, boxW, boxH, baseW, baseH, newScale)
        return Transform(newScale, ox, oy)
    }

    /**
     * 单指拖动本帧应应用的位移。
     *
     * [修「双指缩放松手跳位」] 双指捏合时记录的是第一根手指的位置，
     * 抬起一根后剩下的往往是第二根，若直接拿它与旧位置作差，
     * 会算出两指间距那么大的假位移，图片瞬间跳走。
     * 因此：刚从双指切回单指（[wasTransform]）、或手指 id 变了时，
     * 本帧位移为 0，只把当前位置记为新基准，下一帧起正常跟手。
     */
    /**
     * 显示位图像素 -> 原图像素（按像素中心比例映射）。
     *
     * 取色坐标一律以原图为准；只有超大图（显示位图被降采样、且区域解码
     * 不可用时）才需要这条兜底映射。取中心而非左上角，避免系统性偏半格。
     */
    fun originalPixelForDisplayPixel(
        displayX: Int, displayY: Int,
        displayW: Int, displayH: Int,
        originalW: Int, originalH: Int,
    ): Pair<Int, Int> {
        if (displayW <= 0 || displayH <= 0 || originalW <= 0 || originalH <= 0) return 0 to 0
        val x = floor((displayX + 0.5) * originalW / displayW).toInt()
            .coerceIn(0, originalW - 1)
        val y = floor((displayY + 0.5) * originalH / displayH).toInt()
            .coerceIn(0, originalH - 1)
        return x to y
    }

    /** 原图像素 -> 显示位图上对应的像素（[originalPixelForDisplayPixel] 的逆向兜底映射）。 */
    fun displayPixelForOriginalPixel(
        originalX: Int, originalY: Int,
        originalW: Int, originalH: Int,
        displayW: Int, displayH: Int,
    ): Pair<Int, Int> {
        if (displayW <= 0 || displayH <= 0 || originalW <= 0 || originalH <= 0) return 0 to 0
        val x = floor((originalX + 0.5) * displayW / originalW).toInt()
            .coerceIn(0, displayW - 1)
        val y = floor((originalY + 0.5) * displayH / originalH).toInt()
            .coerceIn(0, displayH - 1)
        return x to y
    }

    /**
     * 取色器显示位图的降采样倍数（2 的幂，BitmapFactory inSampleSize 语义）。
     * 选最小的倍数，使解码后边长 <= [maxEdge] 且总像素 <= [maxPixels]；
     * 常规照片返回 1，即全分辨率解码、采样即原图像素。
     */
    fun pickerSampleSize(width: Int, height: Int, maxEdge: Int, maxPixels: Long): Int {
        if (width <= 0 || height <= 0 || maxEdge <= 0 || maxPixels <= 0) return 1
        var sample = 1
        while (sample < 64) {
            val w = (width + sample - 1) / sample
            val h = (height + sample - 1) / sample
            if (max(w, h) <= maxEdge && w.toLong() * h.toLong() <= maxPixels) break
            sample *= 2
        }
        return sample
    }

    /**
     * 显示方向（EXIF 旋转后）的原图像素 -> 文件存储方向的像素。
     *
     * 超大图用 BitmapRegionDecoder 按存储方向解码小块时靠它换算区域；
     * [rotationDegrees] 是显示时对存储图所做的顺时针旋转（0/90/180/270）。
     */
    fun orientedToStoredPixel(
        x: Int, y: Int,
        storedW: Int, storedH: Int,
        rotationDegrees: Int,
    ): Pair<Int, Int> = when (((rotationDegrees % 360) + 360) % 360) {
        90 -> y to (storedH - 1 - x)
        180 -> (storedW - 1 - x) to (storedH - 1 - y)
        270 -> (storedW - 1 - y) to x
        else -> x to y
    }

    /** 显示方向尺寸（EXIF 旋转 90/270 时宽高互换）。 */
    fun orientedSize(storedW: Int, storedH: Int, rotationDegrees: Int): Pair<Int, Int> =
        when (((rotationDegrees % 360) + 360) % 360) {
            90, 270 -> storedH to storedW
            else -> storedW to storedH
        }

    /**
     * 当前视图下可见的原图矩形 [left, top, right, bottom)（夹到原图内，
     * 四周外扩 [marginFraction] 比例，拖动时细节层不露边）。
     * 超大图放大时据此解码原图区域叠加显示，避免降采样显示版像素化。
     * 视图与图片无交集时返回 null。
     */
    fun visibleOriginalRect(
        boxW: Float, boxH: Float,
        base: BaseRect,
        origW: Int, origH: Int,
        scale: Float, offsetX: Float, offsetY: Float,
        marginFraction: Float = 0.15f,
    ): IntArray? {
        if (boxW <= 0f || boxH <= 0f || base.width <= 0f || base.height <= 0f) return null
        if (origW < 1 || origH < 1 || scale <= 0f) return null
        val cx = boxW / 2f
        val cy = boxH / 2f
        // 屏幕四角逆变换回 base 坐标，再换算成原图坐标
        fun toOrigX(sx: Float): Float =
            (cx + (sx - cx - offsetX) / scale - base.left) / base.width * origW
        fun toOrigY(sy: Float): Float =
            (cy + (sy - cy - offsetY) / scale - base.top) / base.height * origH
        var left = toOrigX(0f)
        var right = toOrigX(boxW)
        var top = toOrigY(0f)
        var bottom = toOrigY(boxH)
        val mx = (right - left) * marginFraction
        val my = (bottom - top) * marginFraction
        left -= mx; right += mx; top -= my; bottom += my
        val l = floor(left).toInt().coerceIn(0, origW - 1)
        val t = floor(top).toInt().coerceIn(0, origH - 1)
        val r = ceil(right).toInt().coerceIn(l + 1, origW)
        val b = ceil(bottom).toInt().coerceIn(t + 1, origH)
        // 完全在图外（逆变换范围与原图不相交）时不解码
        if (right <= 0f || bottom <= 0f || left >= origW || top >= origH) return null
        return intArrayOf(l, t, r, b)
    }

    /**
     * 细节区域解码的降采样倍数（2 的幂）：区域边长超过 [maxEdge] 时
     * 才降采样封顶内存；放大倍数够大时区域本身不大，返回 1 即原图细节。
     */
    fun detailSampleSize(rectW: Int, rectH: Int, maxEdge: Int): Int {
        var sample = 1
        while (max(rectW, rectH) / sample > maxEdge && sample < 32) sample *= 2
        return sample
    }

    fun singleFingerDelta(
        lastPointerId: Long,
        lastX: Float,
        lastY: Float,
        currentPointerId: Long,
        currentX: Float,
        currentY: Float,
        wasTransform: Boolean,
    ): Pair<Float, Float> =
        if (wasTransform || currentPointerId != lastPointerId) {
            0f to 0f
        } else {
            (currentX - lastX) to (currentY - lastY)
        }
}
