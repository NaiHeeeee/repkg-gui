package com.naihe.repkggui

import com.naihe.repkggui.core.ThemeMode
import com.naihe.repkggui.ui.theme.resolveNotificationColors
import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationThemeColorsTest {
    @Test
    fun defaultAndPresetAccentsMatchInEveryThemeMode() {
        val cases = listOf(
            Triple(null, 0xFFB44E2D, 0xFFE38462),
            Triple(0xFF8E4A55, 0xFF8E4A55, 0xFFF2B0BA),
            Triple(0xFF0F6681, 0xFF0F6681, 0xFF7FD0EC),
            Triple(0xFF4A662B, 0xFF4A662B, 0xFFAED485),
            Triple(0xFF725C09, 0xFF725C09, 0xFFE5C76B),
            Triple(0xFF606060, 0xFF525255, 0xFFD4D4D6),
            Triple(0xFF2563EC, 0xFF2563EC, 0xFF7EA9FF)
        )
        for ((seed, light, dark) in cases) {
            assertThemeColors(seed?.toInt(), light.toInt(), dark.toInt())
        }
    }

    @Test
    fun customAccentUsesDerivedLightAndDarkColors() {
        assertThemeColors(0xFF808080.toInt(), 0xFF696969.toInt(), 0xFFB8B8B8.toInt())
    }

    private fun assertThemeColors(seed: Int?, light: Int, dark: Int) {
        for (systemDark in listOf(false, true)) {
            fun check(mode: ThemeMode, expectedAccent: Int, expectedError: Int) {
                val colors = resolveNotificationColors(mode, seed, systemDark)
                val context = "$mode systemDark=$systemDark seed=$seed"
                assertEquals(context, expectedAccent, colors.accentArgb)
                assertEquals(context, expectedAccent, colors.successArgb)
                assertEquals(context, expectedError, colors.errorArgb)
            }

            val lightError = 0xFFCB272D.toInt()
            val darkError = 0xFFF76965.toInt()
            check(ThemeMode.LIGHT, light, lightError)
            check(ThemeMode.DARK, dark, darkError)
            check(ThemeMode.SYSTEM, if (systemDark) dark else light, if (systemDark) darkError else lightError)
        }
    }
}
