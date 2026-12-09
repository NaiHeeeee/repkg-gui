package com.naihe.repkggui.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

enum class SeedPaletteStyle {
    /** Curated Warm Parchment × Terracotta × Sage palette aligned with Claude & desktop RePKG-GUI. */
    CLAUDE,
    /** Chromatic presets and saturated custom colors: faithful hue with gentle natural tinting. */
    CHROMATIC,
    /** Neutral preset and very low-chroma custom seeds (chroma < 8f): pure achromatic steps. */
    MONOCHROME
}

internal data class Hct(
    val hue: Float,
    val chroma: Float,
    val tone: Float,
    val argb: Int
) {
    companion object {
        fun fromInt(argb: Int): Hct {
            val opaque = argb or 0xFF000000.toInt()
            val cam = Cam16.fromInt(opaque)
            val tone = lstarFromArgb(opaque)
            return Hct(
                hue = cam.hue.toFloat(),
                chroma = cam.chroma.toFloat(),
                tone = tone.toFloat(),
                argb = opaque
            )
        }

        fun from(hue: Float, chroma: Float, tone: Float): Hct {
            val argb = solveHctToInt(
                hue = sanitizeDegrees(hue.toDouble()),
                chroma = chroma.toDouble().coerceAtLeast(0.0),
                tone = tone.toDouble().coerceIn(0.0, 100.0)
            )
            return fromInt(argb)
        }
    }
}

internal class TonalPalette(
    val hue: Float,
    val chroma: Float
) {
    fun tone(tone: Float): Color {
        val t = tone.coerceIn(0f, 100f)
        if (t <= 0f) return Color.Black
        if (t >= 100f) return Color.White
        return Color(solveHctToInt(sanitizeDegrees(hue.toDouble()), chroma.toDouble().coerceAtLeast(0.0), t.toDouble()))
    }
}

