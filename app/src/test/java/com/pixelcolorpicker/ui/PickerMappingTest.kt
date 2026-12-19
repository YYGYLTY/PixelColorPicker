package com.pixelcolorpicker.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 取色坐标映射：指示器中心必须与采样像素严格重合（修「取色不准」）。 */
class PickerMappingTest {

    private fun assertNear(expected: Float, actual: Float, tol: Float = 0.01f) {
        assertTrue("expected $expected actual $actual", abs(expected - actual) <= tol)
    }

    @Test
    fun identity_centerAndCorners() {
        val base = PickerMapping.fitRect(400f, 400f, 1f)
        // 中心点 -> 中心像素
        assertEquals(50 to 50, PickerMapping.screenToPixel(200f, 200f, 400f, 400f, base, 100, 100, 1f, 0f, 0f))
        assertEquals(0 to 0, PickerMapping.screenToPixel(0f, 0f, 400f, 400f, base, 100, 100, 1f, 0f, 0f))
        // 右/下边缘夹到最后一格，不越界
        assertEquals(99 to 99, PickerMapping.screenToPixel(400f, 400f, 400f, 400f, base, 100, 100, 1f, 0f, 0f))
        // 图片外 -> null
        assertNull(PickerMapping.screenToPixel(-1f, 200f, 400f, 400f, base, 100, 100, 1f, 0f, 0f))
        assertNull(PickerMapping.screenToPixel(200f, 401f, 400f, 400f, base, 100, 100, 1f, 0f, 0f))
    }

    @Test
    fun letterbox_outsideImageReturnsNull() {
        // 横图放进竖框：上下留白，留白处取色应为 null
        val base = PickerMapping.fitRect(400f, 800f, 2f)
        assertNear(300f, base.top)
        assertNull(PickerMapping.screenToPixel(200f, 100f, 400f, 800f, base, 200, 100, 1f, 0f, 0f))
        assertEquals(100 to 50, PickerMapping.screenToPixel(200f, 400f, 400f, 800f, base, 200, 100, 1f, 0f, 0f))
    }

    @Test
    fun roundTrip_pixelToScreenToPixel_allScalesOffsets() {
        val boxW = 1080f; val boxH = 1600f
        val bmpW = 640; val bmpH = 480
        val base = PickerMapping.fitRect(boxW, boxH, bmpW.toFloat() / bmpH)
        val transforms = listOf(
            PickerMapping.Transform(1f, 0f, 0f),
            PickerMapping.Transform(2.5f, 120f, -80f),
            PickerMapping.Transform(12f, -900f, 700f),
            PickerMapping.Transform(1.3f, 33f, 17f),
        )
        val pixels = listOf(0 to 0, 639 to 479, 320 to 240, 1 to 478, 638 to 1, 123 to 456)
        for (t in transforms) {
            for ((px, py) in pixels) {
                val (sx, sy) = PickerMapping.pixelCenterToScreen(
                    px, py, boxW, boxH, base, bmpW, bmpH, t.scale, t.offsetX, t.offsetY,
                )
                val back = PickerMapping.screenToPixel(
                    sx, sy, boxW, boxH, base, bmpW, bmpH, t.scale, t.offsetX, t.offsetY,
                )
                assertEquals("t=$t pixel=($px,$py) screen=($sx,$sy)", px to py, back)
            }
        }
    }

    @Test
    fun centroidZoom_pointUnderCentroidStays() {
        val boxW = 1000f; val boxH = 1000f
        val base = PickerMapping.fitRect(boxW, boxH, 1f)
        val old = PickerMapping.Transform(2f, 50f, -30f)
        val centroidX = 700f; val centroidY = 350f
        val before = PickerMapping.screenToPixel(
            centroidX, centroidY, boxW, boxH, base, 500, 500, old.scale, old.offsetX, old.offsetY,
        )
        val new = PickerMapping.transformAfterGesture(
            old, zoomFactor = 1.8f, panX = 0f, panY = 0f,
            centroidX = centroidX, centroidY = centroidY,
            boxW = boxW, boxH = boxH, baseW = base.width, baseH = base.height,
        )
        val after = PickerMapping.screenToPixel(
            centroidX, centroidY, boxW, boxH, base, 500, 500, new.scale, new.offsetX, new.offsetY,
        )
        assertEquals(before, after)
        assertNear(3.6f, new.scale)
    }

    @Test
    fun transform_clampsScaleAndOffset() {
        val t = PickerMapping.transformAfterGesture(
            PickerMapping.Transform(10f, 0f, 0f),
            zoomFactor = 5f, panX = 99999f, panY = -99999f,
            centroidX = 500f, centroidY = 500f,
            boxW = 1000f, boxH = 1000f, baseW = 1000f, baseH = 1000f,
        )
        assertNear(12f, t.scale)
        assertNear(5500f, t.offsetX)   // (1000*12-1000)/2
        assertNear(-5500f, t.offsetY)
        // 缩回 1 倍时偏移归零（图片不比容器大，不许拖走）
        val t2 = PickerMapping.transformAfterGesture(
            PickerMapping.Transform(2f, 300f, 300f),
            zoomFactor = 0.1f, panX = 0f, panY = 0f,
            centroidX = 500f, centroidY = 500f,
            boxW = 1000f, boxH = 1000f, baseW = 1000f, baseH = 1000f,
        )
        assertNear(1f, t2.scale)
        assertNear(0f, t2.offsetX)
        assertNear(0f, t2.offsetY)
    }

