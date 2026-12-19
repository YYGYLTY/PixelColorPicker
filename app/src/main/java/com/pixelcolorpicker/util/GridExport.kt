package com.pixelcolorpicker.util

/**
 * 带网格导出（用户要求：开网格导出图片要带网格）的纯计算部分，
 * 无 Android 依赖，可单测。实际绘制在 [PngExporter]。
 *
 * 关键取舍：网格线必须落在每格边界上且看得见，又不能把图糊掉。
 * - 导出倍率太小时（如 999×999 以 1 倍导出，每格只有 1px），
 *   逐格画线等于整图盖满线。所以带网格时把倍率抬到每格约
 *   [TARGET_CELL_PX]px，但长边封顶 [MAX_EXPORT_DIM] 防内存爆炸
 *   （999×999 → 4 倍 = 3996px，每格 4px，1px 线 + alpha 0.33，
 *   网格清晰、画面仍可辨；位图约 64MB，导出后即回收）。
 * - 线宽随格子大小走：小格 1px，大格约格宽 1/8、上限 4px，
 *   与屏幕上网格的观感一致（黑线 alpha 0.33，同展示框）。
 */
object GridExport {

    /** 带网格导出时每格的目标边长（px）。 */
    const val TARGET_CELL_PX = 8

    /** 带网格导出长边上限（px），防 999 画布导出成上万像素爆内存。 */
    const val MAX_EXPORT_DIM = 4096

    /** 网格线 alpha（与展示框逐格网格一致）。 */
    const val LINE_ALPHA = 0.33f

    /**
     * 带网格时实际使用的整数放大倍率：不小于调用方请求的倍率，
     * 尽量让每格达到 [TARGET_CELL_PX]，但长边不超过 [MAX_EXPORT_DIM]。
     * 极端比例（1×999）按长边封顶，短边格子随之同倍率。
     */
    fun exportScale(requestedScale: Int, width: Int, height: Int): Int {
        val requested = requestedScale.coerceAtLeast(1)
        if (width < 1 || height < 1) return requested
        val maxDim = maxOf(width, height)
        val capByDim = (MAX_EXPORT_DIM / maxDim).coerceAtLeast(1)
        return maxOf(requested, minOf(TARGET_CELL_PX, capByDim))
    }

    /** 网格线宽（px）：格子小 1px，格子大按 1/8、上限 4px。 */
    fun lineThickness(cellPx: Int): Int =
        if (cellPx < 8) 1 else (cellPx / 8).coerceIn(1, 4)

    /**
     * 某一轴上全部网格线的中心位置（px，含首尾两条边框线）。
     * 线中心严格落在格边界上；首尾线向内夹半个线宽，
     * 保证整条线都画在图内、不被裁掉一半。
     */
    fun lineCenters(count: Int, cellPx: Int, thickness: Int): FloatArray {
        if (count < 1 || cellPx < 1) return FloatArray(0)
        val total = count * cellPx
        val half = thickness / 2f
        return FloatArray(count + 1) { i ->
            (i * cellPx).toFloat().coerceIn(half, total - half)
        }
    }

    /** 预计导出位图尺寸（宽×高），供调用方/测试核对封顶。 */
    fun exportSize(width: Int, height: Int, requestedScale: Int): Pair<Int, Int> {
        val s = exportScale(requestedScale, width, height)
        return (width * s) to (height * s)
    }

    /** 每格实际像素边长（= 倍率，整数倍放大最近邻）。 */
    fun cellPx(requestedScale: Int, width: Int, height: Int): Int =
        exportScale(requestedScale, width, height)

    /** 是否需要为网格抬高倍率（请求的倍率下格子太小看不见线）。 */
    fun needsScaleUp(requestedScale: Int, width: Int, height: Int): Boolean =
        exportScale(requestedScale, width, height) > requestedScale.coerceAtLeast(1)
}
