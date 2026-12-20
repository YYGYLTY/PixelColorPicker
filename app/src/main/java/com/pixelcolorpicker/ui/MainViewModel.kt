package com.pixelcolorpicker.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pixelcolorpicker.R
import com.pixelcolorpicker.image.BitmapLoader
import com.pixelcolorpicker.image.PickerImageSource
import com.pixelcolorpicker.codec.PaletteCodec
import com.pixelcolorpicker.image.ColorQuantizer
import com.pixelcolorpicker.image.PixelAlgorithm
import com.pixelcolorpicker.image.Pixelator
import com.pixelcolorpicker.model.PaletteGroups
import com.pixelcolorpicker.model.PixelArt
import com.pixelcolorpicker.model.PixelGrid
import com.pixelcolorpicker.model.PixelNoise
import com.pixelcolorpicker.ui.components.PRESET_PALETTE
import com.pixelcolorpicker.ui.components.PixelCanvasViewState
import com.pixelcolorpicker.util.DebugLog
import com.pixelcolorpicker.util.PngExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.mutableFloatStateOf

/** 底部导航 Tab。 */
enum class Tab { Home, Palette, Code, About }

/** 全屏子页面。 */
enum class SubScreen { None, Crop, Editor, Settings, History, Picker }

/** 编辑器工具。 */
enum class EditorTool { Pencil, Eraser, Eyedropper, Fill }

/** 历史记录条目（磁盘持久化：files/history/hist_<time>_<w>x<h>.png）。 */
class HistoryEntry(
    val file: java.io.File,
    val time: Long,
    val width: Int,
    val height: Int,
)