internal fun buildSeedColorScheme(
    seedArgb: Int,
    isDark: Boolean,
    amoledDark: Boolean = false,
    style: SeedPaletteStyle? = null
): ColorScheme {
    if (style == SeedPaletteStyle.CLAUDE) {
        return buildClaudeColorScheme(isDark = isDark, amoledDark = amoledDark)
    }

    val seedHct = Hct.fromInt(seedArgb)
    val resolvedStyle = style ?: if (seedHct.chroma < MONOCHROME_CHROMA_THRESHOLD) {
        SeedPaletteStyle.MONOCHROME
    } else {
        SeedPaletteStyle.CHROMATIC
    }

    val hue = seedHct.hue
    val primaryPalette: TonalPalette
    val secondaryPalette: TonalPalette
    val tertiaryPalette: TonalPalette
    val neutralPalette: TonalPalette
    val neutralVariantPalette: TonalPalette

    if (resolvedStyle == SeedPaletteStyle.MONOCHROME) {
        primaryPalette = TonalPalette(hue, 0f)
        secondaryPalette = TonalPalette(hue, 0f)
        tertiaryPalette = TonalPalette(hue, 0f)
        neutralPalette = TonalPalette(hue, 0f)
        neutralVariantPalette = TonalPalette(hue, 0f)
    } else {
        val primaryChroma = if (seedHct.chroma < 28f) {
            seedHct.chroma.coerceAtLeast(0f)
        } else {
            seedHct.chroma.coerceIn(28f, 52f)
        }
        val secondaryChroma = if (primaryChroma >= 28f) {
            (primaryChroma * 0.36f).coerceIn(10f, 18f)
        } else {
            (primaryChroma * 0.36f).coerceAtMost(18f)
        }
        val tertiaryChroma = if (primaryChroma >= 28f) {
            (primaryChroma * 0.48f).coerceIn(14f, 24f)
        } else {
            (primaryChroma * 0.48f).coerceAtMost(24f)
        }
        val neutralChroma = (primaryChroma * 0.10f).coerceIn(3f, 6f)
        val neutralVariantChroma = (primaryChroma * 0.16f).coerceIn(5f, 9f)

        primaryPalette = TonalPalette(hue, primaryChroma)
        secondaryPalette = TonalPalette(hue, secondaryChroma)
        tertiaryPalette = TonalPalette((hue + 45f) % 360f, tertiaryChroma)
        neutralPalette = TonalPalette(hue, neutralChroma)
        neutralVariantPalette = TonalPalette(hue, neutralVariantChroma)
    }

    val errorPalette = TonalPalette(hue = 25f, chroma = 84f)

    val rawScheme = if (!isDark) {
        val pageBg = neutralPalette.tone(95f)
        lightColorScheme(
            primary = primaryPalette.tone(40f),
            onPrimary = Color.White,
            primaryContainer = primaryPalette.tone(90f),
            onPrimaryContainer = primaryPalette.tone(12f),
            inversePrimary = primaryPalette.tone(80f),
            secondary = secondaryPalette.tone(40f),
            onSecondary = Color.White,
            secondaryContainer = secondaryPalette.tone(90f),
            onSecondaryContainer = secondaryPalette.tone(12f),
            tertiary = tertiaryPalette.tone(40f),
            onTertiary = Color.White,
            tertiaryContainer = tertiaryPalette.tone(90f),
            onTertiaryContainer = tertiaryPalette.tone(12f),
            background = pageBg,
            onBackground = neutralPalette.tone(12f),
            surface = pageBg,
            onSurface = neutralPalette.tone(12f),
            surfaceVariant = neutralVariantPalette.tone(90f),
            onSurfaceVariant = neutralVariantPalette.tone(32f),
            surfaceTint = pageBg,
            inverseSurface = neutralPalette.tone(20f),
            inverseOnSurface = neutralPalette.tone(95f),
            error = errorPalette.tone(40f),
            onError = Color.White,
            errorContainer = errorPalette.tone(92f),
            onErrorContainer = errorPalette.tone(14f),
            outline = neutralVariantPalette.tone(44f),
            outlineVariant = neutralVariantPalette.tone(82f),
            scrim = Color.Black,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainer = neutralPalette.tone(98f),
            surfaceContainerHigh = neutralPalette.tone(92f),
            surfaceContainerHighest = neutralPalette.tone(88f)
        )
    } else if (!amoledDark) {
        val pageBg = neutralPalette.tone(7f)
        darkColorScheme(
            primary = primaryPalette.tone(80f),
            onPrimary = primaryPalette.tone(14f),
            primaryContainer = primaryPalette.tone(28f),
            onPrimaryContainer = primaryPalette.tone(92f),
            inversePrimary = primaryPalette.tone(40f),
            secondary = secondaryPalette.tone(80f),
            onSecondary = secondaryPalette.tone(15f),
            secondaryContainer = secondaryPalette.tone(26f),
            onSecondaryContainer = secondaryPalette.tone(92f),
            tertiary = tertiaryPalette.tone(80f),
            onTertiary = tertiaryPalette.tone(15f),
            tertiaryContainer = tertiaryPalette.tone(26f),
            onTertiaryContainer = tertiaryPalette.tone(92f),
            background = pageBg,
            onBackground = neutralPalette.tone(94f),
            surface = pageBg,
            onSurface = neutralPalette.tone(94f),
            surfaceVariant = neutralVariantPalette.tone(22f),
            onSurfaceVariant = neutralVariantPalette.tone(76f),
            surfaceTint = pageBg,
            inverseSurface = neutralPalette.tone(90f),
            inverseOnSurface = neutralPalette.tone(15f),
            error = errorPalette.tone(76f),
            onError = errorPalette.tone(14f),
            errorContainer = errorPalette.tone(26f),
            onErrorContainer = errorPalette.tone(92f),
            outline = neutralVariantPalette.tone(62f),
            outlineVariant = neutralVariantPalette.tone(28f),
            scrim = Color.Black,
            surfaceContainerLowest = neutralPalette.tone(5f),
            surfaceContainerLow = neutralPalette.tone(12f),
            surfaceContainer = neutralPalette.tone(14f),
            surfaceContainerHigh = neutralPalette.tone(18f),
            surfaceContainerHighest = neutralPalette.tone(23f)
        )
    } else {
        val amoledCardLow = lerp(Color.Black, neutralPalette.tone(8f), 0.78f)
        darkColorScheme(
            primary = primaryPalette.tone(80f),
            onPrimary = primaryPalette.tone(14f),
            primaryContainer = primaryPalette.tone(28f),
            onPrimaryContainer = primaryPalette.tone(92f),
            inversePrimary = primaryPalette.tone(40f),
            secondary = secondaryPalette.tone(80f),
            onSecondary = secondaryPalette.tone(15f),
            secondaryContainer = secondaryPalette.tone(26f),
            onSecondaryContainer = secondaryPalette.tone(92f),
            tertiary = tertiaryPalette.tone(80f),
            onTertiary = tertiaryPalette.tone(15f),
            tertiaryContainer = tertiaryPalette.tone(26f),
            onTertiaryContainer = tertiaryPalette.tone(92f),
            background = Color.Black,
            onBackground = neutralPalette.tone(95f),
            surface = Color.Black,
            onSurface = neutralPalette.tone(95f),
            surfaceVariant = neutralVariantPalette.tone(16f),
            onSurfaceVariant = neutralVariantPalette.tone(78f),
            surfaceTint = Color.Black,
            inverseSurface = neutralPalette.tone(90f),
            inverseOnSurface = neutralPalette.tone(15f),
            error = errorPalette.tone(76f),
            onError = errorPalette.tone(14f),
            errorContainer = errorPalette.tone(26f),
            onErrorContainer = errorPalette.tone(92f),
            outline = neutralVariantPalette.tone(64f),
            outlineVariant = neutralVariantPalette.tone(24f),
            scrim = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = amoledCardLow,
            surfaceContainer = neutralPalette.tone(9f),
            surfaceContainerHigh = neutralPalette.tone(13f),
            surfaceContainerHighest = neutralPalette.tone(17f)
        )
    }

    return enforceSchemeContrast(rawScheme, isDark)
}

