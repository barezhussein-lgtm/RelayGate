package com.example.ui.theme

import android.app.Activity
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.model.ThemeMode

@Immutable
data class RelaySemanticColors(
    val warning: Color = AmberWarning,
    val warningContainer: Color = AmberWarningContainer,
    val onWarningContainer: Color = OnAmberWarningContainer,
    val isDark: Boolean = true,
    val isAmoled: Boolean = false,
    val isDynamicColorActive: Boolean = false
)

val LocalRelaySemanticColors = staticCompositionLocalOf { RelaySemanticColors() }

object RelayTheme {
    val semanticColors: RelaySemanticColors
        @Composable get() = LocalRelaySemanticColors.current
}

val RelayGateDarkColorScheme = darkColorScheme(
    primary = SignalEmerald,
    onPrimary = OnSignalEmerald,
    primaryContainer = SignalEmeraldContainer,
    onPrimaryContainer = OnSignalEmeraldContainer,
    secondary = ElectricCyan,
    onSecondary = OnElectricCyan,
    secondaryContainer = ElectricCyanContainer,
    onSecondaryContainer = OnElectricCyanContainer,
    tertiary = TelemetryViolet,
    onTertiary = OnTelemetryViolet,
    tertiaryContainer = TelemetryVioletContainer,
    onTertiaryContainer = OnTelemetryVioletContainer,
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = ObsidianSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = ObsidianSurfaceContainer,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurfaceContainer,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = Color(0xFF243246),
    outline = ObsidianOutline,
    outlineVariant = ObsidianOutlineSubtle,
    error = CoralError,
    onError = Color.White,
    errorContainer = CoralErrorContainer,
    onErrorContainer = Color(0xFFFFD9DE)
)

val RelayGateAmoledColorScheme = applyAmoledSurfaceOverlay(RelayGateDarkColorScheme)

val RelayGateLightColorScheme = lightColorScheme(
    primary = DeepEmeraldLight,
    onPrimary = Color.White,
    primaryContainer = EmeraldContainerLight,
    onPrimaryContainer = OnEmeraldContainerLight,
    secondary = DeepCyanLight,
    onSecondary = Color.White,
    secondaryContainer = CyanContainerLight,
    onSecondaryContainer = OnCyanContainerLight,
    tertiary = DeepVioletLight,
    onTertiary = Color.White,
    tertiaryContainer = VioletContainerLight,
    onTertiaryContainer = OnVioletContainerLight,
    background = DaylightBg,
    onBackground = TextPrimaryLight,
    surface = DaylightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = DaylightSurfaceContainer,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = DaylightSurface,
    surfaceContainerLow = DaylightBg,
    surfaceContainer = DaylightSurfaceContainer,
    surfaceContainerHigh = DaylightSurfaceHigh,
    surfaceContainerHighest = Color(0xFFD2DFED),
    outline = DaylightOutline,
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFE11D48),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF881337)
)

val RelayGateShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

fun isDynamicColorSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

fun isDarkAppearance(themeMode: ThemeMode, systemInDarkTheme: Boolean): Boolean = when (themeMode) {
    ThemeMode.DARK, ThemeMode.AMOLED -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> systemInDarkTheme
}

fun isAmoledAppearance(
    themeMode: ThemeMode,
    systemInDarkTheme: Boolean,
    amoledDarkWhenSystem: Boolean
): Boolean = when (themeMode) {
    ThemeMode.AMOLED -> true
    ThemeMode.SYSTEM -> systemInDarkTheme && amoledDarkWhenSystem
    else -> false
}

/**
 * Overlays pure #000000 OLED backgrounds and subtle near-black containers onto any dark
 * [ColorScheme] (either RelayGate Obsidian or Android 12+ Material You dynamic dark)
 * while preserving the primary/secondary/tertiary accent palette and crisp hairline borders.
 */
fun applyAmoledSurfaceOverlay(baseDark: ColorScheme): ColorScheme = baseDark.copy(
    background = AmoledBg,
    onBackground = TextPrimaryDark,
    surface = AmoledSurface,
    onSurface = TextPrimaryDark,
    surfaceDim = AmoledBg,
    surfaceBright = AmoledSurfaceHighest,
    surfaceVariant = AmoledSurfaceVariant,
    surfaceContainerLowest = AmoledSurfaceLowest,
    surfaceContainerLow = AmoledSurfaceLow,
    surfaceContainer = AmoledSurfaceContainer,
    surfaceContainerHigh = AmoledSurfaceHigh,
    surfaceContainerHighest = AmoledSurfaceHighest,
    outline = AmoledOutline,
    outlineVariant = AmoledOutlineSubtle
)

fun resolveRelayGateColorScheme(
    context: Context?,
    themeMode: ThemeMode,
    materialYouEnabled: Boolean,
    amoledDarkWhenSystem: Boolean,
    systemInDarkTheme: Boolean
): ColorScheme {
    val useDark = isDarkAppearance(themeMode, systemInDarkTheme)
    val useAmoled = isAmoledAppearance(themeMode, systemInDarkTheme, amoledDarkWhenSystem)
    val useDynamic = materialYouEnabled && isDynamicColorSupported() && context != null

    val baseScheme = when {
        useDynamic && useDark -> dynamicDarkColorScheme(context!!)
        useDynamic && !useDark -> dynamicLightColorScheme(context!!)
        useDark -> RelayGateDarkColorScheme
        else -> RelayGateLightColorScheme
    }

    return if (useDark && useAmoled) {
        applyAmoledSurfaceOverlay(baseScheme)
    } else {
        baseScheme
    }
}

@Composable
fun RelayGateTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    materialYouEnabled: Boolean = true,
    amoledDarkWhenSystem: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val context = LocalContext.current
    val useDark = isDarkAppearance(themeMode, systemDark)
    val useAmoled = isAmoledAppearance(themeMode, systemDark, amoledDarkWhenSystem)
    val dynamicActive = materialYouEnabled && isDynamicColorSupported()

    val colorScheme = resolveRelayGateColorScheme(
        context = context,
        themeMode = themeMode,
        materialYouEnabled = materialYouEnabled,
        amoledDarkWhenSystem = amoledDarkWhenSystem,
        systemInDarkTheme = systemDark
    )

    val semanticColors = if (useDark) {
        RelaySemanticColors(
            warning = AmberWarning,
            warningContainer = AmberWarningContainer,
            onWarningContainer = OnAmberWarningContainer,
            isDark = true,
            isAmoled = useAmoled,
            isDynamicColorActive = dynamicActive
        )
    } else {
        RelaySemanticColors(
            warning = AmberWarningLight,
            warningContainer = AmberWarningContainerLight,
            onWarningContainer = OnAmberWarningContainerLight,
            isDark = false,
            isAmoled = false,
            isDynamicColorActive = dynamicActive
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.setBackgroundDrawable(ColorDrawable(colorScheme.background.toArgb()))
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !useDark
                isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    CompositionLocalProvider(LocalRelaySemanticColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RelayGateTypography,
            shapes = RelayGateShapes,
            content = content
        )
    }
}
