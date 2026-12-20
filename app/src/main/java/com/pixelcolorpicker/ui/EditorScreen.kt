package com.pixelcolorpicker.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixNormal
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixelcolorpicker.R
import com.pixelcolorpicker.ui.components.ColorPickerPanel
import com.pixelcolorpicker.ui.components.PixelCanvas
import com.pixelcolorpicker.ui.components.PixelCanvasMapping
import com.pixelcolorpicker.ui.icons.AppIcons
import com.pixelcolorpicker.ui.theme.MonoStyle
import com.pixelcolorpicker.ui.theme.PcpColors
import com.pixelcolorpicker.util.ColorUtils
import com.pixelcolorpicker.util.PngExporter
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Palette
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.fillMaxHeight
import com.pixelcolorpicker.model.PixelArt
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.material.icons.filled.Tune
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import com.pixelcolorpicker.ui.theme.PcpDecelerate

/**
 * 空白画布编辑器：
 *  - 任意 W×H 像素网格，画笔 / 橡皮 / 吸管 / 填充
 *  - 撤销 / 重做 / 清空 / 全部填充
 *  - 导出 PNG
 *  - 「添加图片到首页」：选一张图片带回首页展示框
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    val art = viewModel.editorArt
    val selected = viewModel.editorSelected

    var showColorSheet by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showExitDialog by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // 全屏：色板侧栏 / 笔刷大小弹窗
    var showPaletteSheet by remember { mutableStateOf(false) }
    // 色板侧栏实测宽度（px）：唤起时画布忽略该宽度内的落点，防触摸穿透
    var palettePanelWidthPx by remember { mutableFloatStateOf(0f) }
    var showBrushDialog by remember { mutableStateOf(false) }
    var showZoomBar by remember { mutableStateOf(false) }
    // 缩放值与 ViewModel 里的全屏视图状态对齐：切页回来不跳回 100%
    var fullscreenZoom by remember(art.instanceId) {
        mutableFloatStateOf(
            if (viewModel.editorFullscreenViewState.instanceId == art.instanceId) {
                viewModel.editorFullscreenViewState.scale
            } else {
                1f
            },
        )
    }
    // 全屏打开取色器前的确认（横竖屏切换，先问一句防误触）
    var showPickerConfirm by remember { mutableStateOf(false) }
    // 全屏专属：噪点设置 / 吸管取色后选择存入的组与格
    var showNoiseDialog by remember { mutableStateOf(false) }
    // 全屏清空画布：两次确认（第一步 / 第二步）
    var showFsClearStep1 by remember { mutableStateOf(false) }
    var showFsClearStep2 by remember { mutableStateOf(false) }
    var noiseIntensity by remember { mutableFloatStateOf(20f) }
    var pendingPickedColor by remember { mutableStateOf<Int?>(null) }

    // 全屏模式（沉浸式画布）：状态在 ViewModel，全屏打开取色器
    // 切页回来仍是全屏（本地 remember 会随 EditorScreen 销毁丢失）
    val fullscreen = viewModel.editorFullscreen
    val activity = context as? android.app.Activity
    // 进/出全屏过渡：淡入 + 轻微缩放（260ms），不再硬切
    val modeEnter = remember(fullscreen) { Animatable(0f) }
    LaunchedEffect(fullscreen) {
        modeEnter.animateTo(1f, tween(260, easing = PcpDecelerate))
    }

    // 全屏时隐藏状态栏/导航栏，退出时恢复
    androidx.compose.runtime.DisposableEffect(fullscreen) {
        if (fullscreen) {
            androidx.core.view.WindowCompat.getInsetsController(
                activity?.window ?: return@DisposableEffect onDispose { },
                activity.window.decorView,
            ).apply {
                hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior =
                    androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            activity.requestedOrientation =
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose {
            if (activity != null) {
                androidx.core.view.WindowCompat.getInsetsController(
                    activity.window, activity.window.decorView,
                ).show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                activity.requestedOrientation =
                    android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // 系统返回键：有修改才弹「是否保存」对话框
    BackHandler {
        if (viewModel.editorNeedsSavePrompt()) showExitDialog = true else onBack()
    }

    // ---------- 全屏画布模式 ----------
    if (fullscreen) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = modeEnter.value
                    val sc = 0.97f + 0.03f * modeEnter.value
                    scaleX = sc
                    scaleY = sc
                }
                .background(MaterialTheme.colorScheme.surface),
        ) {
            // 画布区 + 工具条：用 Column 严格分配，画布拿剩余空间，工具条固定高度。
            // [修「画布粘住导航栏 / 底部画不到」] 之前用 padding + fillMaxSize，
            // 而 PixelCanvas 内部 fillMaxHeight() 会吃掉全部父高度，padding 被无视，
            // 结果画布铺满整屏、工具条被挤出屏幕，底部也永远画不到。
            // 现在改成 Column(weight(1f) + 固定高度工具条)，两者互不侵占。
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        // 全屏画布拿走工具条之外的全部高度。之前这里有
                        // heightIn(max = 屏高 × 0.5) 封顶（非全屏防画布吃满
                        // 屏幕的封顶误带进全屏），横屏时画布只占上半屏，
                        // 工具条下面留出一大片空白。非全屏的 0.52 封顶在
                        // 下方 Scaffold 分支里，与这里无关，不要再加回来。
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    // [第5项] 全屏后画布要居中。
                    // 之前是默认 TopStart 对齐：横屏时 PixelCanvas 的 aspectRatio 以高度为准
                    // 反算宽度，画布比父容器窄，于是被贴着左边放，看着就是「跑左边去了」。
                    contentAlignment = Alignment.Center,
                ) {
                    // 按实例 key：换画布（异步载入生成网格）时视图状态全新，
                    // 不复用上一张的缩放/偏移导致新内容停在画面外像空白。
                    key(art.instanceId) {
                    PixelCanvas(
                        pixelArt = art,
                        selectedIndex = selected,
                        contentDescription = stringResource(R.string.cd_pixel_canvas),
                        onPixelTouched = { x, y ->
                            if (viewModel.editorTool == EditorTool.Eyedropper) {
                                // 全屏吸管：取色后弹出「存入哪一组哪一格」选择
                                val picked = viewModel.editorPickColorAt(x, y)
                                if (picked != null) {
                                    pendingPickedColor = picked
                                } else if (viewModel.shouldShowEditorToast("picked_transparent")) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.editor_picked_transparent),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            } else {
                                viewModel.editorTouch(x, y)
                            }
                        },
                        onPixelSelected = { x, y -> viewModel.editorSelect(x, y) },
                        onStrokeStart = { viewModel.editorStrokeStart() },
                        onStrokeEnd = { viewModel.editorStrokeEnd() },
                        brushSize = viewModel.editorBrushSize,
                        externalScale = if (showZoomBar) fullscreenZoom else null,
                        externalOffset = null,
                        // 双指缩放后同步滑杆值，打开缩放条时不会跳回 100%
                        onViewChanged = { scale, _ ->
                            fullscreenZoom = PixelCanvasMapping.clampScale(scale)
                        },
                        fillHeight = true,
                        // 视图状态存 ViewModel：打开取色器/进出全屏回来
                        // 缩放与平移原样保留，不跳回整张画布中心
                        viewState = viewModel.editorFullscreenViewState,
                        // 色板唤起时：面板遮住的左侧区域不响应画布手势。
                        // 画布框有 8dp 横向 padding，面板从屏幕左边缘算起，
                        // 换算到画布坐标要减掉这 8dp。
                        blockedStartPx = if (showPaletteSheet) {
                            val padPx = with(
                                androidx.compose.ui.platform.LocalDensity.current,
                            ) { 8.dp.toPx() }
                            (palettePanelWidthPx - padPx).coerceAtLeast(0f)
                        } else {
                            0f
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    }
                    // 缩放滑杆：悬浮在画布底部（点「缩放」展开），
                    // 不再占 Column 高度挤压画布框——挤压会改变容器
                    // 尺寸、格子大小随之变化，正是缩放跳中心的诱因之一。
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showZoomBar,
                        enter = fadeIn(tween(200, easing = PcpDecelerate)) +
                            slideInVertically(tween(220, easing = PcpDecelerate)) { it / 2 },
                        exit = fadeOut(tween(150)) +
                            slideOutVertically(tween(180, easing = PcpDecelerate)) { it / 2 },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                    RoundedCornerShape(16.dp),
                                )
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("-", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            // 对数映射滑杆：旧线性 0.1~50 下 1 倍只占行程
                            // 1.8%，挪一点倍数暴涨、画面猛地以中心放大，
                            // 看起来像跳中心；对数下等距滑动等比例缩放。
                            androidx.compose.material3.Slider(
                                value = PixelCanvasMapping.sliderFractionForScale(fullscreenZoom),
                                onValueChange = {
                                    fullscreenZoom = PixelCanvasMapping.scaleForSliderFraction(it)
                                },
                                valueRange = 0f..1f,
                                modifier = Modifier.weight(1f),
                            )
                            Text("+", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = "${(fullscreenZoom * 100).toInt()}%",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(44.dp),
                            )
                        }
                    }
                }
                FullscreenToolbar(
                    viewModel = viewModel,
                    art = art,
                    showPaletteSheet = showPaletteSheet,
                    showZoomBar = showZoomBar,
                    onOpenPalette = {
                        // 再次点击色板图标 = 关闭
                        showPaletteSheet = !showPaletteSheet
                    },
                    onToggleZoom = { showZoomBar = !showZoomBar },
                    onOpenColor = { showColorSheet = true },
                    onOpenBrush = { showBrushDialog = true },
                    onOpenNoise = { showNoiseDialog = true },
                    onOpenPicker = { showPickerConfirm = true },
                    onClearCanvas = { showFsClearStep1 = true },
                    onExit = { viewModel.updateEditorFullscreen(false) },
                )
            }

            // ---------- 左侧色板侧栏（三组可切换，每组两列紧挨） ----------
            androidx.compose.animation.AnimatedVisibility(
                visible = showPaletteSheet,
                enter = androidx.compose.animation.slideInHorizontally(
                    tween(260, easing = PcpDecelerate),
                ) { -it } + fadeIn(tween(220, easing = PcpDecelerate)),
                exit = androidx.compose.animation.slideOutHorizontally(
                    tween(220, easing = PcpDecelerate),
                ) { -it } + fadeOut(tween(160)),
                modifier = Modifier.align(Alignment.CenterStart),
            ) {
                FullscreenPalettePanel(
                    viewModel = viewModel,
                    onWidthMeasured = { palettePanelWidthPx = it },
                    onPickColor = { c ->
                        viewModel.editorSetColor(c)
                        showPaletteSheet = false
                    },
                    onAdjustColor = { showColorSheet = true },
                    onClose = { showPaletteSheet = false },
                )
            }

            // ---------- 笔刷大小弹窗 ----------
            if (showBrushDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showBrushDialog = false },
                    title = { Text(stringResource(R.string.editor_brush_size)) },
                    text = {
                        Column {
                            Text(
                                text = "${viewModel.editorBrushSize} × ${viewModel.editorBrushSize}",
                                fontSize = 20.sp,
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                            Spacer(Modifier.height(8.dp))
                            androidx.compose.material3.Slider(
                                value = viewModel.editorBrushSize.toFloat(),
                                onValueChange = { viewModel.editorSetBrushSize(it.roundToInt()) },
                                valueRange = 1f..8f,
                                steps = 6,
                            )
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { showBrushDialog = false }) {
                            Text(stringResource(R.string.action_confirm))
                        }
                    },
                )
            }
        }
        // 全屏专属：噪点设置（强度滑杆 + 应用，整幅一步撤销）
        if (showNoiseDialog) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showNoiseDialog = false },
                title = { Text(stringResource(R.string.editor_noise)) },
                text = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.editor_noise_strength),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = "${noiseIntensity.roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        Slider(
                            value = noiseIntensity,
                            onValueChange = { noiseIntensity = it },
                            valueRange = 0f..100f,
                        )
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            if (noiseIntensity > 0f) {
                                viewModel.editorApplyNoise(noiseIntensity / 100f)
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.editor_noise_applied),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            showNoiseDialog = false
                        },
                    ) { Text(stringResource(R.string.editor_noise_apply)) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { showNoiseDialog = false },
                    ) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
        // 全屏吸管：选择把取到的颜色存入哪一组哪一格（可取消，仅使用此颜色）
        pendingPickedColor?.let { picked ->
            EyedropperStoreDialog(
                viewModel = viewModel,
                pickedColor = picked,
                onStored = { group ->
                    pendingPickedColor = null
                    Toast.makeText(
                        context,
                        context.getString(R.string.editor_stored_to_palette, group + 1),
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onDismiss = { pendingPickedColor = null },
            )
        }
        // 全屏下的调颜色面板（与非全屏共用 ColorPickerPanel；横屏可滚动）
        if (showColorSheet) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showColorSheet = false },
                title = { Text(stringResource(R.string.editor_adjust_color)) },
                text = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        ColorPickerPanel(
                            color = viewModel.editorColor,
                            onColorChange = { viewModel.editorSetColor(it) },
                        )
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { showColorSheet = false },
                    ) { Text(stringResource(R.string.action_confirm)) }
                },
            )
        }
        // 全屏清空画布：两次确认（防误触），确认后清空且可撤销
        // （editorClear 走 PixelArt.clear，内部 pushUndo）。
        if (showFsClearStep1) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showFsClearStep1 = false },
                title = { Text(stringResource(R.string.dialog_clear_title)) },
                text = { Text(stringResource(R.string.dialog_clear_message)) },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            showFsClearStep1 = false
                            showFsClearStep2 = true
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) { Text(stringResource(R.string.editor_clear)) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { showFsClearStep1 = false },
                    ) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
        if (showFsClearStep2) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showFsClearStep2 = false },
                title = { Text(stringResource(R.string.editor_clear_confirm_again_title)) },
                text = { Text(stringResource(R.string.editor_clear_confirm_again_message)) },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            showFsClearStep2 = false
                            viewModel.editorClear()
                            Toast.makeText(
                                context,
                                context.getString(R.string.toast_cleared),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) { Text(stringResource(R.string.editor_clear)) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { showFsClearStep2 = false },
                    ) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
        // 打开取色器确认：确认后才切到竖屏取色页（过渡见 MainActivity）
        if (showPickerConfirm) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showPickerConfirm = false },
                title = { Text(stringResource(R.string.editor_open_picker_confirm_title)) },
                text = { Text(stringResource(R.string.editor_open_picker_confirm_message)) },
                confirmButton = {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            showPickerConfirm = false
                            viewModel.openPicker()
                        },
                    ) { Text(stringResource(R.string.action_confirm)) }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { showPickerConfirm = false },
                    ) { Text(stringResource(R.string.action_cancel)) }
                },
            )
        }
        return
    }

    Scaffold(
        modifier = Modifier.graphicsLayer {
            alpha = modeEnter.value
            val sc = 0.97f + 0.03f * modeEnter.value
            scaleX = sc
            scaleY = sc
        },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.editor_title)) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (viewModel.editorNeedsSavePrompt()) showExitDialog = true else onBack()
                    }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.editorUndo() },
                        enabled = art.canUndo,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = stringResource(R.string.editor_undo), modifier = Modifier.size(24.dp))
                    }
                    IconButton(
                        onClick = { viewModel.editorRedo() },
                        enabled = art.canRedo,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = stringResource(R.string.editor_redo), modifier = Modifier.size(24.dp))
                    }
                    IconButton(onClick = { viewModel.openHistory() }) {
                        Icon(Icons.Default.History, contentDescription = stringResource(R.string.editor_history), modifier = Modifier.size(24.dp))
                    }
                    // 进入全屏画布
                    IconButton(onClick = { viewModel.updateEditorFullscreen(true) }) {
                        Icon(
                            Icons.Default.Fullscreen,
                            contentDescription = stringResource(R.string.editor_fullscreen),
                            modifier = Modifier.size(24.dp),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        // 画布视图控制（滑块）：极端比例画布（如 1×999 / 999×1）难以用双指精确导航，提供滑块
        // 按画布实例记忆：异步载入生成网格换实例时滑杆回到初始，
        // 不带着上一张画布的缩放/滚动把新画布停在空白区域。
        var canvasScale by remember(art.instanceId) { mutableFloatStateOf(1f) }
        // 0 = 顶部/最左（第 1 行/列），1 = 底部/最右（最后一行/列）
        var canvasOffsetX by remember(art.instanceId) { mutableFloatStateOf(0f) }
        var canvasOffsetY by remember(art.instanceId) { mutableFloatStateOf(0f) }
        val extremeAspect = art.width > 0 && art.height > 0 &&
            (art.width.toFloat() / art.height.toFloat() > 6f || art.height.toFloat() / art.width.toFloat() > 6f)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // ---------- 固定画布区（不随下方功能滚动） ----------
            // 高度必须封顶：竖长画布按宽高比算出的高度会吃满整屏，
            // 下方工具/色板/保存被挤到看不见（原设计不变，只封顶高度，
            // 画布内容在框内 contain 居中）。极端比例（如 1×999）固定 220dp。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 8.dp)
                    .then(
                        if (extremeAspect) {
                            Modifier.height(220.dp)
                        } else {
                            Modifier.heightIn(
                                max = LocalConfiguration.current.screenHeightDp.dp * 0.52f,
                            )
                        },
                    )
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                key(art.instanceId) {
                PixelCanvas(
                    pixelArt = art,
                    selectedIndex = selected,
                    contentDescription = stringResource(R.string.cd_pixel_canvas),
                    onPixelTouched = { x, y -> viewModel.editorTouch(x, y) },
                    onPixelSelected = { x, y -> viewModel.editorSelect(x, y) },
                    onStrokeStart = { viewModel.editorStrokeStart() },
                    onStrokeEnd = { viewModel.editorStrokeEnd() },
                        brushSize = viewModel.editorBrushSize,
                    externalScale = if (extremeAspect) canvasScale else null,
                    externalOffset = if (extremeAspect) Offset(canvasOffsetX, canvasOffsetY) else null,
                    // 双指缩放/平移后同步下方滑块；中心锚定缩放引起的
                    // 滚动比例变化也会回报到这里，滑块位置始终真实。
                    onViewChanged = if (extremeAspect) {
                        { scale, scroll ->
                            canvasScale = PixelCanvasMapping.clampScale(scale)
                            canvasOffsetX = scroll.x
                            canvasOffsetY = scroll.y
                        }
                    } else {
                        null
                    },
                    fillHeight = extremeAspect,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp)),
                )
                }
            }

            // ---------- 极端比例画布：滑块导航（缩放 + 水平/垂直滚动，显示当前行列） ----------
            if (extremeAspect) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 8.dp),
                ) {
                    // 缩放：格子大小倍数
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.editor_canvas_zoom),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(64.dp),
                        )
                        Slider(
                            // 对数映射（同全屏滑杆）：等距滑动等比例缩放，
                            // 允许缩到 10% 看更多行/列，放大上限与捏合统一
                            value = PixelCanvasMapping.sliderFractionForScale(canvasScale),
                            onValueChange = {
                                canvasScale = PixelCanvasMapping.scaleForSliderFraction(it)
                            },
                            valueRange = 0f..1f,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${(canvasScale * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(48.dp),
                        )
                    }
                    // 水平滚动：显示当前列（只有 1 列时无需滚动 → 滑块满格，表示"已看到全部"）
                    val canScrollX = art.width > 1
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.editor_pan_x),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(64.dp),
                        )
                        Slider(
                            value = if (canScrollX) canvasOffsetX else 1f,
                            onValueChange = { canvasOffsetX = it },
                            valueRange = 0f..1f,
                            enabled = canScrollX,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${(canvasOffsetX * (art.width - 1)).toInt() + 1}/${art.width}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(48.dp),
                        )
                    }
                    // 垂直滚动：显示当前行（只有 1 行时无需滚动 → 滑块满格）
                    val canScrollY = art.height > 1
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.editor_pan_y),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(64.dp),
                        )
                        Slider(
                            value = if (canScrollY) canvasOffsetY else 1f,
                            onValueChange = { canvasOffsetY = it },
                            valueRange = 0f..1f,
                            enabled = canScrollY,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${(canvasOffsetY * (art.height - 1)).toInt() + 1}/${art.height}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(48.dp),
                        )
                    }
                }
            }

            // ---------- 下方功能区（上划时收到固定框后面） ----------
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                Spacer(Modifier.height(8.dp))

                // 工具
                ToolBar(
                    currentTool = viewModel.editorTool,
                    onToolSelected = { viewModel.editorSetTool(it) },
                    onRequestBrushSize = { showBrushDialog = true },
                    brushSize = viewModel.editorBrushSize,
                    onOpenPicker = { viewModel.openPicker() },
                )

                Spacer(Modifier.height(16.dp))

                // 自定义色板（+ 添加当前颜色；长按色块删除；长期保存）
                EditorPaletteRow(
                    colors = viewModel.customPalette,
                    current = viewModel.editorColor,
                    onPick = { viewModel.editorSetColor(it) },
                    onAdd = { viewModel.addEditorPaletteColor() },
                    onRemove = { viewModel.removeEditorPaletteColor(it) },
                )

                Spacer(Modifier.height(16.dp))

                // 颜色信息
                ColorInfoCard(
                    selectedIndex = selected,
                    art = art,
                    currentColor = viewModel.editorColor,
                    onPickColor = { showColorSheet = true },
                )

                Spacer(Modifier.height(16.dp))

                // 仅添加图片到首页（不写保存历史，点击后直接回首页）
                Button(
                    onClick = {
                        viewModel.addEditorArtToHome()
                        Toast.makeText(context, context.getString(R.string.editor_added_to_home), Toast.LENGTH_SHORT).show()
                        onBack()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.editor_add_to_home),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Spacer(Modifier.height(10.dp))

                // 主操作：保存图片（保存到首页展示 + 记录历史，不退出编辑器）
                Button(
                    onClick = {
                        onSave()
                        Toast.makeText(context, context.getString(R.string.editor_saved), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.editor_save),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Spacer(Modifier.height(10.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            val uri = PngExporter.exportPng(
                                context = context,
                                pixels = art.snapshot(),
                                width = art.width,
                                height = art.height,
                                fileName = "pixel_art_${System.currentTimeMillis()}.png",
                                // 开着网格显示时，导出图片带网格线（用户要求）
                                withGrid = viewModel.gridEnabled,
                            )
                            val msg = if (uri != null) R.string.saved_png else R.string.save_failed
                            Toast.makeText(context, context.getString(msg), Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(
                            stringResource(R.string.editor_export_png),
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            textAlign = TextAlign.Center,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            viewModel.editorFillAll()
                            Toast.makeText(context, context.getString(R.string.toast_filled), Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(
                            stringResource(R.string.editor_fill_all),
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            textAlign = TextAlign.Center,
                        )
                    }
                    OutlinedButton(
                        onClick = { showClearDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Text(
                            stringResource(R.string.editor_clear),
                            fontSize = 13.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    // 颜色选择面板
    if (showColorSheet) {
        ModalBottomSheet(
            onDismissRequest = { showColorSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(
                    text = stringResource(R.string.editor_custom_color),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(16.dp))
                ColorPickerPanel(
                    color = viewModel.editorColor,
                    onColorChange = { viewModel.editorSetColor(it) },
                )
                Spacer(Modifier.height(24.dp))
            }
            }
        }

    // 清空确认
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.dialog_clear_title)) },
            text = { Text(stringResource(R.string.dialog_clear_message)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.editorClear()
                    showClearDialog = false
                    Toast.makeText(context, context.getString(R.string.toast_cleared), Toast.LENGTH_SHORT).show()
                }) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    // 退出确认：是否保存（保存并退出 / 不保存退出）
    // 笔刷大小弹窗（普通模式 / 全屏共用）
    if (showBrushDialog && !fullscreen) {
        BrushSizeDialog(
            current = viewModel.editorBrushSize,
            onDismiss = { showBrushDialog = false },
            onSet = { viewModel.editorSetBrushSize(it) },
        )
    }

    if (showExitDialog) {
        AlertDialog(
            onDismissRequest = { showExitDialog = false },
            title = { Text(stringResource(R.string.editor_exit_title)) },
            text = { Text(stringResource(R.string.editor_exit_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showExitDialog = false
                    onSave()
                    onBack()
                }) {
                    Text(stringResource(R.string.editor_exit_save))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showExitDialog = false
                    onBack()
                }) {
                    Text(stringResource(R.string.editor_exit_discard))
                }
            },
        )
    }

    }


/** 笔刷大小设置弹窗（全屏与普通模式共用）。 */
@Composable
private fun BrushSizeDialog(
    current: Int,
    onDismiss: () -> Unit,
    onSet: (Int) -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_brush_size)) },
        text = {
            Column {
                Text(
                    text = "${current} × ${current}",
                    fontSize = 22.sp,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                androidx.compose.material3.Slider(
                    value = current.toFloat(),
                    onValueChange = { onSet(it.roundToInt()) },
                    valueRange = 1f..8f,
                    steps = 6,
                )
                // 预览方块
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size((current * 8).dp.coerceAtMost(64.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_confirm))
            }
        },
    )
}

