package com.pixelcolorpicker.ui

/**
 * 已生成像素画的尺寸冻结逻辑（纯逻辑，可单测）。
 *
 * 规则：生成像素画后改画布尺寸——
 * 同比例改大小立即按新尺寸重新生成（无需点「生成」）；
 * 改比例则只记录新尺寸，展示框 / 色板 / 编码仍按生成时的
 * 尺寸走，画面不变，重新裁剪后才生效。
 */
object GeneratedCanvas {

    /** 旋转是否为 90°/270°（宽高互换的四分之一圈）。 */
    fun isQuarterTurn(rotationDeg: Float): Boolean {
        val normalized = ((rotationDeg % 180f) + 180f) % 180f
        return normalized != 0f
    }

    /**
     * 当前应展示 / 计算的画布尺寸：已生成时用生成快照，否则用设定值；
     * 旋转 90°/270° 时宽高互换。
     *
     * [修非 1:1 旋转大 bug] 旧版旋转只改采样角度、输出尺寸不变，
     * 横图旋 90° 后仍按横向尺寸出图，展示框又按竖向比例拉伸位图，
     * 画面必然变形；色板/编码/编辑器拿到的网格尺寸也不变。
     * 现在有效尺寸随旋转互换，预览、网格、色板、编码、编辑器、
     * 展示框比例全部走同一份互换后的尺寸，天然同步。
     * 生成快照与画布设定本身仍是未旋转的基准尺寸，冻结/同比例
     * 判断不受影响（见 [sizeChangeNeedsRecrop]）。
     */
    fun effectiveSize(
        isPixelated: Boolean,
        generatedWidth: Int,
        generatedHeight: Int,
        canvasWidth: Int,
        canvasHeight: Int,
        rotationDeg: Float = 0f,
    ): Pair<Int, Int> {
        val base = if (isPixelated && generatedWidth > 0 && generatedHeight > 0) {
            generatedWidth to generatedHeight
        } else {
            canvasWidth to canvasHeight
        }
        return if (isQuarterTurn(rotationDeg)) base.second to base.first else base
    }

    /** 两个尺寸是否同比例（交叉相乘，避免浮点误差）。 */
    fun sameRatio(w1: Int, h1: Int, w2: Int, h2: Int): Boolean =
        w1 > 0 && h1 > 0 && w2 > 0 && h2 > 0 &&
            w1.toLong() * h2 == w2.toLong() * h1

    /**
     * 改尺寸后是否需要重新裁剪才能生效：
     * 已生成且新比例与生成快照不同 → 需要；
     * 同比例改大小立即生效，不需要重新裁剪。
     */
    fun sizeChangeNeedsRecrop(
        isPixelated: Boolean,
        generatedWidth: Int,
        generatedHeight: Int,
        newWidth: Int,
        newHeight: Int,
    ): Boolean =
        isPixelated && generatedWidth > 0 && generatedHeight > 0 &&
            !sameRatio(generatedWidth, generatedHeight, newWidth, newHeight)
}
