package com.pixelcolorpicker.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 带网格导出：倍率抬高看得见线、长边封顶防爆内存、线位对齐格边界。 */
class GridExportTest {

    @Test
    fun scale_smallCanvas_raisedToTargetCell() {
        // 编辑器 16×16 以 1 倍导出带网格：抬到每格 8px
        assertEquals(8, GridExport.exportScale(1, 16, 16))
        assertEquals(128 to 128, GridExport.exportSize(16, 16, 1))
        assertTrue(GridExport.needsScaleUp(1, 16, 16))
    }

    @Test
    fun scale_requestedLarger_kept() {
        // 首页 16×16 已放大 64 倍：不降倍率
        assertEquals(64, GridExport.exportScale(64, 16, 16))
        assertFalse(GridExport.needsScaleUp(64, 16, 16))
    }

    @Test
    fun scale_999_cappedByMaxDim() {
        // 999×999：4 倍 = 3996 ≤ 4096，每格 4px 线可见、不爆内存
        assertEquals(4, GridExport.exportScale(1, 999, 999))
        assertEquals(3996 to 3996, GridExport.exportSize(999, 999, 1))
    }

    @Test
    fun scale_extremeRatio_cappedByLongSide() {
        assertEquals(4, GridExport.exportScale(1, 1, 999))
        assertEquals(4 to 3996, GridExport.exportSize(1, 999, 1))
        assertEquals(3996 to 4, GridExport.exportSize(999, 1, 1))
    }

    @Test
    fun lineThickness_growsWithCellCapped() {
        assertEquals(1, GridExport.lineThickness(4))
        assertEquals(1, GridExport.lineThickness(8))
        assertEquals(2, GridExport.lineThickness(16))
        assertEquals(4, GridExport.lineThickness(64))
        assertEquals(4, GridExport.lineThickness(512))
    }

    @Test
    fun lineCenters_onCellBoundariesEdgesInside() {
        val centers = GridExport.lineCenters(count = 4, cellPx = 8, thickness = 1)
        assertEquals(5, centers.size)
        // 内部线严格在格边界 8/16/24；首尾向内夹半线宽不被裁
        assertEquals(0.5f, centers[0], 0.001f)
        assertEquals(8f, centers[1], 0.001f)
        assertEquals(16f, centers[2], 0.001f)
        assertEquals(24f, centers[3], 0.001f)
        assertEquals(31.5f, centers[4], 0.001f)
    }

    @Test
    fun lineCenters_999_countAndSpan() {
        val centers = GridExport.lineCenters(count = 999, cellPx = 4, thickness = 1)
        assertEquals(1000, centers.size)
        assertTrue(centers.first() >= 0f)
        assertTrue(centers.last() <= 3996f)
        // 单调递增、间距 = 格宽
        for (i in 1 until centers.size - 2) {
            assertEquals(4f, centers[i + 1] - centers[i], 0.001f)
        }
    }
}
