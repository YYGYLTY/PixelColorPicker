package com.pixelcolorpicker.image

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** 像素化算法。 */
enum class PixelAlgorithm {
    /** 最近邻：保留像素，清晰锐利。 */
    Nearest,

    /** 双线性：平滑过滤。 */
    Bilinear,

    /** 双三次：平衡效果，细节好。 */
    Bicubic,

    /** Lanczos：高质量缩放，细节最好。 */
    Lanczos,

    /** 区域平均：适合照片。 */
    Average,

    /** 自定义：采样内核 + 采样密度可调。 */
    Custom,
}

/**
 * 像素化引擎：把「裁剪后的图片 + 变换（缩放/平移/旋转）」按目标尺寸重采样。
 *
 * 实现为「自适应超采样 + 核函数插值」：
 *  - 每个输出像素根据当前缩放比例计算其在源图上的覆盖范围（footprint）；
 *  - 在覆盖范围内取 N×N 个采样点；
 *  - 每个采样点使用对应算法（最近邻/双线性/双三次/Lanczos）取值；
 *  - 对采样结果求平均。
 *
 * 这样在缩小时不会只取中心点（避免锯齿/丢细节），放大时也能得到对应算法风格。
 */
object Pixelator {

    /**
     * 执行像素化。
     *
     * @param src      源像素（行优先 ARGB）
     * @param srcW     源宽
     * @param srcH     源高
     * @param outW     输出宽
     * @param outH     输出高
     * @param scale    用户缩放（1 = 展示框完整显示源图）
     * @param offsetX  水平平移（占源宽比例）
     * @param offsetY  垂直平移（占源高比例）
     * @param rotationDeg 旋转角度（度）
     * @param algorithm 算法
     * @return 输出像素数组（outW * outH）
     */
    fun pixelate(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        outW: Int,
        outH: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        rotationDeg: Float,
        algorithm: PixelAlgorithm,
        customKernel: PixelAlgorithm = PixelAlgorithm.Bilinear,
        customSamples: Int = 4,
    ): IntArray {
        require(src.size >= srcW * srcH)
        require(outW >= 1 && outH >= 1)

        // 自定义算法：实际使用「内核 + 采样密度」
        val kernel = if (algorithm == PixelAlgorithm.Custom) {
            if (customKernel == PixelAlgorithm.Custom) PixelAlgorithm.Bilinear else customKernel
        } else {
            algorithm
        }

        // 旧版兼容路径：Nearest + 无旋转 + 无平移 + 未缩放
        // → 直接调用 Android createScaledBitmap(filter=false)，与旧版/主流实现结果完全一致。
        val singleNearest = algorithm == PixelAlgorithm.Nearest ||
            (algorithm == PixelAlgorithm.Custom &&
                customKernel == PixelAlgorithm.Nearest && customSamples <= 1)
        if (singleNearest &&
            rotationDeg == 0f && offsetX == 0f && offsetY == 0f && scale == 1f
        ) {
            return nearestViaAndroid(src, srcW, srcH, outW, outH)
        }

        val out = IntArray(outW * outH)

        val safeScale = scale.coerceAtLeast(0.01f)

        // [修非 1:1 旋转变形] 采样窗口必须等比（输出像素在源图上是正方形）。
        // 旧映射把输出横轴拉满源宽、纵轴拉满源高（lx 跨 srcW、ly 跨 srcH），
        // 无旋转且源/输出同比例时没问题；一旋转 90°，横轴采样范围变成
        // 源高、纵轴变成源宽并被边缘钳制，画面被裁切+拉伸（正方形时
        // srcW==srcH 所以看不出来，这正是「只有 1:1 正常」的原因）。
        // 现在先算「每输出像素对应多少源像素」k：旋转后的采样窗口
        // （outW*k × outH*k 转过 rotationDeg 后的包围盒）完整落在源图内，
        // scale=1 时整幅内容恰好装满输出，不变形、不钳制出边缘条纹。
        val rotRadAbs = Math.toRadians(rotationDeg.toDouble())
        val cosAbs = abs(cos(rotRadAbs)).toFloat()
        val sinAbs = abs(sin(rotRadAbs)).toFloat()
        val extentXPerK = outW * cosAbs + outH * sinAbs
        val extentYPerK = outW * sinAbs + outH * cosAbs
        val srcPerOut = minOf(
            srcW / extentXPerK.coerceAtLeast(1e-6f),
            srcH / extentYPerK.coerceAtLeast(1e-6f),
        )

        // 每个输出像素在源图上的覆盖范围（像素单位，横纵相同=正方形格）
        val fw = srcPerOut / safeScale
        val fh = srcPerOut / safeScale

        // 采样网格数量：覆盖范围越大，取样越多（上限 6x6）；自定义算法用用户设定的密度
        val gridN = if (algorithm == PixelAlgorithm.Custom) {
            customSamples.coerceIn(1, 8)
        } else when (algorithm) {
            PixelAlgorithm.Nearest -> 1
            PixelAlgorithm.Bilinear -> 2
            PixelAlgorithm.Bicubic -> 3
            PixelAlgorithm.Lanczos -> 4
            PixelAlgorithm.Average -> 6
            PixelAlgorithm.Custom -> 8 // 已在上方分支处理
        }

        // 采样网格数量：默认算法按覆盖范围自适应（每轴最多 gridN），避免小覆盖时过度采样；
        // 自定义算法则严格按用户设定的密度采样（让「采样密度」调节真正可感知）。
        val nx: Int
        val ny: Int
        if (algorithm == PixelAlgorithm.Custom) {
            nx = gridN
            ny = gridN
        } else {
            nx = ceil(fw).toInt().coerceIn(1, gridN)
            ny = ceil(fh).toInt().coerceIn(1, gridN)
        }

        val srcCenterX = srcW / 2f + offsetX * srcW
        val srcCenterY = srcH / 2f + offsetY * srcH

        // [性能优化] 无旋转 + 平滑核：走可分离权重路径。
        // 原实现每个输出像素要做 nx*ny 次完整采样（Lanczos 4x4 次采样、
        // 每次 16 抽头 + 8 次 sin 算权重），拖拽实时预览 256x256 单帧
        // 在 VM 上 Lanczos 约 257ms、Average 约 82ms，手机上也明显卡顿；
        // Nearest 每像素只读 1 个像素所以流畅。
        // 无旋转时采样网格与核都是可分离的：nx*ny 次采样的平均严格等于
        // 「列有效权重 × 行有效权重」的二维加权和（权重可按列/行预计算，
        // sin 等权重计算每列/行只算一次）。唯一差别是原实现每次采样先
        // 四舍五入成整数再平均，新路径全程浮点最后统一取整，结果每通道
        // 相差至多 1，画质等价。再叠加按行并行（见 runRowsParallel），
        // 拖拽帧率大幅提升，最终生成结果不变质。
        if (rotationDeg == 0f && kernel != PixelAlgorithm.Nearest) {
            pixelateSeparable(
                src, srcW, srcH, out, outW, outH,
                safeScale, srcCenterX, srcCenterY, fw, fh, nx, ny, kernel,
                windowW = outW * srcPerOut, windowH = outH * srcPerOut,
            )
            return out
        }

        val rad = Math.toRadians(-rotationDeg.toDouble())
        val cosT = cos(rad).toFloat()
        val sinT = sin(rad).toFloat()
        // 采样偏移预计算（原实现每像素每采样点重算）
        val offX = FloatArray(nx) { gx -> if (nx == 1) 0f else (((gx + 0.5f) / nx) - 0.5f) * fw }
        val offY = FloatArray(ny) { gy -> if (ny == 1) 0f else (((gy + 0.5f) / ny) - 0.5f) * fh }

        runRowsParallel(outH, outW.toLong() * outH) { jFrom, jTo ->
            for (j in jFrom until jTo) {
                // 输出平面坐标（源像素单位）：横跨 outW*srcPerOut、纵跨 outH*srcPerOut
                val ly = ((j + 0.5f) / outH - 0.5f) * outH * srcPerOut
                for (i in 0 until outW) {
                    val lx = ((i + 0.5f) / outW - 0.5f) * outW * srcPerOut
                    val rx = lx * cosT - ly * sinT
                    val ry = lx * sinT + ly * cosT
                    val cx = srcCenterX + rx / safeScale
                    val cy = srcCenterY + ry / safeScale

                    if (kernel == PixelAlgorithm.Nearest) {
                        out[j * outW + i] = sampleNearest(src, srcW, srcH, cx, cy)
                        continue
                    }

                    var accR = 0L; var accG = 0L; var accB = 0L; var accA = 0L
                    var count = 0
                    for (gy in 0 until ny) {
                        for (gx in 0 until nx) {
                            // 超采样偏移也在输出平面内定义，须一并反旋转到源图坐标，
                            // 否则旋转时采样网格方向与画面不一致（旧实现直接加在源图轴上）。
                            // offX/offY 已含 /scale 因子，旋转后直接叠加即可
                            val px = cx + offX[gx] * cosT - offY[gy] * sinT
                            val py = cy + offX[gx] * sinT + offY[gy] * cosT
                            val c = sample(src, srcW, srcH, px, py, kernel)
                            accA += (c ushr 24) and 0xFF
                            accR += (c ushr 16) and 0xFF
                            accG += (c ushr 8) and 0xFF
                            accB += c and 0xFF
                            count++
                        }
                    }
                    val half = count / 2L
                    out[j * outW + i] = if (count == 0) {
                        0
                    } else {
                        ((((accA + half) / count).toInt() and 0xFF) shl 24) or
                            ((((accR + half) / count).toInt() and 0xFF) shl 16) or
                            ((((accG + half) / count).toInt() and 0xFF) shl 8) or
                            (((accB + half) / count).toInt() and 0xFF)
                    }
                }
            }
        }
        return out
    }