@Composable
private fun ToolBar(
    currentTool: EditorTool,
    onToolSelected: (EditorTool) -> Unit,
    onRequestBrushSize: () -> Unit = {},
    brushSize: Int = 1,
    onOpenPicker: () -> Unit = {},
) {
    val tools: List<Triple<EditorTool, ImageVector, Int>> = listOf(
        Triple(EditorTool.Pencil, Icons.Default.Edit, R.string.editor_tool_pencil),
        Triple(EditorTool.Eraser, Icons.Default.AutoFixNormal, R.string.editor_tool_eraser),
        Triple(EditorTool.Eyedropper, Icons.Default.Colorize, R.string.editor_tool_eyedropper),
        Triple(EditorTool.Fill, Icons.Default.FormatColorFill, R.string.editor_tool_fill),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tools.forEach { (tool, icon, labelRes) ->
            val selected = tool == currentTool
            val containerColor = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            }
            val contentColor = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            val interaction = remember { MutableInteractionSource() }
            Column(
                modifier = Modifier
                    .weight(1f)
                    // 五个工具按钮等高：长标签（Color picker / カラーピッカー）
                    // 不再折成两行把自己撑高、和其它按钮错位
                    .height(64.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(containerColor)
                    .clickable(interactionSource = interaction, indication = null) {
                        // [第7项] 已选中的画笔/橡皮再点一次 = 调整大小（原来只能看不能调）
                        if (selected && (tool == EditorTool.Pencil || tool == EditorTool.Eraser)) {
                            onRequestBrushSize()
                        } else {
                            onToolSelected(tool)
                        }
                    }
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if ((tool == EditorTool.Pencil || tool == EditorTool.Eraser) && tool == currentTool && brushSize > 1) {
                        "${stringResource(labelRes)} ${brushSize}×"
                    } else {
                        stringResource(labelRes)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = contentColor,
                    // 长标签单行居中自动缩字，不折行、不靠左
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                    autoSize = TextAutoSize.StepBased(
                        minFontSize = 8.sp,
                        maxFontSize = 12.sp,
                        stepSize = 0.5.sp,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                )
            }
        }
        // [第4项] 「取色器」入口：与上面的「吸管」是两回事。
        // 吸管 = 在画布上点一格取色；取色器 = 打开独立页面从任意图片上取色，
        // 取完点「保存颜色」直接设为当前色并回到编辑器。
        val pickerInteraction = remember { MutableInteractionSource() }
        Column(
            modifier = Modifier
                .weight(1f)
                .height(64.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(interactionSource = pickerInteraction, indication = null, onClick = onOpenPicker)
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_pipette),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.editor_open_picker),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 8.sp,
                    maxFontSize = 12.sp,
                    stepSize = 0.5.sp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
            )
        }
    }
}

