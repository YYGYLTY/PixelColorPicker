package com.pixelcolorpicker.ui.components



import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.pixelcolorpicker.R
import com.pixelcolorpicker.ui.Tab
import com.pixelcolorpicker.ui.icons.AppIcons

/**
 * 底部悬浮导航栏（毛玻璃风格）。
 *
 * 半透明渐变底 + 发光细边框 + 阴影，选中项带缩放与颜色动画。
 */
@Composable
fun BottomNav(
    current: Tab,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = listOf(
        NavItem(Tab.Home, R.string.tab_home) { tint, size ->
            Icon(AppIcons.Home, contentDescription = null, tint = tint, modifier = Modifier.size(size))
        },
        NavItem(Tab.Palette, R.string.tab_palette) { tint, size ->
            Icon(AppIcons.Palette, contentDescription = null, tint = tint, modifier = Modifier.size(size))
        },
        NavItem(Tab.Code, R.string.tab_code) { tint, _ ->
            // 旧版「编码」图标（复刻）；20dp 视觉对齐其他 24dp 图标
            Icon(
                painter = painterResource(R.drawable.old_ic_code),
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
        },
        NavItem(Tab.About, R.string.tab_about) { tint, size ->
            Icon(AppIcons.About, contentDescription = null, tint = tint, modifier = Modifier.size(size))
        },
    )

    val shape = RoundedCornerShape(28.dp)
    val surface = MaterialTheme.colorScheme.surface
    // [磨砂玻璃 修复] RenderEffect 加在整个 Row 上会把图标和文字一起模糊掉
    // （上一版就犯了这个错，整条导航栏都是糊的）。
    // 正确做法：拆成「背景层（半透明）」+「内容层（清晰）」两层叠加。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp),
    ) {
        // ---- 背景层（保持半透明）----
        // [修条纹 bug 第三次 / 根因] 之前那条条状亮带的真正来源是 shadow：
        //   shadow(18.dp, clip=false) 会在形状外侧画多层投影，投影是「暗」的，
        //   而这层背景又是半透明的（alpha 0.42~0.58），暗影就从半透明区域里
        //   透出来，被圆角/内容层切割成一条条明暗带 —— 浅色底上最明显。
        // 解决：保留半透明观感，但彻底去掉 shadow（它是条纹的唯一来源），
        // 改用单层渐变 + 细描边来表达边界。不再使用 RenderEffect/glowBorder。
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            surface.copy(alpha = 0.55f),
                            surface.copy(alpha = 0.72f),
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
                    shape = shape,
                ),
        )
        // ---- 内容层：图标与文字完全清晰 ----
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                NavBarItem(
                    item = item,
                    selected = item.tab == current,
                    onClick = { onSelect(item.tab) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private data class NavItem(
    val tab: Tab,
    val labelRes: Int,
    val icon: @Composable (tint: Color, size: androidx.compose.ui.unit.Dp) -> Unit,
)

@Composable
private fun NavBarItem(
    item: NavItem,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(220),
        label = "navTint",
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.12f else 1f,
        animationSpec = tween(220),
        label = "navScale",
    )
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            contentAlignment = Alignment.Center,
        ) {
            item.icon(tint, 24.dp)
        }
        Text(
            text = stringResource(item.labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = tint,
        )
    }
}