    // ---------- 并行与可分离快速路径 ----------

    /** 行并行线程池（守护线程，常驻复用，避免每帧建池）。 */
    private val rowPool: java.util.concurrent.ExecutorService by lazy {
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        java.util.concurrent.Executors.newFixedThreadPool(cores) { r ->
            Thread(r, "pixelator-rows").apply { isDaemon = true }
        }
    }

    /**
     * 按行分带并行执行 [block]（行与行互不依赖，结果与串行逐像素一致）。
     * 小图直接串行，避免线程调度开销盖过计算本身。
     */
    private inline fun runRowsParallel(
        rows: Int,
        totalPixels: Long,
        crossinline block: (Int, Int) -> Unit,
    ) {
        val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
        if (rows < 8 || totalPixels < 16384L || cores <= 1) {
            block(0, rows)
            return
        }
        val bands = minOf(cores * 2, rows)
        val futures = ArrayList<java.util.concurrent.Future<*>>(bands)
        var from = 0
        for (b in 0 until bands) {
            val to = rows * (b + 1) / bands
            if (to > from) {
                val f = from
                val t = to
                futures += rowPool.submit { block(f, t) }
            }
            from = to
        }
        for (f in futures) f.get()
    }

    /** 一轴上某个输出位置的有效权重：源索引 [start, start+weights.size) 的加权系数。 */
    private class AxisWeights(val start: Int, val weights: FloatArray)

