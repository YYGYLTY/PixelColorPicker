package com.pixelcolorpicker.model

/**
 * 全屏色板的三组颜色格：纯数据逻辑（种子迁移 + 持久化编解码），可单测。
 *
 * 每组 [SLOTS_PER_GROUP] 个格子，界面上排成 [COLUMNS] 列；
 * 格子为空 = null。持久化格式：组间用 ';' 分隔，格间用 ',' 分隔，
 * 空格写空串，颜色写 ARGB 的十进制 Int（与旧 editor_palette 格式一致）。
 */
object PaletteGroups {

    const val GROUP_COUNT = 3
    const val COLUMNS = 2
    const val SLOTS_PER_GROUP = 24

    fun emptyGroups(): List<List<Int?>> =
        List(GROUP_COUNT) { List(SLOTS_PER_GROUP) { null } }

    /**
     * 首次迁移的种子：
     * - 第 1 组 = 旧自定义色板（editor_palette）的颜色，一个不丢；
     * - 第 2 组 = 预设色（去重后按原顺序填入）；
     * - 第 3 组 = 空，留给用户自己存。
     */
    fun seed(legacyCustom: List<Int>, presets: List<Int>): List<List<Int?>> {
        val group1 = pad(legacyCustom)
        val group2 = pad(presets.distinct())
        val group3 = pad(emptyList())
        return listOf(group1, group2, group3)
    }

    private fun pad(colors: List<Int>): List<Int?> =
        List(SLOTS_PER_GROUP) { i -> colors.getOrNull(i) }

    fun encode(groups: List<List<Int?>>): String =
        normalize(groups).joinToString(";") { group ->
            group.joinToString(",") { slot -> slot?.toString() ?: "" }
        }

    /**
     * 解码持久化字符串；[raw] 为空/缺失返回 null（表示还没迁移过）。
     * 损坏的格子按空格处理，组数/格数不足补齐、超出截断。
     */
    fun decode(raw: String?): List<List<Int?>>? {
        if (raw.isNullOrBlank()) return null
        val groups = raw.split(";").map { groupRaw ->
            if (groupRaw.isEmpty()) {
                List(SLOTS_PER_GROUP) { null }
            } else {
                groupRaw.split(",").map { token ->
                    token.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                }
            }
        }
        return normalize(groups)
    }

    /** 规范化为恰好 [GROUP_COUNT] 组 × [SLOTS_PER_GROUP] 格。 */
    fun normalize(groups: List<List<Int?>>): List<List<Int?>> =
        List(GROUP_COUNT) { g ->
            val group = groups.getOrNull(g).orEmpty()
            List(SLOTS_PER_GROUP) { i -> group.getOrNull(i) }
        }
}
