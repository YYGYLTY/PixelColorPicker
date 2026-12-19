package com.pixelcolorpicker.codec

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream

/**
 * PixelColorPicker 旧版「一键复制16色」协议编码器。
 *
 * 该协议**必须与旧版完全兼容**，因此这里严格按旧版规则手动构造字节，
 * 不依赖任何 Protobuf runtime。
 *
 * 协议概览：
 *  1. 输入为一张 16x16 的 ARGB 位图（等价于 createScaledBitmap(bmp,16,16,false)）。
 *  2. 只读取「第 0 列」（最左列）从上到下的 16 个像素，再追加 2 个白色 (0xFFFFFFFF)，
 *     因此实际编码 18 个颜色。
 *  3. 每个颜色编码为一个 Protobuf Color 消息：
 *        r != 0 -> 写 0x08 + varint(r)
 *        g != 0 -> 写 0x10 + varint(g)
 *        b != 0 -> 写 0x18 + varint(b)
 *        永远    -> 写 0x20 + varint(255)   // alpha 恒为 255，忽略原始 alpha
 *  4. 外层 Palette 消息：
 *        固定开头：0A 02 31 38            // field 1 (string) = "18"
 *        每个颜色：0x12 + varint(len) + ColorMessage   // field 2 (repeated message)
 *  5. 对 Palette 字节做 GZIP（java.util.zip.GZIPOutputStream）。
 *  6. 对 GZIP 字节做标准 Base64（NO_WRAP，保留 '='，无换行、无前后缀）。
 *
 * 该对象不依赖 Android SDK，可在 JVM 单元测试中直接运行。
 */
object PaletteCodec {

    /** 像素画边长（默认 16）。 */
    const val SIZE = 16

    /**
     * 列编码模式。
     *
     * - SPECIAL_16: 旧版兼容。取一列的 N 个格（默认 16），不足补白到 16，
     *               再额外补 2 个白色，header 固定 "18"，共 18 色。
     * - COMMON_18:  新通用模式。取一列的 N 个格（默认 18），不做白色补齐，
     *               header 为实际颜色数 "18"，共 18 色。
     */
    enum class ColumnMode {
        /** 特殊 16 色（当前默认，兼容旧版）。 */
        SPECIAL_16,
        /** 通用 18 色。 */
        COMMON_18,
    }

    /**
     * 取样方向。
     *
     * - COLUMN: 按列取（旧版行为）。第 N 条 = 第 N 列，从上到下。
     * - ROW:    按行取。第 N 条 = 第 N 行，从左到右。
     *
     * 「格」的区间语义不变（都是从第几格到第几格），只是遍历方向不同。
     */
    enum class SampleAxis {
        COLUMN,
        ROW,
    }

    /** 编码中实际包含的颜色数量（16 个左列像素 + 2 个白色）。 */
    const val COLOR_COUNT = 18

    /** 追加的白色。 */
    private const val WHITE = 0xFFFFFFFF.toInt()

    /**
     * 将 16x16 的像素数组编码为旧版兼容的 Base64 字符串。
     *
     * @param pixels 长度为 [SIZE]*[SIZE] 的 ARGB 颜色数组，行优先：
     *               index = y * SIZE + x。若长度不足会抛出异常。
     * @return 旧版兼容的 Base64 编码字符串。
     */
    fun encode(pixels: IntArray): String {
        require(pixels.size >= SIZE * SIZE) {
            "pixels 长度必须 >= ${SIZE * SIZE}，实际 ${pixels.size}"
        }
        val palette = buildPalette(pixels)
        val gzip = gzip(palette)
        return base64(gzip)
    }

    /**
     * 构造 Palette 消息的原始字节（未压缩、未编码）。
     * 单独暴露出来便于测试与调试。
     */
    fun buildPalette(pixels: IntArray): ByteArray {
        require(pixels.size >= SIZE * SIZE) {
            "pixels 长度必须 >= ${SIZE * SIZE}，实际 ${pixels.size}"
        }
        val out = ByteArrayOutputStream()

        // field 1: string "18"  ->  0A 02 '1' '8'
        out.write(0x0A)
        out.write(0x02)
        out.write('1'.code)
        out.write('8'.code)

        // 读取第 0 列（x = 0），y 从 0 到 15。
        for (y in 0 until SIZE) {
            val color = pixels[y * SIZE] // x = 0
            writeColorField(out, color)
        }
        // 追加 2 个白色。
        writeColorField(out, WHITE)
        writeColorField(out, WHITE)

        return out.toByteArray()
    }

    /**
     * 写出一个 Color 的 field 2 条目：0x12 + varint(len) + ColorMessage。
     */
    private fun writeColorField(out: ByteArrayOutputStream, argb: Int) {
        val colorMsg = encodeColor(argb)
        out.write(0x12)
        writeVarint(out, colorMsg.size.toLong())
        out.write(colorMsg)
    }