    /**
     * 预计算一轴每个输出位置的有效权重。
     *
     * 原语义：输出位置中心 center_i，网格采样点 center_i + off_g，
     * 每点按核取抽头权重（双三次/Lanczos 还要除以权重和归一化），
     * 最后对 gridN 个采样结果取平均。把「平均」分配进权重后，
     * 一轴的有效权重 = (1/gridN) * Σ_g 核权重(sample_g)，
     * 二维结果 = 列权重 × 行权重的加权和（可分离）。
     * 越界抽头按原 getClamped 语义把权重并到边缘像素上。
     */
    private fun axisWeights(
        outN: Int,
        srcN: Int,
        srcCenter: Float,
        scale: Float,
        footprint: Float,
        gridN: Int,
        kernel: PixelAlgorithm,
        windowN: Float,
    ): Array<AxisWeights> {
        val offs = FloatArray(gridN) { g ->
            if (gridN == 1) 0f else (((g + 0.5f) / gridN) - 0.5f) * footprint
        }
        return Array(outN) { i ->
            // 窗口跨度 windowN（等比采样，见 pixelate 的 srcPerOut）；
            // 源/输出同比例时 windowN == srcN，与旧公式逐像素一致。
            val center = srcCenter + (((i + 0.5f) / outN) - 0.5f) * windowN / scale
            // 先算抽头覆盖的源索引范围（采样点单调，首尾即范围）
            var minIdx = Int.MAX_VALUE
            var maxIdx = Int.MIN_VALUE
            val tapIdx = IntArray(gridN * 4)
            val tapW = FloatArray(gridN * 4)
            var tapCount = 0
            for (g in 0 until gridN) {
                val p = center + offs[g] - 0.5f
                val x0 = floor(p).toInt()
                val fx = p - x0
                when (kernel) {
                    PixelAlgorithm.Bilinear, PixelAlgorithm.Average -> {
                        tapIdx[tapCount] = x0; tapW[tapCount] = (1f - fx) / gridN; tapCount++
                        tapIdx[tapCount] = x0 + 1; tapW[tapCount] = fx / gridN; tapCount++
                    }
                    else -> {
                        val w0 = kernelWeight(kernel, -1f - fx)
                        val w1 = kernelWeight(kernel, -fx)
                        val w2 = kernelWeight(kernel, 1f - fx)
                        val w3 = kernelWeight(kernel, 2f - fx)
                        val sum = w0 + w1 + w2 + w3
                        // 与原 sampleBicubic/Lanczos 一致：权重和 <=0 时退化最近邻。
                        // 实际核权重和恒为正（约 1），这里只做防御：退化为单点权重。
                        if (sum <= 0f) {
                            tapIdx[tapCount] = floor(center + offs[g]).toInt()
                            tapW[tapCount] = 1f / gridN; tapCount++
                        } else {
                            val inv = 1f / (sum * gridN)
                            tapIdx[tapCount] = x0 - 1; tapW[tapCount] = w0 * inv; tapCount++
                            tapIdx[tapCount] = x0; tapW[tapCount] = w1 * inv; tapCount++
                            tapIdx[tapCount] = x0 + 1; tapW[tapCount] = w2 * inv; tapCount++
                            tapIdx[tapCount] = x0 + 2; tapW[tapCount] = w3 * inv; tapCount++
                        }
                    }
                }
            }
            for (t in 0 until tapCount) {
                val idx = tapIdx[t].coerceIn(0, srcN - 1)
                if (idx < minIdx) minIdx = idx
                if (idx > maxIdx) maxIdx = idx
            }
            val weights = FloatArray(maxIdx - minIdx + 1)
            for (t in 0 until tapCount) {
                weights[tapIdx[t].coerceIn(0, srcN - 1) - minIdx] += tapW[t]
            }
            AxisWeights(minIdx, weights)
        }
    }

