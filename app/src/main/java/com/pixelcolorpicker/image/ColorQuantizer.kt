package com.pixelcolorpicker.image

import kotlin.math.abs
import kotlin.math.min

/**
 * 色板颜色数限制器（第 6 项）。
 *
 * 当像素画中出现的颜色数超过用户设定的上限时，把相近颜色合并，
 * 使总色数降到 [maxColors] 以内。
 *
 * 算法：
 *  1. 统计各颜色出现次数，按次数降序排列。
 *  2. 保留前 maxColors 个高频色作为"代表色"（初始中心）。
 *  3. 其余颜色各自归到最近的保留下（加权 RGB 欧氏距离）。
 *  4. 用归入该中心的颜色重新算加权平均，作为新的中心。
 *  5. 重复 2-4 两轮（简化版 Lloyd 迭代，足够稳定且快）。
 *  6. 输出映射表：原色 -> 代表色。
 *
 * 复杂度：O(n * k)，n=不同色数（≤ 像素总数），k=maxColors。
 * 典型用例（999×999 最多 998001 像素，但不同色通常 < 5万）可在 100ms 内完成。
 */
object ColorQuantizer {

    /**
     * 计算颜色映射表。
     *
     * @param pixels 像素数组（ARGB）
     * @param maxColors 最大保留色数（< 1 或 >= 实际色数时直接返回空映射，表示无需合并）
     * @return 原色 -> 代表色 的映射；空 Map 表示不需要修改
     */
    fun buildMapping(pixels: IntArray, maxColors: Int): HashMap<Int, Int> {
        if (maxColors < 1) return HashMap()

        // 1) 统计颜色频次
        val counts = HashMap<Int, Int>(1024)
        for (p in pixels) {
            if ((p ushr 24) and 0xFF == 0) continue // 全透明跳过
            counts[p] = (counts[p] ?: 0) + 1
        }
        if (counts.size <= maxColors) return HashMap()

        // 2) 按频次降序
        val sorted = counts.entries.sortedByDescending { it.value }

        // 3) 初始中心 = 前 maxColors 个高频色
        val k = min(maxColors, sorted.size)
        var centers = IntArray(k) { sorted[it].key }
        val centerWeights = LongArray(k) { sorted[it].value.toLong() }

        // 4) 两轮 Lloyd 迭代
        repeat(2) {
            // 累加器
            val sumR = LongArray(k)
            val sumG = LongArray(k)
            val sumB = LongArray(k)
            val sumW = LongArray(k)

            // 每个颜色的归属：复用一个 IntArray 避免频繁分配
            for (e in sorted) {
                val c = e.key
                val w = e.value.toLong()
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                var best = 0
                var bestD = Long.MAX_VALUE
                for (i in 0 until k) {
                    val ci = centers[i]
                    val dr = (r - ((ci ushr 16) and 0xFF)).toLong()
                    val dg = (g - ((ci ushr 8) and 0xFF)).toLong()
                    val db = (b - (ci and 0xFF)).toLong()
                    // 距离平方（用加权：人类对绿更敏感，简单起见仍用均值权重）
                    val d = dr * dr * 2 + dg * dg * 4 + db * db * 3
                    if (d < bestD) { bestD = d; best = i }
                }
                sumR[best] += r * w
                sumG[best] += g * w
                sumB[best] += b * w
                sumW[best] += w
            }

            // 更新中心
            val next = IntArray(k)
            for (i in 0 until k) {
                next[i] = if (sumW[i] > 0) {
                    val rr = (sumR[i] / sumW[i]).toInt().coerceIn(0, 255)
                    val gg = (sumG[i] / sumW[i]).toInt().coerceIn(0, 255)
                    val bb = (sumB[i] / sumW[i]).toInt().coerceIn(0, 255)
                    (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
                } else {
                    centers[i]
                }
            }
            centers = next
        }

        // 5) 最终映射：每个原色 -> 最近中心
        val map = HashMap<Int, Int>(counts.size * 2)
        for (c in counts.keys) {
            if (centers.contains(c)) continue // 本身是中心色，无需映射
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            var best = 0
            var bestD = Long.MAX_VALUE
            for (i in 0 until k) {
                val ci = centers[i]
                val dr = (r - ((ci ushr 16) and 0xFF)).toLong()
                val dg = (g - ((ci ushr 8) and 0xFF)).toLong()
                val db = (b - (ci and 0xFF)).toLong()
                val d = dr * dr * 2 + dg * dg * 4 + db * db * 3
                if (d < bestD) { bestD = d; best = i }
            }
            map[c] = centers[best]
        }
        return map
    }

    /** 把映射应用到像素数组（就地修改）。 */
    fun applyMapping(pixels: IntArray, mapping: HashMap<Int, Int>) {
        if (mapping.isEmpty()) return
        for (i in pixels.indices) {
            val v = mapping[pixels[i]]
            if (v != null) pixels[i] = v
        }
    }
}
