package com.fraggelabs.podde.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.fraggelabs.podde.data.datastore.ColorPreset
import com.fraggelabs.podde.data.datastore.ThemeMode
import com.materialkolor.PaletteStyle
import com.materialkolor.material3.rememberDynamicColorScheme

val ColorPreset.seedColor: Color
    get() = when (this) {
        ColorPreset.OCEAN -> Color(0xFF006494)
        ColorPreset.FOREST -> Color(0xFF2D6A4F)
        ColorPreset.TERRACOTTA -> Color(0xFFA6462E)
        ColorPreset.VIOLET -> Color(0xFF5A40D6)
        ColorPreset.MONOCHROME -> Color(0xFF4A4A4A)
    }

val ColorPreset.paletteStyle: PaletteStyle
    get() = when (this) {
        ColorPreset.MONOCHROME -> PaletteStyle.Monochrome
        else -> PaletteStyle.TonalSpot
    }

private val PoddeTypography = Typography().let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp
        ),
        headlineLarge = base.headlineLarge.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp
        ),
        headlineMedium = base.headlineMedium.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.25).sp
        ),
        headlineSmall = base.headlineSmall.copy(
            fontWeight = FontWeight.Bold
        ),
        titleLarge = base.titleLarge.copy(
            fontWeight = FontWeight.SemiBold
        ),
        labelMedium = base.labelMedium.copy(
            fontFeatureSettings = "tnum"
        ),
        labelSmall = base.labelSmall.copy(
            fontFeatureSettings = "tnum"
        )
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PoddeTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    useDynamicColor: Boolean = true,
    colorPreset: ColorPreset = ColorPreset.OCEAN,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val context = LocalContext.current
    val baseColorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        rememberDynamicColorScheme(
            seedColor = colorPreset.seedColor,
            isDark = isDark,
            style = colorPreset.paletteStyle
        )
    }
    val colorScheme = remember(baseColorScheme, isDark) {
        PoddeColorNormalizer.normalize(baseColorScheme, isDark)
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = PoddeTypography,
        content = content
    )
}