private fun buildClaudeColorScheme(
    isDark: Boolean,
    amoledDark: Boolean
): ColorScheme {
    val rawScheme = when {
        !isDark -> lightColorScheme(
            primary = Color(0xFFAD4725),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFF8E7DF),
            onPrimaryContainer = Color(0xFF42180A),
            inversePrimary = Color(0xFFE28464),
            secondary = Color(0xFF695C4C),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFEAE3D5),
            onSecondaryContainer = Color(0xFF332B22),
            tertiary = Color(0xFF42622D),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFE5EEDC),
            onTertiaryContainer = Color(0xFF1E3211),
            background = Color(0xFFF4F1EA),
            onBackground = Color(0xFF1F1D1A),
            surface = Color(0xFFF4F1EA),
            onSurface = Color(0xFF1F1D1A),
            surfaceVariant = Color(0xFFE9E4D8),
            onSurfaceVariant = Color(0xFF59544B),
            surfaceTint = Color(0xFFF4F1EA),
            inverseSurface = Color(0xFF2B2925),
            inverseOnSurface = Color(0xFFF4F1EA),
            error = Color(0xFFB83128),
            onError = Color.White,
            errorContainer = Color(0xFFFCE3E0),
            onErrorContainer = Color(0xFF4D0E0A),
            outline = Color(0xFF6B655B),
            outlineVariant = Color(0xFFD8D1C4),
            scrim = Color.Black,
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainer = Color(0xFFFAF8F3),
            surfaceContainerHigh = Color(0xFFECE7DC),
            surfaceContainerHighest = Color(0xFFE3DDD0)
        )
        !amoledDark -> darkColorScheme(
            primary = Color(0xFFE28464),
            onPrimary = Color(0xFF241008),
            primaryContainer = Color(0xFF4A291E),
            onPrimaryContainer = Color(0xFFFADBD0),
            inversePrimary = Color(0xFFAD4725),
            secondary = Color(0xFFC6BCA9),
            onSecondary = Color(0xFF252019),
            secondaryContainer = Color(0xFF35312B),
            onSecondaryContainer = Color(0xFFE7E0D3),
            tertiary = Color(0xFFA8CC8C),
            onTertiary = Color(0xFF18290E),
            tertiaryContainer = Color(0xFF27381E),
            onTertiaryContainer = Color(0xFFDDF0CC),
            background = Color(0xFF191816),
            onBackground = Color(0xFFECE8E0),
            surface = Color(0xFF191816),
            onSurface = Color(0xFFECE8E0),
            surfaceVariant = Color(0xFF33302B),
            onSurfaceVariant = Color(0xFFB8B2A7),
            surfaceTint = Color(0xFF191816),
            inverseSurface = Color(0xFFECE8E0),
            inverseOnSurface = Color(0xFF1F1D1A),
            error = Color(0xFFF08076),
            onError = Color(0xFF300A07),
            errorContainer = Color(0xFF4F1D19),
            onErrorContainer = Color(0xFFFADAD7),
            outline = Color(0xFF999388),
            outlineVariant = Color(0xFF423E38),
            scrim = Color.Black,
            surfaceContainerLowest = Color(0xFF131210),
            surfaceContainerLow = Color(0xFF23211E),
            surfaceContainer = Color(0xFF282623),
            surfaceContainerHigh = Color(0xFF302D29),
            surfaceContainerHighest = Color(0xFF3A3732)
        )
        else -> darkColorScheme(
            primary = Color(0xFFE28464),
            onPrimary = Color(0xFF241008),
            primaryContainer = Color(0xFF4A291E),
            onPrimaryContainer = Color(0xFFFADBD0),
            inversePrimary = Color(0xFFAD4725),
            secondary = Color(0xFFC6BCA9),
            onSecondary = Color(0xFF252019),
            secondaryContainer = Color(0xFF35312B),
            onSecondaryContainer = Color(0xFFE7E0D3),
            tertiary = Color(0xFFA8CC8C),
            onTertiary = Color(0xFF18290E),
            tertiaryContainer = Color(0xFF27381E),
            onTertiaryContainer = Color(0xFFDDF0CC),
            background = Color.Black,
            onBackground = Color(0xFFF0ECE5),
            surface = Color.Black,
            onSurface = Color(0xFFF0ECE5),
            surfaceVariant = Color(0xFF22201D),
            onSurfaceVariant = Color(0xFFBEB8AD),
            surfaceTint = Color.Black,
            inverseSurface = Color(0xFFECE8E0),
            inverseOnSurface = Color(0xFF1F1D1A),
            error = Color(0xFFF08076),
            onError = Color(0xFF300A07),
            errorContainer = Color(0xFF4F1D19),
            onErrorContainer = Color(0xFFFADAD7),
            outline = Color(0xFF9E988D),
            outlineVariant = Color(0xFF33302B),
            scrim = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF121110),
            surfaceContainer = Color(0xFF171614),
            surfaceContainerHigh = Color(0xFF201E1C),
            surfaceContainerHighest = Color(0xFF2A2825)
        )
    }
    return enforceSchemeContrast(rawScheme, isDark)
}

