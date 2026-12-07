package com.wakeplan.app.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Wake Plan — 动效令牌
 *
 * 来源：`.superdesign/init/theme.md` §9 Motion
 * 480ms fade-in-up + 80ms stagger，跟 design HTML `wp-animate-in` 类一致。
 */
object WpMotion {
    const val FAST = 160
    const val NORMAL = 260
    const val SLOW = 380
    const val FADE_IN_UP = 480
    const val STAGGER_MS = 80L
    const val FILL_WIDTH_SPRING = 680

    /** 【审查修复】错峰档位上限 —— 规范只给 0/80/160/240/320/400 六档，
     *  原先 index 线性增长，第 20 个任务要等 1.6s 才出现 */
    const val MAX_STAGGER_INDEX = 5

    /** 入场位移量（设计稿固定 16dp，不是按高度取比例） */
    val FADE_IN_UP_OFFSET = 16.dp

    /** 规范里的 back-out 曲线 */
    val Emphasized = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
}

/**
 * 系统「移除动画」开关 —— 【审查修复】
 *
 * 原先全仓没有任何地方读它，开了该选项的用户仍会看到无限脉冲与入场动画。
 */
@Composable
fun rememberIsReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        // 系统「移除动画」开关（动画时长缩放为 0）
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        )
        scale == 0f
    }
}

/**
 * 错峰 fade-in-up 容器 — 列表/卡片列表入场用
 *
 * 用法：
 * ```
 * WpAnimateInContainer(index = 2) {
 *     PlanCard(...)
 * }
 * ```
 *
 * - 列表项默认用 80ms 错峰（第 0 个 0ms，第 1 个 80ms，第 2 个 160ms...，最多 6 档）
 * - visible 用 rememberSaveable（v0.4.1）：滚动划出再划入不重播 480ms 动画，
 *   只有初次进入屏幕（或重新导航回来）才播
 *
 * 【审查修复 v0.6.1】
 * - 原先用 AnimatedVisibility：不可见时内容不参与组合 → 高度为 0 → 列表里卡片
 *   一张张「长出来」，每出现一张就把下方内容顶下去。改成 alpha + 位移（graphicsLayer），
 *   始终占位，不产生布局跳动。
 * - 位移量用固定 16dp（设计稿值），原先是 fullHeight / 6，高卡片位移明显大于矮卡片。
 * - 尊重系统「移除动画」。
 */
@Composable
fun WpAnimateInContainer(
    index: Int = 0,
    delayMs: Long = WpMotion.STAGGER_MS,
    durationMs: Int = WpMotion.FADE_IN_UP,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberIsReducedMotion()
    // rememberSaveable：滚出视口再回来不重播
    var played by rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (played) 1f else 0f) }

    LaunchedEffect(Unit) {
        if (played) return@LaunchedEffect
        if (reduceMotion) {
            progress.snapTo(1f)
        } else {
            val capped = index.coerceIn(0, WpMotion.MAX_STAGGER_INDEX)
            if (capped > 0) delay(capped * delayMs)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = durationMs,
                    easing = WpMotion.Emphasized,
                ),
            )
        }
        played = true
    }

    Box(
        modifier = Modifier.graphicsLayer {
            alpha = progress.value
            if (!reduceMotion) {
                translationY = (1f - progress.value) * WpMotion.FADE_IN_UP_OFFSET.toPx()
            }
        }
    ) {
        content()
    }
}