/** 自定义色板行：+ 添加当前颜色；点选颜色；长按删除。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun EditorPaletteRow(
    colors: List<Int>,
    current: Int,
    onPick: (Int) -> Unit,
    onAdd: () -> Unit,
    onRemove: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val addInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(PcpColors.BgCardPrimary)
                .border(1.dp, PcpColors.AccentPurple.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                .clickable(interactionSource = addInteraction, indication = null, onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = stringResource(R.string.editor_palette_add),
                tint = PcpColors.AccentPurple,
                modifier = Modifier.size(18.dp),
            )
        }
        colors.forEach { c ->
            val selected = c == current
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(c))
                    .border(
                        width = if (selected) 2.dp else 1.dp,
                        color = if (selected) PcpColors.AccentPurple else Color(0x40FFFFFF),
                        shape = RoundedCornerShape(10.dp),
                    )
                    .combinedClickable(
                        onClick = { onPick(c) },
                        onLongClick = { onRemove(c) },
                    ),
            )
        }
    }
}

@Composable
private fun ColorInfoCard(
    selectedIndex: Int,
    art: com.pixelcolorpicker.model.PixelArt,
    currentColor: Int,
    onPickColor: () -> Unit,
) {
    val hasSelection = selectedIndex in 0 until art.width * art.height
    val selectedColor = if (hasSelection) art.get(selectedIndex) else currentColor
    val x = if (hasSelection) selectedIndex % art.width else -1
    val y = if (hasSelection) selectedIndex / art.width else -1

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val interaction = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(currentColor))
                    .border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
                    .clickable(interactionSource = interaction, indication = null, onClick = onPickColor)
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.editor_color),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = ColorUtils.toHexRgb(currentColor),
                    style = MonoStyle,
                    fontWeight = FontWeight.Bold,
                )
            }
            FilledTonalButton(onClick = onPickColor) {
                Text(stringResource(R.string.editor_custom_color))
            }
        }

        Spacer(Modifier.height(12.dp))

        if (hasSelection) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(selectedColor))
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = "${stringResource(R.string.editor_coord)}: ($x, $y)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${ColorUtils.toHexRgb(selectedColor)}  A=${ColorUtils.alpha(selectedColor)}",
                        style = MonoStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 全屏工具条按钮：图标 + 文字（避免只靠图标看不懂）。 */
