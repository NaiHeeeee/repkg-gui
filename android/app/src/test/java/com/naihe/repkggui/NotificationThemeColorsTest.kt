package com.naihe.repkggui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.naihe.repkggui.core.ThemeMode
import com.naihe.repkggui.ui.theme.ThemeColorPresets
import com.naihe.repkggui.ui.theme.adaptDynamicColorScheme
import com.naihe.repkggui.ui.theme.resolveNotificationColors
import com.naihe.repkggui.ui.theme.resolveThemeColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NotificationThemeColorsTest {
    @Test
    fun defaultAndAllPresetAccentsMatchResolvedThemeSchemesInEveryMode() {
        for (preset in ThemeColorPresets) {
            assertThemeColors(preset.persistedArgb)
        }
    }

    @Test
    fun customAccentUsesDerivedLightAndDarkColors() {
        assertThemeColors(0xFF808080.toInt())
        assertThemeColors(0xFF2196F3.toInt())
        assertThemeColors(0xFF6D4CC2.toInt())
    }

    @Test
    fun dynamicColorOverridesPresetWhenEnabledAndFallsBackWhenDisabled() {
        val mockLight = lightColorScheme(
            primary = Color(0xFF006494),
            onPrimary = Color.White,
            error = Color(0xFFBA1A1A),
            onError = Color.White,
            surfaceContainer = Color(0xFFEDF2F7)
        )
        val mockDark = darkColorScheme(
            primary = Color(0xFF8DCEFF),
            onPrimary = Color(0xFF00344F),
            error = Color(0xFFFFB4AB),
            onError = Color(0xFF690005)
        )
        val expectedLight = adaptDynamicColorScheme(mockLight, isDark = false)
        val expectedDark = adaptDynamicColorScheme(mockDark, isDark = true)
        val provider = { isDark: Boolean -> if (isDark) mockDark else mockLight }

        val dynamicLight = resolveNotificationColors(
            themeMode = ThemeMode.LIGHT,
            customAccentArgb = null,
            systemDark = false,
            useDynamicColor = true,
            dynamicSchemeProvider = provider
        )
        assertEquals(expectedLight.primary.toArgb(), dynamicLight.accentArgb)
        assertEquals(expectedLight.primary.toArgb(), dynamicLight.successArgb)
        assertEquals(expectedLight.error.toArgb(), dynamicLight.errorArgb)

        val dynamicSystemDark = resolveNotificationColors(
            themeMode = ThemeMode.SYSTEM,
            customAccentArgb = null,
            systemDark = true,
            useDynamicColor = true,
            dynamicSchemeProvider = provider
        )
        assertEquals(expectedDark.primary.toArgb(), dynamicSystemDark.accentArgb)
        assertEquals(expectedDark.error.toArgb(), dynamicSystemDark.errorArgb)

        val presetWhenDynamicOff = resolveNotificationColors(
            themeMode = ThemeMode.LIGHT,
            customAccentArgb = null,
            systemDark = false,
            useDynamicColor = false,
            dynamicSchemeProvider = provider
        )
        val claudeLight = resolveThemeColorScheme(null, isDark = false)
        assertEquals(claudeLight.primary.toArgb(), presetWhenDynamicOff.accentArgb)
        assertNotEquals(expectedLight.primary.toArgb(), presetWhenDynamicOff.accentArgb)
    }

    private fun assertThemeColors(seed: Int?) {
        val lightScheme = resolveThemeColorScheme(seed, isDark = false)
        val darkScheme = resolveThemeColorScheme(seed, isDark = true)
        for (systemDark in listOf(false, true)) {
            fun check(mode: ThemeMode, expectedAccent: Int, expectedError: Int) {
                val colors = resolveNotificationColors(mode, seed, systemDark)
                val context = "$mode systemDark=$systemDark seed=$seed"
                assertEquals(context, expectedAccent, colors.accentArgb)
                assertEquals(context, expectedAccent, colors.successArgb)
                assertEquals(context, expectedError, colors.errorArgb)
            }

            check(ThemeMode.LIGHT, lightScheme.primary.toArgb(), lightScheme.error.toArgb())
            check(ThemeMode.DARK, darkScheme.primary.toArgb(), darkScheme.error.toArgb())
            val sys = if (systemDark) darkScheme else lightScheme
            check(ThemeMode.SYSTEM, sys.primary.toArgb(), sys.error.toArgb())
        }
    }
}
