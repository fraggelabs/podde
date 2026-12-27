package com.fraggelabs.podde.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.fraggelabs.podde.data.datastore.ColorPreset
import com.materialkolor.PaletteStyle
import com.materialkolor.material3.dynamicColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PoddeThemeColorTest {

    @Test
    fun allPresetsKeepStrictlyNeutralSurfacesInLightAndDarkMode() {
        for (isDark in listOf(false, true)) {
            val expectedBg = if (isDark) PoddeColorNormalizer.DarkBackground else PoddeColorNormalizer.LightBackground
            val expectedCard = if (isDark) PoddeColorNormalizer.DarkSurfaceContainerHigh else PoddeColorNormalizer.LightSurfaceContainerHigh
            val expectedMiniPlayer = if (isDark) PoddeColorNormalizer.DarkSurfaceContainerHighest else PoddeColorNormalizer.LightSurfaceContainerHighest
            val expectedNavBar = if (isDark) PoddeColorNormalizer.DarkSurfaceContainer else PoddeColorNormalizer.LightSurfaceContainer

            for (preset in ColorPreset.entries) {
                val raw = dynamicColorScheme(
                    seedColor = preset.seedColor,
                    isDark = isDark,
                    style = preset.paletteStyle
                )
                val normalized = PoddeColorNormalizer.normalize(raw, isDark)

                assertEquals("background mismatch for $preset (dark=$isDark)", expectedBg, normalized.background)
                assertEquals("surface mismatch for $preset (dark=$isDark)", expectedBg, normalized.surface)
                assertEquals("surfaceContainer mismatch for $preset (dark=$isDark)", expectedNavBar, normalized.surfaceContainer)
                assertEquals("surfaceContainerHigh mismatch for $preset (dark=$isDark)", expectedCard, normalized.surfaceContainerHigh)
                assertEquals("surfaceContainerHighest mismatch for $preset (dark=$isDark)", expectedMiniPlayer, normalized.surfaceContainerHighest)
                assertEquals("surfaceTint must be transparent for $preset (dark=$isDark)", Color.Transparent, normalized.surfaceTint)
            }
        }
    }

    @Test
    fun allPresetsHaveBalancedAccentBrightnessAndWcagAaContrast() {
        for (isDark in listOf(false, true)) {
            for (preset in ColorPreset.entries) {
                val raw = dynamicColorScheme(
                    seedColor = preset.seedColor,
                    isDark = isDark,
                    style = preset.paletteStyle
                )
                val normalized = PoddeColorNormalizer.normalize(raw, isDark)
                assertBalancedScheme(normalized, isDark, label = "$preset (dark=$isDark)")
            }
        }
    }

    @Test
    fun extremeDynamicWallpaperSeedsNeverProduceOverlyBrightOrLowContrastAccents() {
        val extremeSeeds = listOf(
            "neonYellow" to Color(0xFFFFFF22),
            "paleMint" to Color(0xFFC8FFE0),
            "nearWhite" to Color(0xFFF5F5F5),
            "hotPink" to Color(0xFFFF66DD),
            "deepNavy" to Color(0xFF0A1026),
            "brightCyan" to Color(0xFF00FFFF)
        )

        for ((name, seed) in extremeSeeds) {
            for (isDark in listOf(false, true)) {
                val raw = dynamicColorScheme(
                    seedColor = seed,
                    isDark = isDark,
                    style = PaletteStyle.TonalSpot
                )
                val normalized = PoddeColorNormalizer.normalize(raw, isDark)
                assertBalancedScheme(normalized, isDark, label = "$name (dark=$isDark)")
            }
        }
    }

    private fun assertBalancedScheme(scheme: ColorScheme, isDark: Boolean, label: String) {
        val primaryLum = scheme.primary.luminance()
        if (isDark) {
            assertTrue(
                "$label: dark primary luminance ($primaryLum) should be in [0.26, 0.38]",
                primaryLum in 0.26f..0.385f
            )
            assertTrue(
                "$label: dark primaryContainer luminance (${scheme.primaryContainer.luminance()}) should be <= 0.145",
                scheme.primaryContainer.luminance() <= 0.145f
            )
        } else {
            assertTrue(
                "$label: light primary luminance ($primaryLum) should be <= 0.16",
                primaryLum <= 0.16f
            )
            assertTrue(
                "$label: light primaryContainer luminance (${scheme.primaryContainer.luminance()}) should be <= 0.82",
                scheme.primaryContainer.luminance() <= 0.82f
            )
        }

        val primaryOnCard = PoddeColorNormalizer.contrastRatio(scheme.primary, scheme.surfaceContainerHigh)
        assertTrue(
            "$label: primary on card contrast ($primaryOnCard) must be >= 4.5",
            primaryOnCard >= 4.5f
        )

        val primaryOnBg = PoddeColorNormalizer.contrastRatio(scheme.primary, scheme.background)
        assertTrue(
            "$label: primary on background contrast ($primaryOnBg) must be >= 4.5",
            primaryOnBg >= 4.5f
        )

        val onPrimaryContrast = PoddeColorNormalizer.contrastRatio(scheme.onPrimary, scheme.primary)
        assertTrue(
            "$label: onPrimary on primary contrast ($onPrimaryContrast) must be >= 4.5",
            onPrimaryContrast >= 4.5f
        )

        val onPrimaryContainerContrast = PoddeColorNormalizer.contrastRatio(
            scheme.onPrimaryContainer,
            scheme.primaryContainer
        )
        assertTrue(
            "$label: onPrimaryContainer contrast ($onPrimaryContainerContrast) must be >= 4.5",
            onPrimaryContainerContrast >= 4.5f
        )

        val onSecondaryContainerContrast = PoddeColorNormalizer.contrastRatio(
            scheme.onSecondaryContainer,
            scheme.secondaryContainer
        )
        assertTrue(
            "$label: onSecondaryContainer contrast ($onSecondaryContainerContrast) must be >= 4.5",
            onSecondaryContainerContrast >= 4.5f
        )
    }
}
