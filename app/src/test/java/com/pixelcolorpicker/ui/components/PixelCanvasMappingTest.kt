package com.pixelcolorpicker.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 画布触摸映射：极端尺寸（1×999 / 999×1 / 1×1）必须能点中，
 * 缩放必须以当前画面中心为锚点（不跳回顶部）。
 */
class PixelCanvasMappingTest {

    // 模拟竖屏非全屏极端比例画布框（约 970×600 px），最小可点格约 28dp≈77px
    private val boxW = 970f
    private val boxH = 600f
    private val minCell = 77f

    private fun assertNear(expected: Float, actual: Float, tol: Float = 0.01f) {
        assertTrue("expected $expected actual $actual", abs(expected - actual) <= tol)
    }

    @Test
    fun baseCell_extreme_1x999_columnIsTappable() {
        val cell = PixelCanvasMapping.baseCell(boxW, boxH, 1, 999, minCell)
        // 旧实现只有 12px 宽，手指点不中；现在至少 minCell
        assertTrue("cell=$cell", cell >= minCell)
        assertTrue(cell <= boxW)
    }

    @Test
    fun baseCell_extreme_999x1_rowIsTappable() {
        val cell = PixelCanvasMapping.baseCell(boxW, boxH, 999, 1, minCell)
        assertTrue("cell=$cell", cell >= minCell)
        assertTrue(cell <= boxH)
    }

    @Test
    fun baseCell_1x1_fillsContainerShortSide() {
        val cell = PixelCanvasMapping.baseCell(boxW, boxW, 1, 1, minCell)
        assertNear(boxW, cell)
    }

    @Test
    fun baseCell_normal_contain() {
        // 16×16 放进 970×600：按高 contain
        assertNear(600f / 16f, PixelCanvasMapping.baseCell(boxW, boxH, 16, 16, minCell))
        // 100×999 极端比例：100 列铺满容器宽，纵向滚动
        assertNear(boxW / 100f, PixelCanvasMapping.baseCell(boxW, boxH, 100, 999, minCell))
    }

    @Test
    fun touch_1x999_centerColumnHits_outsideMisses() {
        val cell = PixelCanvasMapping.baseCell(boxW, boxH, 1, 999, minCell)
        val (ox, oy) = PixelCanvasMapping.initialOffset(boxW, boxH, cell, 999 * cell)
        // 初始：列居中、从第 0 行开始
        assertNear((boxW - cell) / 2f, ox)
        assertNear(0f, oy)
        // 点列中心附近 -> 第 0 列，行号按 y/cell
        assertEquals(
            0 to 3,
            PixelCanvasMapping.touchToCell(boxW / 2f, cell * 3.5f, ox, oy, cell, 1, 999),
        )
        // 列外（左右留白）-> null
        assertNull(PixelCanvasMapping.touchToCell(ox - 1f, cell * 3.5f, ox, oy, cell, 1, 999))
        assertNull(
            PixelCanvasMapping.touchToCell(ox + cell + 1f, cell * 3.5f, ox, oy, cell, 1, 999),
        )
        // 滚动到底部附近仍能点中最后一行
        val (bx, by) = PixelCanvasMapping.offsetForScrollFraction(
            boxW, boxH, cell, 999 * cell, 0f, 1f,
        )
        assertEquals(
            0 to 998,
            PixelCanvasMapping.touchToCell(boxW / 2f, boxH - cell / 2f, bx, by, cell, 1, 999),
        )
    }

    @Test
    fun touch_999x1_centerRowHits_outsideMisses() {
        val cell = PixelCanvasMapping.baseCell(boxW, boxH, 999, 1, minCell)
        val (ox, oy) = PixelCanvasMapping.initialOffset(boxW, boxH, 999 * cell, cell)
        assertNear(0f, ox)
        assertNear((boxH - cell) / 2f, oy)
        assertEquals(
            5 to 0,
            PixelCanvasMapping.touchToCell(cell * 5.5f, boxH / 2f, ox, oy, cell, 999, 1),
        )
        assertNull(PixelCanvasMapping.touchToCell(cell * 5.5f, oy - 1f, ox, oy, cell, 999, 1))
        assertNull(
            PixelCanvasMapping.touchToCell(cell * 5.5f, oy + cell + 1f, ox, oy, cell, 999, 1),
        )
    }

