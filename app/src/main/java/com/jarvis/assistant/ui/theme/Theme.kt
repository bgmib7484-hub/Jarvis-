package com.jarvis.assistant.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.jarvis.assistant.data.ThemeMode

private val JarvisBlackScheme = darkColorScheme(
    primary = PureWhite,
    onPrimary = PureBlack,
    primaryContainer = GraphiteSurface,
    onPrimaryContainer = PureWhite,
    secondary = SilverText,
    onSecondary = PureBlack,
    secondaryContainer = CharcoalSurface,
    onSecondaryContainer = PureWhite,
    tertiary = MidGray,
    onTertiary = PureWhite,
    background = PureBlack,
    onBackground = PureWhite,
    surface = PureBlack,
    onSurface = PureWhite,
    surfaceVariant = ObsidianSurface,
    onSurfaceVariant = SilverText,
    surfaceContainerLowest = PureBlack,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = CharcoalSurface,
    surfaceContainerHigh = GraphiteSurface,
    surfaceContainerHighest = SlateBorder,
    outline = SlateBorder,
    outlineVariant = CharcoalSurface,
    error = PureWhite,
    onError = PureBlack
)

private val JarvisWhiteScheme = lightColorScheme(
    primary = PureBlack,
    onPrimary = PureWhite,
    primaryContainer = CloudSurface,
    onPrimaryContainer = PureBlack,
    secondary = CharcoalText,
    onSecondary = PureWhite,
    secondaryContainer = SoftWhite,
    onSecondaryContainer = PureBlack,
    tertiary = MidGray,
    onTertiary = PureWhite,
    background = PureWhite,
    onBackground = PureBlack,
    surface = PureWhite,
    onSurface = PureBlack,
    surfaceVariant = SoftWhite,
    onSurfaceVariant = CharcoalText,
    surfaceContainerLowest = PureWhite,
    surfaceContainerLow = SoftWhite,
    surfaceContainer = CloudSurface,
    surfaceContainerHigh = MistBorder,
    surfaceContainerHighest = MistBorder,
    outline = MistBorder,
    outlineVariant = CloudSurface,
    error = PureBlack,
    onError = PureWhite
)

@Composable
fun JarvisTheme(
    themeMode: ThemeMode = ThemeMode.BLACK,
    content: @Composable () -> Unit
) {
    val colorScheme = if (themeMode == ThemeMode.BLACK) JarvisBlackScheme else JarvisWhiteScheme
    val isLight = themeMode == ThemeMode.WHITE

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val barColor = colorScheme.background.toArgb()
            @Suppress("DEPRECATION")
            window.statusBarColor = barColor
            @Suppress("DEPRECATION")
            window.navigationBarColor = barColor
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = isLight
            controller.isAppearanceLightNavigationBars = isLight
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = JarvisTypography,
        content = content
    )
}
