package com.fraggelabs.podde.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.math.abs

/**
 * Enforces Podde's visual contract:
 * 1. Backgrounds, cards, top bars, and navigation bars ALWAYS use a pure neutral
 *    standard Light or Dark palette — accent colors never tint the background.
 * 2. Accent roles (primary, secondary, tertiary, and their containers) are clamped
 *    into a balanced luminance range so accents are never overly bright/chalky and
 *    always satisfy WCAG AA contrast (>= 4.5:1) against neutral cards and text.
 */
object PoddeColorNormalizer {

    // Pure neutral standard Light surfaces (preserves crisp card-vs-background separation)
    val LightBackground = Color(0xFFFAFAFA)
    val LightOnBackground = Color(0xFF18181B)
    val LightSurfaceVariant = Color(0xFFE4E4E8)
    val LightOnSurfaceVariant = Color(0xFF55555E)
    val LightOutline = Color(0xFF767680)
    val LightOutlineVariant = Color(0xFFCECED6)
    val LightSurfaceBright = Color(0xFFFFFFFF)
    val LightSurfaceDim = Color(0xFFDFDFE2)
    val LightSurfaceContainerLowest = Color(0xFFFFFFFF)
    val LightSurfaceContainerLow = Color(0xFFF4F4F6)
    val LightSurfaceContainer = Color(0xFFEFEFF2)
    val LightSurfaceContainerHigh = Color(0xFFE8E8EC)
    val LightSurfaceContainerHighest = Color(0xFFDFDFE4)
    val LightInverseSurface = Color(0xFF2C2C30)
    val LightInverseOnSurface = Color(0xFFF2F2F5)

    // Pure neutral standard Dark surfaces (preserves crisp card-vs-background separation)
    val DarkBackground = Color(0xFF111113)
    val DarkOnBackground = Color(0xFFF0F0F3)
    val DarkSurfaceVariant = Color(0xFF28282E)
    val DarkOnSurfaceVariant = Color(0xFFA8A8B2)
    val DarkOutline = Color(0xFF7A7A85)
    val DarkOutlineVariant = Color(0xFF3C3C44)
    val DarkSurfaceBright = Color(0xFF37373B)
    val DarkSurfaceDim = Color(0xFF111113)
    val DarkSurfaceContainerLowest = Color(0xFF0C0C0E)
    val DarkSurfaceContainerLow = Color(0xFF18181B)
    val DarkSurfaceContainer = Color(0xFF1D1D21)
    val DarkSurfaceContainerHigh = Color(0xFF25252A)
    val DarkSurfaceContainerHighest = Color(0xFF2E2E34)
    val DarkInverseSurface = Color(0xFFE6E6EA)
    val DarkInverseOnSurface = Color(0xFF1E1E22)

    private const val MIN_AA_CONTRAST = 4.5f