    @Test
    fun touch_1x1_centerAndCorners() {
        val cell = PixelCanvasMapping.baseCell(boxW, boxW, 1, 1, minCell)
        val (ox, oy) = PixelCanvasMapping.initialOffset(boxW, boxW, cell, cell)
        assertEquals(
            0 to 0,
            PixelCanvasMapping.touchToCell(boxW / 2f, boxW / 2f, ox, oy, cell, 1, 1),
        )
        assertEquals(
            0 to 0,
            PixelCanvasMapping.touchToCell(ox + 1f, oy + 1f, ox, oy, cell, 1, 1),
        )
        // 刚出左/上边缘不能误映射到 (0,0)（floor 而非截断）
        assertNull(PixelCanvasMapping.touchToCell(ox - 1f, boxW / 2f, ox, oy, cell, 1, 1))
        assertNull(PixelCanvasMapping.touchToCell(boxW / 2f, oy - 1f, ox, oy, cell, 1, 1))
    }

    @Test
    fun touch_normal_grid() {
        val cell = 50f
        assertEquals(
            3 to 2,
            PixelCanvasMapping.touchToCell(175f, 125f, 0f, 0f, cell, 16, 16),
        )
        assertNull(PixelCanvasMapping.touchToCell(-1f, 125f, 0f, 0f, cell, 16, 16))
        assertNull(PixelCanvasMapping.touchToCell(16 * cell, 0f, 0f, 0f, cell, 16, 16))
    }

    @Test
    fun centerAnchoredZoom_keepsCenterContentPoint() {
        // 已滚动到中间某处（offset 非 0），放大 2 倍/缩小一半：
        // 容器中心对准的内容点必须不变（旧滑块实现会跳回顶部/正中间）
        val ox = -1234f
        val oy = -5678f
        for (newCell in listOf(154f, 38.5f, 770f)) {
            val (nx, ny) = PixelCanvasMapping.centerAnchoredOffset(
                ox, oy, boxW, boxH, oldCell = 77f, newCell = newCell,
            )
            val centerContentBeforeX = (boxW / 2f - ox) / 77f
            val centerContentAfterX = (boxW / 2f - nx) / newCell
            val centerContentBeforeY = (boxH / 2f - oy) / 77f
            val centerContentAfterY = (boxH / 2f - ny) / newCell
            assertNear(centerContentBeforeX, centerContentAfterX, 0.001f)
            assertNear(centerContentBeforeY, centerContentAfterY, 0.001f)
        }
    }

    @Test
    fun centerAnchoredZoom_withPan_addsPan() {
        val (nx, ny) = PixelCanvasMapping.centerAnchoredOffset(
            0f, 0f, boxW, boxH, oldCell = 50f, newCell = 50f, panX = 30f, panY = -20f,
        )
        assertNear(30f, nx)
        assertNear(-20f, ny)
    }

    @Test
    fun scrollFraction_roundTrip() {
        val contentW = 77f
        val contentH = 999 * 77f
        val (ox, oy) = PixelCanvasMapping.offsetForScrollFraction(
            boxW, boxH, contentW, contentH, 0f, 0.25f,
        )
        val (fx, fy) = PixelCanvasMapping.scrollFraction(
            boxW, boxH, contentW, contentH, ox, oy,
        )
        assertNear(0f, fx, 0.001f)
        assertNear(0.25f, fy, 0.001f)
    }

    @Test
    fun baseCell_extreme_1x999_notAThinStrip() {
        // 28dp 最小格在宽画布框里只是一条细线，看起来像空白；
        // 初始格子至少占容器短边 1/5。
        val cell = PixelCanvasMapping.baseCell(boxW, boxH, 1, 999, minCell)
        assertTrue("cell=$cell", cell >= boxH / 5f - 0.01f)
        val cellRow = PixelCanvasMapping.baseCell(boxW, boxH, 999, 1, minCell)
        assertTrue("cell=$cellRow", cellRow >= boxH / 5f - 0.01f)
    }

    @Test
    fun visibleRange_1x999_initialAndEnd() {
        val cell = PixelCanvasMapping.baseCell(boxW, boxH, 1, 999, minCell)
        val (ox, oy) = PixelCanvasMapping.initialOffset(boxW, boxH, cell, 999 * cell)
        // 初始：唯一一列可见、从第 0 行开始
        assertEquals(0..0, PixelCanvasMapping.visibleCellRange(ox, boxW, cell, 1))
        val yRange = PixelCanvasMapping.visibleCellRange(oy, boxH, cell, 999)
        assertEquals(0, yRange.first)
        assertTrue(yRange.last in 1 until 999)
        // 滚到底：最后一行可见
        val (_, by) = PixelCanvasMapping.offsetForScrollFraction(
            boxW, boxH, cell, 999 * cell, 0f, 1f,
        )
        val endRange = PixelCanvasMapping.visibleCellRange(by, boxH, cell, 999)
        assertEquals(998, endRange.last)
    }

