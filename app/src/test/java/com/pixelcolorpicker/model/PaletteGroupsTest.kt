package com.pixelcolorpicker.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 全屏色板三组：旧颜色迁移不丢、预设进第 2 组、编解码往返。 */
class PaletteGroupsTest {

    @Test
    fun seed_legacyGoesToGroup1_presetsToGroup2_group3Empty() {
        val legacy = listOf(0xFF112233.toInt(), 0xFF445566.toInt())
        val presets = listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt())
        val groups = PaletteGroups.seed(legacy, presets)

        assertEquals(PaletteGroups.GROUP_COUNT, groups.size)
        assertTrueAllSlots(groups)
        assertEquals(legacy[0], groups[0][0])
        assertEquals(legacy[1], groups[0][1])
        assertNull(groups[0][2])
        // 预设去重后填入第 2 组
        assertEquals(0xFF000000.toInt(), groups[1][0])
        assertEquals(0xFFFFFFFF.toInt(), groups[1][1])
        assertNull(groups[1][2])
        // 第 3 组全空
        assertEquals(List(PaletteGroups.SLOTS_PER_GROUP) { null }, groups[2])
    }

    @Test
    fun seed_legacyLongerThanSlots_truncatedNotCrash() {
        val legacy = List(40) { 0xFF000000.toInt() + it }
        val groups = PaletteGroups.seed(legacy, emptyList())
        assertEquals(PaletteGroups.SLOTS_PER_GROUP, groups[0].size)
        assertEquals(legacy[0], groups[0][0])
        assertEquals(legacy[PaletteGroups.SLOTS_PER_GROUP - 1], groups[0].last())
    }

    @Test
    fun encodeDecode_roundTripWithEmptySlots() {
        val groups = PaletteGroups.seed(
            listOf(0xFF66CCFF.toInt()),
            listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()),
        ).map { it.toMutableList() }
        groups[2][5] = 0xFF123456.toInt()
        groups[0][0] = null

        val decoded = PaletteGroups.decode(PaletteGroups.encode(groups))
        assertEquals(groups.map { it.toList() }, decoded)
    }

    @Test
    fun decode_missingOrBlank_returnsNull() {
        assertNull(PaletteGroups.decode(null))
        assertNull(PaletteGroups.decode(""))
        assertNull(PaletteGroups.decode("   "))
    }

    @Test
    fun decode_malformed_padsAndIgnoresBadTokens() {
        val decoded = PaletteGroups.decode("123,abc,;456")
        assertEquals(PaletteGroups.GROUP_COUNT, decoded!!.size)
        assertTrueAllSlots(decoded)
        assertEquals(123, decoded[0][0])
        assertNull(decoded[0][1])
        assertEquals(456, decoded[1][0])
        assertEquals(List(PaletteGroups.SLOTS_PER_GROUP) { null }, decoded[2])
    }

    private fun assertTrueAllSlots(groups: List<List<Int?>>) {
        for (g in groups) {
            assertEquals(PaletteGroups.SLOTS_PER_GROUP, g.size)
        }
    }
}
