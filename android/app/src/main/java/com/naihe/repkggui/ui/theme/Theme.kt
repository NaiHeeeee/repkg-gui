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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.naihe.repkggui.core.ThemeMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// Warm Terracotta tokens mirrored verbatim from desktop src/css/styles.css
val TerracottaLightBg = Color(0xFFF5F3EC)
val TerracottaLightSurface = Color(0xFFFCFBF7)
val TerracottaLightSurfaceVariant = Color(0xFFEBE7DC)
val TerracottaLightBorder = Color(0xFFDCD6C8)
val TerracottaLightTextPrimary = Color(0xFF1F1E1B)
val TerracottaLightTextSecondary = Color(0xFF5C5850)
val TerracottaLightAccent = Color(0xFFB8502E)
val TerracottaLightAccentDark = Color(0xFFA84524)
val TerracottaLightAccentContainer = Color(0xFFF6DFD5)
val TerracottaLightDanger = Color(0xFFB8332A)

val TerracottaDarkBg = Color(0xFF191817)
val TerracottaDarkSurface = Color(0xFF22211F)
val TerracottaDarkSurfaceVariant = Color(0xFF2D2B28)
val TerracottaDarkBorder = Color(0xFF3A3733)
val TerracottaDarkTextPrimary = Color(0xFFECE9E2)
val TerracottaDarkTextSecondary = Color(0xFFA8A39A)
val TerracottaDarkAccent = Color(0xFFD97757)
val TerracottaDarkAccentBright = Color(0xFFE38B6D)
val TerracottaDarkAccentContainer = Color(0xFF47271C)
val TerracottaDarkDanger = Color(0xFFEE7E74)

data class ThemeColorPreset(
    val id: String,
    val argb: Int?,
    val previewColor: Color
)

val ThemeColorPresets: List<ThemeColorPreset> = listOf(
    ThemeColorPreset("terracotta", null, TerracottaLightAccent),
    ThemeColorPreset("cobalt", 0xFF2B6CB0.toInt(), Color(0xFF2B6CB0)),
    ThemeColorPreset("sage", 0xFF2F7D57.toInt(), Color(0xFF2F7D57)),
    ThemeColorPreset("iris", 0xFF6D4CC2.toInt(), Color(0xFF6D4CC2)),
    ThemeColorPreset("rose", 0xFFC2436B.toInt(), Color(0xFFC2436B)),
    ThemeColorPreset("amber", 0xFFB7791F.toInt(), Color(0xFFB7791F)),
    ThemeColorPreset("teal", 0xFF1F7A8C.toInt(), Color(0xFF1F7A8C))
)

private val WarmTerracottaLightScheme = lightColorScheme(
    primary = TerracottaLightAccent,
    onPrimary = Color(0xFFFCFBF7),
    primaryContainer = TerracottaLightAccentContainer,
    onPrimaryContainer = Color(0xFF3E1406),
    secondary = Color(0xFF7B5749),
    onSecondary = Color(0xFFFCFBF7),
    secondaryContainer = TerracottaLightSurfaceVariant,
    onSecondaryContainer = TerracottaLightTextPrimary,
    tertiary = TerracottaLightAccentDark,
    background = TerracottaLightBg,
    onBackground = TerracottaLightTextPrimary,
    surface = TerracottaLightBg,
    onSurface = TerracottaLightTextPrimary,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = TerracottaLightSurface,
    surfaceContainer = TerracottaLightSurface,
    surfaceContainerHigh = TerracottaLightSurfaceVariant,
    surfaceContainerHighest = Color(0xFFE2DDD0),
    surfaceVariant = TerracottaLightSurfaceVariant,
    onSurfaceVariant = TerracottaLightTextSecondary,
    outline = TerracottaLightBorder,
    outlineVariant = Color(0xFFE6E1D5),
    error = TerracottaLightDanger,
    onError = Color.White
)

