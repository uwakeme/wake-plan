package com.wakeplan.app.ui.common

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wakeplan.app.ui.theme.WpBgElevatedDark

/**
 * 底部 Tab 栏
 *
 * 【审查修复 v0.6.1】
 * - 背景改为规范里的不透明 #121A2C：原先是 70%→90% 渐变且无模糊，
 *   列表滚过时文字直接透出来，底部一条更浑。
 * - 恢复按下涟漪：原先 indication = null，按下完全没有反馈。
 * - 补上原型里的金色滑动 pill 指示器（原先只有图标背后一个圆底）。
 */
@Composable
fun WakePlanBottomBar(
    currentRoute: String?,
    onTabClick: (route: String) -> Unit,
    tabs: List<BottomTabItem>,
    modifier: Modifier = Modifier,
) {
    val selectedIndex = tabs.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(WpBgElevatedDark)
    ) {
        // 顶部边框 0.5dp border-strong
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(0.5.dp)
                .background(MaterialTheme.colorScheme.outlineVariant)
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .height(60.dp)
        ) {
            // 滑动 pill：宽度按 tab 均分，位置随选中项动画
            val tabWidth = maxWidth / tabs.size.coerceAtLeast(1)
            val pillWidth = 18.dp
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex + tabWidth / 2 - pillWidth / 2,
                animationSpec = tween(
                    durationMillis = WpMotion.NORMAL,
                    easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f),
                ),
                label = "tabIndicator",
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(x = indicatorOffset)
                    .width(pillWidth)
                    .height(3.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val selected = currentRoute == tab.route
                    BottomTabCell(
                        tab = tab,
                        selected = selected,
                        onClick = { onTabClick(tab.route) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.BottomTabCell(
    tab: BottomTabItem,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconScale by animateFloatAsState(
        targetValue = if (selected) 1.05f else 1f,
        animationSpec = tween(durationMillis = WpMotion.FAST),
        label = "iconScale"
    )
    // 未选中：灰色图标；选中：金色图标
    val iconColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.tertiary
    }
    val textColor = iconColor

    Box(
        modifier = modifier
            .fillMaxHeight()
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = tab.contentDescription ?: tab.label
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                        else androidx.compose.ui.graphics.Color.Transparent
                    ),
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier
                        .size(22.dp)
                        .scale(iconScale),
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = tab.label,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                color = textColor,
            )
        }
    }
}

data class BottomTabItem(
    val route: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val contentDescription: String? = null,
)
