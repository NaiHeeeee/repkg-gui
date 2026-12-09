package com.naihe.repkggui.ui.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.naihe.repkggui.core.ThemeMode
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal fun resolveThemeColorScheme(
    preset: ThemeColorPreset,
    isDark: Boolean,
    amoledDark: Boolean = false
): ColorScheme = buildSeedColorScheme(
    seedArgb = preset.seedArgb,
    isDark = isDark,
    amoledDark = amoledDark,
    style = preset.style
)

internal fun resolveThemeColorScheme(
    customAccentArgb: Int?,
    isDark: Boolean,
    amoledDark: Boolean = false
): ColorScheme {
    val preset = findThemeColorPreset(customAccentArgb)
    if (preset != null) {
        return resolveThemeColorScheme(preset, isDark, amoledDark)
    }
    return buildSeedColorScheme(
        seedArgb = requireNotNull(customAccentArgb) or 0xFF000000.toInt(),
        isDark = isDark,
        amoledDark = amoledDark,
        style = null
    )
}

private fun ThemeMode.isDark(systemDark: Boolean): Boolean = when (this) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

internal data class NotificationThemeColors(val accentArgb: Int, val errorArgb: Int) {
    val successArgb: Int get() = accentArgb
}

internal fun resolveNotificationColors(
    themeMode: ThemeMode,
    customAccentArgb: Int?,
    systemDark: Boolean,
    useDynamicColor: Boolean = false,
    dynamicSchemeProvider: ((isDark: Boolean) -> ColorScheme)? = null
): NotificationThemeColors {
    val isDark = themeMode.isDark(systemDark)
    val scheme = if (useDynamicColor && dynamicSchemeProvider != null) {
        adaptDynamicColorScheme(
            systemScheme = dynamicSchemeProvider(isDark),
            isDark = isDark,
            amoledDark = false
        )
    } else {
        resolveThemeColorScheme(customAccentArgb, isDark)
    }
    return NotificationThemeColors(scheme.primary.toArgb(), scheme.error.toArgb())
}

private val RePkgTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 41.sp,
        letterSpacing = (-0.4).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 16.sp
    )
)

val LocalIsDarkTheme = staticCompositionLocalOf { false }

@Composable
fun RePkgTheme(
    themeMode: ThemeMode,
    customAccentArgb: Int?,
    useDynamicColor: Boolean = false,
    amoledDark: Boolean = false,
    animateTransitions: Boolean = true,
    content: @Composable () -> Unit
) {
    val isDark = themeMode.isDark(isSystemInDarkTheme())
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    val targetScheme = remember(isDark, customAccentArgb, useDynamicColor, amoledDark, configuration) {
        if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val systemScheme = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            adaptDynamicColorScheme(systemScheme, isDark = isDark, amoledDark = amoledDark)
        } else {
            resolveThemeColorScheme(customAccentArgb, isDark, amoledDark)
        }
    }

    val colorScheme = animateColorScheme(targetScheme, animate = animateTransitions)

    CompositionLocalProvider(LocalIsDarkTheme provides isDark) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RePkgTypography,
            content = content
        )
    }
}

@Composable
private fun animateColorScheme(target: ColorScheme, animate: Boolean): ColorScheme {
    if (!animate) return target
    val spec = tween<Color>(durationMillis = 240, easing = FastOutSlowInEasing)

    @Composable
    fun Color.animated(label: String): Color = animateColorAsState(
        targetValue = this,
        animationSpec = spec,
        label = label
    ).value

    return target.copy(
        primary = target.primary.animated("theme-primary"),
        onPrimary = target.onPrimary.animated("theme-onPrimary"),
        primaryContainer = target.primaryContainer.animated("theme-primaryContainer"),
        onPrimaryContainer = target.onPrimaryContainer.animated("theme-onPrimaryContainer"),
        secondary = target.secondary.animated("theme-secondary"),
        secondaryContainer = target.secondaryContainer.animated("theme-secondaryContainer"),
        onSecondaryContainer = target.onSecondaryContainer.animated("theme-onSecondaryContainer"),
        tertiary = target.tertiary.animated("theme-tertiary"),
        tertiaryContainer = target.tertiaryContainer.animated("theme-tertiaryContainer"),
        onTertiaryContainer = target.onTertiaryContainer.animated("theme-onTertiaryContainer"),
        background = target.background.animated("theme-background"),
        onBackground = target.onBackground.animated("theme-onBackground"),
        surface = target.surface.animated("theme-surface"),
        onSurface = target.onSurface.animated("theme-onSurface"),
        surfaceVariant = target.surfaceVariant.animated("theme-surfaceVariant"),
        onSurfaceVariant = target.onSurfaceVariant.animated("theme-onSurfaceVariant"),
        surfaceTint = target.surfaceTint.animated("theme-surfaceTint"),
        surfaceContainerLow = target.surfaceContainerLow.animated("theme-surfaceContainerLow"),
        surfaceContainer = target.surfaceContainer.animated("theme-surfaceContainer"),
        surfaceContainerHigh = target.surfaceContainerHigh.animated("theme-surfaceContainerHigh"),
        outline = target.outline.animated("theme-outline"),
        outlineVariant = target.outlineVariant.animated("theme-outlineVariant"),
        error = target.error.animated("theme-error"),
        errorContainer = target.errorContainer.animated("theme-errorContainer"),
        onErrorContainer = target.onErrorContainer.animated("theme-onErrorContainer")
    )
}

internal fun parseHexColorOrNull(raw: String): Int? {
    val cleaned = raw.trim().removePrefix("#")
    if (cleaned.length != 6 || !cleaned.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
        return null
    }
    return (0xFF000000.toInt()) or cleaned.toInt(16)
}

internal fun formatHexRgb(argb: Int): String =
    "#%06X".format(argb and 0xFFFFFF)

internal fun relativeLuminance(color: Color): Float {
    fun linear(channel: Float): Float =
        if (channel <= 0.03928f) channel / 12.92f else ((channel + 0.055f) / 1.055f).pow(2.4f)
    return 0.2126f * linear(color.red) + 0.7152f * linear(color.green) + 0.0722f * linear(color.blue)
}

internal fun contrastRatio(first: Color, second: Color): Float {
    val l1 = relativeLuminance(first)
    val l2 = relativeLuminance(second)
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05f) / (darker + 0.05f)
}

internal fun bestContrastInk(background: Color, darkInk: Color, lightInk: Color): Color =
    if (contrastRatio(background, lightInk) >= contrastRatio(background, darkInk)) lightInk else darkInk
