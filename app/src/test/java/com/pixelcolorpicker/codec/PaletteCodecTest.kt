package com.pixelcolorpicker.codec

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * PaletteCodec 单元测试。生产代码只有编码、没有解码，
 * 因此这里按协议文档写一个独立的 protobuf/GZIP/Base64 解码器做往返验证，
 * 这样测的是「旧版协议字节」本身，而不是和自己的实现对答案。
 */
class PaletteCodecTest {

    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()

    // ---------- 独立解码器（按旧版协议） ----------

    private data class Decoded(val header: String, val colors: List<Int>)

    private fun decode(code: String): Decoded {
        assertFalse("Base64 不应含换行", code.contains('\n') || code.contains('\r'))
        val gz = Base64.getDecoder().decode(code)
        assertEquals("GZIP magic 1", 0x1F, gz[0].toInt() and 0xFF)
        assertEquals("GZIP magic 2", 0x8B, gz[1].toInt() and 0xFF)
        val raw = GZIPInputStream(gz.inputStream()).readBytes()
        return parsePalette(raw)
    }

    private fun parsePalette(raw: ByteArray): Decoded {
        var pos = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val b = raw[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
        }
        var header: String? = null
        val colors = mutableListOf<Int>()
        while (pos < raw.size) {
            when (val tag = raw[pos++].toInt() and 0xFF) {
                0x0A -> { // field 1: string header
                    val len = varint().toInt()
                    header = String(raw, pos, len, Charsets.US_ASCII)
                    pos += len
                }
                0x12 -> { // field 2: Color message
                    val len = varint().toInt()
                    val end = pos + len
                    var r = 0; var g = 0; var b = 0; var a = 0
                    while (pos < end) {
                        when (raw[pos++].toInt() and 0xFF) {
                            0x08 -> r = varint().toInt()
                            0x10 -> g = varint().toInt()
                            0x18 -> b = varint().toInt()
                            0x20 -> a = varint().toInt()
                            else -> fail("未知 Color tag")
                        }
                    }
                    assertEquals(end, pos)
                    colors += (a shl 24) or (r shl 16) or (g shl 8) or b
                }
                else -> fail("未知 Palette tag: $tag")
            }
        }
        return Decoded(header ?: fail("缺 header").let { "" }, colors)
    }

