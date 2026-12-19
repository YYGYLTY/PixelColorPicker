package com.pixelcolorpicker.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 色板 X/Y 锚点坐标：滑到最底必须显示最后一格（999），
 * 而不是左上角可见格（994/991）；滑到最顶显示第 1 格。
 */
class PaletteCoordinateTest {

    // 模拟截图场景：999×999，格子约 160px，视口横向约看 6 列、纵向约 9 行
    private val cell = 160f
    private val pad = 16f
    private val viewportW = 970f
    private val viewportH = 1450f
    private val bottomPad = 320f
    private val maxScrollX = pad + 999 * cell + pad - viewportW
    private val maxScrollY = pad + 999 * cell + bottomPad - viewportH

    @Test
    fun atEnd_showsLastCell_notTopLeft() {
        assertEquals(
            999,
            paletteAnchorCoord(maxScrollX, pad, viewportW, cell, maxScrollX, 999),
        )
        assertEquals(
            999,
            paletteAnchorCoord(maxScrollY, pad, viewportH, cell, maxScrollY, 999),
        )
    }

    @Test
    fun atStart_showsFirstCell() {
        assertEquals(
            1,
            paletteAnchorCoord(0f, pad, viewportW, cell, maxScrollX, 999),
        )
        assertEquals(
            1,
            paletteAnchorCoord(0f, pad, viewportH, cell, maxScrollY, 999),
        )
    }

    @Test
    fun middle_showsCenterCell() {
        // 滚动到第 500 格居中：scroll = pad + 499.5*cell - viewport/2
        val scrollX = pad + 499.5f * cell - viewportW / 2f
        assertEquals(
            500,
            paletteAnchorCoord(scrollX, pad, viewportW, cell, maxScrollX, 999),
        )
    }

    @Test
    fun smallGrid_noScroll_showsFirst() {
        assertEquals(1, paletteAnchorCoord(0f, pad, viewportW, cell, 0f, 16))
        assertEquals(1, paletteAnchorCoord(0f, pad, viewportW, cell, 100f, 1))
    }
}
