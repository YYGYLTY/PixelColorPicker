package com.pixelcolorpicker.ui

/**
 * 首页预览选图逻辑（纯函数，可单测）。
 *
 * 背景：拖拽时用 256px 的 fast 预览保证跟手，停手后升级到 1024px 全质量。
 * 旧逻辑绘制时无条件优先 fast 图：只要 fast 图存在（哪怕它和全质量图是
 * 同一组参数、甚至是无操作拖动时顺手算出来的），画面就一直停在低清图上，
 * 表现为「生成后动一下就变糊、位置却没变」。
 *
 * 规则：fast 图只有在参数签名与全质量图不同（即它更新、代表了更新的参数）
 * 时才应该被绘制；签名相同说明全质量图已经覆盖这组参数，必须画全质量图。
 * 没有全质量图时，fast 图是唯一画面，照常绘制。
 */
internal object PreviewSelection {

    /** 参数签名：缩放/平移/旋转 + 算法 + 自定义内核/采样 + 色板上限 + 画布尺寸。 */
    fun signature(
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        rotation: Float,
        algorithmOrdinal: Int,
        customKernelOrdinal: Int,
        customSamples: Int,
        colorCap: Int,
        canvasWidth: Int,
        canvasHeight: Int,
    ): FloatArray = floatArrayOf(
        scale, offsetX, offsetY, rotation,
        algorithmOrdinal.toFloat(), customKernelOrdinal.toFloat(),
        customSamples.toFloat(), colorCap.toFloat(),
        canvasWidth.toFloat(), canvasHeight.toFloat(),
    )

    fun shouldUseFastPreview(fastSignature: FloatArray?, fullSignature: FloatArray?): Boolean {
        if (fastSignature == null) return false
        if (fullSignature == null) return true
        return !fastSignature.contentEquals(fullSignature)
    }
}
