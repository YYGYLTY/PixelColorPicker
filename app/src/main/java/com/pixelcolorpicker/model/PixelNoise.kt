package com.pixelcolorpicker.model

import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 噪点（颗粒）效果的纯函数：给每个非透明像素的 R/G/B 通道
 * 各加一个独立的随机偏移，模拟胶片颗粒。
 *
 * 规则：
 * - [intensity] 0..1，0 = 原样返回；1 = 每通道偏移上限 ±[MAX_DELTA]。
 * - Alpha 通道永远不变；完全透明（alpha=0）的像素整格不动
 *   （含其 RGB，避免透明区被写进脏颜色）。
 * - [seed] 固定时结果确定（可复现、可单测）。
 * - 不修改输入数组，返回新数组。
 */
object PixelNoise {

    /** 强度拉满时单通道的最大偏移量。 */
    const val MAX_DELTA = 128f

    fun apply(pixels: IntArray, intensity: Float, seed: Long): IntArray {
        val result = pixels.copyOf()
        val clamped = intensity.coerceIn(0f, 1f)
        if (clamped <= 0f) return result
        val maxDelta = clamped * MAX_DELTA
        val random = Random(seed)
        for (i in result.indices) {
            // 每格固定消耗 3 个随机数：透明格也消耗，
            // 保证同一 seed 下每个位置的噪点与周围是否透明无关。
            val dr = (random.nextFloat() * 2f - 1f) * maxDelta
            val dg = (random.nextFloat() * 2f - 1f) * maxDelta
            val db = (random.nextFloat() * 2f - 1f) * maxDelta
            val argb = result[i]
            val alpha = (argb ushr 24) and 0xFF
            if (alpha == 0) continue
            val r = (((argb shr 16) and 0xFF) + dr.roundToInt()).coerceIn(0, 255)
            val g = (((argb shr 8) and 0xFF) + dg.roundToInt()).coerceIn(0, 255)
            val b = ((argb and 0xFF) + db.roundToInt()).coerceIn(0, 255)
            result[i] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
        return result
    }
}
