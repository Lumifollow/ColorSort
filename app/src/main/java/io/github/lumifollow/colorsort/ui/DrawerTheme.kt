package io.github.lumifollow.colorsort.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import com.itos.coui.theme.CouiPresets
import com.itos.coui.theme.CouiTheme
import com.itos.coui.theme.LocalCouiDarkTheme

/**
 * 采用 COUI 原生色板：
 * 页面底色 = CouiPresets.background（浅色 #F0F1F2 / 深色纯黑），
 * 卡片/分组 = CouiPresets.card（浅色纯白 / 深色 10% 白），不再用动态取色把两者混成同一色。
 * 外层 MaterialTheme 也同步成同一套原生色板，保证 Material Text/Icon 颜色一致。
 */
@Composable
fun DrawerTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val native = if (dark) CouiPresets.Dark else CouiPresets.Light
    val inverse = if (dark) CouiPresets.Light else CouiPresets.Dark
    val colors = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = native.accent,
        onPrimary = native.onAccent,
        primaryContainer = native.container,
        onPrimaryContainer = native.onSurface,
        inversePrimary = inverse.accent,
        secondary = native.onSurfaceVariant,
        onSecondary = native.surface,
        secondaryContainer = native.container,
        onSecondaryContainer = native.onSurface,
        tertiary = native.accentOnSurface,
        onTertiary = native.onAccent,
        tertiaryContainer = native.surface,
        onTertiaryContainer = native.onSurface,
        background = native.background,
        onBackground = native.onSurface,
        surface = native.surface,
        onSurface = native.onSurface,
        surfaceVariant = native.container,
        onSurfaceVariant = native.onSurfaceVariant,
        surfaceTint = Color.Transparent,
        inverseSurface = inverse.surface,
        inverseOnSurface = inverse.onSurface,
        outline = native.onSurfaceVariant,
        outlineVariant = native.outlineVariant,
        surfaceBright = native.container,
        surfaceDim = native.background,
        surfaceContainer = native.background,
        surfaceContainerLow = native.surface,
        surfaceContainerLowest = native.background,
        surfaceContainerHigh = native.container,
        surfaceContainerHighest = native.container
    )
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(
            LocalCouiDarkTheme provides dark,
            LocalContentColor provides colors.onBackground
        ) {
            CouiTheme(darkTheme = dark, content = content)
        }
    }
}