    @Test
    fun indicatorCenter_isSampledPixelCenter_noHiddenOffset() {
        // 回归：旧版准星上移 64dp。指示器坐标必须等于像素中心映射，
        // 且该点反查回来正是同一像素。
        val boxW = 900f; val boxH = 1400f
        val base = PickerMapping.fitRect(boxW, boxH, 0.75f)
        val (sx, sy) = PickerMapping.pixelCenterToScreen(
            200, 300, boxW, boxH, base, 600, 800, 3f, 40f, -25f,
        )
        assertEquals(
            200 to 300,
            PickerMapping.screenToPixel(sx, sy, boxW, boxH, base, 600, 800, 3f, 40f, -25f),
        )
    }

    @Test
    fun singleFingerDelta_normalDrag() {
        assertEquals(
            15f to -5f,
            PickerMapping.singleFingerDelta(1L, 100f, 200f, 1L, 115f, 195f, wasTransform = false),
        )
    }

    @Test
    fun singleFingerDelta_afterPinchRelease_noJump() {
        // 回归：双指捏合中记录的是第一指 (300,400)，抬起后剩第二指 (700,400)，
        // 直接作差会假跳 400px；切回单指的第一帧位移必须为 0。
        assertEquals(
            0f to 0f,
            PickerMapping.singleFingerDelta(1L, 300f, 400f, 2L, 700f, 400f, wasTransform = true),
        )
        // 即使剩下的是同一根手指，双指刚结束的第一帧也不应用位移
        assertEquals(
            0f to 0f,
            PickerMapping.singleFingerDelta(1L, 300f, 400f, 1L, 305f, 402f, wasTransform = true),
        )
        // 手指 id 变化（换指）同样不跳
        assertEquals(
            0f to 0f,
            PickerMapping.singleFingerDelta(1L, 300f, 400f, 2L, 700f, 400f, wasTransform = false),
        )
        // 基准重置后下一帧正常跟手
        assertEquals(
            10f to 3f,
            PickerMapping.singleFingerDelta(2L, 700f, 400f, 2L, 710f, 403f, wasTransform = false),
        )
    }

    @Test
    fun pickerSampleSize_normalPhotoStaysFullResolution() {
        // 常规照片全分辨率：采样读到的就是原图像素（修「取色像素化/不准」）
        assertEquals(1, PickerMapping.pickerSampleSize(4000, 3000, 8192, 24_000_000L))
        assertEquals(1, PickerMapping.pickerSampleSize(6000, 4000, 8192, 24_000_000L))
        assertEquals(1, PickerMapping.pickerSampleSize(1920, 1080, 8192, 24_000_000L))
        // 旋转图上限 1600 万：1200 万像素仍全分辨率
        assertEquals(1, PickerMapping.pickerSampleSize(4000, 3000, 8192, 16_000_000L))
    }

    @Test
    fun pickerSampleSize_hugeImageDownsamplesDisplayOnly() {
        // 4800 万像素超上限：显示降采样一半（采样仍走区域解码读原图）
        assertEquals(2, PickerMapping.pickerSampleSize(8000, 6000, 8192, 24_000_000L))
        // 2400 万像素旋转图超旋转上限：降采样一半
        assertEquals(2, PickerMapping.pickerSampleSize(6000, 4000, 8192, 16_000_000L))
        // 全景图像素数不大但边长超 8192：也要降采样
        assertEquals(2, PickerMapping.pickerSampleSize(12000, 1000, 8192, 24_000_000L))
        // 极端大图继续翻倍
        assertEquals(4, PickerMapping.pickerSampleSize(16000, 12000, 8192, 24_000_000L))
        // 非法输入不崩
        assertEquals(1, PickerMapping.pickerSampleSize(0, 0, 8192, 24_000_000L))
    }