    private fun kernelWeight(kernel: PixelAlgorithm, t: Float): Float =
        if (kernel == PixelAlgorithm.Lanczos) lanczosWeight(t) else cubicWeight(t)

    /** 无旋转可分离路径：列/行权重预计算 + 按行并行加权求和。 */
    private fun pixelateSeparable(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        out: IntArray,
        outW: Int,
        outH: Int,
        scale: Float,
        srcCenterX: Float,
        srcCenterY: Float,
        fw: Float,
        fh: Float,
        nx: Int,
        ny: Int,
        kernel: PixelAlgorithm,
        windowW: Float,
        windowH: Float,
    ) {
        val colW = axisWeights(outW, srcW, srcCenterX, scale, fw, nx, kernel, windowW)
        val rowW = axisWeights(outH, srcH, srcCenterY, scale, fh, ny, kernel, windowH)
        runRowsParallel(outH, outW.toLong() * outH) { jFrom, jTo ->
            for (j in jFrom until jTo) {
                val rw = rowW[j]
                val outBase = j * outW
                for (i in 0 until outW) {
                    val cw = colW[i]
                    var accA = 0f; var accR = 0f; var accG = 0f; var accB = 0f
                    for (dy in rw.weights.indices) {
                        val wy = rw.weights[dy]
                        if (wy == 0f) continue
                        val srcBase = (rw.start + dy) * srcW + cw.start
                        for (dx in cw.weights.indices) {
                            val w = wy * cw.weights[dx]
                            if (w == 0f) continue
                            val c = src[srcBase + dx]
                            accA += ((c ushr 24) and 0xFF) * w
                            accR += ((c ushr 16) and 0xFF) * w
                            accG += ((c ushr 8) and 0xFF) * w
                            accB += (c and 0xFF) * w
                        }
                    }
                    out[outBase + i] = pack(accA, accR, accG, accB)
                }
            }
        }
    }