internal fun adaptDynamicColorScheme(
    systemScheme: ColorScheme,
    isDark: Boolean,
    amoledDark: Boolean = false
): ColorScheme {
    val adapted = when {
        !isDark -> {
            val pageBg = if (relativeLuminance(systemScheme.surfaceContainer) < 0.97f) {
                systemScheme.surfaceContainer
            } else {
                val baseHct = Hct.fromInt(systemScheme.primary.toArgb())
                TonalPalette(baseHct.hue, baseHct.chroma.coerceAtMost(5f)).tone(95f)
            }
            systemScheme.copy(
                background = pageBg,
                surface = pageBg,
                surfaceTint = pageBg,
                surfaceContainerLowest = Color.White,
                surfaceContainerLow = Color.White
            )
        }
        !amoledDark -> systemScheme
        else -> {
            val baseHct = Hct.fromInt(systemScheme.surfaceContainerLow.toArgb())
            val neutralTint = TonalPalette(baseHct.hue, baseHct.chroma.coerceAtMost(6f))
            val variantTint = TonalPalette(baseHct.hue, baseHct.chroma.coerceAtMost(8f))
            val amoledCardLow = lerp(Color.Black, neutralTint.tone(8f), 0.78f)
            systemScheme.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceTint = Color.Black,
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = amoledCardLow,
                surfaceContainer = neutralTint.tone(9f),
                surfaceContainerHigh = neutralTint.tone(13f),
                surfaceContainerHighest = neutralTint.tone(17f),
                surfaceVariant = variantTint.tone(16f),
                outlineVariant = variantTint.tone(24f)
            )
        }
    }
    return enforceSchemeContrast(adapted, isDark)
}

internal fun enforceSchemeContrast(
    scheme: ColorScheme,
    isDark: Boolean
): ColorScheme {
    val surfaces = listOf(scheme.background, scheme.surfaceContainerLow)

    val primary = ensureToneContrast(
        foreground = scheme.primary,
        against = if (!isDark) surfaces + Color.White else surfaces,
        preferLighter = isDark
    )
    val onPrimary = ensureInkContrast(
        ink = scheme.onPrimary,
        background = primary,
        preferLighter = !isDark
    )
    val onPrimaryContainer = ensureInkContrast(
        ink = scheme.onPrimaryContainer,
        background = scheme.primaryContainer,
        preferLighter = isDark
    )
    val secondary = ensureToneContrast(
        foreground = scheme.secondary,
        against = surfaces,
        preferLighter = isDark
    )
    val onSecondary = ensureInkContrast(
        ink = scheme.onSecondary,
        background = secondary,
        preferLighter = !isDark
    )
    val onSecondaryContainer = ensureInkContrast(
        ink = scheme.onSecondaryContainer,
        background = scheme.secondaryContainer,
        preferLighter = isDark
    )
    val tertiary = ensureToneContrast(
        foreground = scheme.tertiary,
        against = surfaces + scheme.tertiaryContainer,
        preferLighter = isDark
    )
    val onTertiary = ensureInkContrast(
        ink = scheme.onTertiary,
        background = tertiary,
        preferLighter = !isDark
    )
    val onTertiaryContainer = ensureInkContrast(
        ink = scheme.onTertiaryContainer,
        background = scheme.tertiaryContainer,
        preferLighter = isDark
    )
    val error = ensureToneContrast(
        foreground = scheme.error,
        against = if (!isDark) surfaces + Color.White else surfaces,
        preferLighter = isDark
    )
    val onError = ensureInkContrast(
        ink = scheme.onError,
        background = error,
        preferLighter = !isDark
    )
    val onErrorContainer = ensureInkContrast(
        ink = scheme.onErrorContainer,
        background = scheme.errorContainer,
        preferLighter = isDark
    )
    val onSurface = ensureToneContrast(
        foreground = scheme.onSurface,
        against = surfaces,
        preferLighter = isDark
    )
    val onBackground = ensureToneContrast(
        foreground = scheme.onBackground,
        against = surfaces,
        preferLighter = isDark
    )
    val onSurfaceVariant = ensureToneContrast(
        foreground = scheme.onSurfaceVariant,
        against = surfaces,
        preferLighter = isDark
    )
    val outline = ensureToneContrast(
        foreground = scheme.outline,
        against = surfaces,
        preferLighter = isDark
    )

    return scheme.copy(
        primary = primary,
        onPrimary = onPrimary,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        onTertiaryContainer = onTertiaryContainer,
        error = error,
        onError = onError,
        onErrorContainer = onErrorContainer,
        onBackground = onBackground,
        onSurface = onSurface,
        onSurfaceVariant = onSurfaceVariant,
        outline = outline
    )
}