/**
 * 应用主 ViewModel。
 *
 * 首页流程：选图 → 裁剪（按画布比例）→ 展示框微调 → 生成像素画 → 色板 / 编码 / 保存。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    // ---------- 导航 ----------

    var tab by mutableStateOf(Tab.Home)
    var subScreen by mutableStateOf(SubScreen.None)
        private set

    fun navigateBack(): Boolean {
        return when (subScreen) {
            SubScreen.None -> false
            SubScreen.Crop -> {
                subScreen = SubScreen.None
                true
            }
            SubScreen.Editor -> {
                subScreen = SubScreen.None
                true
            }
            SubScreen.Settings -> {
                subScreen = SubScreen.None
                true
            }
            SubScreen.History -> {
                // [修 bug] 从历史返回时回到「进来之前所在的位置」：
                // 首页进来 → 回首页；编辑器进来 → 回编辑器。
                // 原来无条件回 Editor，导致首页点历史再返回会跳到画布编辑。
                subScreen = historyReturnTo
                true
            }
            SubScreen.Picker -> {
                // [第4项] 从画布编辑进来的，退出取色器要回到编辑器
                subScreen = pickerReturnTo
                true
            }
        }
    }

    /** 打开设置页。 */
    fun openSettings() {
        subScreen = SubScreen.Settings
    }

    // ---------- 画布尺寸（持久化 + 上限 999 + 使用历史） ----------

    private val prefs = app.getSharedPreferences("pixel_prefs", 0)

    var canvasWidth by mutableStateOf(prefs.getInt("canvas_width", 16).coerceIn(1, MAX_CANVAS_SIZE))
        private set
    var canvasHeight by mutableStateOf(prefs.getInt("canvas_height", 16).coerceIn(1, MAX_CANVAS_SIZE))
        private set

    /**
     * 生成像素画时的画布尺寸快照（0 = 尚无生成结果）。
     * 生成后、重新裁剪前改画布尺寸只记录新值，展示/色板/编码
     * 仍按快照走，画面不变（见 [GeneratedCanvas]）。
     */
    var generatedCanvasWidth by mutableIntStateOf(0)
        private set
    var generatedCanvasHeight by mutableIntStateOf(0)
        private set

    /**
     * 展示框与已生成结果应使用的画布宽（已生成时冻结为生成尺寸；
     * 旋转 90°/270° 时与高互换，见 [GeneratedCanvas.effectiveSize]）。
     */
    val displayCanvasWidth: Int
        get() = GeneratedCanvas.effectiveSize(
            isPixelated, generatedCanvasWidth, generatedCanvasHeight,
            canvasWidth, canvasHeight, rotation,
        ).first

    /** 展示框与已生成结果应使用的画布高（规则同 [displayCanvasWidth]）。 */
    val displayCanvasHeight: Int
        get() = GeneratedCanvas.effectiveSize(
            isPixelated, generatedCanvasWidth, generatedCanvasHeight,
            canvasWidth, canvasHeight, rotation,
        ).second

    /** 选图裁剪后是否自动生成像素画（设置项，持久化；默认关闭）。 */
    var autoGenerate by mutableStateOf(prefs.getBoolean("auto_generate", false))
        private set

    fun updateAutoGenerate(enabled: Boolean) {
        autoGenerate = enabled
        prefs.edit().putBoolean("auto_generate", enabled).apply()
    }

    /**
     * 主题模式：0=跟随系统，1=浅色，2=深色（设置项，持久化；默认跟随系统）。
     */
    var themeMode by mutableStateOf(prefs.getInt("theme_mode", THEME_SYSTEM))
        private set

    fun updateThemeMode(mode: Int) {
        themeMode = mode
        prefs.edit().putInt("theme_mode", mode).apply()
    }

    /** 首页操作行（更换图片/裁剪/网格）是否展开（跨页面/切 Tab 保持）。 */
    var homeActionsExpanded by mutableStateOf(true)

    /** 首页滚动位置（跨页面/切 Tab 保持）。 */
    var homeScrollY by mutableIntStateOf(0)

    /** 尺寸使用历史（复刻旧版 size_history："16×16:5;32×32:3"）。 */
    var sizeHistory by mutableStateOf(parseHistory(prefs.getString("size_history", "") ?: ""))
        private set

    /** 自定义常用尺寸预设（字符串 "W×H"；可经「…」保存）。 */
    private var customPreset0 by mutableStateOf(prefs.getString("preset_0", "") ?: "")
    private var customPreset1 by mutableStateOf(prefs.getString("preset_1", "") ?: "")

    /**
     * 设置画布尺寸。
     *
     * 已生成像素画时：同比例改大小立即按新尺寸重新生成
     * （保留缩放/平移/旋转等调整，无需再点「生成」）；
     * 改比例则只记录新尺寸，展示框画面保持生成时的样子不变，
     * 重新裁剪并生成后才按新尺寸走。
     *
     * @return true=已生效；false=已记录但需重新框选才生效
     */
    fun setCanvasSize(w: Int, h: Int): Boolean {
        val nw = w.coerceIn(1, MAX_CANVAS_SIZE)
        val nh = h.coerceIn(1, MAX_CANVAS_SIZE)
        if (nw == canvasWidth && nh == canvasHeight) {
            return !GeneratedCanvas.sizeChangeNeedsRecrop(
                isPixelated, generatedCanvasWidth, generatedCanvasHeight, nw, nh,
            )
        }
        canvasWidth = nw
        canvasHeight = nh
        saveCanvasSize()
        recordSizeHistory()
        if (isPixelated && croppedBitmap != null) {
            if (GeneratedCanvas.sameRatio(generatedCanvasWidth, generatedCanvasHeight, nw, nh)) {
                // 同比例改大小：立即按新尺寸重新生成（防抖合并连改），
                // 保留用户当前的缩放/平移/旋转，不用再点「生成」。
                // 不计生成次数（不是用户点生成）；自动保存历史与 generate() 一致。
                generatedCanvasWidth = nw
                generatedCanvasHeight = nh
                refreshPreviewDebounced()
                gridDirty = true
                pixelGrid = null
                if (autoSaveHistory) {
                    ensurePixelGrid()
                }
                return true
            }
            // 改比例：冻结展示，不重采样、不动画面；新尺寸等重新裁剪后生效
            return false
        }
        onImageParamsChanged()
        return true
    }

    private fun saveCanvasSize() {
        prefs.edit()
            .putInt("canvas_width", canvasWidth)
            .putInt("canvas_height", canvasHeight)
            .apply()
    }

    /** 记录一次尺寸使用（复刻旧版 recordSizeHistory）。 */
    fun recordSizeHistory() {
        val key = "${canvasWidth}×${canvasHeight}"
        val map = sizeHistory.toMutableMap()
        map[key] = (map[key] ?: 0) + 1
        sizeHistory = map
        val sb = StringBuilder()
        map.forEach { (k, v) ->
            if (sb.isNotEmpty()) sb.append(';')
            sb.append(k).append(':').append(v)
        }
        prefs.edit().putString("size_history", sb.toString()).apply()
    }

    /**
     * 常用尺寸预设：优先自定义预设（可经「…」保存），不足时用历史使用次数 top2，
     * 再不足用默认 16×16 / 32×32 补齐。
     */
    fun presetSize(index: Int): Pair<Int, Int> {
        val custom = parseSizeKey(if (index == 0) customPreset0 else customPreset1)
        if (custom != null) return custom
        val sorted = sizeHistory.entries
            .sortedByDescending { it.value }
            .mapNotNull { parseSizeKey(it.key) }
        return when {
            sorted.size > index -> sorted[index]
            index == 0 -> 16 to 16
            else -> 32 to 32
        }
    }

    /** 保存自定义常用尺寸（新值进预设1，旧预设1顺延到预设2），并应用。 */
    fun saveCustomPreset(w: Int, h: Int) {
        val nw = w.coerceIn(1, MAX_CANVAS_SIZE)
        val nh = h.coerceIn(1, MAX_CANVAS_SIZE)
        val old0 = customPreset0.ifEmpty {
            presetSize(0).let { "${it.first}×${it.second}" }
        }
        customPreset1 = old0
        customPreset0 = "$nw×$nh"
        prefs.edit()
            .putString("preset_0", customPreset0)
            .putString("preset_1", customPreset1)
            .apply()
        setCanvasSize(nw, nh)
    }

    private fun parseHistory(raw: String): Map<String, Int> {
        val map = mutableMapOf<String, Int>()
        if (raw.isEmpty()) return map
        for (e in raw.split(';')) {
            val parts = e.split(':')
            if (parts.size == 2) {
                val v = parts[1].toIntOrNull() ?: continue
                map[parts[0]] = v
            }
        }
        return map
    }

    private fun parseSizeKey(key: String): Pair<Int, Int>? {
        val parts = key.split('×')
        if (parts.size != 2) return null
        val w = parts[0].toIntOrNull() ?: return null
        val h = parts[1].toIntOrNull() ?: return null
        return w to h
    }

    // ---------- 图片状态 ----------

    /** 用户选择的原图。 */
    var sourceBitmap by mutableStateOf<Bitmap?>(null)
        private set

    /** 裁剪后的图片（展示框的内容源）。 */
    var croppedBitmap by mutableStateOf<Bitmap?>(null)
        private set

    var isLoading by mutableStateOf(false)
        private set

    /** 是否已生成像素画。 */
    var isPixelated by mutableStateOf(false)
        private set

    /** 是否已显示网格（默认关闭；用户开关后记住选择）。 */
    var gridEnabled by mutableStateOf(prefs.getBoolean("grid_enabled", false))
        private set

    fun updateGridEnabled(enabled: Boolean) {
        gridEnabled = enabled
        prefs.edit().putBoolean("grid_enabled", enabled).apply()
    }

    /** 首页初始展开动画是否已播放（复刻旧版 Fragment 行为：只在首次进入时播放）。 */
    var homeIntroPlayed by mutableStateOf(false)

    /** 首页欢迎动画是否已播放（复刻旧版：只在首次进入时播放）。 */
    var homeWelcomePlayed by mutableStateOf(false)

    // ---------- 本地统计（仅存本机，不上传） ----------

    /** 累计生成像素画次数。 */
    var localGenCount by mutableStateOf(prefs.getInt("stats_gen_count", 0))
        private set

    // ---------- 更新检测 ----------

    data class AppUpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val url: String,
        val notes: String,
    )

    /** 检测到的新版本（null = 无）。 */
    var appUpdate by mutableStateOf<AppUpdateInfo?>(null)
        private set

    private var updateCheckStarted = false

    /** 启动时调用一次：静默检查更新（失败不打扰用户）。 */
    fun checkForUpdates() {
        if (updateCheckStarted) return
        updateCheckStarted = true
        viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { com.pixelcolorpicker.util.UpdateChecker.fetch() }
                ?: return@launch
            val current = currentVersionCode()
            val skipped = prefs.getInt("update_skip_code", 0)
            if (info.versionCode > current && info.versionCode != skipped) {
                appUpdate = AppUpdateInfo(info.versionCode, info.versionName, info.url, info.notes)
            }
        }
    }

    /** 稍后再说：仅关闭本次弹窗。 */
    fun dismissUpdate() {
        appUpdate = null
    }

    /** 忽略此版本：以后不再提示该版本。 */
    fun skipUpdateVersion() {
        appUpdate?.let { prefs.edit().putInt("update_skip_code", it.versionCode).apply() }
        appUpdate = null
    }

    private fun currentVersionCode(): Int = try {
        val ctx = getApplication<Application>()
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            pi.longVersionCode.toInt()
        } else {
            @Suppress("DEPRECATION")
            pi.versionCode
        }
    } catch (t: Throwable) {
        0
    }

    /** 当前算法（默认最近邻：保留像素、清晰锐利、速度最快）。 */
    var algorithm by mutableStateOf(PixelAlgorithm.Average)
        private set

    /** 自定义算法：采样内核（最近邻/双线性/双三次/Lanczos）。 */
    var customKernel by mutableStateOf(PixelAlgorithm.Bilinear)
        private set

    /** 自定义算法：采样密度（每轴采样数 1~8）。 */
    var customSamples by mutableStateOf(4)
        private set

    /** 微调：缩放。 */
    var scale by mutableStateOf(1f)
        private set

    /** 微调：平移（占源宽/高比例）。 */
    var offsetX by mutableStateOf(0f)
        private set
    var offsetY by mutableStateOf(0f)
        private set

    /** 微调：旋转角度。 */
    var rotation by mutableStateOf(0f)
        private set

    // ---------- 两段式变换预览 ----------
    // 显示层按「当前参数 vs 预览参数」的几何差对预览图做实时变换（零重采样），
    // 手势结束后才重新采样一次，避免拖动中反复重采样导致卡顿。

    /** 当前预览 Bitmap 对应的采样缩放。 */
    var previewScale by mutableStateOf(1f)
        private set

    /** 当前预览 Bitmap 对应的采样平移。 */
    var previewOffsetX by mutableStateOf(0f)
        private set
    var previewOffsetY by mutableStateOf(0f)
        private set

    // ==================== 拖动实时预览（V5 优化） ====================

    /** fast 模式复用的 Bitmap（只创建一次，后续 setPixels 复用），避免每帧 createBitmap 抖动。 */
    private var reusableFastPreview: Bitmap? = null

    /** fast 预览对应的参数签名（与全质量预览签名比较，决定绘制哪张，见 PreviewSelection）。 */
    @Volatile
    private var fastPreviewSignature: FloatArray? = null

    /** 预览帧号：fast 复用同一 Bitmap 时引用不变，靠它强制重绘。 */
    var previewFrame by mutableIntStateOf(0)
        private set

    /**
     * 同步快速预览：拖动手势回调里直接调用，不走协程、不产生新 Bitmap。
     * 网页端 dragAdjustBy 后立即同步 drawPreview(true)，这里照抄。
     */
    fun computePreviewFastSync(): Boolean {
        val src = croppedBitmap ?: return false
        // [性能] 上一帧还没算完就直接丢弃本次请求，避免单线程队列积压
        // （自定义 8×8 平滑时每帧要算上百万次采样，积压会让整个 UI 卡死）。
        if (!fastBusy.compareAndSet(false, true)) return false
        try {
            return computePreviewFastSyncInternal(src)
        } finally {
            fastBusy.set(false)
        }
    }

    /** fast 通道忙碌标记（丢弃过期帧，而不是排队）。 */
    private val fastBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun computePreviewFastSyncInternal(src: Bitmap): Boolean {
        val srcPixels = getSourcePixels(src) ?: return false
        val s = scale
        val ox = offsetX
        val oy = offsetY
        val rot = rotation
        // [性能] 拖动中降低重采样密度：
        // 自定义算法的采样次数是 samples²，8×8 = 64 次/像素。
        // 拖动预览按 4 采样封顶（16 次/像素），松手后再按用户设定精确重算。
        val isCustom = algorithm == PixelAlgorithm.Custom
        val dragSamples = if (isCustom) customSamples.coerceAtMost(4) else customSamples
        val (pw, ph) = Pixelator.previewSize(displayCanvasWidth, displayCanvasHeight, PREVIEW_MAX_EDGE_FAST)
        // [一致性] fast 通道也要应用色板上限，否则拖动中颜色数会突然变多
        val capSnapshot = paletteMaxColors
        val px = try {
            val raw = Pixelator.pixelate(
                src = srcPixels,
                srcW = src.width,
                srcH = src.height,
                outW = pw,
                outH = ph,
                scale = s,
                offsetX = ox,
                offsetY = oy,
                rotationDeg = rot,
                algorithm = algorithm,
                customKernel = customKernel,
                customSamples = dragSamples,
            )
            if (capSnapshot >= 1) {
                val mapping = ColorQuantizer.buildMapping(raw, capSnapshot)
                if (mapping.isNotEmpty()) ColorQuantizer.applyMapping(raw, mapping)
            }
            raw
        } catch (t: Throwable) {
            return false
        }
        var reusable = reusableFastPreview
        if (reusable == null || reusable.isRecycled ||
            reusable.width != pw || reusable.height != ph) {
            reusable?.recycle()
            reusable = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
            reusableFastPreview = reusable
        }
        reusable.setPixels(px, 0, pw, 0, 0, pw, ph)
        fastPreviewSignature = PreviewSelection.signature(
            s, ox, oy, rot, algorithm.ordinal, customKernel.ordinal,
            customSamples, capSnapshot, displayCanvasWidth, displayCanvasHeight,
        )
        previewScale = s
        previewOffsetX = ox
        previewOffsetY = oy
        previewRotation = rot
        return true
    }

    /**
     * [修「拖拽后画面变糊」] 手势结束后把快通道的 256px 结果升级回 1024px 全质量。
     *
     * 之前只有按钮操作会走 scheduleQualityUpgrade，拖拽手势完全没有收尾，
     * 于是画面会一直停在 256px 的低清预览上（表现为整体发糊、像素格变软）。
     */
    fun upgradePreviewQualityNow() {
        if (!isPixelated || croppedBitmap == null) return
        dragInProgress = false
        scheduleQualityUpgrade()
    }

    /**
     * 绘制层应使用的 fast 预览：参数签名与全质量预览相同时返回 null，
     * 让绘制回退到 1024 全质量图，避免 256 fast 图长期遮挡（拖拽后变糊）。
     */
    fun fastPreviewBitmap(): Bitmap? {
        val bmp = reusableFastPreview?.takeIf { !it.isRecycled } ?: return null
        val p = previewParams
        val fullSignature = if (p != null && pixelPreview != null) {
            PreviewSelection.signature(
                p[0], p[1], p[2], p[3],
                (previewAlgo ?: algorithm).ordinal,
                (previewCustomKernel ?: customKernel).ordinal,
                previewCustomSamples, previewColorCap,
                previewCanvasWidth, previewCanvasHeight,
            )
        } else {
            null
        }
        return if (PreviewSelection.shouldUseFastPreview(fastPreviewSignature, fullSignature)) bmp else null
    }

    fun bumpPreviewFrame() {
        previewFrame++
    }

    // ==================== 编码列设置（第 3 项 / 第 5 项） ====================

    /** 列编码模式：特殊 16 色（默认，兼容旧版）或 通用 18 色。 */
    var columnMode by mutableStateOf(PaletteCodec.ColumnMode.SPECIAL_16)
        private set

    /** 起始格（1-based，含）。 */
    var columnStartCell by mutableStateOf(1)
        private set

    /** 结束格（1-based，含）。 */
    var columnEndCell by mutableStateOf(18)
        private set

    fun updateColumnMode(mode: PaletteCodec.ColumnMode) {
        columnMode = mode
        prefs.edit().putString("column_mode", mode.name).apply()
        columnStartCell = 1
        columnEndCell = if (mode == PaletteCodec.ColumnMode.SPECIAL_16) 16 else 18
        prefs.edit().putInt("column_start", columnStartCell).apply()
        prefs.edit().putInt("column_end", columnEndCell).apply()
    }

    /**
     * 设置起止格。编码最多 18 色，所以 (end - start + 1) <= 18 必须成立：
     *  - 改 start 时，end 保持，start 不能小于 end - 17
     *  - 改 end 时，start 保持，end 不能大于 start + 17
     */
    /**
     * 设置起止格。约束：(end - start + 1) <= 18。
     *
     * [改为「谁被改谁优先」] 之前是「另一个不动、把被改的推回去」，
     * 导致「起原本是 800，想输入 1 却被弹回 800」。
     * 现在的语义：
     *  - 改 start：start 用输入值；若与 end 的跨度超限（或 end < start），
     *              end 自动跟随为 start + 跨度 - 1（例：800~817 输入起=1 → 1~18）。
     *  - 改 end  ：end 用输入值；若跨度超限，start 自动回推（例：1~18 输入止=999 → 982~999）。
     *  - 跨度未超限时，另一个值保持不动（点 ± 微调仍然只动一个）。
     *
     * @param keepSpan 供「自动跳转」使用：跳转时不要覆盖用户设定的跨度。
     */
    fun updateColumnRange(start: Int, end: Int, keepSpan: Boolean = false) {
        val maxSpan = 18
        val lineLength = if (sampleAxis == PaletteCodec.SampleAxis.COLUMN) {
            displayCanvasHeight
        } else {
            displayCanvasWidth
        }.coerceAtLeast(1)

        val startChanged = (start != columnStartCell)
        var s0: Int
        var e0: Int

        if (startChanged) {
            // ---------- 以 start 为准 ----------
            s0 = start.coerceIn(1, lineLength)
            val rawEnd = end.coerceIn(1, lineLength)
            e0 = if (rawEnd < s0 || rawEnd - s0 + 1 > maxSpan) {
                // 反向或超限 → end 跟随 start，跨度取用户此前的跨度
                (s0 + desiredSpan.coerceIn(1, maxSpan) - 1).coerceAtMost(lineLength)
            } else {
                rawEnd
            }
            // end 被画布长度截断时，保证 start 仍是输入值
            if (e0 < s0) e0 = s0
            s0 = s0.coerceAtMost(e0)
            if (e0 - s0 + 1 > maxSpan) s0 = (e0 - maxSpan + 1).coerceAtLeast(1)
        } else {
            // ---------- 以 end 为准 ----------
            e0 = end.coerceIn(1, lineLength)
            val rawStart = start.coerceIn(1, lineLength)
            s0 = if (rawStart > e0 || e0 - rawStart + 1 > maxSpan) {
                // 反向或超限 → start 回推，跨度取用户此前的跨度
                (e0 - desiredSpan.coerceIn(1, maxSpan) + 1).coerceAtLeast(1)
            } else {
                rawStart
            }
            s0 = s0.coerceIn(1, e0)
            if (e0 - s0 + 1 > maxSpan) e0 = (s0 + maxSpan - 1).coerceAtMost(lineLength)
        }

        // 最终兜底
        s0 = s0.coerceIn(1, lineLength)
        e0 = e0.coerceIn(s0, lineLength)
        if (e0 - s0 + 1 > maxSpan) e0 = (s0 + maxSpan - 1).coerceAtMost(lineLength)
        if (e0 - s0 + 1 > maxSpan) s0 = (e0 - maxSpan + 1).coerceAtLeast(1)

        // 记录实际跨度（自动跳转时保持用户原设定，不被剪掉的尾巴影响）
        if (!keepSpan) {
            desiredSpan = (e0 - s0 + 1).coerceIn(1, maxSpan)
            prefs.edit().putInt("column_span", desiredSpan).apply()
        }
        columnStartCell = s0
        columnEndCell = e0
        prefs.edit().putInt("column_start", s0).apply()
        prefs.edit().putInt("column_end", e0).apply()
    }

    /**
     * [第2项] 自动跳转：把起止格整体向后平移一个窗口长度。
     *
     * 例：1~18 → 19~37；1~9 → 10~19。
     * 若下一次会超出末尾，则循环回 1 开始（方便反复扫全图）。
     */
    fun jumpRangeNext() {
        val lineLength = if (sampleAxis == PaletteCodec.SampleAxis.COLUMN) {
            displayCanvasHeight
        } else {
            displayCanvasWidth
        }.coerceAtLeast(1)
        // [修正] 用「用户想要的跨度」而不是当前夹紧后的跨度，
        // 否则小画布（如高 20 而窗口 18）上会 18 → 2 → 2 越跳越小。
        val span = desiredSpan.coerceIn(1, 18)
        val nextStart = columnEndCell + 1
        if (nextStart > lineLength) {
            // 已到末尾 → 回到开头
            updateColumnRange(1, 1 + span - 1, keepSpan = true)
        } else {
            updateColumnRange(nextStart, nextStart + span - 1, keepSpan = true)
        }
    }

    /** [第2项] 自动跳转：整体向前平移一个窗口长度（到 1 之前则跳到末尾窗口）。 */
    fun jumpRangePrev() {
        val lineLength = if (sampleAxis == PaletteCodec.SampleAxis.COLUMN) {
            displayCanvasHeight
        } else {
            displayCanvasWidth
        }.coerceAtLeast(1)
        val span = desiredSpan.coerceIn(1, 18)
        val prevEnd = columnStartCell - 1
        if (prevEnd < 1) {
            // 已到开头 → 跳到末尾窗口
            updateColumnRange(lineLength - span + 1, lineLength, keepSpan = true)
        } else {
            updateColumnRange(prevEnd - span + 1, prevEnd, keepSpan = true)
        }
    }

    /** 用户设定的窗口跨度（1~18）。跳转时用它，避免被夹紧后跨度缩水。 */
    private var desiredSpan: Int = 18

    // ==================== [第3项] 编码方向：按列 / 按行 ====================

    /** 取样方向：按列（旧版）或按行。 */
    var sampleAxis by mutableStateOf(
        run {
            val raw = prefs.getString("sample_axis", PaletteCodec.SampleAxis.COLUMN.name)
            try {
                PaletteCodec.SampleAxis.valueOf(raw ?: PaletteCodec.SampleAxis.COLUMN.name)
            } catch (t: Throwable) {
                PaletteCodec.SampleAxis.COLUMN
            }
        }
    )
        private set

    fun updateSampleAxis(axis: PaletteCodec.SampleAxis) {
        if (sampleAxis == axis) return
        sampleAxis = axis
        prefs.edit().putString("sample_axis", axis.name).apply()
        // 切换方向后，区间上限按新方向的线长度重新夹紧
        val lineLength = if (axis == PaletteCodec.SampleAxis.COLUMN) displayCanvasHeight else displayCanvasWidth
        val len = lineLength.coerceAtLeast(1)
        val s = columnStartCell.coerceIn(1, len)
        val e = columnEndCell.coerceIn(s, len)
        updateColumnRange(s, e)
    }

    /** 当前方向下的「条数」：按列 = 画布宽，按行 = 画布高。 */
    val codeLineCount: Int
        get() = if (sampleAxis == PaletteCodec.SampleAxis.COLUMN) displayCanvasWidth else displayCanvasHeight

    // ==================== 色板颜色数上限（第 6 项） ====================

    /** 色板最多保留多少种颜色。0 = 不限制（默认）。 */
    var paletteMaxColors by mutableStateOf(0)
        private set

    fun updatePaletteMaxColors(n: Int) {
        paletteMaxColors = n.coerceIn(0, 99999)
        prefs.edit().putInt("palette_max_colors", paletteMaxColors).apply()
        gridDirty = true
        pixelGrid = null
        // [严重 bug 修复] 清掉预览像素缓存，强制按新上限重算；
        // 否则 cachedGridForCurrent 可能命中旧数据，色板看起来「没变化」。
        previewPixels = null
        previewParams = null
        previewColorCap = -1
        if (isPixelated && croppedBitmap != null) {
            refreshPreviewDebounced()
        }
    }

    /** 把色板上限恢复为「不限制」（0）。换图时调用。 */
    fun resetPaletteMaxColors() {
        if (paletteMaxColors == 0) return
        paletteMaxColors = 0
        prefs.edit().putInt("palette_max_colors", 0).apply()
        gridDirty = true
        pixelGrid = null
        previewPixels = null
        previewParams = null
        previewColorCap = -1
    }

    // ==================== 自动保存历史（设置项，默认关闭） ====================

    /** 是否在每次生成像素画后自动保存到历史。 */
    var autoSaveHistory by mutableStateOf(prefs.getBoolean("auto_save_history", false))

    fun updateAutoSaveHistory(enabled: Boolean) {
        autoSaveHistory = enabled
        prefs.edit().putBoolean("auto_save_history", enabled).apply()
    }

    /** 生成完成后，若开启了自动保存则写入历史（内容未变则跳过，避免重复堆积）。 */
    private fun autoSaveIfNeeded() {
        if (!autoSaveHistory) return
        val grid = pixelGrid ?: return
        if (grid.pixels.isEmpty()) return
        val px = grid.pixels.copyOf()
        val saved = lastAutoSavedPixels
        if (saved != null && px.contentEquals(saved)) return
        val file = persistHistory(px, grid.width, grid.height) ?: return
        lastAutoSavedPixels = px
        lastAutoSavedFile = file
        // [修 bug] 直接刷新列表。原来的 refreshHistoryQuiet 在「列表本来为空」
        // 时会提前 return，导致自动保存后历史页看不到新记录。
        runCatching { refreshHistory() }
    }

    /** 上一次自动保存的像素（用于去重）。 */
    private var lastAutoSavedPixels: IntArray? = null
    private var lastAutoSavedFile: java.io.File? = null

    /** 当前预览 Bitmap 对应的采样旋转。 */
    var previewRotation by mutableStateOf(0f)
        private set

    /** 像素化预览（展示框使用，可能被降采样）。 */
    var pixelPreview by mutableStateOf<Bitmap?>(null)
        private set

    // ---------- 预览结果缓存（进入编辑器 / 计算完整网格时直接复用，避免二次全量像素化） ----------

    /** 预览对应的像素数据（与 previewXxx 参数、来源图严格一致）。 */
    private var previewPixels: IntArray? = null
    private var previewCounts: HashMap<Int, Int>? = null
    private var previewPixelsW = 0
    private var previewPixelsH = 0
    private var previewPixelsSrc: Bitmap? = null
    /** 该份预览像素计算时所用的色板上限（用于判断缓存是否仍然有效）。 */
    private var previewColorCap: Int = -1
    private var previewParams: FloatArray? = null
    private var previewAlgo: PixelAlgorithm? = null
    private var previewCustomKernel: PixelAlgorithm? = null
    private var previewCustomSamples = 0
    /** 全质量预览计算时的画布尺寸（签名比较用；画布改尺寸后旧预览不能算同参数）。 */
    private var previewCanvasWidth = 0
    private var previewCanvasHeight = 0

    /** 完整分辨率像素网格（色板 / 编码 / 导出使用）。 */
    var pixelGrid by mutableStateOf<PixelGrid?>(null)
        private set

    /** 完整网格是否需要重算。 */
    var gridDirty by mutableStateOf(true)
        private set

    /** 正在计算完整网格。 */
    var computingGrid by mutableStateOf(false)
        private set

    private var previewJob: Job? = null

    /** 后台同色计数任务（完成后回填预览缓存/网格）。 */
    private var previewCountsJob: Job? = null
    private var gridJob: Job? = null

    private var srcPixelsCache: IntArray? = null
    private var srcPixelsCacheFor: Bitmap? = null

    // ---------- 图片加载 ----------

    fun loadImage(uri: Uri) {
        DebugLog.log("loadImage: start uri=$uri")
        isLoading = true
        // [需求] 每次重新选择图片，色板上限都回到「不限制」
        resetPaletteMaxColors()
        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                try {
                    BitmapLoader.loadBitmap(getApplication(), uri)
                } catch (t: Throwable) {
                    DebugLog.log("loadImage: decode exception: $t")
                    null
                }
            }
            DebugLog.log("loadImage: decoded=${bitmap?.width}x${bitmap?.height}")
            if (bitmap != null) {
                sourceBitmap?.recycle()
                sourceBitmap = bitmap
                // 换图：清理上一张图的所有派生状态，避免"换图后进画布编辑还是旧内容"
                previewJob?.cancel()
                gridJob?.cancel()
                croppedBitmap?.recycle()
                croppedBitmap = null
                srcPixelsCache = null
                srcPixelsCacheFor = null
                pixelPreview?.recycle()
                pixelPreview = null
                pixelGrid = null
                gridDirty = true
                isPixelated = false
                generatedCanvasWidth = 0
                generatedCanvasHeight = 0
                isLoading = false
                subScreen = SubScreen.Crop
            } else {
                isLoading = false
                Toast.makeText(
                    getApplication(),
                    getApplication<Application>().getString(R.string.toast_load_failed),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    /** 重新裁剪当前图片。 */
    fun recrop() {
        if (sourceBitmap == null && croppedBitmap != null) {
            // 空白画布绘制的情况：把当前画布内容作为源图来裁剪
            sourceBitmap = croppedBitmap?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        }
        if (sourceBitmap != null) {
            subScreen = SubScreen.Crop
        }
    }

    /** 应用裁剪结果（复刻旧版：裁剪后立即生成像素画）。 */
    fun applyCrop(bitmap: Bitmap) {
        croppedBitmap?.recycle()
        croppedBitmap = bitmap
        srcPixelsCache = null
        srcPixelsCacheFor = null
        isPixelated = false // 先关，避免 resetTransform 触发旧图刷新
        generatedCanvasWidth = 0
        generatedCanvasHeight = 0
        resetTransform()
        pixelPreview?.recycle()
        pixelPreview = null
        pixelGrid = null
        gridDirty = true
        subScreen = SubScreen.None
        tab = Tab.Home
        // 自动生成（复刻旧版 cropLauncher 回调 → generatePixelArt；可在设置中关闭）
        recordSizeHistory()
        if (autoGenerate) {
            generatedCanvasWidth = canvasWidth
            generatedCanvasHeight = canvasHeight
            isPixelated = true
            refreshPreviewDebounced()
            // [修「自动生成 + 自动保存历史」不生效] 这里走的是自动生成，不经过 generate()，
            // 而自动保存挂在 ensurePixelGrid() 的完成回调里；不主动算网格的话
            // pixelGrid 一直是 null，autoSaveIfNeeded() 直接 return，历史里什么都不会出现。
            if (autoSaveHistory) {
                ensurePixelGrid()
            }
        }
    }

    // ---------- 微调（复刻旧版：按钮步进 + 边界检查） ----------

    private fun requireImage(): Bitmap? = croppedBitmap

    /** 方向键：每次移动 0.1 比例（复刻旧版 MOVE_STEP_RATIO）。 */
    fun panStep(dx: Float, dy: Float) {
        val src = requireImage() ?: return
        // [修旋转后方向错] 屏幕方向需反旋转到源图坐标系（与 dragAdjustBy 一致）
        val rot = rotation * Math.PI.toFloat() / 180f
        val ddx: Float
        val ddy: Float
        if (rot == 0f) {
            ddx = dx; ddy = dy
        } else {
            val c = kotlin.math.cos(-rot)
            val s = kotlin.math.sin(-rot)
            ddx = dx * c - dy * s
            ddy = dx * s + dy * c
        }
        val nx = offsetX + ddx
        val ny = offsetY + ddy
        if (isOutOfBounds(nx, ny, src)) {
            Toast.makeText(
                getApplication(),
                getApplication<Application>().getString(R.string.toast_edge_reached),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        offsetX = nx
        offsetY = ny
        onImageParamsChanged(realtime = true)
    }

    /** 拖拽调整模式：开启后可在预览框内拖动调整图片区域并重新生成。 */
    var dragAdjustEnabled by mutableStateOf(false)

    /** 拖拽调整无空间提示的时间戳（2.5 秒内只提示一次）。 */
    private var lastDragHintAt = 0L

    /**
     * 拖拽调整：把预览框内的拖动像素量换算为采样偏移并重新生成像素画（内容跟随手指）。
     * @return 参数是否真的变了。无可移动空间/已到边界时返回 false，
     *         调用方不要因此跑 fast 预览——否则位置没动画面却降到 256 变糊。
     */
    fun dragAdjustBy(dxPx: Float, dyPx: Float, boxW: Float, boxH: Float): Boolean {
        val src = requireImage() ?: return false
        if (boxW <= 0f || boxH <= 0f) return false
        val srcW = src.width.toFloat()
        val srcH = src.height.toFloat()
        // [修旋转后拖拽范围错] 旋转 90°/270° 时，采样窗口的宽高比要取倒数，
        // 否则窗口方向反了、limit 也算错，导致拖不动或拖出界。
        val rotated = ((rotation % 180f) + 180f) % 180f != 0f
        val rawRatio = displayCanvasWidth.toFloat() / displayCanvasHeight.toFloat()
        val targetRatio = if (rotated) 1f / rawRatio else rawRatio
        val maxWinW: Float
        val maxWinH: Float
        if (srcW / srcH > targetRatio) {
            maxWinH = srcH
            maxWinW = srcH * targetRatio
        } else {
            maxWinW = srcW
            maxWinH = srcW / targetRatio
        }
        val winW = maxWinW / scale
        val winH = maxWinH / scale
        val limX = ((srcW - winW) / 2f / srcW).coerceAtLeast(0f)
        val limY = ((srcH - winH) / 2f / srcH).coerceAtLeast(0f)
        // 完全没有可移动空间（图片已完整覆盖采样窗口）：提示先放大
        if (limX <= 0f && limY <= 0f) {
            val now = System.currentTimeMillis()
            if (now - lastDragHintAt > 2500L) {
                lastDragHintAt = now
                Toast.makeText(
                    getApplication(),
                    getApplication<Application>().getString(R.string.drag_zoom_first_hint),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            return false
        }
        // 先把当前偏移约束到合法范围，再叠加拖动增量（内容跟随手指）
        offsetX = offsetX.coerceIn(-limX, limX)
        offsetY = offsetY.coerceIn(-limY, limY)
        // [修旋转后拖拽方向反] 屏幕拖拽量是「屏幕坐标」，offsetX/offsetY 是「源图坐标」。
        // 图片旋转 rot 度后，两者相差 -rot 的旋转，必须反旋转回来。
        val rotRad = rotation * Math.PI.toFloat() / 180f
        val ddx: Float
        val ddy: Float
        if (rotRad == 0f) {
            ddx = dxPx; ddy = dyPx
        } else {
            val c = kotlin.math.cos(-rotRad)
            val s = kotlin.math.sin(-rotRad)
            ddx = dxPx * c - dyPx * s
            ddy = dxPx * s + dyPx * c
        }
        val dOffX = -(ddx / boxW) * (winW / srcW)
        val dOffY = -(ddy / boxH) * (winH / srcH)
        var nx = (offsetX + dOffX).coerceIn(-limX, limX)
        val ny = (offsetY + dOffY).coerceIn(-limY, limY)
        if (nx == offsetX && ny == offsetY) return false
        offsetX = nx
        offsetY = ny
        // onImageParamsChanged(realtime) 内部已防抖排好停手后的全质量升级
        onImageParamsChanged(realtime = true)
        dragInProgress = true
        return true
    }

    /** 手势是否正在拖动中（拖动期间跳过全质量重算）。 */
    @Volatile
    private var dragInProgress = false

    /**
     * [性能] 拖动预览模式：true 时绘制层用「已有预览位图 + 几何偏移」直接出画面，
     * 完全不做像素化重采样。
     *
     * 之前即使压到 256px + 4 采样，自定义 8×8 单帧仍要十几毫秒，
     * 手势每帧都触发 → 依然掉帧卡顿。
     * 现在拖动期间「零计算」，跟手性由 GPU 的位图平移保证；松手后再精确重算。
     */
    var dragPreviewMode by mutableStateOf(false)
        private set

    fun updateDragPreviewMode(on: Boolean) {
        dragPreviewMode = on
    }

    /**
     * 拖动开始时的预览基准参数（绘制层据此计算位移差）。
     */
    var dragBaseOffsetX by mutableFloatStateOf(0f)
        private set
    var dragBaseOffsetY by mutableFloatStateOf(0f)
        private set
    var dragBaseScale by mutableFloatStateOf(1f)
        private set

    /** 拖动预览兜底计时器：手指抬起后没有回调，用「无新事件 260ms」自动退出。 */
    private var dragExitJob: Job? = null

    /** 开始拖动预览：记录当前基准。 */
    fun beginDragPreview() {
        if (!dragPreviewMode) {
            dragBaseOffsetX = previewOffsetX
            dragBaseOffsetY = previewOffsetY
            dragBaseScale = previewScale
            dragPreviewMode = true
        }
        dragInProgress = true
        // 重置兜底计时：每次手势事件都会刷新，停手 260ms 后自动退出并精确重算
        dragExitJob?.cancel()
        dragExitJob = viewModelScope.launch {
            delay(260)
            dragPreviewMode = false
            dragInProgress = false
            computePreview()
        }
    }

    /** 结束拖动预览：回到精确重算。 */
    fun endDragPreview() {
        dragExitJob?.cancel()
        dragPreviewMode = false
        dragInProgress = false
        scheduleQualityUpgrade()
    }

    /** 拖拽调整：双指捏合缩放采样区域，并重新生成像素画。@return 参数是否变了。 */
    fun dragAdjustZoom(factor: Float): Boolean {
        val src = requireImage() ?: return false
        val ns = (scale * factor).coerceIn(MIN_SAMPLE_SCALE, MAX_SAMPLE_SCALE)
        if (ns == scale) return false
        scale = ns
        // 缩放后把偏移重新约束到合法范围
        val srcW = src.width.toFloat()
        val srcH = src.height.toFloat()
        val rotatedZ = ((rotation % 180f) + 180f) % 180f != 0f
        val rawRatioZ = displayCanvasWidth.toFloat() / displayCanvasHeight.toFloat()
        val targetRatio = if (rotatedZ) 1f / rawRatioZ else rawRatioZ
        val maxWinW: Float
        val maxWinH: Float
        if (srcW / srcH > targetRatio) {
            maxWinH = srcH
            maxWinW = srcH * targetRatio
        } else {
            maxWinW = srcW
            maxWinH = srcW / targetRatio
        }
        val winW = maxWinW / scale
        val winH = maxWinH / scale
        val limX = ((srcW - winW) / 2f / srcW).coerceAtLeast(0f)
        val limY = ((srcH - winH) / 2f / srcH).coerceAtLeast(0f)
        offsetX = offsetX.coerceIn(-limX, limX)
        offsetY = offsetY.coerceIn(-limY, limY)
        onImageParamsChanged()
        return true
    }

    /** 放大（复刻旧版 ZOOM_STEP = +0.3）。 */
    fun zoomInStep() {
        requireImage() ?: return
        scale = (scale + ZOOM_STEP).coerceAtMost(MAX_SAMPLE_SCALE)
        onImageParamsChanged(realtime = true)
    }

    /** 缩小（复刻旧版：最小 0.1，低于时提示「已缩至最小」）。 */
    fun zoomOutStep() {
        requireImage() ?: return
        // [修「还能缩小却说已最小」] 原来用 `scale - ZOOM_STEP < MIN` 判断，
        // 但浮点步进会累积误差（例如剩 1.0000001 时判定为已到最小，
        // 实际还能缩小一点点）。改成：只要当前已接近下限就提示，
        // 否则直接减，并允许减到下限以下时停在下限。
        val next = scale - ZOOM_STEP
        if (scale <= MIN_SAMPLE_SCALE + 1e-4f) {
            Toast.makeText(
                getApplication(),
                getApplication<Application>().getString(R.string.toast_min_scale),
                Toast.LENGTH_SHORT,
            ).show()
            // 顺手把浮点误差纠正回精确下限，避免后续判断继续卡住
            if (scale != MIN_SAMPLE_SCALE) {
                scale = MIN_SAMPLE_SCALE
                onImageParamsChanged(realtime = true)
            }
            return
        }
        scale = next.coerceAtLeast(MIN_SAMPLE_SCALE)
        onImageParamsChanged(realtime = true)
    }

    /** 旋转（复刻旧版 ROTATE_STEP = 90°）。仅在画布为正方形时可用（非正方形旋转会变形）。 */
    fun rotateStep(deg: Float): Boolean {
        requireImage() ?: return false
        // [第10项] 开放非正方形画布旋转。
        // 原来的限制（canvasWidth != canvasHeight 就 return false）是基于旧版实现的担忧，
        // 但 Pixelator.pixelate 的逆变换本身支持任意角度（cosT/sinT 全量参与），
        // 旋转 90°/270° 时只有「采样窗口宽高比要取倒数」这一个前提，
        // 而 isOutOfBounds / dragAdjustBy / dragAdjustZoom 里都已经做了 rotated 判断。
        // 所以这里放开即可，不再限制正方形。
        rotation = ((rotation + deg) % 360f + 360f) % 360f
        // 旋转后有效画布宽高互换，编码线长随之变化，起止格夹回合法范围
        val lineLength = (if (sampleAxis == PaletteCodec.SampleAxis.COLUMN) {
            displayCanvasHeight
        } else {
            displayCanvasWidth
        }).coerceAtLeast(1)
        if (columnStartCell > lineLength || columnEndCell > lineLength) {
            val s = columnStartCell.coerceIn(1, lineLength)
            val e = columnEndCell.coerceIn(s, lineLength)
            updateColumnRange(s, e)
        }
        // [修旋转要按别的键才生效]
        // 旧代码：先把 previewRotation 同步到新角度 → dispRot 变 0 → 画面立刻“无变化”，
        // 然后 onImageParamsChanged() 走 140ms 防抖，期间任何其他操作都会把它 cancel 掉。
        // 现在：走 fast 实时通道，computePreviewFastSync 内部会把 previewRotation 同步，
        // 并立即 bump 帧号重绘。
        onImageParamsChanged(realtime = true)
        return true
    }

    /** 重置（复刻旧版 resetSample：无图时提示）。 */
    fun resetSample() {
        requireImage() ?: return
        resetTransform()
    }

    /** 采样窗口是否越界（复刻旧版 isOutOfBounds）。 */
    private fun isOutOfBounds(offsetX: Float, offsetY: Float, src: Bitmap): Boolean {
        val srcW = src.width.toFloat()
        val srcH = src.height.toFloat()
        // 采样窗口在源图坐标系里的宽高比：旋转 90°/270° 时与展示尺寸互为倒数
        // （displayCanvas 已随旋转互换，窗口比例要再取倒数回到基准比例）。
        val displayRatio = displayCanvasWidth.toFloat() / displayCanvasHeight.toFloat()
        val targetRatio = if (GeneratedCanvas.isQuarterTurn(rotation)) {
            1f / displayRatio
        } else {
            displayRatio
        }
        val maxWinW: Float
        val maxWinH: Float
        if (srcW / srcH > targetRatio) {
            maxWinH = srcH
            maxWinW = srcH * targetRatio
        } else {
            maxWinW = srcW
            maxWinH = srcW / targetRatio
        }
        val winW = maxWinW / scale
        val winH = maxWinH / scale
        val centerX = srcW / 2f + offsetX * srcW
        val centerY = srcH / 2f + offsetY * srcH
        val left = centerX - winW / 2f
        val top = centerY - winH / 2f
        val right = left + winW
        val bottom = top + winH
        return left < 0f || top < 0f || right > srcW || bottom > srcH
    }

    fun resetTransform() {
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        rotation = 0f
        onImageParamsChanged()
    }

    /** 手势拖动中：只更新参数（不触发重采样，显示层做零成本变换预览）。 */
    fun panByPreview(dx: Float, dy: Float) {
        offsetX = (offsetX + dx).coerceIn(-2f, 2f)
        offsetY = (offsetY + dy).coerceIn(-2f, 2f)
    }

    /** 手势缩放中：只更新参数（不触发重采样）。 */
    fun zoomByPreview(factor: Float) {
        scale = (scale * factor).coerceIn(MIN_SAMPLE_SCALE, MAX_SAMPLE_SCALE)
    }

    /** 手势结束：提交参数并重新采样预览（参数未变则跳过）。 */
    fun commitTransform() {
        if (scale == previewScale && offsetX == previewOffsetX &&
            offsetY == previewOffsetY && rotation == previewRotation
        ) {
            return
        }
        previewJob?.cancel()
        if (isPixelated && croppedBitmap != null) {
            previewJob = viewModelScope.launch { computePreview() }
        }
        gridDirty = true
        pixelGrid = null
    }

    fun selectAlgorithm(algo: PixelAlgorithm) {
        if (algorithm == algo) return
        algorithm = algo
        onImageParamsChanged()
    }

    /** 选择/调整「自定义算法」：设置采样内核与采样密度并立即生效。 */
    fun selectCustomAlgorithm(kernel: PixelAlgorithm, samples: Int) {
        customKernel = if (kernel == PixelAlgorithm.Custom) PixelAlgorithm.Bilinear else kernel
        customSamples = samples.coerceIn(1, 8)
        algorithm = PixelAlgorithm.Custom
        onImageParamsChanged()
    }

    private fun onImageParamsChanged(realtime: Boolean = false) {
        // [修旋转后色板/编码/画布不变] 变换参数（缩放/平移/旋转/算法）
        // 一变，完整网格就过期了，必须标脏。旧版这里只刷新预览就 return，
        // gridDirty 一直是 false，ensurePixelGrid 直接返回旧网格，
        // 于是旋转（及平移/缩放/换算法）后色板、编码、编辑器全是旧内容。
        if (isPixelated) {
            gridDirty = true
            pixelGrid = null
        }
        if (isPixelated && croppedBitmap != null) {
            if (realtime) {
                // 统一走 fast 同步通道（低分辨率实算），画面内容始终正确
                if (computePreviewFastSync()) bumpPreviewFrame()
                scheduleQualityUpgrade()
                return
            }
            refreshPreviewDebounced()
        } else if (croppedBitmap != null) {
            // [修选图后控制键无效] 未像素化时（刚选完图还没点「生成」），
            // 画面靠 ImageDisplayBox 的 croppedAndroid 分支 + viewModel 的
            // scale/offset/rotation 重组绘制。这些值变了 Compose 会重组，
            // 但为了确保立即刷新，这里也 bump 一次帧号。
            bumpPreviewFrame()
            return
        }
        gridDirty = true
        pixelGrid = null
    }

    /**
     * 快速预览后的画质升级：参数停顿 350ms 后算 1024 全质量。
     *
     * [修「拖拽后变糊」] 旧逻辑拖动中直接 return 且手势没有结束回调，
     * 画面会永久停在 256 fast 图上。现在改成防抖：拖动中每个事件都会
     * 取消并重排计时器，所以连续拖动时不会真的跑全质量（不抢 CPU），
     * 一停手 350ms 就自动升级回全质量。computePreview 内部还会丢弃
     * fast 缓存；参数没变时它只清 fast 图、回退已有全质量图，不重算。
     */
    private fun scheduleQualityUpgrade() {
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            delay(350)
            dragInProgress = false
            computePreview()
        }
    }

    // ---------- 生成 ----------

    /** 点击「生成像素画」：首次生成时回到初始视角；已生成过则保留用户调整，只重新采样。 */
    fun generate() {
        if (croppedBitmap == null) return
        // 已生成像素画且比例与当前裁剪不一致（用户改了比例但没重新框选）→ 提示重新框选
        if (isPixelated && croppedBitmap != null) {
            val cropRatio = croppedBitmap!!.width.toDouble() / croppedBitmap!!.height
            val canvasRatio = canvasWidth.toDouble() / canvasHeight
            if (kotlin.math.abs(cropRatio - canvasRatio) > 0.0001) {
                pendingReCropHint = true
                return
            }
        }
        recordSizeHistory()
        // 本地统计 +1（仅存本机）
        localGenCount += 1
        prefs.edit().putInt("stats_gen_count", localGenCount).apply()
        // 仅在「尚未生成」时重置变换（复刻旧版首次生成行为）；
        // 已生成过则保留用户当前的缩放/平移/旋转，避免再次点击时画面被重置。
        if (!isPixelated) {
            scale = 1f
            offsetX = 0f
            offsetY = 0f
            rotation = 0f
        }
        generatedCanvasWidth = canvasWidth
        generatedCanvasHeight = canvasHeight
        isPixelated = true
        refreshPreviewDebounced()
        gridDirty = true
        pixelGrid = null
        // [修「自动保存历史不生效」] 之前 generate() 只把 gridDirty 置脏，
        // 真正的网格要等到用户切到「色板」或「编码」页才会算出来；
        // 如果不开这两个页面，pixelGrid 一直是 null，自动保存就直接返回了。
        // 这里主动算一次网格（算完内部会调用 autoSaveIfNeeded）。
        if (autoSaveHistory) {
            ensurePixelGrid()
        }
    }

    /** 一次性提示标志：生成时因比例不符需要重新框选。 */
    var pendingReCropHint by mutableStateOf(false)
        private set

    fun consumeReCropHint() {
        pendingReCropHint = false
    }

    private fun refreshPreviewDebounced() {
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            delay(140)
            computePreview()
        }
    }

    private suspend fun computePreview() {
        val src = croppedBitmap ?: return
        // 已是当前状态（来源/尺寸/参数/算法全部一致）→ 无需重算
        if (previewMatchesCurrent()) {
            // [v14] 但如果此刻正在显示 fast 快速预览（256px），
            // 参数刚好又回到上次全质量预览的值，就会一直停在低画质上。
            // 这里把 fast 缓存丢掉，回退到已有的 1024 全质量图。
            if (reusableFastPreview != null) {
                invalidateFastPreview()
                bumpPreviewFrame()
            }
            return
        }
        val srcPixels = getSourcePixels(src) ?: return
        // 快照本次采样参数（保证「预览参数」与预览 Bitmap 内容严格一致）
        val s = scale
        val ox = offsetX
        val oy = offsetY
        val rot = rotation
        val algo = algorithm
        val (pw, ph) = Pixelator.previewSize(displayCanvasWidth, displayCanvasHeight, PREVIEW_MAX_EDGE)
        // [严重 bug 修复] 色板上限必须在预览阶段就应用。
        // 原来 computePreview 完全不看 paletteMaxColors，而 ensurePixelGrid 的
        // 「快速路径」又直接把这个未处理的 previewPixels 当成网格，
        // 导致色板上限对色板 / 编码 / 保存基本不生效。
        val capSnapshot = paletteMaxColors
        val px = withContext(Dispatchers.Default) {
            val raw = Pixelator.pixelate(
                src = srcPixels,
                srcW = src.width,
                srcH = src.height,
                outW = pw,
                outH = ph,
                scale = s,
                offsetX = ox,
                offsetY = oy,
                rotationDeg = rot,
                algorithm = algo,
                customKernel = customKernel,
                customSamples = customSamples,
            )
            if (capSnapshot >= 1) {
                val mapping = ColorQuantizer.buildMapping(raw, capSnapshot)
                if (mapping.isNotEmpty()) ColorQuantizer.applyMapping(raw, mapping)
            }
            raw
        }
        pixelPreview?.recycle()
        pixelPreview = BitmapLoader.toBitmap(px, pw, ph)
        // 缓存像素（与预览参数严格一致）；同色计数转后台统计，不阻塞显示
        previewPixels = px
        previewCounts = null
        previewPixelsW = pw
        previewPixelsH = ph
        previewPixelsSrc = src
        previewParams = floatArrayOf(s, ox, oy, rot)
        previewAlgo = algo
        previewCustomKernel = customKernel
        previewCustomSamples = customSamples
        previewColorCap = capSnapshot
        previewCanvasWidth = displayCanvasWidth
        previewCanvasHeight = displayCanvasHeight
        scheduleCounts(px)
        // 记录预览参数：显示层据此计算「当前参数 vs 预览参数」的实时变换差
        previewScale = s
        previewOffsetX = ox
        previewOffsetY = oy
        previewRotation = rot
        // [v14 根因修复] 全质量预览（1024）已重新生成，必须丢弃 fast 缓存（256），
        // 否则绘制时 fast 优先级更高，画面上会一直停留在旧的快速预览上，
        // 表现为「点了生成还是老画面」。
        invalidateFastPreview()
        bumpPreviewFrame()
    }

    /** 丢弃快速预览缓存（下一次绘制回退到全质量 previewAndroid）。 */
    private fun invalidateFastPreview() {
        val bmp = reusableFastPreview
        reusableFastPreview = null
        fastPreviewSignature = null
        // 不能立即 recycle：Canvas 可能正持有它绘制，延迟回收避免黑屏/崩溃
        if (bmp != null && !bmp.isRecycled) {
            mainHandler.post { if (!bmp.isRecycled) bmp.recycle() }
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * 自定义算法实时预览：用小尺寸渲染当前图片（供算法设置弹窗使用）。
     * 建议在后台线程调用；无图片时返回 null。
     */
    fun renderCustomPreview(kernel: PixelAlgorithm, samples: Int, maxEdge: Int = 96): Bitmap? {
        val src = croppedBitmap ?: return null
        val srcPixels = getSourcePixels(src) ?: return null
        val maxDim = maxOf(displayCanvasWidth, displayCanvasHeight)
        val s = (maxEdge.toFloat() / maxDim).coerceAtMost(1f)
        val outW = maxOf(1, (displayCanvasWidth * s).toInt())
        val outH = maxOf(1, (displayCanvasHeight * s).toInt())
        val px = Pixelator.pixelate(
            src = srcPixels,
            srcW = src.width,
            srcH = src.height,
            outW = outW,
            outH = outH,
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY,
            rotationDeg = rotation,
            algorithm = PixelAlgorithm.Custom,
            customKernel = kernel,
            customSamples = samples,
        )
        return BitmapLoader.toBitmap(px, outW, outH)
    }

    private fun getSourcePixels(src: Bitmap): IntArray? {
        val cached = srcPixelsCache
        if (cached != null && srcPixelsCacheFor === src) return cached
        return try {
            val pixels = BitmapLoader.extractPixels(src)
            srcPixelsCache = pixels
            srcPixelsCacheFor = src
            pixels
        } catch (t: Throwable) {
            null
        }
    }

    // ---------- 完整像素网格 ----------

    /** 确保完整分辨率的像素网格已计算（供色板 / 编码 / 导出使用）。 */
    fun ensurePixelGrid(onReady: (() -> Unit)? = null) {
        if (!gridDirty && pixelGrid != null) {
            onReady?.invoke()
            return
        }
        val src = croppedBitmap
        if (src == null || !isPixelated) {
            onReady?.invoke()
            return
        }
        gridJob?.cancel()
        gridJob = viewModelScope.launch {
            computingGrid = true
            // 快速路径 1：与当前参数一致的预览缓存已就绪
            cachedGridForCurrent()?.let {
                pixelGrid = it
                gridDirty = false
                computingGrid = false
                onReady?.invoke()
                autoSaveIfNeeded()   // [修] 快速路径也要触发自动保存
                return@launch
            }
            // 快速路径 2：等待进行中的预览计算完成，直接复用其结果
            previewJob?.join()
            cachedGridForCurrent()?.let {
                pixelGrid = it
                gridDirty = false
                computingGrid = false
                onReady?.invoke()
                autoSaveIfNeeded()   // [修] 快速路径也要触发自动保存
                return@launch
            }
            // 主动刷新一次预览（同一套计算顺带填充缓存），再构建网格
            computePreview()
            cachedGridForCurrent()?.let {
                pixelGrid = it
                gridDirty = false
                computingGrid = false
                onReady?.invoke()
                autoSaveIfNeeded()   // [修] 快速路径也要触发自动保存
                return@launch
            }
            val srcPixels = getSourcePixels(src)
            if (srcPixels == null) {
                computingGrid = false
                return@launch
            }
            val w = displayCanvasWidth
            val h = displayCanvasHeight
            val pixels = withContext(Dispatchers.Default) {
                val raw = Pixelator.pixelate(
                    src = srcPixels,
                    srcW = src.width,
                    srcH = src.height,
                    outW = w,
                    outH = h,
                    scale = scale,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    rotationDeg = rotation,
                    algorithm = algorithm,
                    customKernel = customKernel,
                    customSamples = customSamples,
                )
                // [第 6 项] 色板颜色数上限：超出时合并相近颜色
                val cap = paletteMaxColors
                if (cap >= 1) {
                    val mapping = ColorQuantizer.buildMapping(raw, cap)
                    if (mapping.isNotEmpty()) ColorQuantizer.applyMapping(raw, mapping)
                }
                previewColorCap = cap
                raw
            }
            pixelGrid = PixelGrid(w, h, pixels, null)
            gridDirty = false
            computingGrid = false
            onReady?.invoke()
            scheduleCounts(pixels)
            // [功能] 开启了「自动保存历史」时，每次生成后静默写入历史
            autoSaveIfNeeded()
        }
    }

    /** 保存当前像素画到相册（自动确保完整网格已计算）。 */
    fun savePixelArtToAlbum() {
        val ctx = getApplication<Application>()
        ensurePixelGrid {
            val grid = pixelGrid
            if (grid == null) {
                Toast.makeText(ctx, ctx.getString(R.string.save_need_generate), Toast.LENGTH_SHORT).show()
            } else {
                viewModelScope.launch {
                    val maxDim = maxOf(grid.width, grid.height)
                    // 整数倍放大到约 1024（最近邻）：相册里保持像素锐利，不被平滑发糊
                    val scale = (1024 / maxDim).coerceIn(1, 64)
                    val uri = withContext(Dispatchers.Default) {
                        PngExporter.exportPng(
                            context = ctx,
                            pixels = grid.pixels,
                            width = grid.width,
                            height = grid.height,
                            fileName = "PixelColorPicker_${grid.width}x${grid.height}_${System.currentTimeMillis()}.png",
                            scale = scale,
                            // 开着网格显示时，导出图片带网格线（用户要求）
                            withGrid = gridEnabled,
                        )
                    }
                    Toast.makeText(
                        ctx,
                        ctx.getString(if (uri != null) R.string.saved_to_album else R.string.save_failed),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    // ---------- 空白画布编辑器 ----------

    var editorArt by mutableStateOf(PixelArt.empty(16, 16))
        private set

    var editorSelected by mutableStateOf(-1)
        private set

    /** 最近一次「已保存到历史」的画布快照（用于判断退出时是否需要提示保存）。 */
    private var lastSavedArt: IntArray? = null

    /** 最近一次保存写入的历史文件（被删除后标记自动失效）。 */
    private var lastSavedFile: java.io.File? = null

    /** 本次进入编辑器后是否已建立 baseline（用于区分"还没载入完"与"已载入且无修改"）。 */
    private var editorLoaded = false

    /** 是否有可保存的内容（画布里有非透明像素）。 */
    private fun editorHasContent(): Boolean {
        val px = editorArt.snapshot()
        for (p in px) if ((p ushr 24) and 0xFF > 0) return true
        return false
    }

    /**
     * 退出编辑器时是否需要询问保存。
     *
     * 规则：**只有相对上次保存/载入有修改时才询问**；没有修改（或尚未载入）则静默退出，
     * 避免重复弹窗与重复保存同一幅画。
     */
    fun editorNeedsSavePrompt(): Boolean {
        val loaded = editorLoaded
        val saved = lastSavedArt
        val fileOk = lastSavedFile?.exists() == true
        val changed = if (!loaded) {
            false
        } else if (saved == null || !fileOk) {
            // 从未保存过，或保存的历史文件已被删除：有内容就提示
            editorHasContent()
        } else {
            !editorArt.snapshot().contentEquals(saved)
        }
        com.pixelcolorpicker.util.DebugLog.log(
            "exitPrompt: loaded=$loaded fileOk=$fileOk changed=$changed (art=${editorArt.width}x${editorArt.height})",
        )
        return changed
    }

    var editorColor by mutableStateOf(0xFFFFFFFF.toInt())
        private set

    var editorTool by mutableStateOf(EditorTool.Pencil)
        private set

    /**
     * 编辑器是否全屏。放在 ViewModel 而不是 EditorScreen 的 remember 里：
     * 全屏下打开取色器会切到 Picker 子页、EditorScreen 被销毁，
     * 本地状态会丢，回来就退回非全屏；放这里才能原样恢复全屏。
     */
    var editorFullscreen by mutableStateOf(false)
        private set

    fun updateEditorFullscreen(fullscreen: Boolean) {
        editorFullscreen = fullscreen
    }

    /**
     * 全屏画布视图状态（缩放/平移）：存 ViewModel 跨切页保留，
     * 打开取色器回来、进出全屏都不跳回整张画布中心。
     * 按画布 instanceId 自动重置（见 PixelCanvasViewState.resetFor）。
     */
    val editorFullscreenViewState = PixelCanvasViewState()

    /** 打开画布编辑：已有像素画则编辑它，否则新建空白画布。 */
    fun openEditor() {
        // 每次新进入编辑器都从非全屏开始（保持原样貌）
        editorFullscreen = false
        com.pixelcolorpicker.util.DebugLog.log(
            "openEditor: start gridDirty=$gridDirty pixelGrid=${pixelGrid != null} " +
                "isPixelated=$isPixelated cropped=${croppedBitmap != null} " +
                "canvas=${canvasWidth}x$canvasHeight",
        )
        subScreen = SubScreen.Editor
        editorSelected = -1
        editorLoaded = false
        // [修「极端比例生成后进编辑器空白」] 已有干净的生成网格时先同步
        // 载入，编辑器第一帧就显示生成内容；旧流程只靠异步计算，期间
        // 显示的是上一张画布，计算一旦返回 null 还会被同尺寸的透明
        // 空白画布覆盖（1×999 时看起来就是整块空白、内容没了）。
        val seeded = pixelGrid?.takeIf {
            !gridDirty && isPixelated &&
                it.width == displayCanvasWidth && it.height == displayCanvasHeight
        }
        if (seeded != null) {
            editorArt = PixelArt.from(seeded.width, seeded.height, seeded.pixels)
        }
        viewModelScope.launch {
            // [修闪退] 999×999 时一份 IntArray 就是 4MB，PixelArt 还要再存一份，
            // 加上撤销栈与网格缓存，很容易在低内存时直接 OOM 闪退。
            // 这里把整段构建包在 try/catch 里，失败时退回空白画布而不是崩溃。
            val grid = try {
                computePixelGridNow()
            } catch (t: Throwable) {
                com.pixelcolorpicker.util.DebugLog.log("openEditor: compute failed: $t")
                null
            }
            com.pixelcolorpicker.util.DebugLog.log(
                "openEditor: computed grid=${grid != null} subScreen=$subScreen",
            )
            if (subScreen != SubScreen.Editor) return@launch // 用户已退出
            // 同步种子与异步结果一致时保留种子实例，避免换实例导致
            // 画布视图（缩放/滚动）被重置、画面闪一下。
            if (seeded != null && grid != null &&
                grid.width == seeded.width && grid.height == seeded.height &&
                grid.pixels.contentEquals(seeded.pixels)
            ) {
                editorLoaded = true
                editorSelected = -1
                return@launch
            }
            editorArt = try {
                when {
                    grid != null -> {
                        // 直接把网格像素交给 PixelArt，避免再多一份副本
                        PixelArt.from(grid.width, grid.height, grid.pixels)
                    }
                    // 已生成但网格算不出来：保留已载入的种子内容，
                    // 绝不用透明空白覆盖生成结果；没种子才退回空白并提示。
                    seeded != null -> editorArt
                    else -> {
                        if (isPixelated) {
                            Toast.makeText(
                                getApplication(),
                                getApplication<Application>()
                                    .getString(R.string.editor_load_failed),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        PixelArt.empty(displayCanvasWidth, displayCanvasHeight)
                    }
                }
            } catch (t: Throwable) {
                com.pixelcolorpicker.util.DebugLog.log("openEditor: PixelArt failed: $t")
                Toast.makeText(
                    getApplication(),
                    getApplication<Application>().getString(R.string.editor_load_failed),
                    Toast.LENGTH_SHORT,
                ).show()
                subScreen = SubScreen.None
                return@launch
            }
            editorLoaded = true
            editorSelected = -1
            com.pixelcolorpicker.util.DebugLog.log(
                "openEditor: loaded ${editorArt.width}x${editorArt.height} loaded=true",
            )
        }
    }

    /**
     * 预览缓存是否已与当前状态一致（来源图 / 输出尺寸 / 采样参数 / 算法）。
     * 一致时无需重新像素化。
     */
    private fun previewMatchesCurrent(): Boolean {
        val src = croppedBitmap ?: return false
        if (previewPixels == null) return false
        if (previewPixelsSrc !== src) return false
        if (previewAlgo != algorithm) return false
        if (previewCustomKernel != customKernel || previewCustomSamples != customSamples) return false
        val p = previewParams ?: return false
        if (p[0] != scale || p[1] != offsetX || p[2] != offsetY || p[3] != rotation) return false
        // [严重 bug 修复] 色板上限变了，旧预览不能算「匹配」
        if (previewColorCap != paletteMaxColors) return false
        val (pw, ph) = Pixelator.previewSize(displayCanvasWidth, displayCanvasHeight, PREVIEW_MAX_EDGE)
        if (previewPixelsW != pw || previewPixelsH != ph) return false
        return true
    }

    /**
     * 后台统计同色计数并回填（不阻塞主流程）。
     * 完成后写入预览缓存；若当前网格用的正是这份像素，则同步回填网格（色板 ×N 自动刷新）。
     */
    private fun scheduleCounts(pixels: IntArray) {
        previewCountsJob?.cancel()
        previewCountsJob = viewModelScope.launch {
            val counts = withContext(Dispatchers.Default) { PixelGrid.computeCounts(pixels) }
            if (previewPixels === pixels) previewCounts = counts
            pixelGrid?.let { g -> if (g.pixels === pixels) g.updateCounts(counts) }
        }
    }

    /**
     * 若缓存的预览像素与当前参数完全一致，则直接构建完整网格（跳过全量像素化）。
     * 参数包括：来源图、画布尺寸、采样缩放/平移/旋转、算法。
     */
    private fun cachedGridForCurrent(): PixelGrid? {
        val px = previewPixels ?: return null
        val src = croppedBitmap ?: return null
        if (previewPixelsSrc !== src) return null
        val w = displayCanvasWidth
        val h = displayCanvasHeight
        if (previewPixelsW != w || previewPixelsH != h) return null
        val p = previewParams ?: return null
        if (p[0] != scale || p[1] != offsetX || p[2] != offsetY || p[3] != rotation) return null
        if (previewAlgo != algorithm) return null
        if (previewCustomKernel != customKernel || previewCustomSamples != customSamples) return null
        // [严重 bug 修复] 色板上限变了必须重算，否则会继续用旧配色
        if (previewColorCap != paletteMaxColors) return null
        return PixelGrid(w, h, px, previewCounts)
    }

    /**
     * 同步计算完整像素网格（阻塞直到完成）。
     * 与 ensurePixelGrid 的区别：不使用可被取消的后台任务，避免 gridDirty 永久为 true。
     * 无像素画时返回 null。
     */
    private suspend fun computePixelGridNow(): PixelGrid? {
        // 已就绪且干净：直接复用
        if (!gridDirty && pixelGrid != null) return pixelGrid
        val src = croppedBitmap ?: return null
        if (!isPixelated) return null
        // 快速路径 1：与当前参数一致的预览缓存已就绪
        cachedGridForCurrent()?.let {
            pixelGrid = it
            gridDirty = false
            return it
        }
        // 快速路径 2：等待进行中的预览计算完成，直接复用其结果（避免重复全量像素化）
        previewJob?.join()
        cachedGridForCurrent()?.let {
            pixelGrid = it
            gridDirty = false
            return it
        }
        // 主动刷新一次预览（同一套计算顺带填充缓存），再构建网格
        computePreview()
        cachedGridForCurrent()?.let {
            pixelGrid = it
            gridDirty = false
            return it
        }
        // 兜底：预览计算未产出（图源异常等）时独立计算
        val srcPixels = getSourcePixels(src) ?: return null
        val w = displayCanvasWidth
        val h = displayCanvasHeight
        val s = scale
        val ox = offsetX
        val oy = offsetY
        val rot = rotation
        val algo = algorithm
        val capSnapshot = paletteMaxColors
        val px = withContext(Dispatchers.Default) {
            val raw = Pixelator.pixelate(
                src = srcPixels,
                srcW = src.width,
                srcH = src.height,
                outW = w,
                outH = h,
                scale = s,
                offsetX = ox,
                offsetY = oy,
                rotationDeg = rot,
                algorithm = algo,
                customKernel = customKernel,
                customSamples = customSamples,
            )
            // 与 ensurePixelGrid 一致应用色板上限，避免编辑器内容与色板不一致
            if (capSnapshot >= 1) {
                val mapping = ColorQuantizer.buildMapping(raw, capSnapshot)
                if (mapping.isNotEmpty()) ColorQuantizer.applyMapping(raw, mapping)
            }
            raw
        }
        val grid = PixelGrid(w, h, px, null)
        pixelGrid = grid
        gridDirty = false
        scheduleCounts(px)
        return grid
    }

    /** 保存编辑器画布：写入首页展示 + 记录保存历史（不退出编辑器）。 */
    fun saveEditorArt() {
        applyEditorArtToHome()
        // 仅当「内容有变化」或「历史文件已被删除」时才写入历史，避免重复保存
        val art = editorArt
        val px = art.snapshot()
        val saved = lastSavedArt
        val stillSaved = saved != null && lastSavedFile?.exists() == true && px.contentEquals(saved)
        if (!stillSaved) {
            lastSavedFile = persistHistory(px, art.width, art.height)
            lastSavedArt = px
        }
    }

    /**
     * 把编辑器画布应用到首页展示（不写保存历史、不退出编辑器）。
     * 用于编辑器里的「添加图片到首页」。
     */
    fun addEditorArtToHome() {
        applyEditorArtToHome()
    }

    /**
     * [第1项] 清空图片：把展示框恢复成空白画布。
     *
     * 会释放当前源图 / 裁剪图 / 预览，清掉像素网格与生成状态，
     * 但保留画布尺寸、编码设置等偏好，回到「刚开 App 还没选图」的状态。
     */
    fun clearImage() {
        // 先取消后台任务，避免异步结果把刚清掉的状态又写回来
        previewJob?.cancel()
        gridJob?.cancel()
        previewJob = null
        gridJob = null
        qualityUpgradeJobCleanup()

        sourceBitmap?.recycle()
        sourceBitmap = null
        croppedBitmap?.recycle()
        croppedBitmap = null
        pixelPreview?.recycle()
        pixelPreview = null
        reusableFastPreviewLet { it.recycle() }

        srcPixelsCache = null
        srcPixelsCacheFor = null
        previewPixels = null
        previewPixelsSrc = null
        previewParams = null
        previewCounts = null
        pixelGrid = null
        gridDirty = true
        isPixelated = false
        generatedCanvasWidth = 0
        generatedCanvasHeight = 0
        computingGrid = false

        // 采样参数归零
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        rotation = 0f
        previewScale = 1f
        previewOffsetX = 0f
        previewOffsetY = 0f
        previewRotation = 0f
        dragAdjustEnabled = false
        bumpPreviewFrame()
    }

    /** 内部小工具：安全清空 fast 预览缓存。 */
    private fun reusableFastPreviewLet(block: (Bitmap) -> Unit) {
        val bmp = reusableFastPreview ?: return
        reusableFastPreview = null
        if (!bmp.isRecycled) {
            runCatching { block(bmp) }
        }
    }

    /** 取消画质升级任务（若有独立 Job 时清理；当前复用 previewJob，这里做兜底）。 */
    private fun qualityUpgradeJobCleanup() {
        // scheduleQualityUpgrade 复用 previewJob，上面已 cancel，这里无需额外处理
    }

    /**
     * [第4项] 从历史记录导入到首页：把像素画当作「当前生成结果」灌进主流程，
     * 使首页展示框、色板、编码、保存等所有功能都能直接使用。
     *
     * [二次确认] 调用前应先经用户确认；确认后调用本方法。
     */
    fun importHistoryToHome(entry: HistoryEntry) {
        viewModelScope.launch {
            val px = withContext(Dispatchers.IO) {
                try {
                    val bmp = android.graphics.BitmapFactory.decodeFile(entry.file.absolutePath)
                    val arr = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(arr, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    bmp.recycle()
                    arr
                } catch (t: Throwable) {
                    null
                }
            } ?: return@launch

            // 取消进行中的任务，避免旧结果覆盖
            previewJob?.cancel()
            gridJob?.cancel()

            // 画布尺寸与历史记录对齐
            canvasWidth = entry.width
            canvasHeight = entry.height
            prefs.edit().putInt("canvas_width", canvasWidth).apply()
            prefs.edit().putInt("canvas_height", canvasHeight).apply()

            // 用像素画本身当源图与预览（1:1，颜色零变化）
            val bmp = try {
                android.graphics.Bitmap.createBitmap(
                    entry.width, entry.height, android.graphics.Bitmap.Config.ARGB_8888,
                ).apply {
                    setPixels(px, 0, entry.width, 0, 0, entry.width, entry.height)
                }
            } catch (t: Throwable) {
                return@launch
            }

            sourceBitmap?.recycle()
            sourceBitmap = try {
                bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            } catch (t: Throwable) {
                null
            }
            croppedBitmap?.recycle()
            croppedBitmap = bmp
            srcPixelsCache = null
            srcPixelsCacheFor = null

            scale = 1f
            offsetX = 0f
            offsetY = 0f
            rotation = 0f
            generatedCanvasWidth = entry.width
            generatedCanvasHeight = entry.height
            isPixelated = true
            computingGrid = false

            pixelPreview?.recycle()
            pixelPreview = try {
                bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            } catch (t: Throwable) {
                null
            }
            previewScale = 1f
            previewOffsetX = 0f
            previewOffsetY = 0f
            previewRotation = 0f

            // 完整网格直接采用这些像素，色板 / 编码立即可用
            pixelGrid = PixelGrid(entry.width, entry.height, px, null)
            gridDirty = false
            previewPixels = px
            previewPixelsW = entry.width
            previewPixelsH = entry.height
            previewPixelsSrc = croppedBitmap
            previewParams = floatArrayOf(1f, 0f, 0f, 0f)
            previewCanvasWidth = canvasWidth
            previewCanvasHeight = canvasHeight
            invalidateFastPreview()
            previewAlgo = algorithm
            previewCounts = null
            scheduleCounts(px)
            bumpPreviewFrame()

            // 导入后回到首页
            subScreen = SubScreen.None
            tab = Tab.Home
        }
    }

    /**
     * [第3项] 保存当前像素画到历史记录。
     *
     * 与「保存到相册」不同：这里只写进 App 自己的历史目录，
     * 之后可以从「历史记录」把它导入回首页继续编辑。
     */
    fun saveCurrentToHistory() {
        val ctx = getApplication<Application>()
        ensurePixelGrid {
            val grid = pixelGrid
            if (grid == null) {
                Toast.makeText(ctx, ctx.getString(R.string.save_need_generate), Toast.LENGTH_SHORT).show()
            } else {
                val file = persistHistory(grid.pixels, grid.width, grid.height)
                if (file != null) {
                    refreshHistory()
                    Toast.makeText(ctx, ctx.getString(R.string.save_to_history_done), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(ctx, ctx.getString(R.string.save_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** 把编辑器画布同步到首页展示（内部共用）。 */
    private fun applyEditorArtToHome() {
        val art = editorArt
        val pixels = art.snapshot()
        val bmp = try {
            android.graphics.Bitmap.createBitmap(
                art.width, art.height, android.graphics.Bitmap.Config.ARGB_8888,
            ).apply {
                setPixels(pixels, 0, art.width, 0, 0, art.width, art.height)
            }
        } catch (t: Throwable) {
            return
        }
        // 取消进行中的预览 / 网格任务，避免异步结果覆盖
        previewJob?.cancel()
        gridJob?.cancel()
        croppedBitmap?.recycle()
        croppedBitmap = bmp
        srcPixelsCache = null
        srcPixelsCacheFor = null
        // 采样参数归零（显示端按 1:1 绘制预览）
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        rotation = 0f
        generatedCanvasWidth = art.width
        generatedCanvasHeight = art.height
        isPixelated = true
        // 预览：直接用画布位图副本（保持锐利、颜色不变）
        pixelPreview?.recycle()
        pixelPreview = try {
            bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
        } catch (t: Throwable) {
            null
        }
        previewScale = 1f
        previewOffsetX = 0f
        previewOffsetY = 0f
        previewRotation = 0f
        // 完整网格：直接采用画布像素（颜色零变化）；计数后台统计
        pixelGrid = PixelGrid(art.width, art.height, pixels, null)
        gridDirty = false
        // 同步预览缓存：来源=画布位图本身、参数已归零、像素=画布像素（进入编辑器可直接复用）
        previewPixels = pixels
        previewPixelsW = art.width
        previewPixelsH = art.height
        previewPixelsSrc = bmp
        previewParams = floatArrayOf(1f, 0f, 0f, 0f)
        previewCanvasWidth = art.width
        previewCanvasHeight = art.height
        invalidateFastPreview()
        previewAlgo = algorithm
        previewCounts = null
        scheduleCounts(pixels)
        recordSizeHistory()
    }

    // ---------- 自定义色板（编辑器，长期保存） ----------

    /** 自定义色板（最新在前，最多 24 个）。 */
    val customPalette = mutableStateListOf<Int>()

    init {
        val saved = prefs.getString("editor_palette", "") ?: ""
        if (saved.isNotEmpty()) {
            saved.split(",").forEach { s -> s.trim().toIntOrNull()?.let { customPalette.add(it) } }
        }
        // 恢复编码列模式与起止格
        prefs.getString("column_mode", null)?.let { name ->
            runCatching { PaletteCodec.ColumnMode.valueOf(name) }
                .getOrNull()?.let { columnMode = it }
        }
        val defEnd = if (columnMode == PaletteCodec.ColumnMode.SPECIAL_16) 16 else 18
        columnStartCell = prefs.getInt("column_start", 1).coerceAtLeast(1)
        columnEndCell = prefs.getInt("column_end", defEnd).coerceAtLeast(columnStartCell)
        // [修 bug] desiredSpan 也必须持久化，否则重启后丢掉用户设的跨度，
        // 自动跳转就会一直用默认 18（表现为「我设了 1~9，跳一下就变 18 色」）。
        desiredSpan = prefs.getInt(
            "column_span",
            (columnEndCell - columnStartCell + 1),
        ).coerceIn(1, 18)
        // 恢复色板颜色上限
        paletteMaxColors = prefs.getInt("palette_max_colors", 0).coerceIn(0, 99999)
    }

    private fun saveEditorPalette() {
        prefs.edit().putString("editor_palette", customPalette.joinToString(",")).apply()
    }

    // ---------- 全屏色板三组颜色格（每组 2 列 × 12 行 = 24 格） ----------
    //
    // 与非全屏自定义色板的关系：第 1 组与 customPalette 同步
    // （非全屏色板行看到的就是第 1 组的非空格子），两边改动互相同步，
    // 旧颜色不会丢。第 2 组首次迁移时填预设色，第 3 组留空。

    /** 三组颜色格（null = 空格）。 */
    val paletteGroups: List<androidx.compose.runtime.snapshots.SnapshotStateList<Int?>> =
        run {
            val decoded = PaletteGroups.decode(prefs.getString("editor_palette_groups_v1", null))
            val seeded = decoded ?: PaletteGroups.seed(customPalette.toList(), PRESET_PALETTE)
            if (decoded == null) {
                // 首次迁移：立刻落盘，之后以三组数据为准（清空预设组也不会被重新填回）
                prefs.edit()
                    .putString("editor_palette_groups_v1", PaletteGroups.encode(seeded))
                    .apply()
            }
            seeded.map { group ->
                androidx.compose.runtime.mutableStateListOf<Int?>().apply { addAll(group) }
            }
        }

    /** 当前选中的色板组（0~2，持久化）。 */
    var paletteGroupIndex by mutableIntStateOf(
        prefs.getInt("editor_palette_group", 0).coerceIn(0, PaletteGroups.GROUP_COUNT - 1),
    )
        private set

    fun selectPaletteGroup(index: Int) {
        paletteGroupIndex = index.coerceIn(0, PaletteGroups.GROUP_COUNT - 1)
        prefs.edit().putInt("editor_palette_group", paletteGroupIndex).apply()
    }

    private fun savePaletteGroups() {
        prefs.edit()
            .putString(
                "editor_palette_groups_v1",
                PaletteGroups.encode(paletteGroups.map { it.toList() }),
            )
            .apply()
    }

    /** 第 1 组 → 非全屏自定义色板（取非空格子，顺序即格子顺序）。 */
    private fun syncCustomPaletteFromGroup1() {
        val colors = paletteGroups[0].filterNotNull()
        customPalette.clear()
        customPalette.addAll(colors)
        saveEditorPalette()
    }

    /** 非全屏自定义色板 → 第 1 组（空格补齐到 24 格）。 */
    private fun syncGroup1FromCustomPalette() {
        val group = paletteGroups[0]
        for (i in group.indices) {
            group[i] = customPalette.getOrNull(i)
        }
        savePaletteGroups()
    }

    /** 把颜色存入指定组/格（覆盖原有），并设为当前色。 */
    fun setPaletteSlot(group: Int, slot: Int, color: Int) {
        val g = paletteGroups.getOrNull(group) ?: return
        if (slot !in g.indices) return
        g[slot] = color
        savePaletteGroups()
        if (group == 0) syncCustomPaletteFromGroup1()
        editorColor = color
    }

    /** 清空指定组/格。 */
    fun clearPaletteSlot(group: Int, slot: Int) {
        val g = paletteGroups.getOrNull(group) ?: return
        if (slot !in g.indices || g[slot] == null) return
        g[slot] = null
        savePaletteGroups()
        if (group == 0) syncCustomPaletteFromGroup1()
    }

    /** 把当前颜色加入色板（已存在则移到最前；最多 24 个）。 */
    fun addEditorPaletteColor() {
        val c = editorColor
        if (customPalette.contains(c)) customPalette.remove(c)
        customPalette.add(0, c)
        while (customPalette.size > 24) customPalette.removeAt(customPalette.size - 1)
        saveEditorPalette()
        syncGroup1FromCustomPalette()
    }

    /** 从色板移除颜色。 */
    fun removeEditorPaletteColor(c: Int) {
        customPalette.remove(c)
        saveEditorPalette()
        syncGroup1FromCustomPalette()
    }

    // ---------- 保存历史（磁盘持久化） ----------

    /** 历史记录列表（倒序，最新在前）。 */
    val historyEntries = mutableStateListOf<HistoryEntry>()

    /** 打开保存历史界面。 */
    fun openHistory() {
        refreshHistory()
        // 记录来源，返回时回到原处（首页 / 编辑器）
        historyReturnTo = if (subScreen == SubScreen.Editor) SubScreen.Editor else SubScreen.None
        subScreen = SubScreen.History
    }

    /** 打开历史记录前所在的位置（决定返回时去哪）。 */
    private var historyReturnTo: SubScreen = SubScreen.None

    /** 刷新历史列表（扫描磁盘目录）。 */
    fun refreshHistory() {
        val dir = historyDir() ?: return
        val list = dir.listFiles { f -> f.name.startsWith("hist_") && f.name.endsWith(".png") }
            ?.mapNotNull { parseHistoryFile(it) }
            ?.sortedByDescending { it.time }
            ?: emptyList()
        historyEntries.clear()
        historyEntries.addAll(list)
    }

    /** 删除一条历史记录。 */
    fun deleteHistoryEntry(entry: HistoryEntry) {
        deleteHistoryEntries(listOf(entry))
    }

    /** 批量删除历史记录（多选删除）：删文件后只刷新一次列表。 */
    fun deleteHistoryEntries(entries: Collection<HistoryEntry>) {
        if (entries.isEmpty()) return
        val deletedPaths = entries.mapTo(HashSet()) { it.file.absolutePath }
        entries.forEach { it.file.delete() }
        // 正在看详情的那条被删掉时关掉详情，避免对着已删文件操作
        if (historyDetail?.file?.absolutePath in deletedPaths) {
            historyDetail = null
            historyDetailPixels = null
            historyDetailLoading = false
        }
        refreshHistory()
    }

    /** 载入历史记录到编辑器。 */
    fun loadHistoryEntry(entry: HistoryEntry) {
        viewModelScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                try {
                    val bmp = android.graphics.BitmapFactory.decodeFile(entry.file.absolutePath)
                    val px = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    bmp.recycle()
                    px
                } catch (t: Throwable) {
                    null
                }
            } ?: return@launch
            editorArt = PixelArt.from(entry.width, entry.height, decoded)
            // 从历史载入 = 已保存过，退出时不再提示保存
            lastSavedArt = editorArt.snapshot()
            lastSavedFile = entry.file
            editorSelected = -1
            subScreen = SubScreen.Editor
        }
    }

    // ==================== [第4项] 历史记录详情（像素图 + 颜色编码） ====================

    /** 当前正在查看详情的条目。 */
    var historyDetail by mutableStateOf<HistoryEntry?>(null)
        private set

    /** 详情对应的像素数据（null 表示还在加载）。 */
    var historyDetailPixels by mutableStateOf<IntArray?>(null)
        private set

    var historyDetailLoading by mutableStateOf(false)
        private set

    /** 详情里的编码方向（独立于主页设置，默认跟随当前设置）。 */
    var historyDetailAxis by mutableStateOf(PaletteCodec.SampleAxis.COLUMN)
        private set

    fun openHistoryDetail(entry: HistoryEntry) {
        historyDetail = entry
        historyDetailPixels = null
        historyDetailLoading = true
        historyDetailAxis = sampleAxis
        viewModelScope.launch {
            val px = withContext(Dispatchers.IO) {
                try {
                    val bmp = android.graphics.BitmapFactory.decodeFile(entry.file.absolutePath)
                    val arr = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(arr, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    bmp.recycle()
                    arr
                } catch (t: Throwable) {
                    null
                }
            }
            // 防止用户快速切换条目时旧结果覆盖新条目
            if (historyDetail === entry) {
                historyDetailPixels = px
                historyDetailLoading = false
            }
        }
    }

    fun closeHistoryDetail() {
        historyDetail = null
        historyDetailPixels = null
        historyDetailLoading = false
    }

    fun updateHistoryDetailAxis(axis: PaletteCodec.SampleAxis) {
        historyDetailAxis = axis
    }

    /** 详情页按当前设置编码某一行/列（不受主页区间设置影响，用整条 18 格窗口）。 */
    fun historyDetailEncode(line: Int): String? {
        val entry = historyDetail ?: return null
        val px = historyDetailPixels ?: return null
        return try {
            PaletteCodec.encodeLine(
                pixels = px,
                width = entry.width,
                height = entry.height,
                line = line,
                mode = columnMode,
                startCell = columnStartCell,
                endCell = columnEndCell,
                axis = historyDetailAxis,
            )
        } catch (t: Throwable) {
            null
        }
    }

    /** 详情页某条线的取样颜色（用于小色块预览）。 */
    fun historyDetailColors(line: Int): IntArray {
        val entry = historyDetail ?: return IntArray(0)
        val px = historyDetailPixels ?: return IntArray(0)
        return try {
            PaletteCodec.sampleRange(
                pixels = px,
                width = entry.width,
                height = entry.height,
                line = line,
                startCell = columnStartCell,
                endCell = columnEndCell,
                axis = historyDetailAxis,
            )
        } catch (t: Throwable) {
            IntArray(0)
        }
    }

    /** 详情页的条数（按当前方向）。 */
    fun historyDetailLineCount(): Int {
        val entry = historyDetail ?: return 0
        return if (historyDetailAxis == PaletteCodec.SampleAxis.COLUMN) entry.width else entry.height
    }

    // ==================== [第5项] 普通取色器 ====================

    /**
     * 取色器独立于主流程：自己持有一张图，不影响 sourceBitmap / croppedBitmap，
     * 所以随便打开取色不会打乱正在编辑的像素画。
     */
    /**
     * 取色器显示位图：常规图即全分辨率原图，超大图是降采样显示版。
     * 采样与坐标一律走原图（见 [pickerOriginalWidth] / [pickColorAt]），
     * 不要拿这张位图的尺寸当原图尺寸。生命周期归 [pickerSource] 管，
     * 不要直接 recycle 它。
     */
    var pickerBitmap by mutableStateOf<Bitmap?>(null)
        private set

    /** 取色图原图尺寸（EXIF 旋转后）；取色坐标与界面显示的坐标都是原图坐标。 */
    var pickerOriginalWidth by mutableIntStateOf(0)
        private set
    var pickerOriginalHeight by mutableIntStateOf(0)
        private set

    private var pickerSource: PickerImageSource? = null

    var pickerLoading by mutableStateOf(false)
        private set

    var pickerOpen by mutableStateOf(false)
        private set

    /** 当前取中的颜色（ARGB）。 */
    var pickerColor by mutableStateOf(0)
        private set

    /** 取中的位置（原图像素坐标，0-based），null 表示还没取。 */
    var pickerPoint by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** 取色放大镜的放大倍数。 */
    var pickerMagnifier by mutableStateOf(6)
        private set

    fun openPicker() {
        pickerOpen = true
        // [第4项] 记录从哪进来的：从画布编辑进 → 保存颜色后自动带回编辑器并退出
        pickerReturnTo = if (subScreen == SubScreen.Editor) SubScreen.Editor else SubScreen.None
        subScreen = SubScreen.Picker
    }
    fun closePicker() {
        pickerOpen = false
    }
    /** [第4项] 取色器的返回目标页（从画布编辑进入时为 Editor）。 */
    var pickerReturnTo: SubScreen = SubScreen.None
        private set

    fun updatePickerMagnifier(n: Int) {
        pickerMagnifier = n.coerceIn(2, 20)
    }

    /** 载入取色器用的图片（独立于主流程；全分辨率采样，见 BitmapLoader.loadPickerImage）。 */
    fun loadPickerImage(uri: Uri) {
        pickerLoading = true
        viewModelScope.launch {
            val source = withContext(Dispatchers.IO) {
                try {
                    BitmapLoader.loadPickerImage(getApplication(), uri)
                } catch (t: Throwable) {
                    null
                }
            }
            val old = pickerSource
            pickerSource = source
            pickerBitmap = source?.displayBitmap
            pickerOriginalWidth = source?.originalWidth ?: 0
            pickerOriginalHeight = source?.originalHeight ?: 0
            pickerIsFullResolution = source?.isFullResolution ?: true
            old?.close()
            pickerLoading = false
            pickerPoint = null
            pickerColor = 0 // 不残留上一张图的颜色数值
            // 新图回到适配视图，不继承上一张的缩放/平移（否则新图一进来就溢出/错位）
            resetPickerTransform()
        }
    }

    /** 清空取色器图片。 */
    fun clearPickerImage() {
        val old = pickerSource
        pickerSource = null
        pickerBitmap = null
        pickerOriginalWidth = 0
        pickerOriginalHeight = 0
        pickerIsFullResolution = true
        pickerPoint = null
        pickerColor = 0
        old?.close()
    }

    /** 显示位图是否即全分辨率原图；false 时放大需叠加原图区域细节层。 */
    var pickerIsFullResolution by mutableStateOf(true)
        private set

    /**
     * 解码原图可见区域的细节位图（超大图放大时叠加显示，防像素化）。
     * 在 IO 线程调用；返回位图归调用方所有。见 PickerImageSource.decodeDetailRegion。
     */
    fun decodePickerDetail(left: Int, top: Int, right: Int, bottom: Int, sample: Int): Bitmap? =
        pickerSource?.decodeDetailRegion(left, top, right, bottom, sample)

    /** 在原图像素坐标处取色，读到的是原图像素（超大图走区域解码，见 PickerImageSource）。 */
    fun pickColorAt(x: Int, y: Int) {
        val source = pickerSource ?: return
        val c = source.sampleColor(x, y) ?: return
        pickerColor = c
        pickerPoint = x to y
    }

    /** 把取到的颜色送进编辑器当前色（可选动作）。 */
    fun applyPickerColorToEditor() {
        if (pickerPoint == null) return
        editorColor = pickerColor
    }

    // ---------- 取色器：缩放 / 锁定 / 保存颜色 ----------
    /**
     * [修「关闭取色器后调整图片好卡」]
     * 原来 pickerScale / pickerOffsetX / pickerOffsetY 都是 mutableStateOf：
     * 拖动时每帧都在 PickerScreen 的组合作用域里被读（toPixel 与 Canvas 都会读），
     * 于是每一帧偏移变化都会触发整个 PickerScreen 重组（含 LazyRow、按钮、面板），
     * 拖起来就一顿一顿的。
     *
     * 现在改成普通字段 + 一个独立的「帧号」State：
     *  - 拖动只写普通字段（不触发重组）
     *  - 写完后 bumpPickerFrame() 让帧号 +1
     *  - Canvas 在 draw 阶段读帧号 → 只重绘这张位图，不重组 UI
     * 这与首页展示框的 previewFrame 是同一套做法。
     */
    var pickerScale: Float = 1f
        private set
    var pickerOffsetX: Float = 0f
        private set
    var pickerOffsetY: Float = 0f
        private set
    /** 取色器绘制帧号：只有它变化才会触发 Canvas 重绘。 */
    var pickerFrame by mutableIntStateOf(0)
        private set

    fun bumpPickerFrame() {
        pickerFrame++
    }

    /**
     * 取色锁定：解锁时手势 = 缩放/平移（纯看图）；
     * 锁定后手势 = 取色（不再缩放，避免误触）。借鉴 EasyColorPicker 的 lock 按钮。
     */
    var pickerLocked by mutableStateOf(false)
        private set
    fun updatePickerLocked(locked: Boolean) {
        pickerLocked = locked
    }
    fun updatePickerScale(newScale: Float) {
        pickerScale = newScale.coerceIn(1f, 12f)
        bumpPickerFrame()
    }

    fun updatePickerOffset(dx: Float, dy: Float) {
        pickerOffsetX += dx
        pickerOffsetY += dy
        bumpPickerFrame()
    }

    /**
     * [修「关闭取色器后拖图片会拖到工具栏下面」]
     * 平移时按「图片缩放后的实际大小」夹紧偏移量：
     *  - 缩放后图片比容器小 → 该轴偏移强制 0（居中，不许拖走）
     *  - 缩放后图片比容器大 → 偏移限制在 ±(超出量/2)，保证边缘不会拖进框内留白
     *
     * @param dx/dy    本次手势的屏幕位移
     * @param boxW/boxH 容器尺寸（px）
     * @param baseW/baseH 图片在 scale=1 时的显示尺寸（contain 后的 rect 宽高，px）
     */
    fun updatePickerOffsetClamped(
        dx: Float,
        dy: Float,
        boxW: Float,
        boxH: Float,
        baseW: Float,
        baseH: Float,
    ) {
        if (boxW <= 0f || boxH <= 0f || baseW <= 0f || baseH <= 0f) {
            pickerOffsetX += dx
            pickerOffsetY += dy
            return
        }
        val s = pickerScale.coerceAtLeast(1f)
        // 缩放后的图片尺寸
        val imgW = baseW * s
        val imgH = baseH * s
        // 单轴可移动余量（图片比容器大才有）
        val maxX = ((imgW - boxW) / 2f).coerceAtLeast(0f)
        val maxY = ((imgH - boxH) / 2f).coerceAtLeast(0f)
        pickerOffsetX = (pickerOffsetX + dx).coerceIn(-maxX, maxX)
        pickerOffsetY = (pickerOffsetY + dy).coerceIn(-maxY, maxY)
        bumpPickerFrame()
    }

    /** 缩放时同步把偏移夹回合法范围（缩小后图片回到容器内时偏移自动归 0）。 */
    fun updatePickerScaleClamped(
        newScale: Float,
        boxW: Float,
        boxH: Float,
        baseW: Float,
        baseH: Float,
    ) {
        val s = newScale.coerceIn(1f, 12f)
        pickerScale = s
        if (boxW <= 0f || boxH <= 0f || baseW <= 0f || baseH <= 0f) return
        val maxX = ((baseW * s - boxW) / 2f).coerceAtLeast(0f)
        val maxY = ((baseH * s - boxH) / 2f).coerceAtLeast(0f)
        pickerOffsetX = pickerOffsetX.coerceIn(-maxX, maxX)
        pickerOffsetY = pickerOffsetY.coerceIn(-maxY, maxY)
        bumpPickerFrame()
    }
    /**
     * 双指手势实时应用（每一帧都生效，不再累积到松手才跳变——旧逻辑
     * 只累积 totalZoom、panAcc 从不应用，表现为调整图片极卡/不动/松手跳一下）。
     *
     * 以双指中心为锚点缩放：中心下的图片点保持不动，再叠加本帧 pan。
     * 变换模型与绘制/toPixel 一致：screen = center + offset + (base - center) * scale。
     */
    fun updatePickerTransformClamped(
        zoomFactor: Float,
        panX: Float,
        panY: Float,
        centroidX: Float,
        centroidY: Float,
        boxW: Float,
        boxH: Float,
        baseW: Float,
        baseH: Float,
    ) {
        if (boxW <= 0f || boxH <= 0f || baseW <= 0f || baseH <= 0f) return
        val next = PickerMapping.transformAfterGesture(
            old = PickerMapping.Transform(pickerScale, pickerOffsetX, pickerOffsetY),
            zoomFactor = zoomFactor, panX = panX, panY = panY,
            centroidX = centroidX, centroidY = centroidY,
            boxW = boxW, boxH = boxH, baseW = baseW, baseH = baseH,
        )
        if (next.scale == pickerScale && next.offsetX == pickerOffsetX &&
            next.offsetY == pickerOffsetY
        ) return
        pickerScale = next.scale
        pickerOffsetX = next.offsetX
        pickerOffsetY = next.offsetY
        bumpPickerFrame()
    }

    fun resetPickerTransform() {
        pickerScale = 1f
        pickerOffsetX = 0f
        pickerOffsetY = 0f
        bumpPickerFrame()
    }

    /** 取色器保存的颜色（用于画布编辑取用）。 */
    val pickerSavedColors = mutableStateListOf<Int>()

    init {
        // 恢复之前保存的颜色
        val raw = prefs.getString("picker_saved_colors", "") ?: ""
        if (raw.isNotEmpty()) {
            raw.split(",").forEach { tok ->
                tok.trim().toIntOrNull()?.let { pickerSavedColors.add(it) }
            }
        }
    }

    /** 保存当前取到的颜色（最多 60 个，最新在前，自动去重）。
     *  [同步] 同时写进画布编辑的自定义色板，让编辑器里也能直接用这些颜色。 */
    fun savePickerColor(): Boolean {
        if (pickerPoint == null) return false
        val c = pickerColor
        pickerSavedColors.remove(c)
        pickerSavedColors.add(0, c)
        while (pickerSavedColors.size > 60) pickerSavedColors.removeAt(pickerSavedColors.lastIndex)
        prefs.edit()
            .putString("picker_saved_colors", pickerSavedColors.joinToString(","))
            .apply()

        // 同步到编辑器色板（去重、最多 24 个，与原逻辑一致），
        // 并同步到全屏色板第 1 组
        customPalette.remove(c)
        customPalette.add(0, c)
        while (customPalette.size > 24) customPalette.removeAt(customPalette.lastIndex)
        saveEditorPalette()
        syncGroup1FromCustomPalette()
        return true
    }

    /** 删除某个已保存的颜色。 */
    fun removePickerSavedColor(color: Int) {
        pickerSavedColors.remove(color)
        prefs.edit()
            .putString("picker_saved_colors", pickerSavedColors.joinToString(","))
            .apply()
    }

    /** 把已保存的颜色设为编辑器当前色（供画布编辑使用）。 */
    fun useSavedPickerColor(color: Int) {
        editorColor = color
    }

    // ==================== [第5项] 取色器相册选择 ====================

    private fun historyDir(): java.io.File? {
        val d = java.io.File(getApplication<Application>().filesDir, "history")
        if (!d.exists() && !d.mkdirs()) return null
        return d
    }

    private fun parseHistoryFile(f: java.io.File): HistoryEntry? {
        // hist_<time>_<w>x<h>.png
        val parts = f.nameWithoutExtension.split("_")
        if (parts.size < 3) return null
        val time = parts[1].toLongOrNull() ?: return null
        val dims = parts[2].split("x")
        val w = dims.getOrNull(0)?.toIntOrNull() ?: return null
        val h = dims.getOrNull(1)?.toIntOrNull() ?: return null
        return HistoryEntry(f, time, w, h)
    }

    /** 持久化保存（PNG 写入 files/history）。返回写入的文件（失败返回 null）。 */
    private fun persistHistory(pixels: IntArray, w: Int, h: Int): java.io.File? {
        val dir = historyDir() ?: return null
        val file = java.io.File(dir, "hist_${System.currentTimeMillis()}_${w}x${h}.png")
        return try {
            val bmp = BitmapLoader.toBitmap(pixels, w, h)
            java.io.FileOutputStream(file).use { out ->
                bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()
            file
        } catch (t: Throwable) {
            file.delete()
            null
        }
    }

    /** 编辑器提示节流：同一条 3 秒内只弹一次，防连点刷屏。 */
    private val editorToastThrottle = ToastThrottle()

    /** [key] 这条编辑器提示现在是否可以弹（全屏/非全屏共用同一节流）。 */
    fun shouldShowEditorToast(key: String): Boolean =
        editorToastThrottle.tryAcquire(key, android.os.SystemClock.elapsedRealtime())

    fun editorSetColor(color: Int) {
        editorColor = color
    }

    /** 画笔/橡皮的大小（1 = 单格，最大 8×8）。 */
    var editorBrushSize by mutableIntStateOf(1)
        private set

    fun editorSetBrushSize(n: Int) {
        editorBrushSize = n.coerceIn(1, 8)
        prefs.edit().putInt("editor_brush_size", editorBrushSize).apply()
    }

    init {
        editorBrushSize = prefs.getInt("editor_brush_size", 1).coerceIn(1, 8)
    }

    fun editorSetTool(tool: EditorTool) {
        editorTool = tool
    }

    fun editorSelect(x: Int, y: Int) {
        editorSelected = y * editorArt.width + x
    }

    fun editorTouch(x: Int, y: Int) {
        when (editorTool) {
            EditorTool.Pencil -> {
                paintBrush(x, y, editorColor)
                editorSelected = y * editorArt.width + x
            }
            EditorTool.Eraser -> {
                paintBrush(x, y, 0x00000000)
                editorSelected = y * editorArt.width + x
            }
            EditorTool.Eyedropper -> {
                val c = editorArt.get(x, y)
                val alpha = (c ushr 24) and 0xFF
                // [第6项] 吸管取色原来「点了没任何反应」：取到色只是静默改 editorColor，
                // 全屏下没有当前色显示，用户完全看不出变化。
                // 现在：取到色给出 Toast（含 HEX），透明格明确提示，便于确认操作生效。
                if (alpha > 0) {
                    editorColor = c
                    val hex = String.format(
                        "#%02X%02X%02X", (c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF,
                    )
                    // 同一颜色连点只提示一次（3 秒节流），换个颜色仍会提示
                    if (shouldShowEditorToast("picked:$hex")) {
                        Toast.makeText(
                            getApplication(),
                            getApplication<Application>().getString(
                                R.string.editor_picked_color, hex,
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                } else if (shouldShowEditorToast("picked_transparent")) {
                    // 误点空白/透明格连点只提示一次，不刷屏
                    Toast.makeText(
                        getApplication(),
                        getApplication<Application>().getString(R.string.editor_picked_transparent),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                editorSelected = y * editorArt.width + x
            }
            EditorTool.Fill -> {
                editorFloodFill(x, y, editorColor)
                editorSelected = y * editorArt.width + x
            }
        }
    }

    /** 按当前笔刷大小在 (x,y) 周围涂色（1=单格，n=n×n 方块）。 */
    private fun paintBrush(x: Int, y: Int, color: Int) {
        val n = editorBrushSize.coerceAtLeast(1)
        if (n == 1) {
            editorArt.setPixel(x, y, color)
            return
        }
        val half = n / 2
        for (dy in -half until (n - half)) {
            for (dx in -half until (n - half)) {
                editorArt.setPixel(x + dx, y + dy, color)
            }
        }
    }

    /** 开始一次笔画（拖动期间撤销合并为整笔）。 */
    fun editorStrokeStart() = editorArt.beginStroke()

    /** 结束笔画。 */
    fun editorStrokeEnd() = editorArt.endStroke()

    fun editorUndo() = editorArt.undo()

    fun editorRedo() = editorArt.redo()

    fun editorClear() = editorArt.clear()


    fun editorFillAll() = editorArt.fill(editorColor)

    /**
     * 全屏吸管取色：取 (x,y) 的颜色设为当前色并选中该格，返回取到的颜色；
     * 透明格返回 null（不改当前色），由界面提示。
     * 与 [editorTouch] 的吸管分支区别：不弹 Toast，界面还要接着让用户
     * 选择存入哪一组哪一格。
     */
    fun editorPickColorAt(x: Int, y: Int): Int? {
        if (x !in 0 until editorArt.width || y !in 0 until editorArt.height) return null
        editorSelected = y * editorArt.width + x
        val c = editorArt.get(x, y)
        if (((c ushr 24) and 0xFF) == 0) return null
        editorColor = c
        return c
    }

    /**
     * 应用噪点（全屏功能）：强度 0..1，整幅作为一步撤销。
     * 透明像素与所有 Alpha 不变（见 [PixelNoise]）；强度为 0 或
     * 结果无变化时不产生撤销记录。
     */
    fun editorApplyNoise(intensity: Float, seed: Long = System.nanoTime()) {
        if (intensity <= 0f) return
        val before = editorArt.snapshot()
        val after = PixelNoise.apply(before, intensity, seed)
        if (after.contentEquals(before)) return
        editorArt.replaceAll(after)
    }

    private fun editorFloodFill(startX: Int, startY: Int, newColor: Int) {
        val target = editorArt.get(startX, startY)
        if (target == newColor) return
        val w = editorArt.width
        val h = editorArt.height
        val visited = BooleanArray(w * h)
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(startX to startY)
        val updates = mutableListOf<Triple<Int, Int, Int>>()
        while (stack.isNotEmpty()) {
            val (x, y) = stack.removeLast()
            if (x !in 0 until w || y !in 0 until h) continue
            val idx = y * w + x
            if (visited[idx]) continue
            if (editorArt.get(x, y) != target) continue
            visited[idx] = true
            updates.add(Triple(x, y, newColor))
            stack.addLast(x + 1 to y)
            stack.addLast(x - 1 to y)
            stack.addLast(x to y + 1)
            stack.addLast(x to y - 1)
        }
        editorArt.setPixels(updates)
    }

    override fun onCleared() {
        super.onCleared()
        sourceBitmap?.recycle()
        sourceBitmap = null
        croppedBitmap?.recycle()
        croppedBitmap = null
        pixelPreview?.recycle()
        pixelPreview = null
        pickerSource?.close()
        pickerSource = null
        pickerBitmap = null
    }

    companion object {
        /** 主题模式：跟随系统 / 浅色 / 深色。 */
        const val THEME_SYSTEM = 0
        const val THEME_LIGHT = 1
        const val THEME_DARK = 2

        /** 展示框预览的最大边长（1024：保证 ≤1024 画布的预览与编辑器显示完全一致）。 */
        private const val PREVIEW_MAX_EDGE = 1024

        /** 拖动中的实时预览上限（256 级，实测 16ms，手机上可 12-20fps）。 */
        private const val PREVIEW_MAX_EDGE_FAST = 256

        /** 画布尺寸上限。 */
        private const val MAX_CANVAS_SIZE = 999

        /** 缩放步进（复刻旧版 ZOOM_STEP）。 */
        private const val ZOOM_STEP = 0.3f

        /** 最小缩放（1 = 完整显示整张图；再小会超出图片边缘范围，故不允许）。 */
        private const val MIN_SAMPLE_SCALE = 1f

        /** 最大缩放（性能保护）。 */
        private const val MAX_SAMPLE_SCALE = 12f
    }
}