package com.pixelcolorpicker.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

/**
 * Pixelator 单元测试。
 *
 * 注意 JVM 环境没有 Android Bitmap：Nearest + 无变换路径会走
 * nearestViaAndroid 的 catch 退化分支（自研采样）。真机上该路径走
 * Bitmap.createScaledBitmap。带变换（平移/缩放/旋转）的 Nearest
 * 在真机上同样走自研 sampleNearest，因此下面两个回归测试
 * 锁定的是真机也会发生的坐标偏移（已修复），不只是 JVM 退化路径的问题。
 */
class PixelatorTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int) =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    private val black = argb(255, 0, 0, 0)
    private val white = argb(255, 255, 255, 255)
    private val red = argb(255, 255, 0, 0)
    private val blue = argb(255, 0, 0, 255)

    private fun pixelate(
        src: IntArray, srcW: Int, srcH: Int, outW: Int, outH: Int,
        algorithm: PixelAlgorithm,
        scale: Float = 1f, offsetX: Float = 0f, offsetY: Float = 0f,
        rotationDeg: Float = 0f,
        customKernel: PixelAlgorithm = PixelAlgorithm.Bilinear,
        customSamples: Int = 4,
    ) = Pixelator.pixelate(
        src, srcW, srcH, outW, outH, scale, offsetX, offsetY, rotationDeg,
        algorithm, customKernel, customSamples,
    )

    private fun assertChannelNear(expected: Int, actual: Int, tolerance: Int, msg: String) {
        for (shift in listOf(24, 16, 8, 0)) {
            val e = (expected ushr shift) and 0xFF
            val a = (actual ushr shift) and 0xFF
            assertTrue("$msg shift=$shift expected~$e actual=$a", abs(e - a) <= tolerance)
        }
    }

    // ---------- 纯色不变性：所有算法、放大/缩小/非正方形 ----------

    @Test
    fun solidColor_allAlgorithms_anySize() {
        val color = argb(255, 37, 150, 209)
        val src = IntArray(7 * 5) { color }
        for (algo in PixelAlgorithm.entries) {
            for ((outW, outH) in listOf(1 to 1, 3 to 3, 7 to 5, 16 to 9, 32 to 32)) {
                val out = pixelate(src, 7, 5, outW, outH, algo)
                assertEquals("$algo ${outW}x$outH size", outW * outH, out.size)
                assertTrue(
                    "$algo ${outW}x$outH 应保持纯色，实际 ${out.toSet()}",
                    out.all { it == color },
                )
            }
        }
    }

    @Test
    fun solidColor_withTransform_staysSolid() {
        val color = argb(200, 10, 220, 90) // 半透明也应保持
        val src = IntArray(8 * 8) { color }
        for (algo in PixelAlgorithm.entries) {
            val out = pixelate(
                src, 8, 8, 6, 4, algo,
                scale = 2.5f, offsetX = 0.1f, offsetY = -0.05f, rotationDeg = 30f,
            )
            assertTrue("$algo 变换后应保持纯色", out.all { it == color })
        }
    }

    @Test
    fun onePixel_upscale_allAlgorithms() {
        for (algo in PixelAlgorithm.entries) {
            val out = pixelate(intArrayOf(red), 1, 1, 5, 3, algo)
            assertTrue("$algo 1x1 放大应全红", out.all { it == red })
        }
    }

    // ---------- 恒等尺寸 ----------

    @Test
    fun identitySize_smoothAlgorithms_exact() {
        // 4x3 每格不同色；格中心映射下平滑算法在恒等尺寸应逐格还原
        val src = IntArray(4 * 3) { argb(255, it * 20, 255 - it * 20, it * 7) }
        for (algo in listOf(
            PixelAlgorithm.Bilinear, PixelAlgorithm.Bicubic,
            PixelAlgorithm.Lanczos, PixelAlgorithm.Average,
        )) {
            assertArrayEquals("$algo 恒等尺寸", src, pixelate(src, 4, 3, 4, 3, algo))
        }
        // Custom 按设计严格按采样密度超采样（即使恒等尺寸也会在格内多点平均，
        // 与邻格轻微混合），因此只要求接近原图、不要求逐格相等
        val custom = pixelate(
            src, 4, 3, 4, 3, PixelAlgorithm.Custom,
            customKernel = PixelAlgorithm.Bilinear, customSamples = 4,
        )
        for (i in src.indices) assertChannelNear(src[i], custom[i], 32, "Custom 恒等尺寸近似")
        // customKernel=Custom 应兜底为 Bilinear（同样是超采样近似）
        val fallback = pixelate(
            src, 4, 3, 4, 3, PixelAlgorithm.Custom,
            customKernel = PixelAlgorithm.Custom, customSamples = 2,
        )
        for (i in src.indices) assertChannelNear(src[i], fallback[i], 32, "Custom(Custom) 兜底近似")
    }

    // ---------- 已知输入的已知输出 ----------

    @Test
    fun bilinear_blackWhiteToOnePixel_midGray() {
        // 2x1 黑白缩到 1x1：覆盖两格，平均应为中灰 128
        val out = pixelate(intArrayOf(black, white), 2, 1, 1, 1, PixelAlgorithm.Bilinear)
        assertEquals(1, out.size)
        assertChannelNear(argb(255, 128, 128, 128), out[0], 1, "黑白平均")
    }

    @Test
    fun average_checkerboardDownscale_approxGray() {
        // 4x4 棋盘缩到 2x2：每格覆盖 2 黑 2 白，应接近中灰且四格一致
        val src = IntArray(16) { i -> if ((i % 4 + i / 4) % 2 == 0) black else white }
        val out = pixelate(src, 4, 4, 2, 2, PixelAlgorithm.Average)
        for (c in out) assertChannelNear(argb(255, 128, 128, 128), c, 32, "棋盘平均")
    }

    @Test
    fun bilinear_gradientDownscale_monotonic() {
        // 8x1 灰度渐变缩到 4x1：应保持单调递增且落在源范围内
        val src = IntArray(8) { argb(255, it * 36, it * 36, it * 36) }
        val out = pixelate(src, 8, 1, 4, 1, PixelAlgorithm.Bilinear)
        val grays = out.map { it and 0xFF }
        assertTrue("应单调递增: $grays", grays.zipWithNext().all { (a, b) -> a < b })
        assertTrue(grays.all { it in 0..252 })
    }

    @Test
    fun nearest_downscale4to2_picksCellCenters() {
        val src = intArrayOf(black, red, blue, white)
        val out = pixelate(src, 4, 1, 2, 1, PixelAlgorithm.Nearest)
        // 格中心映射：输出格中心落在源 index 1 与 3
        assertArrayEquals(intArrayOf(red, white), out)
    }

    @Test
    fun rotation180_bilinear_reverses() {
        val out = pixelate(
            intArrayOf(black, white), 2, 1, 2, 1, PixelAlgorithm.Bilinear,
            rotationDeg = 180f,
        )
        assertArrayEquals(intArrayOf(white, black), out)
    }

    @Test
    fun nonSquare_outputSizeAndContent() {
        val src = IntArray(6 * 2) { if (it % 6 < 3) red else blue }
        val out = pixelate(src, 6, 2, 3, 5, PixelAlgorithm.Bilinear)
        assertEquals(15, out.size)
        // 左列应偏红、右列应偏蓝
        for (row in 0 until 5) {
            val left = out[row * 3]
            val right = out[row * 3 + 2]
            assertTrue("左列偏红", ((left ushr 16) and 0xFF) > (left and 0xFF))
            assertTrue("右列偏蓝", (right and 0xFF) > ((right ushr 16) and 0xFF))
        }
    }

    // ---------- 回归：sampleNearest 坐标偏移（round→floor 已修复） ----------
    // 格中心映射下源像素 i 的中心坐标是 i+0.5，正确索引应为 floor(px)。
    // sampleNearest 曾用 round(px)，导致采样整体右移约半格，现已改 floor。无变换 Nearest 在真机走 Bitmap 路径不受影响，
    // 但只要带一点平移/缩放/旋转，真机也会走这条自研路径。

    @Test
    fun bug_nearestUpscale2to4_shouldDuplicateEachPixel() {
        val out = pixelate(intArrayOf(black, white), 2, 1, 4, 1, PixelAlgorithm.Nearest)
        // 期望（与 Bitmap.createScaledBitmap 一致）：黑 黑 白 白
        // 修复前实际：黑 白 白 白（round(0.75)=1 提前跳到白）
        assertArrayEquals(intArrayOf(black, black, white, white), out)
    }

    @Test
    fun bug_nearestTinyOffset_identitySize_shouldStayIdentity() {
        val src = intArrayOf(black, red, blue, white)
        // 仅平移 0.1%（远小于半格），恒等尺寸最近邻应逐格不变
        // 修复前实际：整体右移一格（红 蓝 白 白）
        val out = pixelate(
            src, 4, 1, 4, 1, PixelAlgorithm.Nearest, offsetX = 0.001f,
        )
        assertArrayEquals(src, out)
    }

    // ---------- 参数校验与辅助函数 ----------

    @Test
    fun invalidArgs_throw() {
        val src = IntArray(4) { red }
        for (block in listOf<() -> Unit>(
            { pixelate(src, 2, 2, 0, 2, PixelAlgorithm.Bilinear) },
            { pixelate(src, 2, 2, 2, 0, PixelAlgorithm.Bilinear) },
            { pixelate(IntArray(3), 2, 2, 2, 2, PixelAlgorithm.Bilinear) },
        )) {
            try {
                block()
                fail("应抛出 IllegalArgumentException")
            } catch (e: IllegalArgumentException) {
                // expected
            }
        }
    }

    @Test
    fun previewSize_cases() {
        assertEquals(10 to 8, Pixelator.previewSize(10, 8, 100))       // 未超限原样
        assertEquals(100 to 50, Pixelator.previewSize(200, 100, 100))  // 横向超限等比
        assertEquals(50 to 100, Pixelator.previewSize(100, 200, 100))  // 纵向超限等比
        assertEquals(100 to 1, Pixelator.previewSize(999, 1, 100))     // 极端宽高比不为 0
        assertEquals(1 to 100, Pixelator.previewSize(1, 999, 100))
    }

    @Test
    fun pixelCount_large() {
        assertEquals(999L * 999L, Pixelator.pixelCount(999, 999))
        assertEquals(1L, Pixelator.pixelCount(1, 1))
    }

    // ---------- 可分离快速路径与逐采样参考实现等价（性能优化不降质） ----------

    /** 旧实现语义的参考：每输出像素 nx*ny 次采样、每次取整后平均。 */
    private fun referencePixelate(
        src: IntArray, srcW: Int, srcH: Int, outW: Int, outH: Int,
        scale: Float, offsetX: Float, offsetY: Float, algo: PixelAlgorithm,
    ): IntArray {
        val gridN = when (algo) {
            PixelAlgorithm.Bilinear -> 2
            PixelAlgorithm.Bicubic -> 3
            PixelAlgorithm.Lanczos -> 4
            PixelAlgorithm.Average -> 6
            else -> 1
        }
        val fw = srcW / (scale * outW)
        val fh = srcH / (scale * outH)
        val nx = kotlin.math.ceil(fw).toInt().coerceIn(1, gridN)
        val ny = kotlin.math.ceil(fh).toInt().coerceIn(1, gridN)
        fun clamped(x: Int, y: Int) =
            src[y.coerceIn(0, srcH - 1) * srcW + x.coerceIn(0, srcW - 1)]
        fun kernelW(t: Float): Float = when (algo) {
            PixelAlgorithm.Lanczos -> {
                val at = abs(t)
                if (at < 1e-6f) 1f else if (at >= 2f) 0f else {
                    val pt = Math.PI.toFloat() * t
                    (kotlin.math.sin(pt) / pt) * (kotlin.math.sin(pt / 2f) / (pt / 2f))
                }
            }
            else -> {
                val a = -0.5f; val at = abs(t)
                when {
                    at <= 1f -> (a + 2) * at * at * at - (a + 3) * at * at + 1
                    at < 2f -> a * at * at * at - 5 * a * at * at + 8 * a * at - 4 * a
                    else -> 0f
                }
            }
        }
        fun sample(px: Float, py: Float): FloatArray {
            val x = px - 0.5f; val y = py - 0.5f
            val x0 = kotlin.math.floor(x).toInt(); val y0 = kotlin.math.floor(y).toInt()
            val fx = x - x0; val fy = y - y0
            var acc = FloatArray(4); var wSum = 0f
            if (algo == PixelAlgorithm.Bilinear || algo == PixelAlgorithm.Average) {
                val taps = listOf(
                    Triple(x0, y0, (1 - fx) * (1 - fy)), Triple(x0 + 1, y0, fx * (1 - fy)),
                    Triple(x0, y0 + 1, (1 - fx) * fy), Triple(x0 + 1, y0 + 1, fx * fy),
                )
                for ((tx, ty, w) in taps) {
                    val c = clamped(tx, ty)
                    for (ch in 0..3) acc[ch] += ((c ushr (24 - ch * 8)) and 0xFF) * w
                    wSum += w
                }
            } else {
                val wx = floatArrayOf(kernelW(-1 - fx), kernelW(-fx), kernelW(1 - fx), kernelW(2 - fx))
                val wy = floatArrayOf(kernelW(-1 - fy), kernelW(-fy), kernelW(1 - fy), kernelW(2 - fy))
                for (dy in 0..3) for (dx in 0..3) {
                    val w = wx[dx] * wy[dy]
                    val c = clamped(x0 - 1 + dx, y0 - 1 + dy)
                    for (ch in 0..3) acc[ch] += ((c ushr (24 - ch * 8)) and 0xFF) * w
                    wSum += w
                }
            }
            // 不做中间取整/钳制：验证可分离路径的数学等价性。
            // 旧实现逐采样取整+钳制与新路径在随机噪声图上可差 2~3，
            // 那是旧实现的中间误差，新路径全程浮点更准。
            return FloatArray(4) { acc[it] / wSum }
        }
        val out = IntArray(outW * outH)
        for (j in 0 until outH) for (i in 0 until outW) {
            val cx = srcW / 2f + offsetX * srcW +
                (((i + 0.5f) / outW) - 0.5f) * srcW / scale
            val cy = srcH / 2f + offsetY * srcH +
                (((j + 0.5f) / outH) - 0.5f) * srcH / scale
            var acc = FloatArray(4); var count = 0
            for (gy in 0 until ny) for (gx in 0 until nx) {
                val ox = if (nx == 1) 0f else (((gx + 0.5f) / nx) - 0.5f) * fw
                val oy = if (ny == 1) 0f else (((gy + 0.5f) / ny) - 0.5f) * fh
                val c = sample(cx + ox, cy + oy)
                for (ch in 0..3) acc[ch] += c[ch]
                count++
            }
            var px = 0
            for (ch in 0..3) {
                px = px or (kotlin.math.round(acc[ch] / count).toInt()
                    .coerceIn(0, 255) shl (24 - ch * 8))
            }
            out[j * outW + i] = px
        }
        return out
    }

    @Test
    fun separablePath_matchesReferenceWithinOne() {
        val rnd = kotlin.random.Random(7)
        val srcW = 96; val srcH = 80
        val src = IntArray(srcW * srcH) {
            argb(255, rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256))
        }
        for (algo in listOf(
            PixelAlgorithm.Bilinear, PixelAlgorithm.Bicubic,
            PixelAlgorithm.Lanczos, PixelAlgorithm.Average,
        )) {
            for ((scale, ox, oy) in listOf(
                Triple(1f, 0f, 0f), Triple(1.7f, 0.03f, -0.02f), Triple(0.6f, 0f, 0.05f),
            )) {
                val expected = referencePixelate(src, srcW, srcH, 24, 20, scale, ox, oy, algo)
                val actual = pixelate(src, srcW, srcH, 24, 20, algo, scale, ox, oy)
                for (i in expected.indices) {
                    assertChannelNear(expected[i], actual[i], 1, "$algo scale=$scale idx=$i")
                }
            }
        }
    }


    // ---------- 回归：非 1:1 旋转（旧映射横轴跨源宽、纵轴跨源高，
    // 旋转 90° 后采样范围互换并被边缘钳制，画面裁切+拉伸变形；
    // 只有正方形 srcW==srcH 时看不出来） ----------

    @Test
    fun rotation90_nonSquare_exactTranspose() {
        // 源 4x2:        顺时针 90° 后 2x4:
        //   a b c d        e a
        //   e f g h        f b
        //                  g c
        //                  h d
        val a = argb(255, 10, 0, 0); val b = argb(255, 20, 0, 0)
        val c = argb(255, 30, 0, 0); val d = argb(255, 40, 0, 0)
        val e = argb(255, 50, 0, 0); val f = argb(255, 60, 0, 0)
        val g = argb(255, 70, 0, 0); val h = argb(255, 80, 0, 0)
        val src = intArrayOf(a, b, c, d, e, f, g, h)
        val expectedCw = intArrayOf(e, a, f, b, g, c, h, d)
        val expectedCcw = intArrayOf(d, h, c, g, b, f, a, e)
        for (algo in listOf(
            PixelAlgorithm.Nearest, PixelAlgorithm.Bilinear, PixelAlgorithm.Bicubic,
            PixelAlgorithm.Lanczos, PixelAlgorithm.Average,
        )) {
            assertArrayEquals(
                "$algo 顺时针90", expectedCw,
                pixelate(src, 4, 2, 2, 4, algo, rotationDeg = 90f),
            )
            assertArrayEquals(
                "$algo 逆时针90", expectedCcw,
                pixelate(src, 4, 2, 2, 4, algo, rotationDeg = -90f),
            )
            assertArrayEquals(
                "$algo 270=逆时针90", expectedCcw,
                pixelate(src, 4, 2, 2, 4, algo, rotationDeg = 270f),
            )
        }
    }

    @Test
    fun rotation180And360_nonSquare() {
        val src = IntArray(4 * 2) { argb(255, it * 30, 0, 0) }
        val reversed = intArrayOf(src[7], src[6], src[5], src[4], src[3], src[2], src[1], src[0])
        for (algo in listOf(PixelAlgorithm.Nearest, PixelAlgorithm.Bilinear, PixelAlgorithm.Average)) {
            assertArrayEquals(
                "$algo 180", reversed,
                pixelate(src, 4, 2, 4, 2, algo, rotationDeg = 180f),
            )
            assertArrayEquals(
                "$algo -180", reversed,
                pixelate(src, 4, 2, 4, 2, algo, rotationDeg = -180f),
            )
            assertArrayEquals(
                "$algo 360=恒等", src,
                pixelate(src, 4, 2, 4, 2, algo, rotationDeg = 360f),
            )
        }
    }

    @Test
    fun rotation90_extremeRatio() {
        // 8x1 横条顺时针旋成 1x8 竖条：自上而下 = 原左到右
        val row = IntArray(8) { argb(255, it * 30, 0, 0) }
        assertArrayEquals(
            row,
            pixelate(row, 8, 1, 1, 8, PixelAlgorithm.Nearest, rotationDeg = 90f),
        )
        assertArrayEquals(
            row.reversedArray(),
            pixelate(row, 8, 1, 1, 8, PixelAlgorithm.Bilinear, rotationDeg = -90f),
        )
        // 1x8 竖条旋回 8x1
        assertArrayEquals(
            row.reversedArray(),
            pixelate(row, 1, 8, 8, 1, PixelAlgorithm.Nearest, rotationDeg = 90f),
        )
    }

    @Test
    fun rotation90_portraitAndNearSquare() {
        // 竖图 2x4 顺时针 -> 4x2
        val src = IntArray(2 * 4) { argb(255, it * 30, 0, 0) }
        // 源行: [0,1][2,3][4,5][6,7] -> CW: [6,4,2,0][7,5,3,1]
        val expected = intArrayOf(src[6], src[4], src[2], src[0], src[7], src[5], src[3], src[1])
        assertArrayEquals(
            expected,
            pixelate(src, 2, 4, 4, 2, PixelAlgorithm.Bilinear, rotationDeg = 90f),
        )
        // 近正方形 3x2 -> 2x3，逐格转置不丢不重
        val src32 = IntArray(3 * 2) { argb(255, it * 40, 0, 0) }
        val out = pixelate(src32, 3, 2, 2, 3, PixelAlgorithm.Nearest, rotationDeg = 90f)
        assertEquals(src32.toSet(), out.toSet())
    }

    @Test
    fun rotation_fourQuarterTurns_backToOriginal() {
        // 连续四次 90°（输出尺寸随之互换）应回到原图
        var cur = IntArray(4 * 2) { argb(255, it * 30, it * 10, 0) }
        var w = 4; var h = 2
        repeat(4) {
            cur = pixelate(cur, w, h, h, w, PixelAlgorithm.Bilinear, rotationDeg = 90f)
            val tmp = w; w = h; h = tmp
        }
        assertEquals(4, w); assertEquals(2, h)
        assertArrayEquals(IntArray(4 * 2) { argb(255, it * 30, it * 10, 0) }, cur)
    }

    @Test
    fun aspectMismatch_noDeformation_centerWindow() {
        // 源 6x2 三等分红绿蓝，输出 2x2：等比窗口取中间绿色，
        // 而不是把整幅横向压扁（旧映射会红绿蓝挤进 2 列）
        val green = argb(255, 0, 255, 0)
        val src = IntArray(6 * 2) { i ->
            when (i % 6) {
                0, 1 -> red
                2, 3 -> green
                else -> blue
            }
        }
        // Nearest 无变换走 Android 缩放兼容路径（拉伸语义，旧版一致），
        // 等比窗口语义由平滑算法与带旋转路径保证，这里用 Bilinear/Average 验证
        for (algo in listOf(PixelAlgorithm.Bilinear, PixelAlgorithm.Average)) {
            val out = pixelate(src, 6, 2, 2, 2, algo)
            assertTrue("$algo 应全绿，实际 ${out.toList()}", out.all { it == green })
        }
    }

    @Test
    fun parallelPath_deterministic() {
        val rnd = kotlin.random.Random(3)
        val src = IntArray(512 * 512) {
            argb(255, rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256))
        }
        val a = pixelate(src, 512, 512, 256, 256, PixelAlgorithm.Lanczos, offsetX = 0.01f)
        val b = pixelate(src, 512, 512, 256, 256, PixelAlgorithm.Lanczos, offsetX = 0.01f)
        assertArrayEquals(a, b)
    }
}