private fun ensureToneContrast(
    foreground: Color,
    against: List<Color>,
    minRatio: Float = WCAG_AA_CONTRAST,
    preferLighter: Boolean
): Color {
    if (against.all { contrastRatio(foreground, it) >= minRatio }) {
        return foreground
    }
    val hct = Hct.fromInt(foreground.toArgb())
    val palette = TonalPalette(hct.hue, hct.chroma)
    var tone = hct.tone
    val step = if (preferLighter) 2f else -2f
    repeat(50) {
        tone = (tone + step).coerceIn(0f, 100f)
        val candidate = palette.tone(tone)
        if (against.all { contrastRatio(candidate, it) >= minRatio }) {
            return candidate
        }
        if (tone == 0f || tone == 100f) return@repeat
    }
    val whiteMin = against.minOf { contrastRatio(Color.White, it) }
    val blackMin = against.minOf { contrastRatio(Color.Black, it) }
    return if (whiteMin >= blackMin) Color.White else Color.Black
}

private fun ensureInkContrast(
    ink: Color,
    background: Color,
    minRatio: Float = WCAG_AA_CONTRAST,
    preferLighter: Boolean
): Color {
    if (contrastRatio(ink, background) >= minRatio) return ink
    val adjusted = ensureToneContrast(ink, listOf(background), minRatio, preferLighter)
    return if (contrastRatio(adjusted, background) >= minRatio) {
        adjusted
    } else {
        bestContrastInk(background, Color.Black, Color.White)
    }
}

