package com.pixelcolorpicker.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** ColorQuantizer 单元测试：色数上限是核心承诺，重点验证它恒成立。 */
class ColorQuantizerTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int) =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    private val red = argb(255, 255, 0, 0)
    private val green = argb(255, 0, 255, 0)
    private val blue = argb(255, 0, 0, 255)
    private val transparent = 0

    /** 应用映射后统计不透明色数（全透明不计，与实现口径一致）。 */
    private fun distinctOpaqueAfter(pixels: IntArray, maxColors: Int): Int {
        val copy = pixels.copyOf()
        ColorQuantizer.applyMapping(copy, ColorQuantizer.buildMapping(copy, maxColors))
        return copy.filter { ((it ushr 24) and 0xFF) != 0 }.toSet().size
    }

    // ---------- 无需合并的情形 ----------

    @Test
    fun emptyAndSingleColor_noMapping() {
        assertTrue(ColorQuantizer.buildMapping(IntArray(0), 4).isEmpty())
        assertTrue(ColorQuantizer.buildMapping(IntArray(100) { red }, 1).isEmpty())
        assertTrue(ColorQuantizer.buildMapping(intArrayOf(red), 1).isEmpty())
    }

    @Test
    fun atOrBelowLimit_noMapping() {
        val pixels = intArrayOf(red, green, blue, red, green)
        assertTrue(ColorQuantizer.buildMapping(pixels, 3).isEmpty())
        assertTrue(ColorQuantizer.buildMapping(pixels, 100).isEmpty())
    }

    @Test
    fun nonPositiveLimit_noMapping() {
        val pixels = IntArray(1000) { argb(255, it and 0xFF, (it shr 3) and 0xFF, it % 251) }
        assertTrue(ColorQuantizer.buildMapping(pixels, 0).isEmpty())
        assertTrue(ColorQuantizer.buildMapping(pixels, -5).isEmpty())
    }

    // ---------- 核心承诺：合并后色数 <= 上限 ----------

    @Test
    fun manyColors_respectsLimit() {
        val rng = Random(42)
        val pixels = IntArray(20_000) {
            argb(255, rng.nextInt(256), rng.nextInt(256), rng.nextInt(256))
        }
        for (k in listOf(1, 2, 4, 16, 64, 256)) {
            val distinct = distinctOpaqueAfter(pixels, k)
            assertTrue("k=$k 合并后色数 $distinct 应 <= $k", distinct <= k)
        }
    }

    @Test
    fun gradient_respectsLimit() {
        // 平滑渐变：大量相近色
        val pixels = IntArray(256 * 4) { argb(255, it / 4, it / 4, it / 4) }
        for (k in listOf(2, 8, 32)) {
            assertTrue(distinctOpaqueAfter(pixels, k) <= k)
        }
    }

    @Test
    fun alphaVariantsSameRgb_collapseWithinLimit() {
        // 同一 RGB、alpha 各不相同：按实现口径它们是不同色，
        // 合并后仍应 <= 上限
        val pixels = IntArray(200) { argb(1 + it, 200, 30, 30) }
        assertTrue(distinctOpaqueAfter(pixels, 2) <= 2)
    }

    // ---------- 合并质量的粗粒度 sanity ----------

    @Test
    fun limitOne_weightedAverage() {
        // 红蓝各半合并为 1 色，应接近紫色中点
        val pixels = IntArray(100) { if (it % 2 == 0) red else blue }
        val copy = pixels.copyOf()
        ColorQuantizer.applyMapping(copy, ColorQuantizer.buildMapping(copy, 1))
        assertEquals(1, copy.toSet().size)
        val c = copy[0]
        assertTrue("R 应≈127，实际 ${(c ushr 16) and 0xFF}", abs(((c ushr 16) and 0xFF) - 127) <= 2)
        assertTrue("G 应≈0", ((c ushr 8) and 0xFF) <= 2)
        assertTrue("B 应≈127，实际 ${c and 0xFF}", abs((c and 0xFF) - 127) <= 2)
        assertEquals(255, (c ushr 24) and 0xFF)
    }

    @Test
    fun twoClusters_staySeparated() {
        // 红色系与蓝色系各一簇，k=2 时红簇不应被染蓝、反之亦然
        val rng = Random(7)
        val reds = IntArray(500) { argb(255, 200 + rng.nextInt(56), rng.nextInt(40), rng.nextInt(40)) }
        val blues = IntArray(500) { argb(255, rng.nextInt(40), rng.nextInt(40), 200 + rng.nextInt(56)) }
        val pixels = reds + blues
        val mapping = ColorQuantizer.buildMapping(pixels, 2)
        val copy = pixels.copyOf()
        ColorQuantizer.applyMapping(copy, mapping)
        assertTrue(copy.toSet().size <= 2)
        for (i in reds.indices) {
            val c = copy[i]
            assertTrue("红簇应保持偏红", ((c ushr 16) and 0xFF) > (c and 0xFF))
        }
        for (i in blues.indices) {
            val c = copy[reds.size + i]
            assertTrue("蓝簇应保持偏蓝", (c and 0xFF) > ((c ushr 16) and 0xFF))
        }
    }

    @Test
    fun dominantColor_approxPreserved() {
        // 90% 纯红 + 10% 杂色，k=4 时红色区域应仍接近纯红
        val rng = Random(3)
        val pixels = IntArray(1000) {
            if (it < 900) red else argb(255, rng.nextInt(256), rng.nextInt(256), rng.nextInt(256))
        }
        val copy = pixels.copyOf()
        ColorQuantizer.applyMapping(copy, ColorQuantizer.buildMapping(copy, 4))
        val c = copy[0]
        assertTrue("主导红 R 应接近 255，实际 ${(c ushr 16) and 0xFF}", ((c ushr 16) and 0xFF) >= 240)
        assertTrue("主导红 G/B 应接近 0", ((c ushr 8) and 0xFF) <= 15 && (c and 0xFF) <= 15)
    }

    @Test
    fun mappingValues_areOpaque() {
        val rng = Random(11)
        val pixels = IntArray(3000) { argb(255, rng.nextInt(256), rng.nextInt(256), rng.nextInt(256)) }
        val mapping = ColorQuantizer.buildMapping(pixels, 8)
        assertTrue(mapping.isNotEmpty())
        assertTrue(mapping.values.all { ((it ushr 24) and 0xFF) == 255 })
    }

    @Test
    fun deterministic_sameInputSameMapping() {
        val rng = Random(99)
        val pixels = IntArray(5000) { argb(255, rng.nextInt(256), rng.nextInt(256), rng.nextInt(256)) }
        assertEquals(
            ColorQuantizer.buildMapping(pixels, 16),
            ColorQuantizer.buildMapping(pixels.copyOf(), 16),
        )
    }

    // ---------- 透明像素 ----------

    @Test
    fun transparent_ignoredAndUntouched() {
        // 全透明不计入色数：2 个不透明色 + 大量透明，k=2 无需合并
        val pixels = intArrayOf(red, blue) + IntArray(100) { transparent }
        assertTrue(ColorQuantizer.buildMapping(pixels, 2).isEmpty())

        // 需要合并时，透明像素不进映射、应用后保持透明
        val many = IntArray(500) { argb(255, it and 0xFF, (it * 3) and 0xFF, (it * 7) and 0xFF) } +
            IntArray(50) { transparent }
        val mapping = ColorQuantizer.buildMapping(many, 4)
        assertFalse(mapping.containsKey(transparent))
        val copy = many.copyOf()
        ColorQuantizer.applyMapping(copy, mapping)
        assertTrue(copy.copyOfRange(500, 550).all { it == transparent })
    }

    // ---------- applyMapping ----------

    @Test
    fun applyMapping_emptyOrUnmapped_unchanged() {
        val pixels = intArrayOf(red, green, blue)
        ColorQuantizer.applyMapping(pixels, HashMap())
        assertTrue(pixels.contentEquals(intArrayOf(red, green, blue)))

        val mapping = hashMapOf(red to blue)
        ColorQuantizer.applyMapping(pixels, mapping)
        assertTrue(pixels.contentEquals(intArrayOf(blue, green, blue)))
    }
}