    @Test
    fun visibleRange_999x1_initialAndEnd() {
        val cell = PixelCanvasMapping.baseCell(boxW, boxH, 999, 1, minCell)
        val (ox, oy) = PixelCanvasMapping.initialOffset(boxW, boxH, 999 * cell, cell)
        assertEquals(0..0, PixelCanvasMapping.visibleCellRange(oy, boxH, cell, 1))
        val xRange = PixelCanvasMapping.visibleCellRange(ox, boxW, cell, 999)
        assertEquals(0, xRange.first)
        val (bx, _) = PixelCanvasMapping.offsetForScrollFraction(
            boxW, boxH, 999 * cell, cell, 1f, 0f,
        )
        assertEquals(
            998,
            PixelCanvasMapping.visibleCellRange(bx, boxW, cell, 999).last,
        )
    }

    @Test
    fun visibleRange_offscreenIsEmpty() {
        assertTrue(
            PixelCanvasMapping.visibleCellRange(100000f, boxW, 50f, 16).isEmpty(),
        )
        assertTrue(
            PixelCanvasMapping.visibleCellRange(-100000f, boxW, 50f, 16).isEmpty(),
        )
        assertTrue(
            PixelCanvasMapping.visibleCellRange(0f, boxW, 0f, 16).isEmpty(),
        )
    }

    @Test
    fun clampOffset_smallContentMovesFreely_notForcedToCenter() {
        // 回归：小画布旧实现被强制居中，缩小跨过容器尺寸就跳回中心，
        // 且无法上下左右自由移动。现在任意停留位置都原样保留。
        val (ax, ay) = PixelCanvasMapping.clampOffset(0f, 0f, boxW, boxH, 100f, 100f)
        assertNear(0f, ax)
        assertNear(0f, ay)
        val (bx, by) = PixelCanvasMapping.clampOffset(
            boxW - 100f, boxH - 100f, boxW, boxH, 100f, 100f,
        )
        assertNear(boxW - 100f, bx)
        assertNear(boxH - 100f, by)
        // 但不能把整幅拖出容器：至少保留 keepVisible 一截在容器内
        // （横轴 keep=145.5>100 整幅可见；纵轴 keep=90，可露出 10px）
        val (cx, cy) = PixelCanvasMapping.clampOffset(99999f, -99999f, boxW, boxH, 100f, 100f)
        assertNear(boxW - 100f, cx)
        assertNear(-10f, cy)
        // 大内容：至少保留一截可见，不能完全拖走
        val (lx, _) = PixelCanvasMapping.clampOffset(99999f, 0f, boxW, boxH, 5000f, 5000f)
        assertTrue(lx < boxW && lx + 5000f > boxW)
        val (rx, _) = PixelCanvasMapping.clampOffset(-99999f, 0f, boxW, boxH, 5000f, 5000f)
        assertTrue(rx < 0f && rx + 5000f > 0f)
    }

    @Test
    fun zoomOutAcrossContainerSize_noSnapToCenter() {
        // 回归（用户诊断）：拉条缩小，内容从大于容器缩到小于容器时，
        // 旧 clamp 把偏移改写成居中值，画面突然跳到画布中心。
        // 现在中心锚定 + clamp 后，容器中心对准的内容点全程不变。
        var cell = 40f // 16 格 → 640px，容器 1000×500：横向放得下、纵向放不下
        var (ox, oy) = PixelCanvasMapping.clampOffset(
            60f, -80f, boxW, boxH, 16 * cell, 16 * cell,
        )
        val centerCellX = (boxW / 2f - ox) / cell
        val centerCellY = (boxH / 2f - oy) / cell
        // 逐步缩小到格 10px（内容 160px，两轴都远小于容器）
        while (cell > 10f) {
            val newCell = cell * 0.9f
            val (nx, ny) = PixelCanvasMapping.centerAnchoredOffset(
                ox, oy, boxW, boxH, cell, newCell,
            )
            val clamped = PixelCanvasMapping.clampOffset(
                nx, ny, boxW, boxH, 16 * newCell, 16 * newCell,
            )
            ox = clamped.first
            oy = clamped.second
            cell = newCell
            assertNear(centerCellX, (boxW / 2f - ox) / cell, 0.01f)
            assertNear(centerCellY, (boxH / 2f - oy) / cell, 0.01f)
        }
        // 缩小后画布不在中心（保持了缩放前的位置关系），且能自由拖动停留
        val (dx, dy) = PixelCanvasMapping.clampOffset(
            ox + 120f, oy - 60f, boxW, boxH, 16 * cell, 16 * cell,
        )
        assertNear(ox + 120f, dx)
        assertNear(oy - 60f, dy)
    }