internal fun rgbToHsv(color: Color): FloatArray {
    val r = color.red.coerceIn(0f, 1f)
    val g = color.green.coerceIn(0f, 1f)
    val b = color.blue.coerceIn(0f, 1f)
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val h = when {
        delta == 0f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (maxC <= 0f) 0f else delta / maxC
    return floatArrayOf(h, s.coerceIn(0f, 1f), maxC.coerceIn(0f, 1f))
}

internal fun hsvToColor(hue: Float, saturation: Float, value: Float): Color {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)
    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c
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

// --- Material Color Utilities (Apache-2.0 algorithm) CAM16 / CIE L* / HCT math ---

private const val MONOCHROME_CHROMA_THRESHOLD = 8f
private const val WCAG_AA_CONTRAST = 4.5f

private val WHITE_POINT_D65 = doubleArrayOf(95.047, 100.0, 108.883)

private val SRGB_TO_XYZ = arrayOf(
    doubleArrayOf(0.41233895, 0.35762064, 0.18051042),
    doubleArrayOf(0.2126, 0.7152, 0.0722),
    doubleArrayOf(0.01932141, 0.11916382, 0.95034478)
)

private val XYZ_TO_SRGB = arrayOf(
    doubleArrayOf(3.2413774792388685, -1.5376652402851851, -0.49885366846268053),
    doubleArrayOf(-0.9691452513005321, 1.8758853451067872, 0.04156585616912061),
    doubleArrayOf(0.05562093689691305, -0.20395524564742123, 1.0571799111220335)
)

private val XYZ_TO_CAM16RGB = arrayOf(
    doubleArrayOf(0.401288, 0.650173, -0.051461),
    doubleArrayOf(-0.250268, 1.204414, 0.045854),
    doubleArrayOf(-0.002079, 0.048952, 0.953127)
)

private val CAM16RGB_TO_XYZ = arrayOf(
    doubleArrayOf(1.8620678, -1.0112547, 0.14918678),
    doubleArrayOf(0.38752654, 0.62144744, -0.00897398),
    doubleArrayOf(-0.01584150, -0.03412294, 1.0499644)
)

private object ViewingConditionsDefault {
    val n: Double
    val aw: Double
    val nbb: Double
    val ncb: Double
    val c: Double
    val nc: Double
    val rgbD: DoubleArray
    val fl: Double
    val z: Double

    init {
        val adaptingLuminance = (200.0 / PI) * yFromLstar(50.0) / 100.0
        val backgroundLstar = 50.0
        val surround = 2.0
        val f = 0.8 + surround / 10.0
        c = 0.59 + (0.69 - 0.59) * ((f - 0.9) * 10.0)
        nc = f

        val rW = WHITE_POINT_D65[0] * XYZ_TO_CAM16RGB[0][0] +
            WHITE_POINT_D65[1] * XYZ_TO_CAM16RGB[0][1] +
            WHITE_POINT_D65[2] * XYZ_TO_CAM16RGB[0][2]
        val gW = WHITE_POINT_D65[0] * XYZ_TO_CAM16RGB[1][0] +
            WHITE_POINT_D65[1] * XYZ_TO_CAM16RGB[1][1] +
            WHITE_POINT_D65[2] * XYZ_TO_CAM16RGB[1][2]
        val bW = WHITE_POINT_D65[0] * XYZ_TO_CAM16RGB[2][0] +
            WHITE_POINT_D65[1] * XYZ_TO_CAM16RGB[2][1] +
            WHITE_POINT_D65[2] * XYZ_TO_CAM16RGB[2][2]

        val d = (f * (1.0 - (1.0 / 3.6) * exp((-adaptingLuminance - 42.0) / 92.0))).coerceIn(0.0, 1.0)
        rgbD = doubleArrayOf(
            d * (100.0 / rW) + 1.0 - d,
            d * (100.0 / gW) + 1.0 - d,
            d * (100.0 / bW) + 1.0 - d
        )

        val k = 1.0 / (5.0 * adaptingLuminance + 1.0)
        val k4 = k * k * k * k
        val k4F = 1.0 - k4
        fl = k4 * adaptingLuminance + 0.1 * k4F * k4F * cbrt(5.0 * adaptingLuminance)

        n = yFromLstar(backgroundLstar) / WHITE_POINT_D65[1]
        z = 1.48 + sqrt(n)
        nbb = 0.725 / n.pow(0.2)
        ncb = nbb

        val rgbAFactors = doubleArrayOf(
            (fl * rgbD[0] * rW / 100.0).pow(0.42),
            (fl * rgbD[1] * gW / 100.0).pow(0.42),
            (fl * rgbD[2] * bW / 100.0).pow(0.42)
        )
        val rgbA = doubleArrayOf(
            400.0 * rgbAFactors[0] / (rgbAFactors[0] + 27.13),
            400.0 * rgbAFactors[1] / (rgbAFactors[1] + 27.13),
            400.0 * rgbAFactors[2] / (rgbAFactors[2] + 27.13)
        )
        aw = (2.0 * rgbA[0] + rgbA[1] + 0.05 * rgbA[2]) * nbb
    }
}

private data class Cam16(val hue: Double, val chroma: Double, val j: Double) {
    companion object {
        fun fromInt(argb: Int): Cam16 {
            val redL = linearized((argb shr 16) and 0xFF)
            val greenL = linearized((argb shr 8) and 0xFF)
            val blueL = linearized(argb and 0xFF)
            val x = SRGB_TO_XYZ[0][0] * redL + SRGB_TO_XYZ[0][1] * greenL + SRGB_TO_XYZ[0][2] * blueL
            val y = SRGB_TO_XYZ[1][0] * redL + SRGB_TO_XYZ[1][1] * greenL + SRGB_TO_XYZ[1][2] * blueL
            val z = SRGB_TO_XYZ[2][0] * redL + SRGB_TO_XYZ[2][1] * greenL + SRGB_TO_XYZ[2][2] * blueL

            val rT = XYZ_TO_CAM16RGB[0][0] * x + XYZ_TO_CAM16RGB[0][1] * y + XYZ_TO_CAM16RGB[0][2] * z
            val gT = XYZ_TO_CAM16RGB[1][0] * x + XYZ_TO_CAM16RGB[1][1] * y + XYZ_TO_CAM16RGB[1][2] * z
            val bT = XYZ_TO_CAM16RGB[2][0] * x + XYZ_TO_CAM16RGB[2][1] * y + XYZ_TO_CAM16RGB[2][2] * z

            val vc = ViewingConditionsDefault
            val rD = vc.rgbD[0] * rT
            val gD = vc.rgbD[1] * gT
            val bD = vc.rgbD[2] * bT

            val rAF = (vc.fl * abs(rD) / 100.0).pow(0.42)
            val gAF = (vc.fl * abs(gD) / 100.0).pow(0.42)
            val bAF = (vc.fl * abs(bD) / 100.0).pow(0.42)

            val rA = sign(rD) * 400.0 * rAF / (rAF + 27.13)
            val gA = sign(gD) * 400.0 * gAF / (gAF + 27.13)
            val bA = sign(bD) * 400.0 * bAF / (bAF + 27.13)

            val a = (11.0 * rA - 12.0 * gA + bA) / 11.0
            val b = (rA + gA - 2.0 * bA) / 9.0
            val u = (20.0 * rA + 20.0 * gA + 21.0 * bA) / 20.0
            val p2 = (40.0 * rA + 20.0 * gA + bA) / 20.0

            val atanDegrees = atan2(b, a) * 180.0 / PI
            val hue = sanitizeDegrees(atanDegrees)
            val huePrime = if (hue < 20.14) hue + 360.0 else hue
            val eHue = 0.25 * (cos(huePrime * PI / 180.0 + 2.0) + 3.8)
            val ac = p2 * vc.nbb
            val j = if (ac <= 0.0) 0.0 else 100.0 * (ac / vc.aw).pow(vc.c * vc.z)
            val p1 = (50000.0 / 13.0) * eHue * vc.nc * vc.ncb
            val t = if (abs(u + 0.305) < 1e-12) 0.0 else p1 * hypot(a, b) / (u + 0.305)
            val alpha = if (t <= 0.0) 0.0 else t.pow(0.9) * (1.64 - 0.29.pow(vc.n)).pow(0.73)
            val chroma = alpha * sqrt(j / 100.0)
            return Cam16(hue = hue, chroma = if (chroma.isFinite()) chroma else 0.0, j = if (j.isFinite()) j else 0.0)
        }
    }
}

private fun solveHctToInt(hue: Double, chroma: Double, tone: Double): Int {
    if (tone <= 0.0001) return 0xFF000000.toInt()
    if (tone >= 99.9999) return 0xFFFFFFFF.toInt()
    if (chroma < 0.0001) return argbFromLstar(tone)

    val targetY = yFromLstar(tone)
    val direct = solveInGamutLinRgb(hue, chroma, targetY)
    if (direct != null) {
        return argbFromLinrgb(direct[0], direct[1], direct[2])
    }

    var low = 0.0
    var high = chroma
    var best: DoubleArray? = null
    repeat(18) {
        val mid = (low + high) * 0.5
        val candidate = solveInGamutLinRgb(hue, mid, targetY)
        if (candidate != null) {
            best = candidate
            low = mid
        } else {
            high = mid
        }
    }
    return best?.let { argbFromLinrgb(it[0], it[1], it[2]) } ?: argbFromLstar(tone)
}

private fun solveInGamutLinRgb(hue: Double, chroma: Double, targetY: Double): DoubleArray? {
    var lowJ = 0.0
    var highJ = 100.0
    var matchedXyz: DoubleArray? = null

    repeat(24) {
        val midJ = (lowJ + highJ) * 0.5
        val xyz = cam16JchToXyz(midJ, chroma, hue)
        if (xyz == null) {
            highJ = midJ
            return@repeat
        }
        val y = xyz[1]
        if (abs(y - targetY) < 1e-4) {
            matchedXyz = xyz
            return@repeat
        }
        if (y < targetY) {
            lowJ = midJ
        } else {
            highJ = midJ
        }
        matchedXyz = xyz
    }

    val xyz = matchedXyz ?: return null
    if (abs(xyz[1] - targetY) > 0.25) return null
    val r = XYZ_TO_SRGB[0][0] * xyz[0] + XYZ_TO_SRGB[0][1] * xyz[1] + XYZ_TO_SRGB[0][2] * xyz[2]
    val g = XYZ_TO_SRGB[1][0] * xyz[0] + XYZ_TO_SRGB[1][1] * xyz[1] + XYZ_TO_SRGB[1][2] * xyz[2]
    val b = XYZ_TO_SRGB[2][0] * xyz[0] + XYZ_TO_SRGB[2][1] * xyz[1] + XYZ_TO_SRGB[2][2] * xyz[2]
    if (!r.isFinite() || !g.isFinite() || !b.isFinite()) return null
    val eps = 0.01
    if (r < -eps || r > 100.0 + eps || g < -eps || g > 100.0 + eps || b < -eps || b > 100.0 + eps) {
        return null
    }
    return doubleArrayOf(r.coerceIn(0.0, 100.0), g.coerceIn(0.0, 100.0), b.coerceIn(0.0, 100.0))
}

private fun cam16JchToXyz(j: Double, chroma: Double, hue: Double): DoubleArray? {
    if (j <= 0.0) return doubleArrayOf(0.0, 0.0, 0.0)
    val vc = ViewingConditionsDefault
    val alpha = if (chroma <= 0.0) 0.0 else chroma / sqrt(j / 100.0)
    val tBase = alpha / (1.64 - 0.29.pow(vc.n)).pow(0.73)
    if (tBase < 0.0 || !tBase.isFinite()) return null
    val t = tBase.pow(1.0 / 0.9)
    val hRad = hue * PI / 180.0
    val eHue = 0.25 * (cos(hRad + 2.0) + 3.8)
    val ac = vc.aw * (j / 100.0).pow(1.0 / (vc.c * vc.z))
    val p1 = eHue * (50000.0 / 13.0) * vc.nc * vc.ncb
    val p2 = ac / vc.nbb
    val hSin = sin(hRad)
    val hCos = cos(hRad)
    val denom = 23.0 * p1 + 11.0 * t * hCos + 108.0 * t * hSin
    if (abs(denom) < 1e-12) return null
    val gamma = 23.0 * (p2 + 0.305) * t / denom
    val a = gamma * hCos
    val b = gamma * hSin

    val rA = (460.0 * p2 + 451.0 * a + 288.0 * b) / 1403.0
    val gA = (460.0 * p2 - 891.0 * a - 261.0 * b) / 1403.0
    val bA = (460.0 * p2 - 220.0 * a - 6300.0 * b) / 1403.0

    if (abs(rA) >= 399.999 || abs(gA) >= 399.999 || abs(bA) >= 399.999) return null

    val rCBase = max(0.0, (27.13 * abs(rA)) / (400.0 - abs(rA)))
    val gCBase = max(0.0, (27.13 * abs(gA)) / (400.0 - abs(gA)))
    val bCBase = max(0.0, (27.13 * abs(bA)) / (400.0 - abs(bA)))

    val invExp = 1.0 / 0.42
    val rC = sign(rA) * (100.0 / vc.fl) * rCBase.pow(invExp)
    val gC = sign(gA) * (100.0 / vc.fl) * gCBase.pow(invExp)
    val bC = sign(bA) * (100.0 / vc.fl) * bCBase.pow(invExp)

    val rF = rC / vc.rgbD[0]
    val gF = gC / vc.rgbD[1]
    val bF = bC / vc.rgbD[2]

    val x = CAM16RGB_TO_XYZ[0][0] * rF + CAM16RGB_TO_XYZ[0][1] * gF + CAM16RGB_TO_XYZ[0][2] * bF
    val y = CAM16RGB_TO_XYZ[1][0] * rF + CAM16RGB_TO_XYZ[1][1] * gF + CAM16RGB_TO_XYZ[1][2] * bF
    val z = CAM16RGB_TO_XYZ[2][0] * rF + CAM16RGB_TO_XYZ[2][1] * gF + CAM16RGB_TO_XYZ[2][2] * bF
    if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
    return doubleArrayOf(x, y, z)
}

private fun sanitizeDegrees(degrees: Double): Double {
    val modded = degrees % 360.0
    return if (modded < 0.0) modded + 360.0 else modded
}

private fun linearized(rgbComponent: Int): Double {
    val normalized = rgbComponent / 255.0
    return if (normalized <= 0.040449936) {
        normalized / 12.92 * 100.0
    } else {
        ((normalized + 0.055) / 1.055).pow(2.4) * 100.0
    }
}

private fun delinearized(rgbComponent: Double): Int {
    val normalized = rgbComponent / 100.0
    val delinearized = if (normalized <= 0.0031308) {
        normalized * 12.92
    } else {
        1.055 * normalized.pow(1.0 / 2.4) - 0.055
    }
    return (delinearized * 255.0).roundToInt().coerceIn(0, 255)
}

private fun argbFromLinrgb(r: Double, g: Double, b: Double): Int {
    val ri = delinearized(r)
    val gi = delinearized(g)
    val bi = delinearized(b)
    return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
}

private fun argbFromLstar(lstar: Double): Int {
    val y = yFromLstar(lstar)
    val c = delinearized(y)
    return (0xFF shl 24) or (c shl 16) or (c shl 8) or c
}

private fun yFromLstar(lstar: Double): Double = 100.0 * labInvf((lstar + 16.0) / 116.0)

private fun lstarFromY(y: Double): Double = 116.0 * labF(y / 100.0) - 16.0

private fun lstarFromArgb(argb: Int): Double {
    val redL = linearized((argb shr 16) and 0xFF)
    val greenL = linearized((argb shr 8) and 0xFF)
    val blueL = linearized(argb and 0xFF)
    val y = SRGB_TO_XYZ[1][0] * redL + SRGB_TO_XYZ[1][1] * greenL + SRGB_TO_XYZ[1][2] * blueL
    return lstarFromY(y)
}

private fun labF(t: Double): Double {
    val e = 216.0 / 24389.0
    val kappa = 24389.0 / 27.0
    return if (t > e) cbrt(t) else (kappa * t + 16.0) / 116.0
}

private fun labInvf(ft: Double): Double {
    val e = 216.0 / 24389.0
    val kappa = 24389.0 / 27.0
    val ft3 = ft * ft * ft
    return if (ft3 > e) ft3 else (116.0 * ft - 16.0) / kappa
}