private val WarmTerracottaDarkScheme = darkColorScheme(
    primary = TerracottaDarkAccent,
    onPrimary = Color(0xFF1F110C),
    primaryContainer = TerracottaDarkAccentContainer,
    onPrimaryContainer = Color(0xFFFFDBD0),
    secondary = TerracottaDarkAccentBright,
    onSecondary = Color(0xFF291710),
    secondaryContainer = TerracottaDarkSurfaceVariant,
    onSecondaryContainer = TerracottaDarkTextPrimary,
    tertiary = TerracottaDarkAccentBright,
    background = TerracottaDarkBg,
    onBackground = TerracottaDarkTextPrimary,
    surface = TerracottaDarkBg,
    onSurface = TerracottaDarkTextPrimary,
    surfaceContainerLowest = Color(0xFF141312),
    surfaceContainerLow = TerracottaDarkSurface,
    surfaceContainer = TerracottaDarkSurface,
    surfaceContainerHigh = TerracottaDarkSurfaceVariant,
    surfaceContainerHighest = Color(0xFF35322F),
    surfaceVariant = TerracottaDarkSurfaceVariant,
    onSurfaceVariant = TerracottaDarkTextSecondary,
    outline = TerracottaDarkBorder,
    outlineVariant = Color(0xFF2E2C28),
    error = TerracottaDarkDanger,
    onError = Color(0xFF3C0E0A)
)

private val RePkgTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.4).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

val LocalIsDarkTheme = staticCompositionLocalOf { false }