    private fun sample(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        px: Float,
        py: Float,
        algorithm: PixelAlgorithm,
    ): Int {
        return when (algorithm) {
            PixelAlgorithm.Nearest -> sampleNearest(src, srcW, srcH, px, py)
            PixelAlgorithm.Bilinear, PixelAlgorithm.Average ->
                sampleBilinear(src, srcW, srcH, px, py)
            PixelAlgorithm.Bicubic -> sampleBicubic(src, srcW, srcH, px, py)
            PixelAlgorithm.Lanczos -> sampleLanczos(src, srcW, srcH, px, py)
            PixelAlgorithm.Custom -> sampleBilinear(src, srcW, srcH, px, py) // 兜底（正常不会走到）
        }
    }

    /**
     * 旧版兼容的最近邻缩放：直接使用 Android `Bitmap.createScaledBitmap(filter=false)`。
     * 与旧版 PixelConverter.convertToPixelArt 的行为完全一致。
     */
    private fun nearestViaAndroid(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        outW: Int,
        outH: Int,
    ): IntArray {
        return try {
            val bmp = android.graphics.Bitmap.createBitmap(src, srcW, srcH, android.graphics.Bitmap.Config.ARGB_8888)
            val scaled = android.graphics.Bitmap.createScaledBitmap(bmp, outW, outH, false)
            val out = IntArray(outW * outH)
            scaled.getPixels(out, 0, outW, 0, 0, outW, outH)
            bmp.recycle()
            if (scaled !== bmp) scaled.recycle()
            out
        } catch (t: Throwable) {
            // 失败时退化为自研采样
            val out = IntArray(outW * outH)
            for (j in 0 until outH) {
                for (i in 0 until outW) {
                    val cx = (i + 0.5f) * srcW / outW
                    val cy = (j + 0.5f) * srcH / outH
                    out[j * outW + i] = sampleNearest(src, srcW, srcH, cx, cy)
                }
            }
            out
        }
    }

    private fun sampleNearest(src: IntArray, srcW: Int, srcH: Int, px: Float, py: Float): Int {
        // 格中心映射：源像素 i 覆盖 [i, i+1)、中心在 i+0.5，索引必须 floor。
        // 用 round 会整体偏移半格（带平移/缩放/旋转时真机也走这条路径）。
        val x = floor(px).toInt().coerceIn(0, srcW - 1)
        val y = floor(py).toInt().coerceIn(0, srcH - 1)
        return src[y * srcW + x]
    }

