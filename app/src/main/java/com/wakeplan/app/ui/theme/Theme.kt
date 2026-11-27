package com.wakeplan.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

/**
 * Wake Plan — Material 3 Theme
 * 严格映射 `design/colors_and_type.css` 的 wp 令牌
 *
 * 使用：
 * ```kotlin
 * WakePlanTheme {
 *   Surface { Text("hi", color = MaterialTheme.colorScheme.primary) }
 * }
 * ```
 */

private val DarkColors = darkColorScheme(
    primary = WpPrimaryDark,
    onPrimary = WpTextInverseDark,
    primaryContainer = WpPrimaryDarkSurface,
    onPrimaryContainer = WpPrimaryDark,

    secondary = WpTextSecondaryDark,
    onSecondary = WpTextInverseDark,

    tertiary = WpTextTertiaryDark,
    onTertiary = WpTextPrimaryDark,

    background = WpBgDark,
    onBackground = WpTextPrimaryDark,

    surface = WpBgCardDark,
    onSurface = WpTextPrimaryDark,
    surfaceVariant = WpBgOverlayDark,
    onSurfaceVariant = WpTextSecondaryDark,

    surfaceContainerLowest = WpBgDark,
    surfaceContainerLow = WpBgElevatedDark,
    surfaceContainer = WpBgOverlayDark,
    surfaceContainerHigh = WpBgInputDark,
    surfaceContainerHighest = WpBgInputDark,

    outline = WpBorderStrongDark,
    outlineVariant = WpBorderDark,

    error = WpErrorDark,
    onError = WpTextInverseDark,
)

@Composable
fun WakePlanTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = DarkColors,
        typography = WpTypography,
        shapes = WpShapes,
        content = content,
    )
}