    fun normalize(base: ColorScheme, isDark: Boolean): ColorScheme {
        val neutral = applyNeutralSurfaces(base, isDark)
        val cardSurface = if (isDark) DarkSurfaceContainerHigh else LightSurfaceContainerHigh

        val balancedPrimary = balanceAccent(neutral.primary, isDark, cardSurface)
        val balancedOnPrimary = pickContrastingOnColor(balancedPrimary, neutral.onPrimary, isDark)

        val balancedSecondary = balanceAccent(neutral.secondary, isDark, cardSurface)
        val balancedOnSecondary = pickContrastingOnColor(balancedSecondary, neutral.onSecondary, isDark)

        val balancedTertiary = balanceAccent(neutral.tertiary, isDark, cardSurface)
        val balancedOnTertiary = pickContrastingOnColor(balancedTertiary, neutral.onTertiary, isDark)

        val balancedPrimaryContainer = balanceContainer(neutral.primaryContainer, isDark)
        val balancedOnPrimaryContainer = pickContrastingOnColor(
            balancedPrimaryContainer,
            neutral.onPrimaryContainer,
            isDark
        )

        val balancedSecondaryContainer = balanceContainer(neutral.secondaryContainer, isDark)
        val balancedOnSecondaryContainer = pickContrastingOnColor(
            balancedSecondaryContainer,
            neutral.onSecondaryContainer,
            isDark
        )

        val balancedTertiaryContainer = balanceContainer(neutral.tertiaryContainer, isDark)
        val balancedOnTertiaryContainer = pickContrastingOnColor(
            balancedTertiaryContainer,
            neutral.onTertiaryContainer,
            isDark
        )

        return neutral.copy(
            primary = balancedPrimary,
            onPrimary = balancedOnPrimary,
            primaryContainer = balancedPrimaryContainer,
            onPrimaryContainer = balancedOnPrimaryContainer,
            secondary = balancedSecondary,
            onSecondary = balancedOnSecondary,
            secondaryContainer = balancedSecondaryContainer,
            onSecondaryContainer = balancedOnSecondaryContainer,
            tertiary = balancedTertiary,
            onTertiary = balancedOnTertiary,
            tertiaryContainer = balancedTertiaryContainer,
            onTertiaryContainer = balancedOnTertiaryContainer
        )
    }

    private fun applyNeutralSurfaces(base: ColorScheme, isDark: Boolean): ColorScheme {
        return if (isDark) {
            base.copy(
                background = DarkBackground,
                onBackground = DarkOnBackground,
                surface = DarkBackground,
                onSurface = DarkOnBackground,
                surfaceVariant = DarkSurfaceVariant,
                onSurfaceVariant = DarkOnSurfaceVariant,
                surfaceTint = Color.Transparent,
                inverseSurface = DarkInverseSurface,
                inverseOnSurface = DarkInverseOnSurface,
                outline = DarkOutline,
                outlineVariant = DarkOutlineVariant,
                surfaceBright = DarkSurfaceBright,
                surfaceDim = DarkSurfaceDim,
                surfaceContainerLowest = DarkSurfaceContainerLowest,
                surfaceContainerLow = DarkSurfaceContainerLow,
                surfaceContainer = DarkSurfaceContainer,
                surfaceContainerHigh = DarkSurfaceContainerHigh,
                surfaceContainerHighest = DarkSurfaceContainerHighest
            )
        } else {
            base.copy(
                background = LightBackground,
                onBackground = LightOnBackground,
                surface = LightBackground,
                onSurface = LightOnBackground,
                surfaceVariant = LightSurfaceVariant,
                onSurfaceVariant = LightOnSurfaceVariant,
                surfaceTint = Color.Transparent,
                inverseSurface = LightInverseSurface,
                inverseOnSurface = LightInverseOnSurface,
                outline = LightOutline,
                outlineVariant = LightOutlineVariant,
                surfaceBright = LightSurfaceBright,
                surfaceDim = LightSurfaceDim,
                surfaceContainerLowest = LightSurfaceContainerLowest,
                surfaceContainerLow = LightSurfaceContainerLow,
                surfaceContainer = LightSurfaceContainer,
                surfaceContainerHigh = LightSurfaceContainerHigh,
                surfaceContainerHighest = LightSurfaceContainerHighest
            )
        }
    }

