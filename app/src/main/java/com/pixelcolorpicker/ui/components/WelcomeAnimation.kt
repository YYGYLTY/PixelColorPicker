package com.pixelcolorpicker.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixelcolorpicker.R
import com.pixelcolorpicker.ui.theme.PcpColors
import com.pixelcolorpicker.ui.theme.PcpDecelerate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.mutableIntStateOf

/**
 * 欢迎动画（重新设计版）。
 *
 * 「欢迎使用」逐字从左滑入，随后「PixelColorPicker」逐字弹性弹出，
 * 最后淡入「点击选择图片」提示，持续柔和的逐字波浪 + 呼吸渐染。
 *
 * @param played 是否已播放过（复刻旧版 Fragment 行为：切 tab 回来不重播）
 * @param startDelayMs 开场延迟（与展示框展开动效错开，0 = 立即）
 * @param onPlayed 播放完成回调
 */
@Composable
fun WelcomeAnimation(
    modifier: Modifier = Modifier,
    played: Boolean = false,
    startDelayMs: Long = 0,
    onPlayed: () -> Unit = {},
) {
    val welcomeText = stringResource(R.string.welcome_prefix)   // 欢迎使用
    val appName = "PixelColorPicker"

    // 每个字符的显示进度 0..1
    var welcomeProgress by remember { mutableStateOf(0) }
    var appProgress by remember { mutableStateOf(0) }
    var hintVisible by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (played) {
            // 已播过（切 tab 回来）：直接显示完整状态
            welcomeProgress = welcomeText.length
            appProgress = appName.length
            hintVisible = true
            return@LaunchedEffect
        }
        // 与展示框展开动效错开
        if (startDelayMs > 0) delay(startDelayMs)
        // 「欢迎使用」逐字
        for (i in welcomeText.indices) {
            delay(80)
            welcomeProgress = i + 1
        }
        delay(280)
        // 「PixelColorPicker」逐字（快，弹性弹出）
        for (i in appName.indices) {
            delay(30)
            appProgress = i + 1
        }
        delay(200)
        hintVisible = true
        onPlayed()
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 欢迎行：逐字滑入
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            welcomeText.forEachIndexed { index, ch ->
                AnimatedChar(
                    char = ch.toString(),
                    shown = index < welcomeProgress,
                    durationMs = 400,
                    offsetPx = -30f,
                    fontSizeSp = 20,
                    instant = played,
                )
            }
            appName.forEachIndexed { index, ch ->
                AnimatedChar(
                    char = ch.toString(),
                    shown = index < appProgress,
                    durationMs = 30,
                    offsetPx = -30f,
                    fontSizeSp = 20,
                    instant = played,
                    pop = true,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // 点击提示：逐字波浪 + 天依蓝霓虹发光（只改这一行，欢迎字动画不动）。
        // 用户反馈上一版光太淡：这次大胆拉亮——双层光晕（外层大模糊
        // 天依蓝 + 内层亮青），亮度峰做成尖峰从左边的字流到右边的字，
        // 字面本身也随峰变亮到近白青，整行不再压透明度呼吸。
        val hintAlpha by animateFloatAsState(
            targetValue = if (hintVisible) 1f else 0f,
            animationSpec = tween(500, easing = PcpDecelerate),
            label = "hintAlpha",
        )
        val hintText = stringResource(R.string.display_tap)

        val anim = rememberInfiniteTransition(label = "hintWave")
        // 相位 0→2π 线性循环（约 2.2s 一轮）；正弦本身首尾相接，无跳变
        val phase by anim.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "hintPhase",
        )

        Row(
            modifier = Modifier.alpha(hintAlpha),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            hintText.forEachIndexed { index, ch ->
                // 相邻字相位差 0.85rad；三次方把正弦压成尖峰，
                // 亮峰明显地从左向右逐字流过（呼吸光流动感）。
                val raw = 0.5f + 0.5f * kotlin.math.sin(phase - index * 0.85f)
                val peak = raw * raw * raw
                val wave = raw
                val charModifier = Modifier.graphicsLayer {
                    // 只上下起伏 ±约 1.25dp（总行程 2.5dp），不缩放、不横移
                    translationY = (0.5f - wave) * 2.5.dp.toPx()
                }
                androidx.compose.foundation.layout.Box(modifier = charModifier) {
                    // 外层光晕：大模糊天依蓝，峰值时 alpha 拉满
                    Text(
                        text = ch.toString(),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Bold,
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color(0xFF39C5BB)
                                    .copy(alpha = 0.55f + 0.45f * peak),
                                offset = androidx.compose.ui.geometry.Offset.Zero,
                                blurRadius = 34f + 30f * peak,
                            ),
                        ),
                        color = Color(0xFF39C5BB).copy(alpha = 0.35f + 0.40f * peak),
                    )
                    // 内层亮字：亮青→近白青随峰流动，带一层紧致光晕
                    Text(
                        text = ch.toString(),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.Bold,
                            shadow = androidx.compose.ui.graphics.Shadow(
                                color = Color(0xFF5FF2E2)
                                    .copy(alpha = 0.65f + 0.35f * peak),
                                offset = androidx.compose.ui.geometry.Offset.Zero,
                                blurRadius = 14f + 14f * peak,
                            ),
                        ),
                        color = androidx.compose.ui.graphics.lerp(
                            Color(0xFF39C5BB),
                            Color(0xFFD8FFFA),
                            0.25f + peak * 0.75f,
                        ),
                    )
                }
            }
        }
    }
}

/** 单个字符的滑入/弹出动画（Animatable + graphicsLayer：动画期间只重绘、不重组）。 */
@Composable
private fun AnimatedChar(
    char: String,
    shown: Boolean,
    durationMs: Int,
    offsetPx: Float,
    fontSizeSp: Int,
    instant: Boolean = false,
    pop: Boolean = false,
) {
    val alphaAnim = remember { Animatable(0f) }
    val offsetAnim = remember { Animatable(offsetPx) }
    val scaleAnim = remember { Animatable(if (pop && !instant) 0.4f else 1f) }
    LaunchedEffect(shown) {
        if (shown) {
            if (instant) {
                // 已播放过（切 tab 回来）：直接显示，不播动画
                alphaAnim.snapTo(1f)
                offsetAnim.snapTo(0f)
                scaleAnim.snapTo(1f)
            } else {
                launch { alphaAnim.animateTo(1f, tween(durationMs, easing = PcpDecelerate)) }
                launch { offsetAnim.animateTo(0f, tween(durationMs, easing = PcpDecelerate)) }
                if (pop) {
                    launch {
                        // 弹性弹出（轻微过冲，活泼但不夸张）
                        scaleAnim.animateTo(
                            1f,
                            spring(dampingRatio = 0.45f, stiffness = 600f),
                        )
                    }
                }
            }
        }
    }
    Text(
        text = char,
        color = PcpColors.TextPrimary,
        fontSize = fontSizeSp.sp,
        fontWeight = FontWeight.Normal,
        modifier = Modifier.graphicsLayer {
            this.alpha = alphaAnim.value
            translationX = offsetAnim.value
            scaleX = scaleAnim.value
            scaleY = scaleAnim.value
        },
    )
}