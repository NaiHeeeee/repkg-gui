package com.naihe.repkggui.ui.theme

import androidx.annotation.StringRes
import com.naihe.repkggui.R

data class ThemeColorPreset(
    val id: String,
    @get:StringRes val labelRes: Int,
    val persistedArgb: Int?,
    val seedArgb: Int,
    val style: SeedPaletteStyle = SeedPaletteStyle.CHROMATIC
)

val DefaultThemeColorPreset = ThemeColorPreset(
    id = "claude",
    labelRes = R.string.settings_accent_claude,
    persistedArgb = null,
    seedArgb = 0xFFC96442.toInt(),
    style = SeedPaletteStyle.CLAUDE
)

val ThemeColorPresets = listOf(
    DefaultThemeColorPreset,
    ThemeColorPreset(
        id = "sakura_pink",
        labelRes = R.string.settings_accent_sakura_pink,
        persistedArgb = 0xFF8E4A55.toInt(),
        seedArgb = 0xFFB85D6E.toInt()
    ),
    ThemeColorPreset(
        id = "cobalt_blue",
        labelRes = R.string.settings_accent_cobalt_blue,
        persistedArgb = 0xFF2563EC.toInt(),
        seedArgb = 0xFF2563EB.toInt()
    ),
    ThemeColorPreset(
        id = "bay_blue",
        labelRes = R.string.settings_accent_bay_blue,
        persistedArgb = 0xFF0F6681.toInt(),
        seedArgb = 0xFF147490.toInt()
    ),
    ThemeColorPreset(
        id = "violet_mist",
        labelRes = R.string.settings_accent_violet_mist,
        persistedArgb = 0xFF6750A4.toInt(),
        seedArgb = 0xFF6750A4.toInt()
    ),
    ThemeColorPreset(
        id = "meadow_green",
        labelRes = R.string.settings_accent_meadow_green,
        persistedArgb = 0xFF4A662B.toInt(),
        seedArgb = 0xFF4F6F30.toInt()
    ),
    ThemeColorPreset(
        id = "autumn_yellow",
        labelRes = R.string.settings_accent_autumn_yellow,
        persistedArgb = 0xFF725C09.toInt(),
        seedArgb = 0xFF9C7818.toInt()
    ),
    ThemeColorPreset(
        id = "neutral_black",
        labelRes = R.string.settings_accent_neutral_black,
        persistedArgb = 0xFF606060.toInt(),
        seedArgb = 0xFF606060.toInt(),
        style = SeedPaletteStyle.MONOCHROME
    )
)

internal fun findThemeColorPreset(customAccentArgb: Int?): ThemeColorPreset? {
    val opaque = customAccentArgb?.or(0xFF000000.toInt())
    return ThemeColorPresets.firstOrNull { it.persistedArgb == opaque }
}