    @Test
    fun displayOriginalPixel_proportionalCenterMapping() {
        // 原图 4000x3000、显示位图 2000x1500（降采样一半）
        assertEquals(
            0 to 0,
            PickerMapping.displayPixelForOriginalPixel(0, 0, 4000, 3000, 2000, 1500),
        )
        assertEquals(
            1999 to 1499,
            PickerMapping.displayPixelForOriginalPixel(3999, 2999, 4000, 3000, 2000, 1500),
        )
        assertEquals(
            1000 to 750,
            PickerMapping.displayPixelForOriginalPixel(2000, 1500, 4000, 3000, 2000, 1500),
        )
        // 显示像素中心对应原图：最后一格的中心落在原图最后一格，不越界
        assertEquals(
            3999 to 2999,
            PickerMapping.originalPixelForDisplayPixel(1999, 1499, 2000, 1500, 4000, 3000),
        )
        // 第一格中心在原图第 1 格（覆盖原图 0..1 两格的中心），不系统性偏左上
        assertEquals(
            1 to 1,
            PickerMapping.originalPixelForDisplayPixel(0, 0, 2000, 1500, 4000, 3000),
        )
        // 同尺寸时恒等
        assertEquals(
            123 to 456,
            PickerMapping.originalPixelForDisplayPixel(123, 456, 800, 600, 800, 600),
        )
        assertEquals(
            123 to 456,
            PickerMapping.displayPixelForOriginalPixel(123, 456, 800, 600, 800, 600),
        )
    }

    @Test
    fun screenToPixel_usesOriginalCoordinatesNotDisplayBitmap() {
        // 原图 4000x3000 显示进 1000x1000 框：中心应采到原图中心像素，
        // 而不是降采样显示位图（2000x1500）的坐标。
        val base = PickerMapping.fitRect(1000f, 1000f, 4000f / 3000f)
        assertEquals(
            2000 to 1500,
            PickerMapping.screenToPixel(500f, 500f, 1000f, 1000f, base, 4000, 3000, 1f, 0f, 0f),
        )
        // 准星画在原图像素中心，反查回来仍是同一原图像素
        val (sx, sy) = PickerMapping.pixelCenterToScreen(
            3999, 2999, 1000f, 1000f, base, 4000, 3000, 2f, 30f, -20f,
        )
        assertEquals(
            3999 to 2999,
            PickerMapping.screenToPixel(sx, sy, 1000f, 1000f, base, 4000, 3000, 2f, 30f, -20f),
        )
    }

    @Test
    fun orientedToStoredPixel_allRotations() {
        // 存储尺寸 4x3；90/270 旋转后显示尺寸 3x4
        assertEquals(3 to 4, PickerMapping.orientedSize(4, 3, 90))
        assertEquals(3 to 4, PickerMapping.orientedSize(4, 3, 270))
        assertEquals(4 to 3, PickerMapping.orientedSize(4, 3, 0))
        assertEquals(4 to 3, PickerMapping.orientedSize(4, 3, 180))

        assertEquals(1 to 2, PickerMapping.orientedToStoredPixel(1, 2, 4, 3, 0))
        // 顺时针 90：显示左上 = 存储左下；显示右下 = 存储右上
        assertEquals(0 to 2, PickerMapping.orientedToStoredPixel(0, 0, 4, 3, 90))
        assertEquals(3 to 0, PickerMapping.orientedToStoredPixel(2, 3, 4, 3, 90))
        // 180：显示左上 = 存储右下
        assertEquals(3 to 2, PickerMapping.orientedToStoredPixel(0, 0, 4, 3, 180))
        assertEquals(0 to 0, PickerMapping.orientedToStoredPixel(3, 2, 4, 3, 180))
        // 顺时针 270：显示左上 = 存储右上；显示右下 = 存储左下
        assertEquals(3 to 0, PickerMapping.orientedToStoredPixel(0, 0, 4, 3, 270))
        assertEquals(0 to 2, PickerMapping.orientedToStoredPixel(2, 3, 4, 3, 270))
    }

    @Test
    fun visibleOriginalRect_fitAndZoom() {
        // 适配视图：整图可见（外扩被夹回原图范围）
        val base = PickerMapping.fitRect(1000f, 1000f, 2f) // 4000x2000 图
        val fit = PickerMapping.visibleOriginalRect(
            1000f, 1000f, base, 4000, 2000, 1f, 0f, 0f, marginFraction = 0f,
        )!!
        assertEquals(listOf(0, 0, 4000, 2000), fit.toList())
        // 放大 4 倍居中：可见原图中央 1/4 宽
        val zoom = PickerMapping.visibleOriginalRect(
            1000f, 1000f, base, 4000, 2000, 4f, 0f, 0f, marginFraction = 0f,
        )!!
        assertEquals(1500, zoom[0]); assertEquals(2500, zoom[2])
        assertEquals(500, zoom[1]); assertEquals(1500, zoom[3])
        // 平移后矩形随之移动且不越界
        val panned = PickerMapping.visibleOriginalRect(
            1000f, 1000f, base, 4000, 2000, 4f, 400f, 0f, marginFraction = 0f,
        )!!
        assertTrue(panned[0] < zoom[0])
        assertTrue(panned[0] >= 0 && panned[2] <= 4000)
    }

    @Test
    fun detailSampleSize_cases() {
        assertEquals(1, PickerMapping.detailSampleSize(1000, 800, 2048))
        assertEquals(1, PickerMapping.detailSampleSize(2048, 10, 2048))
        assertEquals(2, PickerMapping.detailSampleSize(4000, 3000, 2048))
        assertEquals(4, PickerMapping.detailSampleSize(8000, 6000, 2048))
    }
}
