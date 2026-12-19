package com.pixelcolorpicker.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixelcolorpicker.R
import com.pixelcolorpicker.ui.theme.PcpColors
import com.pixelcolorpicker.ui.theme.circleIconBg
import com.pixelcolorpicker.ui.theme.glowCardBorder
import com.pixelcolorpicker.ui.theme.inputBoxBorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 取色器：
 *  - 吸管开启（点亮）：点按 / 拖动取色，准星中心与采样像素严格重合，
 *    左上角放大镜的中心十字也正对采样像素（修「取色不准」——旧版准星
 *    被人为上移 64dp，瞄的是圆环、采的是手指处）。
 *  - 吸管关闭（变暗，不用斜杠）：双指缩放 / 单指拖动调整图片，点按也可取色。
 *
 * 界面与首页同一设计语言：深色底、发光圆角卡片；主按钮用编辑器
 * 「保存图片」同款浅紫（Material primary，无边框），不用深蓝紫渐变；
 * 唯独吸管开关有一圈天依蓝呼吸框（见 PickerLockToggle）。
 * 坐标映射全部走 [PickerMapping] 纯逻辑（有单元测试保证互逆），
 * 且一律是原图坐标：显示位图全分辨率（超大图才降采样显示），
 * 主图平滑过滤绘制、放大镜最近邻显示原图像素格。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val bmp = viewModel.pickerBitmap

    val pickLauncher = rememberLauncherForActivityResult(
        // 与主流程同一稳健选图器（ACTION_PICK 相册优先）：GetContent 在
        // HyperOS 上可能经照片选择器回传降采样副本，图本身就糊/像素化。
        contract = com.pixelcolorpicker.util.RobustImagePickContract(),
    ) { uri ->
        if (uri != null) viewModel.loadPickerImage(uri)
    }

    Scaffold(
        containerColor = PcpColors.BgPage,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.picker_title),
                            color = PcpColors.TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            // 英/日标题长时自动缩字，与右侧提示 chip 共存不截断
                            autoSize = TextAutoSize.StepBased(
                                minFontSize = 13.sp,
                                maxFontSize = 20.sp,
                                stepSize = 0.5.sp,
                            ),
                        )
                        if (bmp != null) {
                            Spacer(Modifier.width(10.dp))
                            // 状态提示：放标题右边，不再压在图片上方
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(PcpColors.BgCardPrimary.copy(alpha = 0.85f))
                                    .border(1.dp, PcpColors.BorderSubtle, RoundedCornerShape(50))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_pipette),
                                    contentDescription = null,
                                    tint = if (viewModel.pickerLocked) {
                                        PcpColors.AccentPurple
                                    } else {
                                        PcpColors.TextSecondary.copy(alpha = 0.4f)
                                    },
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = stringResource(
                                        if (viewModel.pickerLocked) {
                                            R.string.picker_tap_hint
                                        } else {
                                            R.string.picker_adjust_hint
                                        },
                                    ),
                                    color = PcpColors.TextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.padding(start = 8.dp).size(40.dp).circleIconBg(),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = PcpColors.TextPrimary,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { pickLauncher.launch(Unit) }) {
                        Text(
                            stringResource(R.string.picker_change_image),
                            color = PcpColors.AccentPurple,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = PcpColors.BgPage,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(PcpColors.BgPage)
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                viewModel.pickerLoading -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .glowCardBorder(radius = 20.dp, backgroundColor = PcpColors.BgCardPrimary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = PcpColors.AccentPurple)
                            Spacer(Modifier.height(14.dp))
                            Text(
                                stringResource(R.string.picker_loading),
                                color = PcpColors.TextSecondary,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }

                bmp == null -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .glowCardBorder(radius = 20.dp, backgroundColor = PcpColors.BgCardPrimary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp),
                        ) {
                            Box(
                                modifier = Modifier.size(84.dp).circleIconBg(),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_pipette),
                                    contentDescription = null,
                                    tint = PcpColors.AccentPurple,
                                    modifier = Modifier.size(40.dp),
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(
                                stringResource(R.string.picker_empty_hint),
                                color = PcpColors.TextSecondary,
                                fontSize = 15.sp,
                            )
                            Spacer(Modifier.height(18.dp))
                            PrimaryPurpleButton(
                                text = stringResource(R.string.picker_pick_image),
                                enabled = true,
                                modifier = Modifier.width(180.dp),
                            ) { pickLauncher.launch(Unit) }
                        }
                    }
                }

                else -> {
                    // ---------- 图片卡片 ----------
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .glowCardBorder(
                                radius = 20.dp,
                                backgroundColor = PcpColors.BgCardSecondary,
                                accentStroke = if (viewModel.pickerLocked) {
                                    PcpColors.AccentPurple
                                } else {
                                    null
                                },
                            )
                            .clip(RoundedCornerShape(20.dp)),
                    ) {
                        PickerCanvas(viewModel = viewModel, modifier = Modifier.fillMaxSize())

                        // 重置缩放
                        IconButton(
                            onClick = { viewModel.resetPickerTransform() },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .size(40.dp)
                                .circleIconBg(),
                        ) {
                            Icon(
                                Icons.Default.ZoomOutMap,
                                contentDescription = stringResource(R.string.picker_reset_zoom),
                                tint = PcpColors.TextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    // ---------- 颜色面板卡片 ----------
                    ColorPanel(
                        viewModel = viewModel,
                        onSave = {
                            if (viewModel.pickerPoint == null) {
                                Toast.makeText(
                                    context, R.string.picker_tap_hint, Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                viewModel.savePickerColor()
                                if (viewModel.pickerReturnTo == SubScreen.Editor) {
                                    viewModel.applyPickerColorToEditor()
                                    Toast.makeText(
                                        context, R.string.picker_applied, Toast.LENGTH_SHORT,
                                    ).show()
                                    onBack()
                                } else {
                                    Toast.makeText(
                                        context, R.string.picker_color_saved, Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * 主按钮：与画布编辑「保存图片」按钮同款浅紫
 * （Material primary，深色主题 #C6BFFF / 浅色 #A99BFF），无边框，
 * 文字/图标用 onPrimary 深紫保证对比度。不再用深蓝紫渐变。
 */
@Composable
private fun PrimaryPurpleButton(
    text: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .height(50.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.primary)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text,
                color = MaterialTheme.colorScheme.onPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** 底部颜色面板：色块 + HEX/RGB + 吸管开关 + 复制 chips + 已保存颜色 + 保存。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColorPanel(viewModel: MainViewModel, onSave: () -> Unit) {
    val context = LocalContext.current
    val color = viewModel.pickerColor
    val has = viewModel.pickerPoint != null
    val hex = hexOf(color)
    val rgb = "${(color shr 16) and 0xFF}|${(color shr 8) and 0xFF}|${color and 0xFF}"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glowCardBorder(radius = 20.dp, backgroundColor = PcpColors.BgCardPrimary)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 色块（棋盘底衬透明色，颜色本身与 HEX/RGB 严格一致）
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .border(1.dp, PcpColors.InputBorder, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val cell = 8.dp.toPx()
                    var y = 0f
                    var row = 0
                    while (y < size.height) {
                        var x = 0f
                        var col = 0
                        while (x < size.width) {
                            drawRect(
                                color = if ((row + col) % 2 == 0) {
                                    Color(0xFF3A3D4A)
                                } else {
                                    Color(0xFF23252F)
                                },
                                topLeft = Offset(x, y),
                                size = Size(cell, cell),
                            )
                            x += cell; col++
                        }
                        y += cell; row++
                    }
                }
                if (has) {
                    Box(Modifier.fillMaxSize().background(Color(color)))
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_pipette),
                        contentDescription = null,
                        tint = PcpColors.TextSecondary.copy(alpha = 0.35f),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                if (has) {
                    Text(
                        hex,
                        color = PcpColors.TextPrimary,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "RGB  $rgb",
                        color = PcpColors.TextSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    viewModel.pickerPoint?.let { (px, py) ->
                        Text(
                            "($px, $py)",
                            color = PcpColors.TextSecondary.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.picker_tap_hint),
                        color = PcpColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(R.string.picker_adjust_hint),
                        color = PcpColors.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
            // 吸管开关：天依蓝呼吸框（见 PickerLockToggle）；其余按钮保持浅紫无边框
            PickerLockToggle(
                locked = viewModel.pickerLocked,
                onToggle = { viewModel.updatePickerLocked(!viewModel.pickerLocked) },
            )
        }

        // 复制 chips
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CopyChip(
                label = "HEX",
                value = hex,
                enabled = has,
                modifier = Modifier.weight(1f),
            ) {
                copyToClipboard(context, hex)
                Toast.makeText(context, R.string.code_copied_simple, Toast.LENGTH_SHORT).show()
            }
            CopyChip(
                label = "RGB",
                value = rgb,
                enabled = has,
                modifier = Modifier.weight(1f),
            ) {
                copyToClipboard(context, rgb)
                Toast.makeText(context, R.string.code_copied_simple, Toast.LENGTH_SHORT).show()
            }
        }

        // 已保存颜色
        if (viewModel.pickerSavedColors.isNotEmpty()) {
            Column {
                Text(
                    stringResource(R.string.picker_saved_colors),
                    color = PcpColors.TextSecondary,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(viewModel.pickerSavedColors.size) { idx ->
                        val c = viewModel.pickerSavedColors[idx]
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(
                                    width = if (has && c == color) 2.5.dp else 1.dp,
                                    color = if (has && c == color) {
                                        PcpColors.AccentPurple
                                    } else {
                                        PcpColors.InputBorder
                                    },
                                    shape = CircleShape,
                                )
                                .combinedClickable(
                                    onClick = {
                                        viewModel.useSavedPickerColor(c)
                                        Toast.makeText(
                                            context, R.string.picker_applied, Toast.LENGTH_SHORT,
                                        ).show()
                                    },
                                    onLongClick = { viewModel.removePickerSavedColor(c) },
                                ),
                        )
                    }
                }
            }
        }

        PrimaryPurpleButton(
            text = stringResource(R.string.picker_save_color),
            enabled = has,
            modifier = Modifier.fillMaxWidth(),
            onClick = onSave,
        )
    }
}

/** 天依蓝（洛天依代表色 #39C5BB）：只用于吸管开关的呼吸框。 */
private val TianyiBlue = Color(0xFF39C5BB)

/**
 * 吸管开关：开启=编辑器保存键同款浅紫底+深紫图标；关闭同图标变暗（不用斜杠）。
 * 两种状态都有一圈天依蓝框（2dp）+ 柔和外发光，呼吸式明暗脉动
 * （约 1.9s 一程、缓入缓出往返），开启时更亮、关闭时更淡，不抢眼。
 * 独立成 composable：呼吸动画每帧只重组这个开关，不牵连整个颜色面板。
 */
@Composable
private fun PickerLockToggle(locked: Boolean, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val transition = rememberInfiniteTransition(label = "pickerLockBreathing")
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pickerLockBreath",
    )
    val frameAlpha = if (locked) 0.55f + 0.45f * breath else 0.32f + 0.33f * breath
    val glowElevation = if (locked) (7f + 6f * breath).dp else (4f + 4f * breath).dp
    Box(
        modifier = Modifier
            .size(54.dp)
            .shadow(
                elevation = glowElevation,
                shape = shape,
                clip = false,
                ambientColor = TianyiBlue.copy(alpha = frameAlpha * 0.55f),
                spotColor = TianyiBlue.copy(alpha = frameAlpha * 0.55f),
            )
            .clip(shape)
            .background(
                if (locked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    PcpColors.InputBackground
                },
            )
            .border(width = 2.dp, color = TianyiBlue.copy(alpha = frameAlpha), shape = shape)
            .clickable { onToggle() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_pipette),
            contentDescription = stringResource(R.string.picker_lock),
            tint = if (locked) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                PcpColors.TextSecondary.copy(alpha = 0.35f)
            },
            modifier = Modifier.size(27.dp),
        )
    }
}

@Composable
private fun CopyChip(
    label: String,
    value: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onCopy: () -> Unit,
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .height(44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .inputBoxBorder(radius = 12.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable {
                if (enabled) {
                    onCopy()
                } else {
                    Toast.makeText(context, R.string.picker_tap_hint, Toast.LENGTH_SHORT).show()
                }
            }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = PcpColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            color = PcpColors.TextPrimary,
            fontSize = 14.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Default.ContentCopy,
            contentDescription = stringResource(R.string.picker_copy_hex),
            tint = PcpColors.TextSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * 取色主画布。手势合并成一个循环：
 * 吸管开启 = 跟随手指取色；关闭 = 单指平移 / 双指实时缩放平移，
 * 点按（未移动）也可取色。坐标映射走 [PickerMapping]。
 */
@Composable
private fun PickerCanvas(viewModel: MainViewModel, modifier: Modifier = Modifier) {
    val bmp = viewModel.pickerBitmap ?: return
    // 坐标一律原图坐标：超大图时 bmp 是降采样显示版，尺寸与原图不同，
    // 宽高比/采样/准星都按原图尺寸算，显示位图只负责被拉伸绘制进同一矩形。
    val origW = viewModel.pickerOriginalWidth.takeIf { it > 0 } ?: bmp.width
    val origH = viewModel.pickerOriginalHeight.takeIf { it > 0 } ?: bmp.height
    var boxSize by remember { mutableStateOf(Size.Zero) }
    val boxState = rememberUpdatedState(boxSize)
    val baseRect = remember(boxSize, origW, origH) {
        PickerMapping.fitRect(boxSize.width, boxSize.height, origW.toFloat() / origH)
    }
    val baseState = rememberUpdatedState(baseRect)

    // [再修「取色器图片像素化」] 超大图（显示位图被降采样）放大时，
    // 把当前可见区域按原图分辨率解码成细节层叠在主图上；停手 180ms
    // 后才解码（拖动中先看降采样版，不卡手）。全分辨率图不需要。
    var detailBmp by remember(bmp) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var detailRect by remember(bmp) { mutableStateOf<IntArray?>(null) }
    DisposableEffect(bmp) {
        onDispose {
            detailBmp?.let { if (!it.isRecycled) it.recycle() }
            detailBmp = null
            detailRect = null
        }
    }
    @OptIn(FlowPreview::class)
    LaunchedEffect(bmp, boxSize) {
        if (viewModel.pickerIsFullResolution) return@LaunchedEffect
        if (boxSize.width <= 0f || boxSize.height <= 0f) return@LaunchedEffect
        var lastDetailKey: String? = null
        snapshotFlow { viewModel.pickerFrame }
            .debounce(180)
            .collect {
                val base = baseState.value
                if (base.width <= 0f) return@collect
                // 显示位图每个像素占的屏幕像素数 <=1 时降采样版已够清晰
                val magnification = base.width / bmp.width * viewModel.pickerScale
                if (magnification <= 1f) {
                    detailBmp?.let { old -> if (!old.isRecycled) old.recycle() }
                    detailBmp = null
                    detailRect = null
                    return@collect
                }
                val rect = PickerMapping.visibleOriginalRect(
                    boxSize.width, boxSize.height, base, origW, origH,
                    viewModel.pickerScale,
                    viewModel.pickerOffsetX, viewModel.pickerOffsetY,
                ) ?: return@collect
                // 同一区域已解码过就跳过（解码后 bumpPickerFrame 会再触发本收集）
                val key = rect.joinToString(",")
                if (key == lastDetailKey && detailBmp != null) return@collect
                lastDetailKey = key
                val sample = PickerMapping.detailSampleSize(
                    rect[2] - rect[0], rect[3] - rect[1], 2048,
                )
                val decoded = withContext(Dispatchers.IO) {
                    viewModel.decodePickerDetail(rect[0], rect[1], rect[2], rect[3], sample)
                } ?: return@collect
                val old = detailBmp
                detailRect = rect
                detailBmp = decoded
                if (old != null && old !== decoded && !old.isRecycled) old.recycle()
                viewModel.bumpPickerFrame()
            }
    }

    fun toPixel(pos: Offset): Pair<Int, Int>? {
        val bs = boxState.value
        return PickerMapping.screenToPixel(
            pos.x, pos.y, bs.width, bs.height, baseState.value,
            origW, origH,
            viewModel.pickerScale, viewModel.pickerOffsetX, viewModel.pickerOffsetY,
        )
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .background(PcpColors.BgCardSecondary)
            .onSizeChanged { boxSize = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(bmp) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var lastPos = down.position
                    var lastPointerId = down.id.value
                    var isTransform = false
                    var picked = false
                    var moved = false
                    // [修双指缩放松手跳位] 记录上一帧手指数与「刚结束双指」标记：
                    // 抬起一根手指切回单指的第一帧不应用位移（见 PickerMapping.singleFingerDelta），
                    // 双指刚凑齐的第一帧也不应用变换（centroid/pan 会因手指数变化跳变）。
                    var prevPressedCount = 1
                    var justEndedTransform = false

                    if (viewModel.pickerLocked) {
                        toPixel(lastPos)?.let {
                            viewModel.pickColorAt(it.first, it.second)
                            picked = true
                        }
                    }

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2) {
                            isTransform = true
                            moved = true
                            justEndedTransform = true
                            if (!viewModel.pickerLocked && prevPressedCount >= 2) {
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val centroid = event.calculateCentroid()
                                if ((zoom != 1f || pan != Offset.Zero) &&
                                    centroid != Offset.Unspecified
                                ) {
                                    val bs = boxState.value
                                    viewModel.updatePickerTransformClamped(
                                        zoomFactor = zoom,
                                        panX = pan.x,
                                        panY = pan.y,
                                        centroidX = centroid.x,
                                        centroidY = centroid.y,
                                        boxW = bs.width,
                                        boxH = bs.height,
                                        baseW = baseState.value.width,
                                        baseH = baseState.value.height,
                                    )
                                }
                            }
                            lastPos = pressed.first().position
                            lastPointerId = pressed.first().id.value
                            event.changes.forEach { it.consume() }
                        } else {
                            val change = pressed.first()
                            val pos = change.position
                            if (viewModel.pickerLocked) {
                                if (pos != lastPos) {
                                    toPixel(pos)?.let {
                                        viewModel.pickColorAt(it.first, it.second)
                                    }
                                    change.consume()
                                }
                            } else {
                                val (dx, dy) = PickerMapping.singleFingerDelta(
                                    lastPointerId, lastPos.x, lastPos.y,
                                    change.id.value, pos.x, pos.y,
                                    wasTransform = justEndedTransform,
                                )
                                if (dx != 0f || dy != 0f) {
                                    moved = true
                                    val bs = boxState.value
                                    viewModel.updatePickerOffsetClamped(
                                        dx, dy,
                                        bs.width, bs.height,
                                        baseState.value.width,
                                        baseState.value.height,
                                    )
                                    change.consume()
                                }
                            }
                            justEndedTransform = false
                            lastPos = pos
                            lastPointerId = change.id.value
                        }
                        prevPressedCount = pressed.size
                    }

                    if (!isTransform && !viewModel.pickerLocked && !picked && !moved) {
                        toPixel(down.position)?.let {
                            viewModel.pickColorAt(it.first, it.second)
                        }
                    }
                }
            },
    ) {
        // 放大镜用最近邻：原图像素一格一格清清楚楚，不糊成一团。
        val loupePaint = remember {
            android.graphics.Paint().apply {
                isFilterBitmap = false
                isAntiAlias = false
            }
        }
        val dstRect = remember { android.graphics.RectF() }
        val mainImage = remember(bmp) { bmp.asImageBitmap() }
        Canvas(modifier = Modifier.fillMaxSize()) {
            @Suppress("UNUSED_EXPRESSION")
            viewModel.pickerFrame
            if (boxSize.width <= 0f || boxSize.height <= 0f) return@Canvas
            val sc = viewModel.pickerScale
            val ox = viewModel.pickerOffsetX
            val oy = viewModel.pickerOffsetY

            // 放大镜绘制（最近邻）：优先用原图细节层（超大图时主图是
            // 降采样版，放大镜里的格子也应是原图像素），否则用主图。
            fun drawLoupeImage(nc: android.graphics.Canvas) {
                val detail = detailBmp?.takeIf { !it.isRecycled }
                val rect = detailRect
                nc.save()
                nc.translate(size.width / 2f + ox, size.height / 2f + oy)
                nc.scale(sc, sc)
                nc.translate(-size.width / 2f, -size.height / 2f)
                if (detail != null && rect != null) {
                    dstRect.set(
                        baseRect.left + rect[0].toFloat() / origW * baseRect.width,
                        baseRect.top + rect[1].toFloat() / origH * baseRect.height,
                        baseRect.left + rect[2].toFloat() / origW * baseRect.width,
                        baseRect.top + rect[3].toFloat() / origH * baseRect.height,
                    )
                    nc.drawBitmap(detail, null, dstRect, loupePaint)
                } else {
                    dstRect.set(baseRect.left, baseRect.top, baseRect.right, baseRect.bottom)
                    nc.drawBitmap(bmp, null, dstRect, loupePaint)
                }
                nc.restore()
            }

            // 主图高质量采样绘制（FilterQuality.High：mipmap + 双线性/双三次）。
            // [再修「取色器图片像素化」] 上一轮只给原生 Paint 开 isFilterBitmap
            // （纯双线性、无 mipmap）：大图缩小适配时逐像素抽样产生锯齿，
            // 看起来仍像像素化。配合显示位图 setHasMipMap(true) 与这里的
            // High 采样，缩小不锯齿、放大不马赛克。
            clipRect {
                withTransform({
                    translate(size.width / 2f + ox, size.height / 2f + oy)
                    scale(sc, sc, Offset.Zero)
                    translate(-size.width / 2f, -size.height / 2f)
                }) {
                    drawImage(
                        image = mainImage,
                        dstOffset = IntOffset(
                            baseRect.left.roundToInt(), baseRect.top.roundToInt(),
                        ),
                        dstSize = IntSize(
                            baseRect.width.roundToInt().coerceAtLeast(1),
                            baseRect.height.roundToInt().coerceAtLeast(1),
                        ),
                        filterQuality = FilterQuality.High,
                    )
                    // 原图细节层（超大图放大时）：叠在主图对应区域上
                    val detail = detailBmp?.takeIf { !it.isRecycled }
                    val rect = detailRect
                    if (detail != null && rect != null) {
                        val dl = baseRect.left + rect[0].toFloat() / origW * baseRect.width
                        val dt = baseRect.top + rect[1].toFloat() / origH * baseRect.height
                        val dr = baseRect.left + rect[2].toFloat() / origW * baseRect.width
                        val db = baseRect.top + rect[3].toFloat() / origH * baseRect.height
                        drawImage(
                            image = detail.asImageBitmap(),
                            dstOffset = IntOffset(dl.roundToInt(), dt.roundToInt()),
                            dstSize = IntSize(
                                (dr - dl).roundToInt().coerceAtLeast(1),
                                (db - dt).roundToInt().coerceAtLeast(1),
                            ),
                            filterQuality = FilterQuality.High,
                        )
                    }
                }
            }

            // 取色器关闭（看图模式）：准星与放大镜都不显示
            if (!viewModel.pickerLocked) return@Canvas
            val pt = viewModel.pickerPoint ?: return@Canvas
            // 指示器中心 = 采样像素中心（无任何隐藏偏移）
            val (cx, cy) = PickerMapping.pixelCenterToScreen(
                pt.first, pt.second, boxSize.width, boxSize.height, baseRect,
                origW, origH, sc, ox, oy,
            )
            val center = Offset(cx, cy)
            val outR = 20.dp.toPx()

            // 十字线（中心留空，不挡采样点）
            val gap = 6.dp.toPx()
            val arm = 30.dp.toPx()
            for ((a, b) in listOf(
                Offset(cx - arm, cy) to Offset(cx - gap, cy),
                Offset(cx + gap, cy) to Offset(cx + arm, cy),
                Offset(cx, cy - arm) to Offset(cx, cy - gap),
                Offset(cx, cy + gap) to Offset(cx, cy + arm),
            )) {
                drawLine(Color.Black.copy(alpha = 0.45f), a, b, strokeWidth = 3.5.dp.toPx())
                drawLine(Color.White, a, b, strokeWidth = 1.8.dp.toPx())
            }
            // 圆环：黑衬边 + 白环 + 当前色内环 + 中心点
            drawCircle(
                Color.Black.copy(alpha = 0.4f), outR, center,
                style = Stroke(width = 4.5.dp.toPx()),
            )
            drawCircle(Color.White, outR, center, style = Stroke(width = 2.2.dp.toPx()))
            drawCircle(
                Color(viewModel.pickerColor), outR - 4.dp.toPx(), center,
                style = Stroke(width = 3.5.dp.toPx()),
            )
            drawCircle(Color.White, 2.6.dp.toPx(), center)
            drawCircle(
                Color.Black.copy(alpha = 0.6f), 2.6.dp.toPx(), center,
                style = Stroke(width = 1.dp.toPx()),
            )

            // 放大镜（仅取色中）：圆心十字正对采样像素，放大显示其周边
            if (viewModel.pickerLocked) {
                val loupeR = 54.dp.toPx()
                val margin = 14.dp.toPx()
                // 采样点在左上区域时放大镜挪到右上，避免互相遮挡
                val onLeft = cx > loupeR * 2 + margin * 2 || cy > loupeR * 2 + margin * 2
                val lx = if (onLeft) loupeR + margin else size.width - loupeR - margin
                val ly = loupeR + margin + 44.dp.toPx() // 让开右上角重置键
                // 以原图像素为单位放大：目标约 7dp/原图像素。
                // 上限放宽到 24：原图比旧降采样图大几倍，旧上限 10 会让
                // 放大镜里的像素格明显变小。
                val displayPxPerSrcPx = baseRect.width / origW * sc
                val k = if (displayPxPerSrcPx > 0f) {
                    (7.dp.toPx() / displayPxPerSrcPx).coerceIn(1.5f, 24f)
                } else {
                    4f
                }
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    nc.save()
                    val path = android.graphics.Path().apply {
                        addCircle(lx, ly, loupeR, android.graphics.Path.Direction.CW)
                    }
                    nc.clipPath(path)
                    nc.drawColor(android.graphics.Color.BLACK)
                    nc.translate(lx, ly)
                    nc.scale(k, k)
                    nc.translate(-cx, -cy)
                    drawLoupeImage(nc)
                    nc.restore()
                }
                // 放大镜边框 + 中心十字（十字中心即采样像素）
                drawCircle(
                    PcpColors.AccentPurple, loupeR, Offset(lx, ly),
                    style = Stroke(width = 2.5.dp.toPx()),
                )
                val la = 12.dp.toPx()
                val lg = 4.dp.toPx()
                for ((a, b) in listOf(
                    Offset(lx - la, ly) to Offset(lx - lg, ly),
                    Offset(lx + lg, ly) to Offset(lx + la, ly),
                    Offset(lx, ly - la) to Offset(lx, ly - lg),
                    Offset(lx, ly + lg) to Offset(lx, ly + la),
                )) {
                    drawLine(Color.Black.copy(alpha = 0.5f), a, b, strokeWidth = 3.dp.toPx())
                    drawLine(Color.White, a, b, strokeWidth = 1.6.dp.toPx())
                }
                drawCircle(Color.White, 2.2.dp.toPx(), Offset(lx, ly))
            }
        }
    }
}

private fun hexOf(c: Int): String =
    String.format("#%02X%02X%02X", (c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