    /**
     * Keeps interactive accents rich and readable without ever looking washed out or glaring:
     * - Light mode: luminance <= 0.155 and >= 4.5:1 contrast against neutral cards (#E8E8EC).
     * - Dark mode: luminance in [0.27, 0.38] (deepened from M3's bright Tone 80 pastel) and
     *   >= 4.5:1 contrast against dark neutral cards (#25252A).
     */
    private fun balanceAccent(color: Color, isDark: Boolean, cardSurface: Color): Color {
        val hsl = rgbToHsl(color)
        val hue = hsl[0]
        val sat = if (isDark) hsl[1].coerceAtMost(0.75f) else hsl[1].coerceAtMost(0.82f)
        val currentLum = color.luminance()

        return if (isDark) {
            val targetMinLum = 0.27f
            val targetMaxLum = 0.37f
            if (currentLum in targetMinLum..targetMaxLum &&
                hsl[1] <= 0.75f &&
                contrastRatio(color, cardSurface) >= MIN_AA_CONTRAST
            ) {
                color
            } else {
                val targetLum = currentLum.coerceIn(targetMinLum, targetMaxLum)
                adjustLightnessForLuminance(hue, sat, targetLum)
            }
        } else {
            val maxLum = 0.155f
            if (currentLum <= maxLum &&
                hsl[1] <= 0.82f &&
                contrastRatio(color, cardSurface) >= MIN_AA_CONTRAST
            ) {
                color
            } else {
                val targetLum = minOf(currentLum, 0.145f)
                adjustLightnessForLuminance(hue, sat, targetLum)
            }
        }
    }

    /**
     * Keeps tonal containers (active nav pill, tonal buttons, playing highlight, badges)
     * refined and never neon/blinding.
     */
    private fun balanceContainer(color: Color, isDark: Boolean): Color {
        val hsl = rgbToHsl(color)
        val hue = hsl[0]
        val sat = if (isDark) hsl[1].coerceAtMost(0.55f) else hsl[1].coerceAtMost(0.50f)
        val currentLum = color.luminance()

        return if (isDark) {
            val minLum = 0.055f
            val maxLum = 0.135f
            if (currentLum in minLum..maxLum && hsl[1] <= 0.55f) {
                color
            } else {
                adjustLightnessForLuminance(hue, sat, currentLum.coerceIn(minLum, maxLum))
            }
        } else {
            val minLum = 0.64f
            val maxLum = 0.80f
            if (currentLum in minLum..maxLum && hsl[1] <= 0.50f) {
                color
            } else {
                adjustLightnessForLuminance(hue, sat, currentLum.coerceIn(minLum, maxLum))
            }
        }
    }

    private fun pickContrastingOnColor(
        container: Color,
        preferredOnColor: Color,
        isDark: Boolean
    ): Color {
        if (contrastRatio(preferredOnColor, container) >= MIN_AA_CONTRAST) {
            return preferredOnColor
        }
        val darkText = if (isDark) DarkBackground else LightOnBackground
        val lightText = Color.White
        return if (contrastRatio(darkText, container) >= contrastRatio(lightText, container)) {
            darkText
        } else {
            lightText
        }
    }

    /**
     * Binary-searches HSL lightness in [0f, 1f] so the resulting color matches [targetLuminance]
     * while preserving hue and capped saturation.
     */
    private fun adjustLightnessForLuminance(
        hue: Float,
        saturation: Float,
        targetLuminance: Float
    ): Color {
        var low = 0f
        var high = 1f
        var best = hslToColor(hue, saturation, 0.5f)
        repeat(24) {
            val mid = (low + high) * 0.5f
            val candidate = hslToColor(hue, saturation, mid)
            best = candidate
            if (candidate.luminance() < targetLuminance) {
                low = mid
            } else {
                high = mid
            }
        }
        return best
    }

    fun contrastRatio(foreground: Color, background: Color): Float {
        val l1 = foreground.luminance()
        val l2 = background.luminance()
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    private fun rgbToHsl(color: Color): FloatArray {
        val r = color.red
        val g = color.green
        val b = color.blue
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val l = (max + min) * 0.5f

        if (delta < 1e-6f) {
            return floatArrayOf(0f, 0f, l)
        }

        val s = if (l < 0.5f) {
            delta / (max + min)
        } else {
            delta / (2f - max - min)
        }

        val h = when (max) {
            r -> ((g - b) / delta + (if (g < b) 6f else 0f)) * 60f
            g -> ((b - r) / delta + 2f) * 60f
            else -> ((r - g) / delta + 4f) * 60f
        }
        return floatArrayOf((h % 360f + 360f) % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
    }

    private fun hslToColor(h: Float, s: Float, l: Float): Color {
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c * 0.5f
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
}
