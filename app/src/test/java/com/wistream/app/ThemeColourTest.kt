package com.wistream.app

import com.wistream.app.data.BackupLogic
import com.wistream.app.data.ThemeColour
import com.wistream.app.ui.logoGradientColors
import com.wistream.app.ui.themePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeColourTest {

    @Test
    fun blueIsDefaultAndPalettesAreDistinct() {
        assertEquals(ThemeColour.BLUE, ThemeColour.DEFAULT)
        val accents = ThemeColour.entries.map {
            themePalette(it).accent
        }
        assertEquals(accents.size, accents.toSet().size)
        val deeps = ThemeColour.entries.map { themePalette(it).deep }
        assertEquals(deeps.size, deeps.toSet().size)
    }

    @Test
    fun themeColourSurvivesCloudBackupFilter() {
        val safe = BackupLogic.safeSettings(
            mapOf("theme_colour" to "ORANGE")
        )
        assertTrue(safe["theme_colour"] == "ORANGE")
    }

    @Test
    fun logoGradientFollowsEveryThemeColour() {
        // Bold W gradient = palette accent (light) to bright
        // (deep) for all 7 colours, distinct per colour.
        val lights = ThemeColour.entries.map {
            logoGradientColors(it).first
        }
        val deeps = ThemeColour.entries.map {
            logoGradientColors(it).second
        }
        assertEquals(lights.size, lights.toSet().size)
        assertEquals(deeps.size, deeps.toSet().size)
        ThemeColour.entries.forEach { colour ->
            val (light, deep) = logoGradientColors(colour)
            assertEquals(themePalette(colour).accent, light)
            assertEquals(themePalette(colour).bright, deep)
            assertTrue(light != deep)
        }
    }
}