    /**
     * 编码单个 Color 消息。
     * 注意：忽略传入颜色的 alpha，alpha 恒写 255。
     */
    fun encodeColor(argb: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF

        if (r != 0) {
            out.write(0x08)
            writeVarint(out, r.toLong())
        }
        if (g != 0) {
            out.write(0x10)
            writeVarint(out, g.toLong())
        }
        if (b != 0) {
            out.write(0x18)
            writeVarint(out, b.toLong())
        }
        // alpha 永远写出，值为 255。
        out.write(0x20)
        writeVarint(out, 255L)

        return out.toByteArray()
    }

    /**
     * 标准 Protobuf Varint 编码。
     */
    fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }

    /**
     * GZIP 压缩。使用 Java 标准 GZIPOutputStream，不写文件名/mtime。
     */
    fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    /**
     * 标准 Base64（NO_WRAP）：保留 padding、无换行、无前后缀。
     *
     * 使用 java.util.Base64 的 MIME 之外的标准编码器，行为等价于
     * Android 的 Base64.encodeToString(bytes, Base64.NO_WRAP)。
     */
    fun base64(data: ByteArray): String {
        return Base64.getEncoder().encodeToString(data)
    }

    /** 便捷方法：直接编码 16x16 的二维数组。 */
    fun encode(rows: Array<IntArray>): String {
        val flat = IntArray(SIZE * SIZE)
        for (y in 0 until SIZE) {
            for (x in 0 until SIZE) {
                flat[y * SIZE + x] = rows[y][x]
            }
        }
        return encode(flat)
    }

    // ==================== 与旧版 PixelColorPicker 完全一致的「按列编码」 ====================

    /**
     * 从像素网格中取样一列的 16 个颜色（用于编码）。
     *
     * 规则（与旧版行为对齐）：
     *  - 旧版固定读取 16 行（y = 0..15），不足 16 行时用白色补齐；
     *  - 高度大于 16 时，为保证代表性，均匀取样 16 个像素。
     *
     * @param pixels 行优先的 ARGB 数组
     * @param width  网格宽度
     * @param height 网格高度
     * @param column 列索引（0 起）
     * @return 长度为 16 的颜色数组
     */
    /**
     * 按「格区间」采样一列颜色（第 4 项修正）。
     *
     * 用户要的不是「取多少格」，而是「从第几格到第几格」：
     * 例如画布 40 行，区间 1..18 取第 1~18 格；改成 2..19 就取第 2~19 格，
     * 颜色数量仍然是 (end - start + 1) 个。
     *
     * 若区间超出画布高度，自动夹紧到 [1, height]；区间小于画布时是「窗口」语义，
     * 即只在画布的这一段里均匀取样，而不是拉伸整列。
     */
    fun sampleColumnRange(
        pixels: IntArray,
        width: Int,
        height: Int,
        column: Int,
        startCell: Int,
        endCell: Int,
    ): IntArray = sampleRange(
        pixels, width, height, column, startCell, endCell, SampleAxis.COLUMN,
    )

    /**
     * 按「格区间」采样一条线（行或列）上的颜色。
     *
     * @param line 当 axis=COLUMN 时是列号（0-based，范围 0 until width）；
     *             当 axis=ROW 时是行号（0-based，范围 0 until height）。
     */
    fun sampleRange(
        pixels: IntArray,
        width: Int,
        height: Int,
        line: Int,
        startCell: Int,
        endCell: Int,
        axis: SampleAxis,
    ): IntArray {
        require(pixels.size >= width * height)
        // 沿 axis 方向的「线长度」与「线条数」
        val lineLength: Int
        val lineCount: Int
        if (axis == SampleAxis.COLUMN) {
            lineLength = height
            lineCount = width
        } else {
            lineLength = width
            lineCount = height
        }
        require(line in 0 until lineCount) { "line 越界: $line" }
        require(lineLength >= 1)
        // 1-based → 0-based，并夹紧
        val s0 = (startCell - 1).coerceIn(0, lineLength - 1)
        val e0 = (endCell - 1).coerceIn(s0, lineLength - 1)
        val n = e0 - s0 + 1
        val out = IntArray(n)
        for (i in 0 until n) {
            val idx = s0 + i
            out[i] = if (axis == SampleAxis.COLUMN) {
                pixels[idx * width + line]      // 沿列：行号变化
            } else {
                pixels[line * width + idx]      // 沿行：列号变化
            }
        }
        return out
    }

    /** 兼容旧调用：取整列均匀采样 n 个格。 */
    fun sampleColumnColors(
        pixels: IntArray,
        width: Int,
        height: Int,
        column: Int,
        cellCount: Int,
    ): IntArray {
        require(column in 0 until width) { "column 越界: $column" }
        require(pixels.size >= width * height)
        require(cellCount >= 1)
        val out = IntArray(cellCount)
        if (height >= cellCount) {
            for (i in 0 until cellCount) {
                val y = (((i + 0.5f) * height) / cellCount).toInt().coerceIn(0, height - 1)
                out[i] = pixels[y * width + column]
            }
        } else {
            for (i in 0 until cellCount) {
                out[i] = if (i < height) pixels[i * width + column] else WHITE
            }
        }
        return out
    }

    fun sampleColumnColors(pixels: IntArray, width: Int, height: Int, column: Int): IntArray {
        require(column in 0 until width) { "column 越界: $column" }
        require(pixels.size >= width * height)
        val out = IntArray(SIZE)
        if (height >= SIZE) {
            for (i in 0 until SIZE) {
                val y = (((i + 0.5f) * height) / SIZE).toInt().coerceIn(0, height - 1)
                out[i] = pixels[y * width + column]
            }
        } else {
            for (i in 0 until SIZE) {
                out[i] = if (i < height) pixels[i * width + column] else WHITE
            }
        }
        return out
    }

    /**
     * 旧版 `PaletteExporter.exportColumn` 的等价实现：
     * 16 个颜色 + 2 个白色 = 18 色，header 固定 "18"，GZIP + Base64。
     *
     * @param colors16 长度必须为 16
     */
    fun encodeColumn(colors16: IntArray): String {
        require(colors16.size == SIZE) { "列颜色必须为 16 个，实际 ${colors16.size}" }
        val palette = ByteArrayOutputStream()
        // field 1: string "18"（固定值，与旧版一致）
        palette.write(0x0A)
        palette.write(0x02)
        palette.write('1'.code)
        palette.write('8'.code)
        colors16.forEach { writeColorField(palette, it) }
        writeColorField(palette, WHITE)
        writeColorField(palette, WHITE)
        return base64(gzip(palette.toByteArray()))
    }

    /**
     * 按模式 + 格数编码一列。
     *
     * SPECIAL_16: 取 cellCount 个格（不足 16 补白到 16），再追加 2 个白，共 18 色。
     * COMMON_18 : 直接取 cellCount 个格（默认 18），不补白，header = 实际数量。
     */
    fun encodeColumn(
        pixels: IntArray,
        width: Int,
        height: Int,
        column: Int,
        mode: ColumnMode,
        startCell: Int,
        endCell: Int,
    ): String = encodeLine(
        pixels, width, height, column, mode, startCell, endCell, SampleAxis.COLUMN,
    )

    /**
     * 按模式 + 格区间 + 方向编码一条线（行或列）。
     *
     * SPECIAL_16: 取区间内格（不足 16 补白到 16），再追加 2 个白，共 18 色，header 固定 "18"。
     * COMMON_18 : 直接取区间内格（不补白），header = 实际颜色数。
     */
    fun encodeLine(
        pixels: IntArray,
        width: Int,
        height: Int,
        line: Int,
        mode: ColumnMode,
        startCell: Int,
        endCell: Int,
        axis: SampleAxis,
    ): String {
        val palette = ByteArrayOutputStream()
        val range = sampleRange(pixels, width, height, line, startCell, endCell, axis)
        when (mode) {
            ColumnMode.SPECIAL_16 -> {
                // 旧版兼容：固定 16 格 + 2 白 = 18 色，header 固定 "18"
                // 若区间恰好 16 格则直接用它，否则沿同一方向均匀重采 16 格
                val cells = if (range.size == SIZE) range
                            else sampleLineUniform(pixels, width, height, line, SIZE, axis)
                palette.write(0x0A); palette.write(0x02)
                palette.write('1'.code); palette.write('8'.code)
                cells.forEach { writeColorField(palette, it) }
                writeColorField(palette, WHITE)
                writeColorField(palette, WHITE)
            }
            ColumnMode.COMMON_18 -> {
                // 通用模式：区间内实际颜色数（不补白），header = 实际数量
                val n = range.size
                val header = n.toString()
                palette.write(0x0A)
                palette.write(header.length)
                header.forEach { palette.write(it.code) }
                range.forEach { writeColorField(palette, it) }
            }
        }
        return base64(gzip(palette.toByteArray()))
    }

    /** 沿指定方向把整条线均匀重采 [cellCount] 格（用于特殊 16 色非 16 格区间）。 */
    fun sampleLineUniform(
        pixels: IntArray,
        width: Int,
        height: Int,
        line: Int,
        cellCount: Int,
        axis: SampleAxis,
    ): IntArray {
        val lineLength = if (axis == SampleAxis.COLUMN) height else width
        val out = IntArray(cellCount)
        if (lineLength >= cellCount) {
            for (i in 0 until cellCount) {
                val t = (((i + 0.5f) * lineLength) / cellCount).toInt().coerceIn(0, lineLength - 1)
                out[i] = if (axis == SampleAxis.COLUMN) pixels[t * width + line]
                         else pixels[line * width + t]
            }
        } else {
            for (i in 0 until cellCount) {
                out[i] = if (i < lineLength) {
                    if (axis == SampleAxis.COLUMN) pixels[i * width + line]
                    else pixels[line * width + i]
                } else WHITE
            }
        }
        return out
    }
}
