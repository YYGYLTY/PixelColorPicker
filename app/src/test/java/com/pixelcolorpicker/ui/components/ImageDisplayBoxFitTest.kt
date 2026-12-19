package com.pixelcolorpicker.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 首页展示框真比例 contain：极端比例（1×999 / 999×1）不得拉伸，
 * 短边只保留 1px 发丝线下限；普通比例与旧版 contain 一致。
 */
class ImageDisplayBoxFitTest {

    private fun assertNear(expected: Float, actual: Float, tol: Float = 0.01f) {
        assertTrue("expected $expected actual $actual", abs(expected - actual) <= tol)
    }

    @Test
    fun extreme_1x999_trueRatioCenteredNoStretch() {
        // 容器约 1000×1100px（框高被钳制后的典型尺寸）
        val b = containRectBounds(1000f, 1100f, 1f / 999f)
        val w = b[2] - b[0]
        val h = b[3] - b[1]
        assertNear(1100f, h)                 // 长边铺满
        assertNear(1100f / 999f, w)          // 真宽约 1.1px，未被撑到 4dp（约 11px）
        assertNear(w / h, 1f / 999f, 0.0001f)
        assertNear(500f, (b[0] + b[2]) / 2f) // 水平居中
        assertNear(0f, b[1])
    }

    @Test
    fun extreme_999x1_trueRatioCenteredNoStretch() {
        val b = containRectBounds(1000f, 264f, 999f)
        val w = b[2] - b[0]
        val h = b[3] - b[1]
        assertNear(1000f, w)
        assertNear(1000f / 999f, h)          // 真高约 1px，未被撑到 4dp
        assertNear(w / h, 999f, 0.5f)
        assertNear(132f, (b[1] + b[3]) / 2f) // 垂直居中
        assertNear(0f, b[0])
    }

    @Test
    fun hairlineFloor_atMostOnePixel() {
        // 容器很矮时真宽 <1px：只兜到 1px，不再放大
        val b = containRectBounds(1000f, 300f, 1f / 999f)
        assertNear(1f, b[2] - b[0])
        assertNear(300f, b[3] - b[1])
    }

    @Test
    fun normalRatios_unchangedContain() {
        // 4:3 进正方形容器：宽铺满，高 3/4，上下留白均分
        val b = containRectBounds(800f, 800f, 4f / 3f)
        assertNear(0f, b[0]); assertNear(100f, b[1])
        assertNear(800f, b[2]); assertNear(700f, b[3])
        // 3:4 进正方形容器：高铺满
        val c = containRectBounds(800f, 800f, 3f / 4f)
        assertNear(100f, c[0]); assertNear(0f, c[1])
        assertNear(700f, c[2]); assertNear(800f, c[3])
        // 同比例：铺满无留白
        val d = containRectBounds(640f, 480f, 4f / 3f)
        assertNear(0f, d[0]); assertNear(0f, d[1])
        assertNear(640f, d[2]); assertNear(480f, d[3])
    }

    @Test
    fun invalidInputs_emptyRect() {
        assertEquals(0f, containRectBounds(0f, 100f, 1f)[2])
        assertEquals(0f, containRectBounds(100f, 0f, 1f)[3])
        assertEquals(0f, containRectBounds(100f, 100f, 0f)[2])
        assertEquals(0f, containRectBounds(100f, 100f, Float.NaN)[2])
    }

    @Test
    fun gridStep_denseCanvasThinsOutNotGray() {
        // 格子够大：逐格画
        assertEquals(1, gridLineStep(8f, 100))
        assertEquals(1, gridLineStep(2.5f, 999))
        // 999 格挤进约 1000px：每格约 1px，抽到每 4 格一条（线距约 4px）
        assertEquals(4, gridLineStep(1f, 999))
        assertEquals(2, gridLineStep(2f, 500))
        // 步长不超过格数
        assertEquals(3, gridLineStep(0.1f, 3))
        // 抽线时 alpha 更低，避免洗灰；逐格时保持旧版 0.33
        assertEquals(0.33f, gridLineAlpha(4f))
        assertTrue(gridLineAlpha(1f) < gridLineAlpha(4f))
    }
}