@Composable
fun RePkgTheme(
    themeMode: ThemeMode,
    customAccentArgb: Int?,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = remember(isDark, customAccentArgb) {
        when {
            customAccentArgb != null -> deriveSeedColorScheme(
                seed = Color(customAccentArgb or 0xFF000000.toInt()),
                isDark = isDark
            )
            isDark -> WarmTerracottaDarkScheme
            else -> WarmTerracottaLightScheme
        }
    }

    CompositionLocalProvider(LocalIsDarkTheme provides isDark) {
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
    fallback: ColorScheme = if (isDark) WarmTerracottaDarkScheme else WarmTerracottaLightScheme
): ColorScheme {
    val hsl = rgbToHsl(seed)
    val hue = hsl[0]
    val accentSat = hsl[1].coerceIn(0.42f, 0.78f)
    val secondaryHue = (hue + 24f) % 360f
    val tertiaryHue = (hue + 328f) % 360f
    val neutralSat = (accentSat * 0.16f).coerceIn(0.05f, 0.12f)

    return if (isDark) {
        val primary = ensureReadablePrimary(hue, accentSat, 0.73f, isDark = true)
        val onPrimary = bestContrastInk(primary, hslToColor(hue, 0.45f, 0.11f), Color.White)
        val primaryContainer = hslToColor(hue, (accentSat * 0.72f).coerceIn(0.30f, 0.58f), 0.27f)
        val onPrimaryContainer = hslToColor(hue, 0.80f, 0.92f)
        val secondary = hslToColor(secondaryHue, (accentSat * 0.60f).coerceIn(0.24f, 0.52f), 0.76f)
        val onSecondary = bestContrastInk(secondary, hslToColor(secondaryHue, 0.40f, 0.12f), Color.White)
        val secondaryContainer = hslToColor(secondaryHue, (neutralSat * 1.8f).coerceIn(0.10f, 0.24f), 0.23f)
        val onSecondaryContainer = hslToColor(hue, 0.18f, 0.92f)
        val tertiary = hslToColor(tertiaryHue, (accentSat * 0.65f).coerceIn(0.28f, 0.58f), 0.74f)
        val bg = hslToColor(hue, neutralSat, 0.09f)
        val surfaceLow = hslToColor(hue, neutralSat, 0.13f)
        val surfaceMid = hslToColor(hue, neutralSat, 0.16f)
        val surfaceHigh = hslToColor(hue, neutralSat, 0.20f)
        val surfaceHighest = hslToColor(hue, neutralSat, 0.24f)
        val onSurface = hslToColor(hue, 0.12f, 0.92f)
        val onSurfaceVariant = hslToColor(hue, 0.12f, 0.72f)
        darkColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            background = bg,
            onBackground = onSurface,
            surface = bg,
            onSurface = onSurface,
            surfaceContainerLowest = hslToColor(hue, neutralSat, 0.06f),
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceMid,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest,
            surfaceVariant = surfaceHigh,
            onSurfaceVariant = onSurfaceVariant,
            outline = hslToColor(hue, neutralSat, 0.34f),
            outlineVariant = hslToColor(hue, neutralSat, 0.23f),
            error = fallback.error,
            onError = fallback.onError,
            errorContainer = fallback.errorContainer,
            onErrorContainer = fallback.onErrorContainer
        )
    } else {
        val primary = ensureReadablePrimary(hue, accentSat, 0.43f, isDark = false)
        val onPrimary = bestContrastInk(primary, Color(0xFF141316), Color.White)
        val primaryContainer = hslToColor(hue, (accentSat * 0.78f).coerceIn(0.34f, 0.70f), 0.90f)
        val onPrimaryContainer = hslToColor(hue, (accentSat * 0.85f).coerceIn(0.36f, 0.74f), 0.17f)
        val secondary = hslToColor(secondaryHue, (accentSat * 0.56f).coerceIn(0.24f, 0.48f), 0.42f)
        val onSecondary = bestContrastInk(secondary, Color(0xFF141316), Color.White)
        val secondaryContainer = hslToColor(secondaryHue, (neutralSat * 2.0f).coerceIn(0.12f, 0.28f), 0.90f)
        val onSecondaryContainer = hslToColor(hue, 0.20f, 0.16f)
        val tertiary = hslToColor(tertiaryHue, (accentSat * 0.62f).coerceIn(0.26f, 0.54f), 0.44f)
        val bg = hslToColor(hue, neutralSat, 0.96f)
        val surfaceLow = hslToColor(hue, (neutralSat * 0.8f).coerceAtLeast(0.04f), 0.985f)
        val surfaceMid = hslToColor(hue, neutralSat, 0.95f)
        val surfaceHigh = hslToColor(hue, neutralSat, 0.92f)
        val surfaceHighest = hslToColor(hue, neutralSat, 0.885f)
        val onSurface = hslToColor(hue, 0.14f, 0.12f)
        val onSurfaceVariant = hslToColor(hue, 0.12f, 0.36f)
        lightColorScheme(
            primary = primary,
            onPrimary = onPrimary,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = secondary,
            onSecondary = onSecondary,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = onSecondaryContainer,
            tertiary = tertiary,
            background = bg,
            onBackground = onSurface,
            surface = bg,
            onSurface = onSurface,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = surfaceLow,
            surfaceContainer = surfaceMid,
            surfaceContainerHigh = surfaceHigh,
            surfaceContainerHighest = surfaceHighest,
            surfaceVariant = surfaceHigh,
            onSurfaceVariant = onSurfaceVariant,
            outline = hslToColor(hue, neutralSat, 0.72f),
            outlineVariant = hslToColor(hue, neutralSat, 0.84f),
            error = fallback.error,
            onError = fallback.onError,
            errorContainer = fallback.errorContainer,
            onErrorContainer = fallback.onErrorContainer
        )
    }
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

private fun bestContrastInk(background: Color, darkInk: Color, lightInk: Color): Color =
    if (contrastRatio(background, lightInk) >= contrastRatio(background, darkInk)) lightInk else darkInk

private fun ensureReadablePrimary(
    hue: Float,
    saturation: Float,
    initialLightness: Float,
    isDark: Boolean,
    minContrast: Float = 4.6f
): Color {
    val targetInk = if (isDark) hslToColor(hue, 0.45f, 0.11f) else Color.White
    var lightness = initialLightness
    var candidate = hslToColor(hue, saturation, lightness)
    repeat(16) {
        if (contrastRatio(candidate, targetInk) >= minContrast) return candidate
        lightness = if (isDark) (lightness + 0.02f).coerceAtMost(0.88f) else (lightness - 0.02f).coerceAtLeast(0.22f)
        candidate = hslToColor(hue, saturation, lightness)
    }
    return candidate
}
