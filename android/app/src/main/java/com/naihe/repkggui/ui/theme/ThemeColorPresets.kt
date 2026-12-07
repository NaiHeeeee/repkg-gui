package com.naihe.repkggui.ui.theme

import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.naihe.repkggui.R

data class AccentTokens(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color
)

data class ThemeColorPreset(
    val id: String,
    @get:StringRes val labelRes: Int,
    val argb: Int?,
    val ringLeft: Color,
    val ringTopRight: Color,
    val ringBottomRight: Color,
    val swatchCenter: Color,
    val lightBackground: Color,
    val light: AccentTokens,
    val dark: AccentTokens,
    val lightSecondaryContainer: Color = ringTopRight,
    val lightTertiaryContainer: Color = ringBottomRight
) {
    fun tokens(isDark: Boolean): AccentTokens = if (isDark) dark else light

    internal fun applyTo(
        base: ColorScheme,
        isDark: Boolean,
        darkContainerBase: Color
    ): ColorScheme {
        val accent = tokens(isDark)
        val secondaryContainer = if (isDark) {
            lerp(darkContainerBase, lightSecondaryContainer, 0.07f)
        } else {
            lightSecondaryContainer
        }
        val tertiaryContainer = if (isDark) {
            lerp(darkContainerBase, lightTertiaryContainer, 0.12f)
        } else {
            lightTertiaryContainer
        }
        val background = if (isDark) base.background else lightBackground
        return base.copy(
            primary = accent.primary,
            onPrimary = accent.onPrimary,
            primaryContainer = accent.primaryContainer,
            onPrimaryContainer = accent.onPrimaryContainer,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = bestContrastInk(secondaryContainer, Color.Black, Color.White),
            tertiaryContainer = tertiaryContainer,
            onTertiaryContainer = bestContrastInk(tertiaryContainer, Color.Black, Color.White),
            background = background,
            surface = background,
            surfaceTint = background
        )
    }
}

val ThemeColorPresets = listOf(
    ThemeColorPreset(
        id = "sakura_pink",
        labelRes = R.string.settings_accent_sakura_pink,
        argb = 0xFF8E4A55.toInt(),
        ringLeft = Color(0xFFFFD9DC),
        ringTopRight = Color(0xFFFFD9DC),
        ringBottomRight = Color(0xFFFFDDB8),
        swatchCenter = Color(0xFF8E4A55),
        lightBackground = Color(0xFFFAF4F5),
        light = AccentTokens(Color(0xFF8E4A55), Color.White, Color(0xFFFFD9DC), Color.Black),
        dark = AccentTokens(Color(0xFFF2B0BA), DarkPalette.gray1, Color(0xFF5B2832), DarkPalette.gray10),
        lightSecondaryContainer = Color(0xFFF6E4E6)
    ),
    ThemeColorPreset(
        id = "bay_blue",
        labelRes = R.string.settings_accent_bay_blue,
        argb = 0xFF0F6681.toInt(),
        ringLeft = Color(0xFFBCE9FF),
        ringTopRight = Color(0xFFD2E5F3),
        ringBottomRight = Color(0xFFE2DFFC),
        swatchCenter = Color(0xFF0F6681),
        lightBackground = Color(0xFFF2F7FA),
        light = AccentTokens(Color(0xFF0F6681), Color.White, Color(0xFFBCE9FF), Color.Black),
        dark = AccentTokens(Color(0xFF7FD0EC), DarkPalette.gray1, Color(0xFF0E4457), DarkPalette.gray10)
    ),
    ThemeColorPreset(
        id = "meadow_green",
        labelRes = R.string.settings_accent_meadow_green,
        argb = 0xFF4A662B.toInt(),
        ringLeft = Color(0xFFCDEDA4),
        ringTopRight = Color(0xFFDCE7C9),
        ringBottomRight = Color(0xFFBBECE8),
        swatchCenter = Color(0xFF4A662B),
        lightBackground = Color(0xFFF4F7F0),
        light = AccentTokens(Color(0xFF4A662B), Color.White, Color(0xFFCDEDA4), Color.Black),
        dark = AccentTokens(Color(0xFFAED485), DarkPalette.gray1, Color(0xFF2F451A), DarkPalette.gray10)
    ),
    ThemeColorPreset(
        id = "autumn_yellow",
        labelRes = R.string.settings_accent_autumn_yellow,
        argb = 0xFF725C09.toInt(),
        ringLeft = Color(0xFFFEE08A),
        ringTopRight = Color(0xFFF2E0BA),
        ringBottomRight = Color(0xFFC9EDC9),
        swatchCenter = Color(0xFF725C09),
        lightBackground = Color(0xFFF9F6EE),
        light = AccentTokens(Color(0xFF725C09), Color.White, Color(0xFFFEE08A), Color.Black),
        dark = AccentTokens(Color(0xFFE5C76B), DarkPalette.gray1, Color(0xFF4E3E05), DarkPalette.gray10)
    ),
    ThemeColorPreset(
        id = "neutral_black",
        labelRes = R.string.settings_accent_neutral_black,
        argb = 0xFF606060.toInt(),
        ringLeft = Color(0xFFE6E6E6),
        ringTopRight = Color(0xFFF3F3F3),
        ringBottomRight = Color(0xFF444444),
        swatchCenter = Color(0xFF606060),
        lightBackground = Color(0xFFF2F3F5),
        light = AccentTokens(Color(0xFF525255), Color.White, Color(0xFFE6E6E6), Color.Black),
        dark = AccentTokens(Color(0xFFD4D4D6), DarkPalette.gray1, Color(0xFF3A3A3D), DarkPalette.gray10),
        lightSecondaryContainer = LightPalette.gray2,
        lightTertiaryContainer = LightPalette.gray3
    ),
    ThemeColorPreset(
        id = "minimal_white",
        labelRes = R.string.settings_accent_minimal_white,
        argb = 0xFF2563EC.toInt(),
        ringLeft = Color(0xFFE7F0FF),
        ringTopRight = Color(0xFFEFF0F2),
        ringBottomRight = Color(0xFFFEEECC),
        swatchCenter = Color(0xFF2563EC),
        lightBackground = Color(0xFFF7F8FA),
        light = AccentTokens(Color(0xFF2563EC), Color.White, Color(0xFFE7F0FF), Color.Black),
        dark = AccentTokens(Color(0xFF7EA9FF), DarkPalette.gray1, Color(0xFF1A3A78), DarkPalette.gray10)
    ),
    ThemeColorPreset(
        id = "claude",
        labelRes = R.string.settings_accent_claude,
        argb = null,
        ringLeft = Color(0xFFF7E3D8),
        ringTopRight = Color(0xFFE9E7DB),
        ringBottomRight = Color(0xFFEADBBA),
        swatchCenter = Color(0xFFCA6340),
        lightBackground = Color(0xFFF3F0E7),
        light = AccentTokens(Color(0xFFB44E2D), Color.White, Color(0xFFF7E3D8), Color.Black),
        dark = AccentTokens(Color(0xFFE38462), DarkPalette.gray1, Color(0xFF4D271A), DarkPalette.gray10)
    )
)

internal fun findThemeColorPreset(customAccentArgb: Int?): ThemeColorPreset? {
    val opaque = customAccentArgb?.or(0xFF000000.toInt())
    return ThemeColorPresets.firstOrNull { it.argb == opaque }
}
