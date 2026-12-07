package com.naihe.repkggui.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.naihe.repkggui.core.ThemeMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal fun resolveThemeColorScheme(
    customAccentArgb: Int?,
    isDark: Boolean,
    amoledDark: Boolean = false
): ColorScheme {
    val useAmoled = isDark && amoledDark
    val preset = findThemeColorPreset(customAccentArgb)
    if (preset != null) {
        val standardBase = when {
            !isDark -> LightScheme
            preset.argb == null -> ClaudeDarkBase
            else -> DarkScheme
        }
        return preset.applyTo(
            base = if (useAmoled) AmoledDarkScheme else standardBase,
            isDark = isDark,
            darkContainerBase = standardBase.surfaceContainerHigh
        )
    }
    return deriveSeedColorScheme(
        seed = Color(requireNotNull(customAccentArgb) or 0xFF000000.toInt()),
        isDark = isDark,
        fallback = if (useAmoled) AmoledDarkScheme else resolveThemeColorScheme(null, isDark)
    )
}

internal val LightPalette get() = ThemePalettes.light
internal val DarkPalette get() = ThemePalettes.dark

private object ThemePalettes {
    val light = lightExtendColors()
    val dark = darkExtendColors()
}

private val LightScheme = with(LightPalette) {
    lightColorScheme(
        secondary = gray9,
        onSecondary = Color.White,
        tertiary = gray8,
        onTertiary = Color.White,
        onBackground = gray10,
        onSurface = gray10,
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color.White,
        surfaceContainer = Color.White,
        surfaceContainerHigh = gray2,
        surfaceContainerHighest = gray3,
        surfaceVariant = gray3,
        onSurfaceVariant = gray8,
        outline = gray8,
        outlineVariant = gray4,
        error = red7,
        onError = Color.White,
        errorContainer = red1,
        onErrorContainer = red9
    )
}

private val DarkScheme = with(DarkPalette) {
    darkColorScheme(
        secondary = gray9,
        onSecondary = gray1,
        tertiary = gray8,
        onTertiary = gray1,
        background = gray1,
        onBackground = gray10,
        surface = gray1,
        surfaceTint = gray1,
        onSurface = gray10,
        surfaceContainerLowest = gray1,
        surfaceContainerLow = gray2,
        surfaceContainer = gray2,
        surfaceContainerHigh = gray2,
        surfaceContainerHighest = gray3,
        surfaceVariant = gray3,
        onSurfaceVariant = gray8,
        outline = gray8,
        outlineVariant = gray4,
        error = red6,
        onError = gray1,
        errorContainer = red2,
        onErrorContainer = red10
    )
}

private val AmoledDarkScheme = DarkScheme.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceTint = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF111113),
    surfaceContainer = Color(0xFF111113),
    surfaceContainerHigh = Color(0xFF1A1A1D),
    surfaceContainerHighest = Color(0xFF222226),
    surfaceVariant = Color(0xFF1A1A1D),
    outlineVariant = Color(0xFF2E2E32)
)

private val ClaudeDarkBase = with(DarkPalette) {
    val warmth = Color(0xFF4D271A)
    val background = lerp(gray1, warmth, 0.10f)
    val card = lerp(gray2, warmth, 0.10f)
    val raised = lerp(gray3, warmth, 0.10f)
    DarkScheme.copy(
        background = background,
        surface = background,
        surfaceTint = background,
        surfaceContainerLowest = background,
        surfaceContainerLow = card,
        surfaceContainer = card,
        surfaceContainerHigh = card,
        surfaceContainerHighest = raised,
        surfaceVariant = raised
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
    systemDark: Boolean
): NotificationThemeColors {
    val scheme = resolveThemeColorScheme(customAccentArgb, themeMode.isDark(systemDark))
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
    amoledDark: Boolean = false,
    content: @Composable () -> Unit
) {
    val isDark = themeMode.isDark(isSystemInDarkTheme())
    val extendColors = if (isDark) DarkPalette else LightPalette

    val colorScheme = remember(isDark, customAccentArgb, amoledDark) {
        resolveThemeColorScheme(customAccentArgb, isDark, amoledDark)
    }

    CompositionLocalProvider(
        LocalIsDarkTheme provides isDark,
        LocalExtendColors provides extendColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RePkgTypography,
            content = content
        )
    }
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

internal fun deriveSeedColorScheme(
    seed: Color,
    isDark: Boolean,
    fallback: ColorScheme = resolveThemeColorScheme(null, isDark)
): ColorScheme {
    val hsl = rgbToHsl(seed)
    val hue = hsl[0]
    val accentSat = hsl[1].coerceIn(0f, 0.78f)
    val primary = ensureReadablePrimary(hue, accentSat, isDark, fallback)
    val primaryContainer = if (isDark) {
        hslToColor(hue, (accentSat * 0.68f).coerceAtMost(0.55f), 0.25f)
    } else {
        hslToColor(hue, (accentSat * 0.78f).coerceAtMost(0.68f), 0.90f)
    }
    return fallback.copy(
        primary = primary,
        onPrimary = bestContrastInk(primary, Color.Black, Color.White),
        primaryContainer = primaryContainer,
        onPrimaryContainer = bestContrastInk(primaryContainer, Color.Black, Color.White)
    )
}

internal fun colorSaturation(color: Color): Float {
    val maxC = max(color.red, max(color.green, color.blue))
    val minC = min(color.red, min(color.green, color.blue))
    return if (maxC <= 0f) 0f else (maxC - minC) / maxC
}

internal fun rgbToHsl(color: Color): FloatArray {
    val r = color.red
    val g = color.green
    val b = color.blue
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val l = (maxC + minC) / 2f
    val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
    val h = when {
        delta == 0f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    return floatArrayOf(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

internal fun hslToColor(hue: Float, saturation: Float, lightness: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val l = lightness.coerceIn(0f, 1f)
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = l - c / 2f
    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(
        red = (r1 + m).coerceIn(0f, 1f),
        green = (g1 + m).coerceIn(0f, 1f),
        blue = (b1 + m).coerceIn(0f, 1f),
        alpha = 1f
    )
}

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

private fun ensureReadablePrimary(
    hue: Float,
    saturation: Float,
    isDark: Boolean,
    fallback: ColorScheme
): Color {
    val targetInk = if (isDark) Color.Black else Color.White
    val minContrast = 4.6f
    var lightness = if (isDark) 0.72f else 0.43f
    var candidate = hslToColor(hue, saturation, lightness)
    repeat(18) {
        if (contrastRatio(candidate, targetInk) >= minContrast &&
            contrastRatio(candidate, fallback.background) >= minContrast &&
            contrastRatio(candidate, fallback.surfaceContainerLow) >= minContrast
        ) {
            return candidate
        }
        lightness = if (isDark) (lightness + 0.02f).coerceAtMost(0.88f) else (lightness - 0.02f).coerceAtLeast(0.22f)
        candidate = hslToColor(hue, saturation, lightness)
    }
    return candidate
}