@Composable
private fun FullscreenBarButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.30f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            fontSize = 8.sp,
            color = tint,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 6.sp,
                maxFontSize = 8.sp,
                stepSize = 0.5.sp,
            ),
        )
    }
}

/**
 * 全屏底部工具栏：分组布局（工具组 | 历史组 | 动作组），带分隔和内边距，
 * 固定高度，不与画布抢空间。
 */
@Composable
private fun FullscreenToolbar(
    viewModel: MainViewModel,
    art: PixelArt,
    showPaletteSheet: Boolean,
    showZoomBar: Boolean,
    onOpenPalette: () -> Unit,
    onToggleZoom: () -> Unit,
    onOpenColor: () -> Unit,
    onOpenBrush: () -> Unit,
    onOpenNoise: () -> Unit,
    onOpenPicker: () -> Unit,
    onClearCanvas: () -> Unit,
    onExit: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            // 贴屏幕底边，只让开真实的手势条 inset（沉浸式隐藏时为 0）
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 工具组
            BarIcon(
                icon = Icons.Default.Edit,
                label = stringResource(R.string.editor_tool_pencil),
                selected = viewModel.editorTool == EditorTool.Pencil,
            ) {
                if (viewModel.editorTool == EditorTool.Pencil) onOpenBrush()
                else viewModel.editorSetTool(EditorTool.Pencil)
            }
            BarIcon(
                icon = Icons.Default.AutoFixNormal,
                label = stringResource(R.string.editor_tool_eraser),
                selected = viewModel.editorTool == EditorTool.Eraser,
            ) {
                if (viewModel.editorTool == EditorTool.Eraser) onOpenBrush()
                else viewModel.editorSetTool(EditorTool.Eraser)
            }
            BarIcon(
                icon = Icons.Default.Colorize,
                label = stringResource(R.string.editor_tool_eyedropper),
                selected = viewModel.editorTool == EditorTool.Eyedropper,
            ) { viewModel.editorSetTool(EditorTool.Eyedropper) }
            // 取色器（与非全屏同一入口）：打开首页图片取色页，
            // 保存颜色后自动设为当前色并回到全屏编辑器。
            BarIcon(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_pipette),
                label = stringResource(R.string.editor_open_picker),
            ) { onOpenPicker() }
            BarIcon(
                icon = Icons.Default.FormatColorFill,
                label = stringResource(R.string.editor_tool_fill),
                selected = viewModel.editorTool == EditorTool.Fill,
            ) { viewModel.editorSetTool(EditorTool.Fill) }

            BarDivider()

            BarIcon(
                icon = Icons.AutoMirrored.Filled.Undo,
                label = stringResource(R.string.editor_undo),
                enabled = art.canUndo,
            ) { viewModel.editorUndo() }
            BarIcon(
                icon = Icons.AutoMirrored.Filled.Redo,
                label = stringResource(R.string.editor_redo),
                enabled = art.canRedo,
            ) { viewModel.editorRedo() }

            BarDivider()

            BarIcon(
                icon = Icons.Default.ZoomIn,
                label = stringResource(R.string.editor_zoom),
                selected = showZoomBar,
            ) { onToggleZoom() }

            BarIcon(
                icon = Icons.Default.Palette,
                label = stringResource(R.string.editor_palette),
                selected = showPaletteSheet,
            ) { onOpenPalette() }

            // 全屏专属：噪点
            BarIcon(
                icon = Icons.Default.Grain,
                label = stringResource(R.string.editor_noise),
            ) { onOpenNoise() }

            // 清空画布（红色，两次确认，可撤销）
            BarIcon(
                icon = Icons.Default.Delete,
                label = stringResource(R.string.editor_clear),
                danger = true,
            ) { onClearCanvas() }

            BarIcon(
                icon = Icons.Default.FullscreenExit,
                label = stringResource(R.string.editor_exit_fullscreen),
            ) { onExit() }
        }
    }
}