    private fun assertThrowsIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("应抛出 IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    // ---------- encodeColor / varint ----------

    @Test
    fun encodeColor_black_onlyAlphaField() {
        // r=g=b=0 全部省略，只剩 alpha: 0x20 + varint(255)=FF 01
        assertArrayEquals(
            byteArrayOf(0x20, 0xFF.toByte(), 0x01),
            PaletteCodec.encodeColor(black),
        )
    }

    @Test
    fun encodeColor_white_allChannels() {
        assertArrayEquals(
            byteArrayOf(
                0x08, 0xFF.toByte(), 0x01,
                0x10, 0xFF.toByte(), 0x01,
                0x18, 0xFF.toByte(), 0x01,
                0x20, 0xFF.toByte(), 0x01,
            ),
            PaletteCodec.encodeColor(white),
        )
    }

    @Test
    fun encodeColor_zeroChannelsOmitted_alphaIgnored() {
        // 纯红（alpha=0）与不透明纯红编码相同：alpha 恒写 255，g/b 省略
        val transparentRed = 0x00FF0000
        assertArrayEquals(
            PaletteCodec.encodeColor(red),
            PaletteCodec.encodeColor(transparentRed),
        )
        assertArrayEquals(
            byteArrayOf(0x08, 0xFF.toByte(), 0x01, 0x20, 0xFF.toByte(), 0x01),
            PaletteCodec.encodeColor(red),
        )
        // 小数值通道用单字节 varint
        val c = (0xFF shl 24) or (1 shl 16) or (2 shl 8) or 3
        assertArrayEquals(
            byteArrayOf(0x08, 1, 0x10, 2, 0x18, 3, 0x20, 0xFF.toByte(), 0x01),
            PaletteCodec.encodeColor(c),
        )
    }

    @Test
    fun writeVarint_boundaries() {
        fun v(value: Long): ByteArray {
            val out = ByteArrayOutputStream()
            PaletteCodec.writeVarint(out, value)
            return out.toByteArray()
        }
        assertArrayEquals(byteArrayOf(0), v(0))
        assertArrayEquals(byteArrayOf(0x7F), v(127))
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x01), v(128))
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0x01), v(255))
        assertArrayEquals(byteArrayOf(0xAC.toByte(), 0x02), v(300))
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x80.toByte(), 0x01), v(16384))
    }

    // ---------- 旧版 16x16 encode / buildPalette ----------

    @Test
    fun buildPalette_header18_leftColumnPlusTwoWhite() {
        // 16x16：左列为可辨识的渐变，其余列全红（应被忽略）
        val pixels = IntArray(16 * 16) { red }
        val left = IntArray(16) { i -> (0xFF shl 24) or (i * 16 shl 16) or (i shl 8) or (255 - i * 16) }
        for (y in 0 until 16) pixels[y * 16] = left[y]

        val decoded = parsePalette(PaletteCodec.buildPalette(pixels))
        assertEquals("18", decoded.header)
        assertEquals(18, decoded.colors.size)
        assertEquals(left.toList(), decoded.colors.subList(0, 16))
        assertEquals(listOf(white, white), decoded.colors.subList(16, 18))
    }

    @Test
    fun encode_roundTripThroughGzipBase64() {
        val pixels = IntArray(16 * 16) { green }
        val left = intArrayOf(red, green, blue, white, black) + IntArray(11) { 0xFF123456.toInt() }
        for (y in 0 until 16) pixels[y * 16] = left[y]

        val decoded = decode(PaletteCodec.encode(pixels))
        assertEquals("18", decoded.header)
        assertEquals(left.toList() + listOf(white, white), decoded.colors)
    }

    @Test
    fun encode_rowsOverload_matchesFlat() {
        val rows = Array(16) { y -> IntArray(16) { x -> if (x == 0) (0xFF shl 24) or (y shl 16) else blue } }
        val flat = IntArray(16 * 16) { rows[it / 16][it % 16] }
        // GZIP 头含时间戳，Base64 字符串本身不保证逐字相等；比较解码结果
        assertEquals(decode(PaletteCodec.encode(flat)), decode(PaletteCodec.encode(rows)))
    }

    @Test
    fun encode_tooFewPixels_throws() {
        assertThrowsIllegalArgument { PaletteCodec.encode(IntArray(0)) }
        assertThrowsIllegalArgument { PaletteCodec.encode(IntArray(255)) }
        assertThrowsIllegalArgument { PaletteCodec.buildPalette(IntArray(100)) }
    }

    @Test
    fun encodeColumn16_roundTrip_andWrongSizeThrows() {
        val colors = IntArray(16) { (0xFF shl 24) or (it * 8 shl 8) or it }
        val decoded = decode(PaletteCodec.encodeColumn(colors))
        assertEquals("18", decoded.header)
        assertEquals(colors.toList() + listOf(white, white), decoded.colors)

        assertThrowsIllegalArgument { PaletteCodec.encodeColumn(IntArray(0)) }
        assertThrowsIllegalArgument { PaletteCodec.encodeColumn(IntArray(15)) }
        assertThrowsIllegalArgument { PaletteCodec.encodeColumn(IntArray(17)) }
    }

    // ---------- COMMON_18 / SPECIAL_16 区间编码 ----------

    @Test
    fun common18_exact18_noPadding() {
        val pixels = IntArray(18) { (0xFF shl 24) or (it shl 16) } // 1 列 x 18 行
        val decoded = decode(
            PaletteCodec.encodeLine(pixels, 1, 18, 0, PaletteCodec.ColumnMode.COMMON_18, 1, 18, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals("18", decoded.header)
        assertEquals(pixels.toList(), decoded.colors)
    }

    @Test
    fun common_rangeSubset_headerIsActualCount() {
        val pixels = IntArray(20) { (0xFF shl 24) or (it shl 8) }
        val decoded = decode(
            PaletteCodec.encodeLine(pixels, 1, 20, 0, PaletteCodec.ColumnMode.COMMON_18, 3, 7, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals("5", decoded.header)
        assertEquals(pixels.slice(2..6), decoded.colors)
    }

    @Test
    fun common_singleCell_andRowAxis() {
        // 4 宽 x 2 高，取第 1 行（0-based line=1）的第 2..4 格
        val pixels = intArrayOf(red, green, blue, white, black, red, green, blue)
        val decoded = decode(
            PaletteCodec.encodeLine(pixels, 4, 2, 1, PaletteCodec.ColumnMode.COMMON_18, 2, 4, PaletteCodec.SampleAxis.ROW),
        )
        assertEquals("3", decoded.header)
        assertEquals(listOf(red, green, blue), decoded.colors)

        val single = decode(
            PaletteCodec.encodeLine(pixels, 4, 2, 0, PaletteCodec.ColumnMode.COMMON_18, 1, 1, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals("1", single.header)
        assertEquals(listOf(red), single.colors)
    }

    @Test
    fun common_rangeClampedToCanvas() {
        val pixels = IntArray(18) { (0xFF shl 24) or it }
        // 区间 15..99 夹紧到 15..18
        val decoded = decode(
            PaletteCodec.encodeLine(pixels, 1, 18, 0, PaletteCodec.ColumnMode.COMMON_18, 15, 99, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals("4", decoded.header)
        assertEquals(pixels.slice(14..17), decoded.colors)
        // 起点小于 1 夹紧到 1
        val decoded2 = decode(
            PaletteCodec.encodeLine(pixels, 1, 18, 0, PaletteCodec.ColumnMode.COMMON_18, -5, 2, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals(pixels.slice(0..1), decoded2.colors)
    }

    @Test
    fun common_max999_headerThreeDigits() {
        val pixels = IntArray(999) { (0xFF shl 24) or (it and 0xFF shl 8) or (it shr 8) }
        val decoded = decode(
            PaletteCodec.encodeLine(pixels, 1, 999, 0, PaletteCodec.ColumnMode.COMMON_18, 1, 999, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals("999", decoded.header)
        assertEquals(999, decoded.colors.size)
        assertEquals(pixels.toList(), decoded.colors)
    }

    @Test
    fun special16_exactRange16_plusTwoWhite() {
        val pixels = IntArray(40) { (0xFF shl 24) or (it shl 16) }
        // 窗口 5..20 共 16 格，应原样取窗口内容
        val decoded = decode(
            PaletteCodec.encodeLine(pixels, 1, 40, 0, PaletteCodec.ColumnMode.SPECIAL_16, 5, 20, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals("18", decoded.header)
        assertEquals(pixels.slice(4..19) + listOf(white, white), decoded.colors)
    }

    @Test
    fun special16_shortLine_padsWhiteTo16() {
        // 只有 8 行：8 色 + 补白到 16 + 2 白 = 18，最后 10 个都是白
        val pixels = IntArray(8) { red }
        val decoded = decode(
            PaletteCodec.encodeLine(pixels, 1, 8, 0, PaletteCodec.ColumnMode.SPECIAL_16, 1, 8, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals("18", decoded.header)
        assertEquals(18, decoded.colors.size)
        assertEquals(List(8) { red }, decoded.colors.subList(0, 8))
        assertTrue(decoded.colors.subList(8, 18).all { it == white })
    }

    @Test
    fun special16_non16Range_resamplesWholeLineUniformly() {
        // 当前实现（且 CodeScreen 预览一致）：区间不是 16 格时忽略窗口位置，
        // 把整条线均匀重采 16 格。注意这与 encodeLine 的文档注释
        // 「取区间内格（不足 16 补白到 16）」不一致——见测试报告。
        val pixels = IntArray(32) { if (it < 16) red else blue }
        val decoded = decode(
            PaletteCodec.encodeLine(pixels, 1, 32, 0, PaletteCodec.ColumnMode.SPECIAL_16, 1, 8, PaletteCodec.SampleAxis.COLUMN),
        )
        assertEquals(18, decoded.colors.size)
        // 整列均匀采样：前 8 个落在红区、后 8 个落在蓝区，再加 2 白
        assertEquals(List(8) { red } + List(8) { blue } + listOf(white, white), decoded.colors)
    }

    // ---------- sampleRange / sampleColumnColors / sampleLineUniform ----------

    @Test
    fun sampleRange_columnAndRow() {
        // 3x3，值 = index
        val pixels = IntArray(9) { it }
        assertArrayEquals(
            intArrayOf(1, 4, 7),
            PaletteCodec.sampleRange(pixels, 3, 3, 1, 1, 3, PaletteCodec.SampleAxis.COLUMN),
        )
        assertArrayEquals(
            intArrayOf(3, 4, 5),
            PaletteCodec.sampleRange(pixels, 3, 3, 1, 1, 3, PaletteCodec.SampleAxis.ROW),
        )
        assertArrayEquals(
            intArrayOf(4, 7),
            PaletteCodec.sampleColumnRange(pixels, 3, 3, 1, 2, 3),
        )
    }

    @Test
    fun sampleRange_clampingAndReversedRange() {
        val pixels = IntArray(10) { it }
        assertArrayEquals(intArrayOf(8, 9), PaletteCodec.sampleRange(pixels, 1, 10, 0, 9, 100, PaletteCodec.SampleAxis.COLUMN))
        assertArrayEquals(intArrayOf(0, 1), PaletteCodec.sampleRange(pixels, 1, 10, 0, -3, 2, PaletteCodec.SampleAxis.COLUMN))
        // start > end：夹紧后退化为 start 单格，不崩溃
        assertArrayEquals(intArrayOf(4), PaletteCodec.sampleRange(pixels, 1, 10, 0, 5, 2, PaletteCodec.SampleAxis.COLUMN))
    }

    @Test
    fun sampleRange_invalidLineOrPixels_throws() {
        val pixels = IntArray(9) { it }
        assertThrowsIllegalArgument { PaletteCodec.sampleRange(pixels, 3, 3, 3, 1, 3, PaletteCodec.SampleAxis.COLUMN) }
        assertThrowsIllegalArgument { PaletteCodec.sampleRange(pixels, 3, 3, -1, 1, 3, PaletteCodec.SampleAxis.ROW) }
        assertThrowsIllegalArgument { PaletteCodec.sampleRange(IntArray(8), 3, 3, 0, 1, 3, PaletteCodec.SampleAxis.COLUMN) }
    }

    @Test
    fun sampleColumnColors_tallUniform_shortPadsWhite() {
        // 32 行采 16 格：y = 1,3,5,...,31
        val tall = IntArray(32) { it }
        assertArrayEquals(
            IntArray(16) { it * 2 + 1 },
            PaletteCodec.sampleColumnColors(tall, 1, 32, 0),
        )
        // 4 行采 16 格：前 4 个原样，后 12 个补白
        val short = intArrayOf(red, green, blue, black)
        val out = PaletteCodec.sampleColumnColors(short, 1, 4, 0)
        assertEquals(16, out.size)
        assertArrayEquals(short, out.copyOfRange(0, 4))
        assertTrue(out.copyOfRange(4, 16).all { it == white })
        // 指定格数版本：8 行采 4 格，格中心 y = 1,3,5,7
        assertArrayEquals(
            intArrayOf(1, 3, 5, 7),
            PaletteCodec.sampleColumnColors(IntArray(8) { it }, 1, 8, 0, 4),
        )
    }

    @Test
    fun sampleColumnColors_invalidArgs_throw() {
        val pixels = IntArray(9) { it }
        assertThrowsIllegalArgument { PaletteCodec.sampleColumnColors(pixels, 3, 3, 3) }
        assertThrowsIllegalArgument { PaletteCodec.sampleColumnColors(pixels, 3, 3, 0, 0) }
        assertThrowsIllegalArgument { PaletteCodec.sampleColumnColors(IntArray(2), 3, 3, 0) }
    }

    @Test
    fun sampleLineUniform_rowShortPadsWhite() {
        val pixels = intArrayOf(red, green) // 2 宽 x 1 高
        val out = PaletteCodec.sampleLineUniform(pixels, 2, 1, 0, 4, PaletteCodec.SampleAxis.ROW)
        assertArrayEquals(intArrayOf(red, green, white, white), out)
    }

    @Test
    fun gzipBase64_roundTrip() {
        val data = "PixelColorPicker".toByteArray(Charsets.UTF_8)
        val encoded = PaletteCodec.base64(PaletteCodec.gzip(data))
        val back = GZIPInputStream(Base64.getDecoder().decode(encoded).inputStream()).readBytes()
        assertArrayEquals(data, back)
        assertTrue(encoded.isNotEmpty())
    }
}
