package com.pixelcolorpicker.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneratedCanvasTest {

    @Test
    fun effectiveSize_notPixelated_usesCanvasSetting() {
        assertEquals(
            32 to 24,
            GeneratedCanvas.effectiveSize(false, 16, 16, 32, 24),
        )
    }

    @Test
    fun effectiveSize_pixelated_freezesGeneratedSize() {
        // 生成后改尺寸（含同比例放大、改比例）：展示尺寸不变
        assertEquals(
            16 to 16,
            GeneratedCanvas.effectiveSize(true, 16, 16, 32, 32),
        )
        assertEquals(
            16 to 16,
            GeneratedCanvas.effectiveSize(true, 16, 16, 1, 999),
        )
    }

    @Test
    fun effectiveSize_noSnapshot_fallsBackToCanvas() {
        assertEquals(
            32 to 24,
            GeneratedCanvas.effectiveSize(true, 0, 0, 32, 24),
        )
    }


    @Test
    fun effectiveSize_quarterTurn_swapsDimensions() {
        // 已生成横图 32x16 旋转 90°/270°：有效尺寸互换为 16x32，
        // 展示/网格/色板/编码全部随之互换（旧版不变，画面变形且数据不变）
        assertEquals(16 to 32, GeneratedCanvas.effectiveSize(true, 32, 16, 32, 16, 90f))
        assertEquals(16 to 32, GeneratedCanvas.effectiveSize(true, 32, 16, 32, 16, 270f))
        assertEquals(16 to 32, GeneratedCanvas.effectiveSize(true, 32, 16, 32, 16, -90f))
        // 0°/180°/360° 不互换
        assertEquals(32 to 16, GeneratedCanvas.effectiveSize(true, 32, 16, 32, 16, 0f))
        assertEquals(32 to 16, GeneratedCanvas.effectiveSize(true, 32, 16, 32, 16, 180f))
        assertEquals(32 to 16, GeneratedCanvas.effectiveSize(true, 32, 16, 32, 16, 360f))
        // 极端比例互换
        assertEquals(1 to 999, GeneratedCanvas.effectiveSize(true, 999, 1, 999, 1, 90f))
        assertEquals(999 to 1, GeneratedCanvas.effectiveSize(true, 1, 999, 1, 999, 90f))
        // 未生成时按画布设定互换
        assertEquals(16 to 32, GeneratedCanvas.effectiveSize(false, 0, 0, 32, 16, 90f))
        // 冻结规则不受旋转影响：改比例后仍用生成快照（互换后）
        assertEquals(16 to 32, GeneratedCanvas.effectiveSize(true, 32, 16, 8, 8, 90f))
    }

    @Test
    fun isQuarterTurn_cases() {
        assertTrue(GeneratedCanvas.isQuarterTurn(90f))
        assertTrue(GeneratedCanvas.isQuarterTurn(270f))
        assertTrue(GeneratedCanvas.isQuarterTurn(-90f))
        assertFalse(GeneratedCanvas.isQuarterTurn(0f))
        assertFalse(GeneratedCanvas.isQuarterTurn(180f))
        assertFalse(GeneratedCanvas.isQuarterTurn(360f))
    }

    @Test
    fun sameRatio_cases() {
        assertTrue(GeneratedCanvas.sameRatio(16, 16, 999, 999))
        assertTrue(GeneratedCanvas.sameRatio(32, 16, 2, 1))
        assertFalse(GeneratedCanvas.sameRatio(32, 16, 16, 32))
        assertFalse(GeneratedCanvas.sameRatio(0, 16, 16, 16))
        assertFalse(GeneratedCanvas.sameRatio(16, 16, 16, 0))
    }

    @Test
    fun sizeChangeNeedsRecrop_cases() {
        // 已生成且改比例 → 需要重新裁剪
        assertTrue(GeneratedCanvas.sizeChangeNeedsRecrop(true, 16, 16, 16, 24))
        assertTrue(GeneratedCanvas.sizeChangeNeedsRecrop(true, 32, 16, 16, 32))
        // 同比例改大小立即生效 → 不需要重新裁剪
        assertFalse(GeneratedCanvas.sizeChangeNeedsRecrop(true, 16, 16, 32, 32))
        assertFalse(GeneratedCanvas.sizeChangeNeedsRecrop(true, 32, 16, 16, 8))
        assertFalse(GeneratedCanvas.sizeChangeNeedsRecrop(true, 999, 999, 16, 16))
        // 改回生成尺寸 / 未生成 → 不需要
        assertFalse(GeneratedCanvas.sizeChangeNeedsRecrop(true, 16, 16, 16, 16))
        assertFalse(GeneratedCanvas.sizeChangeNeedsRecrop(false, 16, 16, 32, 32))
        assertFalse(GeneratedCanvas.sizeChangeNeedsRecrop(true, 0, 0, 32, 32))
    }
}
