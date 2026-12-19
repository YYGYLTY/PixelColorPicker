package com.pixelcolorpicker.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/**
 * 快速定位滑块（垂直 / 水平通用）：
 *  - 按下 / 拖动 → 按比例跳转到对应滚动位置（两个方向都能拖）
 *  - thumb 大小反映视口占内容的比例，thumb 中心跟随手指
 *  - 按下 / 拖动时 thumb 轻微放大（150ms），松开复原
 *  - fraction / thumbFraction 为 lambda，在绘制阶段读取（自动订阅滚动状态）
 *
 * [修「编码页小滑杆拖不动」] 旧实现叠了两个 pointerInput：
 * detectTapGestures（按下放大 + 消费点击防穿透）与 detectDragGestures
 * 互相竞争同一串指针事件，tap 检测会等 up / 消费事件，drag 经常
 * 拿不到完整手势（编码页 seek 又是异步 scrollToItem，更容易被打断），
 * 表现为滑杆按了没反应或拖一半停住。改为单一手势：down 立即 seek，
 * move 持续 seek 并消费，up/cancel 复原，不再有竞争。
 */
@Composable
fun QuickBar(
    fraction: () -> Float,
    thumbFraction: () -> Float,
    onSeek: (Float) -> Unit,
    vertical: Boolean,
    modifier: Modifier = Modifier,
) {
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
    val thumbColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f)

    // 按下（拖动或长按）时 thumb 轻微放大
    var pressed by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(
        targetValue = if (pressed) 1.6f else 1f,
        animationSpec = tween(150),
        label = "thumbScale",
    )
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentThumbFraction by rememberUpdatedState(thumbFraction)

    Box(
        modifier = modifier
            .clipToBounds()
            .pointerInput(vertical) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    down.consume()
                    currentOnSeek(
                        seekRatio(down.position, size, vertical, currentThumbFraction()),
                    )
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            change.consume()
                            currentOnSeek(
                                seekRatio(
                                    change.position, size, vertical,
                                    currentThumbFraction(),
                                ),
                            )
                        }
                    } finally {
                        pressed = false
                    }
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val trackW = 4.dp.toPx()
            // thumb 比轨道略粗（1.5×），按下再轻微放大
            val tw = trackW * 1.5f * thumbScale
            if (vertical) {
                val cx = size.width / 2f
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(cx - trackW / 2f, 0f),
                    size = Size(trackW, size.height),
                    cornerRadius = CornerRadius(trackW / 2f),
                )
                val tf = thumbFraction().coerceIn(0.04f, 1f)
                val thumbH = (size.height * tf).coerceAtLeast(trackW)
                val sf = fraction().coerceIn(0f, 1f)
                val thumbTop = (size.height - thumbH) * sf
                drawRoundRect(
                    color = thumbColor,
                    topLeft = Offset(cx - tw / 2f, thumbTop),
                    size = Size(tw, thumbH),
                    cornerRadius = CornerRadius(tw / 2f),
                )
            } else {
                val cy = size.height / 2f
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, cy - trackW / 2f),
                    size = Size(size.width, trackW),
                    cornerRadius = CornerRadius(trackW / 2f),
                )
                val tf = thumbFraction().coerceIn(0.04f, 1f)
                val thumbW = (size.width * tf).coerceAtLeast(trackW)
                val sf = fraction().coerceIn(0f, 1f)
                val thumbLeft = (size.width - thumbW) * sf
                drawRoundRect(
                    color = thumbColor,
                    topLeft = Offset(thumbLeft, cy - tw / 2f),
                    size = Size(thumbW, tw),
                    cornerRadius = CornerRadius(tw / 2f),
                )
            }
        }
    }
}

/**
 * 手指位置 → 滚动比例：以 thumb 中心对齐手指为准，
 * 与绘制公式 thumbTop = (track - thumbLen) * fraction 互逆，
 * 抓着 thumb 拖时 thumb 不跳、拖到两端正好是 0 / 1。
 * （旧公式 pos/trackLen 与绘制不一致，抓 thumb 中心也会跳一截。）
 */
private fun seekRatio(
    pos: Offset,
    size: IntSize,
    vertical: Boolean,
    thumbFraction: Float,
): Float {
    val track = if (vertical) size.height.toFloat() else size.width.toFloat()
    if (track <= 0f) return 0f
    val thumbLen = (track * thumbFraction.coerceIn(0.04f, 1f)).coerceAtMost(track)
    val travel = track - thumbLen
    val p = if (vertical) pos.y else pos.x
    if (travel <= 0f) return (p / track).coerceIn(0f, 1f)
    return ((p - thumbLen / 2f) / travel).coerceIn(0f, 1f)
}
