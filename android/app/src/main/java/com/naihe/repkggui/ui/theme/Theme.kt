package com.naihe.repkggui.ui.theme

import androidx.annotation.StringRes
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
import com.naihe.repkggui.R
import com.naihe.repkggui.core.ThemeMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// Warm Terracotta tokens mirrored verbatim from desktop src/css/styles.css
val TerracottaLightBg = Color(0xFFF2F2F7)
val TerracottaLightSurface = Color(0xFFFFFFFF)
val TerracottaLightSurfaceVariant = Color(0xFFE5E5EA)
val TerracottaLightBorder = Color(0x293C3C43)
val TerracottaLightTextPrimary = Color(0xFF1C1C1E)
val TerracottaLightTextSecondary = Color(0xFF5C5C62)
val TerracottaLightAccent = Color(0xFFB8502E)
val TerracottaLightAccentDark = Color(0xFFA84524)
val TerracottaLightAccentContainer = Color(0xFFF6DFD5)
val TerracottaLightDanger = Color(0xFFB8332A)

val TerracottaDarkBg = Color(0xFF000000)
val TerracottaDarkSurface = Color(0xFF1C1C1E)
val TerracottaDarkSurfaceVariant = Color(0xFF2C2C2E)
val TerracottaDarkBorder = Color(0x7A545458)
val TerracottaDarkTextPrimary = Color(0xFFFFFFFF)
val TerracottaDarkTextSecondary = Color(0xFF98989D)
val TerracottaDarkAccent = Color(0xFFD97757)
val TerracottaDarkAccentBright = Color(0xFFE38B6D)
val TerracottaDarkAccentContainer = Color(0xFF47271C)
val TerracottaDarkDanger = Color(0xFFEE7E74)

data class AccentTokens(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color
)

data class ThemeColorPreset(
    val id: String,
    @StringRes val labelRes: Int,
    val argb: Int?,
    val light: AccentTokens,
    val dark: AccentTokens
) {
    fun tokens(isDark: Boolean): AccentTokens = if (isDark) dark else light
}

val ThemeColorPresets: List<ThemeColorPreset> = listOf(
    ThemeColorPreset(
        id = "terracotta",
        labelRes = R.string.settings_accent_default_terracotta,
        argb = null,
        light = AccentTokens(
            primary = TerracottaLightAccent,
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = TerracottaLightAccentContainer,
            onPrimaryContainer = Color(0xFF3E1406)
        ),
        dark = AccentTokens(
            primary = TerracottaDarkAccent,
            onPrimary = Color(0xFF1F110C),
            primaryContainer = TerracottaDarkAccentContainer,
            onPrimaryContainer = Color(0xFFFFDBD0)
        )
    ),
    ThemeColorPreset(
        id = "mist_blue",
        labelRes = R.string.settings_accent_mist_blue,
        argb = 0xFF446A8E.toInt(),
        light = AccentTokens(
            primary = Color(0xFF446A8E),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFDFEAF4),
            onPrimaryContainer = Color(0xFF152A3D)
        ),
        dark = AccentTokens(
            primary = Color(0xFF82A9CE),
            onPrimary = Color(0xFF0F1D2B),
            primaryContainer = Color(0xFF22364A),
            onPrimaryContainer = Color(0xFFD8E8F7)
        )
    ),
    ThemeColorPreset(
        id = "pine_sage",
        labelRes = R.string.settings_accent_pine_sage,
        argb = 0xFF3E6F5E.toInt(),
        light = AccentTokens(
            primary = Color(0xFF3E6F5E),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFDCECE5),
            onPrimaryContainer = Color(0xFF122B22)
        ),
        dark = AccentTokens(
            primary = Color(0xFF7EB5A0),
            onPrimary = Color(0xFF0E2019),
            primaryContainer = Color(0xFF203930),
            onPrimaryContainer = Color(0xFFD4ECE2)
        )
    ),
    ThemeColorPreset(
        id = "dusk_iris",
        labelRes = R.string.settings_accent_dusk_iris,
        argb = 0xFF67578D.toInt(),
        light = AccentTokens(
            primary = Color(0xFF67578D),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE8E3F4),
            onPrimaryContainer = Color(0xFF231B36)
        ),
        dark = AccentTokens(
            primary = Color(0xFFA696CC),
            onPrimary = Color(0xFF1B1529),
            primaryContainer = Color(0xFF342B47),
            onPrimaryContainer = Color(0xFFE6DFF7)
        )
    ),
    ThemeColorPreset(
        id = "dusty_rose",
        labelRes = R.string.settings_accent_dusty_rose,
        argb = 0xFFA65165.toInt(),
        light = AccentTokens(
            primary = Color(0xFFA65165),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFF5E1E6),
            onPrimaryContainer = Color(0xFF3B151F)
        ),
        dark = AccentTokens(
            primary = Color(0xFFD6899B),
            onPrimary = Color(0xFF240E14),
            primaryContainer = Color(0xFF46242D),
            onPrimaryContainer = Color(0xFFFADCE3)
        )
    ),
    ThemeColorPreset(
        id = "warm_graphite",
        labelRes = R.string.settings_accent_warm_graphite,
        argb = 0xFF504C46.toInt(),
        light = AccentTokens(
            primary = Color(0xFF504C46),
            onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFEAE7E1),
            onPrimaryContainer = Color(0xFF1E1C19)
        ),
        dark = AccentTokens(
            primary = Color(0xFFC4BEB5),
            onPrimary = Color(0xFF1A1815),
            primaryContainer = Color(0xFF35322D),
            onPrimaryContainer = Color(0xFFEFECE6)
        )
    )
)