/** 工具栏竖分隔线。 */
@Composable
private fun BarDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(28.dp)
            .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
    )
}

/** 工具栏图标按钮（图标 + 小字，选中高亮，禁用置灰）。 */
@Composable
private fun BarIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    label: String,
    selected: Boolean = false,
    enabled: Boolean = true,
    danger: Boolean = false,
    painter: androidx.compose.ui.graphics.painter.Painter? = null,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)
        danger -> MaterialTheme.colorScheme.error
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        if (painter != null) {
            Icon(
                painter = painter,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        } else if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontSize = 9.sp,
            color = tint,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 6.5.sp,
                maxFontSize = 9.sp,
                stepSize = 0.5.sp,
            ),
        )
    }
}

/**
 * 全屏色板侧栏：三组颜色格可切换（1/2/3），每组两列、列间小间隙紧挨。
 * 点按已填格选色；点按空格把当前色存入；长按已填格清空。
 * 底部「调颜色」打开与非全屏共用的 ColorPickerPanel。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FullscreenPalettePanel(
    viewModel: MainViewModel,
    onWidthMeasured: (Float) -> Unit,
    onPickColor: (Int) -> Unit,
    onAdjustColor: () -> Unit,
    onClose: () -> Unit,
) {
    val groupIndex = viewModel.paletteGroupIndex
    val slots = viewModel.paletteGroups[groupIndex]
    // [修「横屏挖孔摄像头挡住色板」] 面板贴左边缘，横屏时挖孔可能
    // 正好在左侧。按 displayCutout 左侧 inset 把内容整体内移，
    // 面板宽度同步加宽补偿，内容区仍是原来的 88dp，不被挖孔遮挡；
    // 挖孔在右侧时左侧 inset 为 0，面板保持原样。
    val density = androidx.compose.ui.platform.LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val cutoutStart = with(density) {
        WindowInsets.displayCutout.getLeft(density, layoutDirection).toDp()
    }
    Column(
        modifier = Modifier
            .width(88.dp + cutoutStart)
            .fillMaxHeight()
            // [修「色板遮住的地方下面还能点」] 面板空区域也要消费触摸：
            // 无指示的 clickable 吞掉点按（子元素自己的 clickable 优先，
            // 不受影响）；画布侧再按面板宽度忽略遮挡区落点，双保险。
            .clickable(
                interactionSource = remember {
                    androidx.compose.foundation.interaction.MutableInteractionSource()
                },
                indication = null,
            ) { }
            .onSizeChanged { onWidthMeasured(it.width.toFloat()) }
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
            .windowInsetsPadding(
                WindowInsets.displayCutout.only(
                    WindowInsetsSides.Start + WindowInsetsSides.Top +
                        WindowInsetsSides.Bottom,
                ),
            )
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.editor_palette),
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // 组切换 1 / 2 / 3
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (g in viewModel.paletteGroups.indices) {
                val selected = g == groupIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceVariant,
                        )
                        .clickable { viewModel.selectPaletteGroup(g) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${g + 1}",
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
        // 两列颜色格，列间只留 4dp 小间隙（紧挨）
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(slots.size) { idx ->
                PaletteSlotBox(
                    color = slots[idx],
                    selected = slots[idx] != null && slots[idx] == viewModel.editorColor,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                    onClick = {
                        val c = slots[idx]
                        if (c != null) {
                            onPickColor(c)
                        } else {
                            // 空格点按 = 把当前色存入这一格（不关闭面板）
                            viewModel.setPaletteSlot(groupIndex, idx, viewModel.editorColor)
                        }
                    },
                    onLongClick = {
                        if (slots[idx] != null) {
                            viewModel.clearPaletteSlot(groupIndex, idx)
                        } else {
                            viewModel.setPaletteSlot(groupIndex, idx, viewModel.editorColor)
                        }
                    },
                )
            }
        }
        Text(
            text = stringResource(R.string.editor_palette_slot_hint),
            fontSize = 8.sp,
            lineHeight = 10.sp,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // 调颜色（与非全屏共用 ColorPickerPanel），带当前色预览点
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onAdjustColor)
                .padding(vertical = 7.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color(viewModel.editorColor))
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp)),
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(2.dp))
            Text(
                text = stringResource(R.string.editor_adjust_color),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = 8.sp,
                    maxFontSize = 11.sp,
                    stepSize = 0.5.sp,
                ),
            )
        }
        // 关闭
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Text("✕", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 单个颜色格：已填显示颜色，空格显示「+」。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PaletteSlotBox(
    color: Int?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (color != null) Color(color)
                else MaterialTheme.colorScheme.surfaceVariant,
            )
            .border(
                width = if (selected) 2.5.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline
                },
                shape = RoundedCornerShape(8.dp),
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        if (color == null) {
            Text(
                text = "+",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 全屏吸管取色后：三组格子一屏并排展示，点按目标格即存入并设为当前色；
 * 「仅使用此颜色」/ 点外部 = 不存入，只用取到的颜色继续画。
 */