    @Test
    fun resizeAnchored_keepsCenterContentPoint_whenCellChanges() {
        // 旧容器 1000×500、格 10px，offset 把内容点 (80, 40) 对准旧中心
        val (ox, oy) = 500f - 80f * 10f to 250f - 40f * 10f
        // 容器变矮（滑杆展开挤压）格子随之变小为 8px
        val (nx, ny) = PixelCanvasMapping.resizeAnchoredOffset(
            ox, oy, 1000f, 500f, 1000f, 400f, 10f, 8f,
        )
        // 新中心对准的仍是同一内容点 (80, 40)，不跳回画布中心
        assertNear(80f, (500f - nx) / 8f)
        assertNear(40f, (200f - ny) / 8f)
    }

    @Test
    fun resizeAnchored_sameSize_isIdentity() {
        val (nx, ny) = PixelCanvasMapping.resizeAnchoredOffset(
            -123f, 45f, 1000f, 500f, 1000f, 500f, 10f, 10f,
        )
        assertNear(-123f, nx)
        assertNear(45f, ny)
    }

    @Test
    fun resizeAnchored_rotation_keepsCenterContentPoint() {
        // 横屏 2000×900 格 20 -> 竖屏 900×2000 格 9，中心内容点不变
        val (ox, oy) = 1000f - 30f * 20f to 450f - 12f * 20f
        val (nx, ny) = PixelCanvasMapping.resizeAnchoredOffset(
            ox, oy, 2000f, 900f, 900f, 2000f, 20f, 9f,
        )
        assertNear(30f, (450f - nx) / 9f)
        assertNear(12f, (1000f - ny) / 9f)
    }

    // ---- 全屏缩放跳中心第三轮修复回归 ----

    @Test
    fun transform_pointerCountChangeFrame_skipped() {
        // 第二指落下那一帧：质心从单指跳到双指中点，假平移，必须跳过
        assertTrue(!PixelCanvasMapping.shouldApplyTransform(1, 2, false, false))
        // 双指抬起一指那一帧：质心跳回单指，同样跳过
        assertTrue(!PixelCanvasMapping.shouldApplyTransform(2, 1, false, false))
        // 手指数稳定时正常应用（双指捏合 / 抬指后单指平移）
        assertTrue(PixelCanvasMapping.shouldApplyTransform(2, 2, false, false))
        assertTrue(PixelCanvasMapping.shouldApplyTransform(1, 1, false, false))
        // 进出遮挡区（色板）的变化帧跳过，稳定后恢复
        assertTrue(!PixelCanvasMapping.shouldApplyTransform(2, 2, true, false))
        assertTrue(!PixelCanvasMapping.shouldApplyTransform(2, 2, false, true))
    }

    @Test
    fun zoomSlider_logMapping_roundTripAndEnds() {
        assertNear(PixelCanvasMapping.SCALE_MIN, PixelCanvasMapping.scaleForSliderFraction(0f), 0.001f)
        assertNear(PixelCanvasMapping.SCALE_MAX, PixelCanvasMapping.scaleForSliderFraction(1f), 0.01f)
        for (scale in listOf(0.1f, 0.5f, 1f, 2f, 5f, 16f, 50f)) {
            val back = PixelCanvasMapping.scaleForSliderFraction(
                PixelCanvasMapping.sliderFractionForScale(scale),
            )
            assertNear(scale, back, scale * 0.01f)
        }
        // 1 倍在行程中段附近（旧线性只有 1.8%，挪一点就暴涨）
        val f1 = PixelCanvasMapping.sliderFractionForScale(1f)
        assertTrue("f1=$f1", f1 in 0.3f..0.45f)
        // 等距滑动 = 等比例：中点倍数是两端几何平均
        assertNear(
            kotlin.math.sqrt(PixelCanvasMapping.SCALE_MIN * PixelCanvasMapping.SCALE_MAX),
            PixelCanvasMapping.scaleForSliderFraction(0.5f),
            0.01f,
        )
    }

    @Test
    fun clampScale_unifiedRange() {
        assertNear(PixelCanvasMapping.SCALE_MIN, PixelCanvasMapping.clampScale(0.01f))
        assertNear(PixelCanvasMapping.SCALE_MAX, PixelCanvasMapping.clampScale(400f))
        assertNear(1f, PixelCanvasMapping.clampScale(Float.NaN))
        assertNear(2f, PixelCanvasMapping.clampScale(2f))
    }
}
