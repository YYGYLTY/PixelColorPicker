package com.pixelcolorpicker.ui

/**
 * 提示节流（纯逻辑，可单测）：同一条提示在短时间内只放行一次，
 * 避免误点空白画布之类连点把 Toast 刷屏排队。
 * 不同提示互不影响；间隔过后同一条可再次出现。
 */
class ToastThrottle(private val windowMs: Long = 3_000L) {

    private val lastShownAt = HashMap<String, Long>()

    /** [key] 这条提示现在是否可以显示；放行时记录时间。 */
    fun tryAcquire(key: String, nowMs: Long): Boolean {
        val last = lastShownAt[key]
        if (last != null && nowMs - last < windowMs) return false
        lastShownAt[key] = nowMs
        return true
    }
}