@Composable
private fun EyedropperStoreDialog(
    viewModel: MainViewModel,
    pickedColor: Int,
    onStored: (group: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_eyedropper_store_title)) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(pickedColor))
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outline,
                                RoundedCornerShape(8.dp),
                            ),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = ColorUtils.toHexRgb(pickedColor),
                            style = MonoStyle,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.editor_eyedropper_store_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                // 组标题行
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (g in viewModel.paletteGroups.indices) {
                        Text(
                            text = stringResource(R.string.editor_palette_group, g + 1),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(72.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                // 12 行 ×（三组各两列，列间 4dp 小间隙、组间 12dp）
                Column(
                    modifier = Modifier
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val rows = viewModel.paletteGroups[0].size / 2
                    for (row in 0 until rows) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (g in viewModel.paletteGroups.indices) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (col in 0 until 2) {
                                        val idx = row * 2 + col
                                        val slotColor = viewModel.paletteGroups[g][idx]
                                        PaletteSlotBox(
                                            color = slotColor,
                                            selected = slotColor == pickedColor,
                                            modifier = Modifier.size(34.dp),
                                            onClick = {
                                                viewModel.setPaletteSlot(g, idx, pickedColor)
                                                viewModel.selectPaletteGroup(g)
                                                onStored(g)
                                            },
                                            onLongClick = {
                                                viewModel.setPaletteSlot(g, idx, pickedColor)
                                                viewModel.selectPaletteGroup(g)
                                                onStored(g)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.editor_eyedropper_use_only))
            }
        },
    )
}