    private fun getClamped(src: IntArray, srcW: Int, srcH: Int, x: Int, y: Int): Int {
        val cx = x.coerceIn(0, srcW - 1)
        val cy = y.coerceIn(0, srcH - 1)
        return src[cy * srcW + cx]
    }

    private fun sampleBilinear(src: IntArray, srcW: Int, srcH: Int, px: Float, py: Float): Int {
        val x = px - 0.5f
        val y = py - 0.5f
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0

        val c00 = getClamped(src, srcW, srcH, x0, y0)
        val c10 = getClamped(src, srcW, srcH, x0 + 1, y0)
        val c01 = getClamped(src, srcW, srcH, x0, y0 + 1)
        val c11 = getClamped(src, srcW, srcH, x0 + 1, y0 + 1)

        return blend4(c00, c10, c01, c11, fx, fy)
    }

    private fun blend4(c00: Int, c10: Int, c01: Int, c11: Int, fx: Float, fy: Float): Int {
        val w00 = (1 - fx) * (1 - fy)
        val w10 = fx * (1 - fy)
        val w01 = (1 - fx) * fy
        val w11 = fx * fy
        val a = ((c00 ushr 24) and 0xFF) * w00 + ((c10 ushr 24) and 0xFF) * w10 +
            ((c01 ushr 24) and 0xFF) * w01 + ((c11 ushr 24) and 0xFF) * w11
        val r = ((c00 ushr 16) and 0xFF) * w00 + ((c10 ushr 16) and 0xFF) * w10 +
            ((c01 ushr 16) and 0xFF) * w01 + ((c11 ushr 16) and 0xFF) * w11
        val g = ((c00 ushr 8) and 0xFF) * w00 + ((c10 ushr 8) and 0xFF) * w10 +
            ((c01 ushr 8) and 0xFF) * w01 + ((c11 ushr 8) and 0xFF) * w11
        val b = (c00 and 0xFF) * w00 + (c10 and 0xFF) * w10 +
            (c01 and 0xFF) * w01 + (c11 and 0xFF) * w11
        // [修复偏差] 用四舍五入而非截断：Float 累加结果可能是 254.9999，
        // 直接 toInt() 会掉到 254，导致纯色区域出现 255/254 混杂的色阶抖动。
        return (a.roundToInt().coerceIn(0, 255) shl 24) or
            (r.roundToInt().coerceIn(0, 255) shl 16) or
            (g.roundToInt().coerceIn(0, 255) shl 8) or
            b.roundToInt().coerceIn(0, 255)
    }

    private fun sampleBicubic(src: IntArray, srcW: Int, srcH: Int, px: Float, py: Float): Int {
        val x = px - 0.5f
        val y = py - 0.5f
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0

        // 预计算 4x4 权重（局部变量，避免每次采样分配数组）
        val wx0 = cubicWeight(-1 - fx); val wx1 = cubicWeight(-fx)
        val wx2 = cubicWeight(1 - fx); val wx3 = cubicWeight(2 - fx)
        val wy0 = cubicWeight(-1 - fy); val wy1 = cubicWeight(-fy)
        val wy2 = cubicWeight(1 - fy); val wy3 = cubicWeight(2 - fy)

        var accA = 0f; var accR = 0f; var accG = 0f; var accB = 0f
        var wSum = 0f
        for (dy in 0..3) {
            val wy = when (dy) { 0 -> wy0; 1 -> wy1; 2 -> wy2; else -> wy3 }
            for (dx in 0..3) {
                val w = (when (dx) { 0 -> wx0; 1 -> wx1; 2 -> wx2; else -> wx3 }) * wy
                val c = getClamped(src, srcW, srcH, x0 - 1 + dx, y0 - 1 + dy)
                accA += ((c ushr 24) and 0xFF) * w
                accR += ((c ushr 16) and 0xFF) * w
                accG += ((c ushr 8) and 0xFF) * w
                accB += (c and 0xFF) * w
                wSum += w
            }
        }
        if (wSum <= 0f) return sampleNearest(src, srcW, srcH, px, py)
        return pack(accA / wSum, accR / wSum, accG / wSum, accB / wSum)
    }