internal fun findThemeColorPreset(customAccentArgb: Int?): ThemeColorPreset? {
    if (customAccentArgb == null) return ThemeColorPresets.first()
    val opaque = customAccentArgb or 0xFF000000.toInt()
    return ThemeColorPresets.firstOrNull { it.argb == opaque }
}

internal fun resolveThemeColorScheme(
    customAccentArgb: Int?,
    isDark: Boolean
): ColorScheme {
    val base = if (isDark) WarmTerracottaDarkScheme else WarmTerracottaLightScheme
    val preset = findThemeColorPreset(customAccentArgb)
    if (preset != null) {
        val tokens = preset.tokens(isDark)
        return base.copy(
            primary = tokens.primary,
            onPrimary = tokens.onPrimary,
            primaryContainer = tokens.primaryContainer,
            onPrimaryContainer = tokens.onPrimaryContainer
        )
    }
    return deriveSeedColorScheme(
        seed = Color((customAccentArgb ?: 0) or 0xFF000000.toInt()),
        isDark = isDark,
        fallback = base
    )
}

private val WarmTerracottaLightScheme = lightColorScheme(
    primary = TerracottaLightAccent,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = TerracottaLightAccentContainer,
    onPrimaryContainer = Color(0xFF3E1406),
    secondary = TerracottaLightTextPrimary,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = TerracottaLightSurfaceVariant,
    onSecondaryContainer = TerracottaLightTextPrimary,
    tertiary = TerracottaLightTextPrimary,
    background = TerracottaLightBg,
    onBackground = TerracottaLightTextPrimary,
    surface = TerracottaLightBg,
    surfaceTint = TerracottaLightBg,
    onSurface = TerracottaLightTextPrimary,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = TerracottaLightSurface,
    surfaceContainer = TerracottaLightSurface,
    surfaceContainerHigh = TerracottaLightSurfaceVariant,
    surfaceContainerHighest = Color(0xFFE5E5EA),
    surfaceVariant = TerracottaLightSurfaceVariant,
    onSurfaceVariant = TerracottaLightTextSecondary,
    outline = TerracottaLightBorder,
    outlineVariant = Color(0x293C3C43),
    error = TerracottaLightDanger,
    onError = Color.White
)

private val WarmTerracottaDarkScheme = darkColorScheme(
    primary = TerracottaDarkAccent,
    onPrimary = Color(0xFF1F110C),
    primaryContainer = TerracottaDarkAccentContainer,
    onPrimaryContainer = Color(0xFFFFDBD0),
    secondary = TerracottaDarkTextPrimary,
    onSecondary = TerracottaDarkBg,
    secondaryContainer = TerracottaDarkSurfaceVariant,
    onSecondaryContainer = TerracottaDarkTextPrimary,
    tertiary = TerracottaDarkTextPrimary,
    background = TerracottaDarkBg,
    onBackground = TerracottaDarkTextPrimary,
    surface = TerracottaDarkBg,
    surfaceTint = TerracottaDarkBg,
    onSurface = TerracottaDarkTextPrimary,
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = TerracottaDarkSurface,
    surfaceContainer = TerracottaDarkSurface,
    surfaceContainerHigh = TerracottaDarkSurfaceVariant,
    surfaceContainerHighest = Color(0xFF2C2C2E),
    surfaceVariant = TerracottaDarkSurfaceVariant,
    onSurfaceVariant = TerracottaDarkTextSecondary,
    outline = TerracottaDarkBorder,
    outlineVariant = Color(0x7A545458),
    error = TerracottaDarkDanger,
    onError = Color(0xFF3C0E0A)
)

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
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = remember(isDark, customAccentArgb) {
        resolveThemeColorScheme(customAccentArgb = customAccentArgb, isDark = isDark)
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
    val accentSat = hsl[1].coerceIn(0f, 0.78f)
    val primary = ensureReadablePrimary(hue, accentSat, if (isDark) 0.72f else 0.43f, isDark)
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

private fun bestContrastInk(background: Color, darkInk: Color, lightInk: Color): Color =
    if (contrastRatio(background, lightInk) >= contrastRatio(background, darkInk)) lightInk else darkInk

private fun ensureReadablePrimary(
    hue: Float,
    saturation: Float,
    initialLightness: Float,
    isDark: Boolean,
    minContrast: Float = 4.6f
): Color {
    val targetInk = if (isDark) hslToColor(hue, (saturation * 0.6f).coerceIn(0f, 0.45f), 0.11f) else Color.White
    val referenceSurface = if (isDark) TerracottaDarkSurface else TerracottaLightSurface
    var lightness = initialLightness
    var candidate = hslToColor(hue, saturation, lightness)
    repeat(18) {
        if (contrastRatio(candidate, targetInk) >= minContrast &&
            contrastRatio(candidate, referenceSurface) >= minContrast
        ) {
            return candidate
        }
        lightness = if (isDark) (lightness + 0.02f).coerceAtMost(0.88f) else (lightness - 0.02f).coerceAtLeast(0.22f)
        candidate = hslToColor(hue, saturation, lightness)
    }
    return candidate
}