    private fun sampleLanczos(src: IntArray, srcW: Int, srcH: Int, px: Float, py: Float): Int {
        val x = px - 0.5f
        val y = py - 0.5f
        val x0 = floor(x).toInt()
        val y0 = floor(y).toInt()
        val fx = x - x0
        val fy = y - y0
        // 预计算 4x4 权重（局部变量，避免每次采样分配数组）
        val wx0 = lanczosWeight(-1 - fx); val wx1 = lanczosWeight(-fx)
        val wx2 = lanczosWeight(1 - fx); val wx3 = lanczosWeight(2 - fx)
        val wy0 = lanczosWeight(-1 - fy); val wy1 = lanczosWeight(-fy)
        val wy2 = lanczosWeight(1 - fy); val wy3 = lanczosWeight(2 - fy)

        var accA = 0f; var accR = 0f; var accG = 0f; var accB = 0f
        var wSum = 0f
        for (dy in 0..3) {
            val wy = when (dy) { 0 -> wy0; 1 -> wy1; 2 -> wy2; else -> wy3 }
            for (dx in 0..3) {
                val w = (when (dx) { 0 -> wx0; 1 -> wx1; 2 -> wx2; else -> wx3 }) * wy
                val c = getClamped(src, srcW, srcH, x0 - 1 + dx, y0 - 1 + dy)
                accA += ((c ushr 24) and 0xFF) * w
                accR += ((c ushr 16) and 0xFF) * w
                accG += ((c ushr 8) and 0xFF) * w
                accB += (c and 0xFF) * w
                wSum += w
            }
        }
        if (wSum <= 0f) return sampleNearest(src, srcW, srcH, px, py)
        return pack(accA / wSum, accR / wSum, accG / wSum, accB / wSum)
    }

    private fun pack(a: Float, r: Float, g: Float, b: Float): Int {
        // [修复偏差] 四舍五入，避免 254.9999 -> 254 的截断误差
        return (a.roundToInt().coerceIn(0, 255) shl 24) or
            (r.roundToInt().coerceIn(0, 255) shl 16) or
            (g.roundToInt().coerceIn(0, 255) shl 8) or
            b.roundToInt().coerceIn(0, 255)
    }

    /** 三次卷积核（a = -0.5，Catmull-Rom 风格）。 */
    private fun cubicWeight(t: Float): Float {
        val a = -0.5f
        val at = abs(t)
        return when {
            at <= 1f -> (a + 2) * at * at * at - (a + 3) * at * at + 1
            at < 2f -> a * at * at * at - 5 * a * at * at + 8 * a * at - 4 * a
            else -> 0f
        }
    }

    /** Lanczos 核（a = 2）。 */
    private fun lanczosWeight(t: Float): Float {
        val a = 2f
        val at = abs(t)
        if (at < 1e-6f) return 1f
        if (at >= a) return 0f
        val pt = Math.PI.toFloat() * t
        return (sin(pt) / pt) * (sin(pt / a) / (pt / a))
    }

    /** 计算预览用尺寸：限制最大像素数，保持宽高比。 */
    fun previewSize(outW: Int, outH: Int, maxEdge: Int): Pair<Int, Int> {
        val maxDim = maxOf(outW, outH)
        if (maxDim <= maxEdge) return outW to outH
        val s = maxEdge.toFloat() / maxDim
        return maxOf(1, (outW * s).toInt()) to maxOf(1, (outH * s).toInt())
    }

    /** 粗略估算像素数，用于判断是否降采样预览。 */
    fun pixelCount(w: Int, h: Int): Long = w.toLong() * h
}