package com.example

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.example.data.GatewayPreferencesRepository
import com.example.model.GatewayConfig
import com.example.model.ThemeMode
import com.example.ui.theme.DaylightBg
import com.example.ui.theme.DeepEmeraldLight
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RelayGateAmoledColorScheme
import com.example.ui.theme.RelayGateDarkColorScheme
import com.example.ui.theme.RelayGateLightColorScheme
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.isAmoledAppearance
import com.example.ui.theme.isDarkAppearance
import com.example.ui.theme.isDynamicColorSupported
import com.example.ui.theme.resolveRelayGateColorScheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun assertColorSchemeTokensEqual(expected: ColorScheme, actual: ColorScheme) {
    assertEquals(expected.primary, actual.primary)
    assertEquals(expected.onPrimary, actual.onPrimary)
    assertEquals(expected.primaryContainer, actual.primaryContainer)
    assertEquals(expected.secondary, actual.secondary)
    assertEquals(expected.tertiary, actual.tertiary)
    assertEquals(expected.background, actual.background)
    assertEquals(expected.onBackground, actual.onBackground)
    assertEquals(expected.surface, actual.surface)
    assertEquals(expected.onSurface, actual.onSurface)
    assertEquals(expected.surfaceContainerLowest, actual.surfaceContainerLowest)
    assertEquals(expected.surfaceContainerLow, actual.surfaceContainerLow)
    assertEquals(expected.surfaceContainer, actual.surfaceContainer)
    assertEquals(expected.surfaceContainerHigh, actual.surfaceContainerHigh)
    assertEquals(expected.outline, actual.outline)
    assertEquals(expected.outlineVariant, actual.outlineVariant)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemeAndAppearanceUnitTest {

    @Test
    fun themeModeFromIdAndConfigDefaults() {
        assertEquals(ThemeMode.DARK, ThemeMode.fromId("dark"))
        assertEquals(ThemeMode.AMOLED, ThemeMode.fromId("amoled"))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromId("light"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId("system"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromId(null))
        assertEquals(ThemeMode.DARK, ThemeMode.fromId("unknown"))

        val defaults = GatewayConfig()
        assertEquals(ThemeMode.DARK, defaults.themeMode)
        assertTrue(defaults.materialYouEnabled)
        assertFalse(defaults.amoledDarkWhenSystem)
    }

    @Test
    fun amoledWithoutMaterialYouUsesPitchBlackSurfacesAndSignatureEmeraldAccent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scheme = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.AMOLED,
            materialYouEnabled = false,
            amoledDarkWhenSystem = false,
            systemInDarkTheme = false
        )

        assertEquals(Color.Black, scheme.background)
        assertEquals(Color.Black, scheme.surface)
        assertEquals(Color.Black, scheme.surfaceContainerLowest)
        assertEquals(Color.Black, scheme.surfaceDim)
        assertEquals(SignalEmerald, scheme.primary)
        assertColorSchemeTokensEqual(RelayGateAmoledColorScheme, scheme)
    }

    @Test
    fun amoledWithMaterialYouOnAndroid12PlusOverlaysPitchBlackSurfacesOntoDynamicAccents() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(isDynamicColorSupported())

        val dynamicDark = dynamicDarkColorScheme(context)
        val amoledDynamic = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.AMOLED,
            materialYouEnabled = true,
            amoledDarkWhenSystem = false,
            systemInDarkTheme = false
        )

        assertEquals(Color.Black, amoledDynamic.background)
        assertEquals(Color.Black, amoledDynamic.surface)
        assertEquals(Color.Black, amoledDynamic.surfaceContainerLowest)
        assertEquals(Color.Black, amoledDynamic.surfaceDim)
        assertEquals(dynamicDark.primary, amoledDynamic.primary)
        assertEquals(dynamicDark.secondary, amoledDynamic.secondary)
        assertEquals(dynamicDark.tertiary, amoledDynamic.tertiary)
    }

    @Test
    fun systemThemeRespectsAmoledDarkWhenSystemOnlyInDarkMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val systemDarkAmoled = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.SYSTEM,
            materialYouEnabled = false,
            amoledDarkWhenSystem = true,
            systemInDarkTheme = true
        )
        assertTrue(isDarkAppearance(ThemeMode.SYSTEM, systemInDarkTheme = true))
        assertTrue(isAmoledAppearance(ThemeMode.SYSTEM, systemInDarkTheme = true, amoledDarkWhenSystem = true))
        assertEquals(Color.Black, systemDarkAmoled.background)
        assertEquals(Color.Black, systemDarkAmoled.surface)

        val systemLight = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.SYSTEM,
            materialYouEnabled = false,
            amoledDarkWhenSystem = true,
            systemInDarkTheme = false
        )
        assertFalse(isDarkAppearance(ThemeMode.SYSTEM, systemInDarkTheme = false))
        assertFalse(isAmoledAppearance(ThemeMode.SYSTEM, systemInDarkTheme = false, amoledDarkWhenSystem = true))
        assertColorSchemeTokensEqual(RelayGateLightColorScheme, systemLight)
        assertEquals(DaylightBg, systemLight.background)
        assertNotEquals(Color.Black, systemLight.background)
    }

    @Test
    fun obsidianAndDaylightWithMaterialYouUseDynamicSchemesOnApi36() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        val dynamicDark = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.DARK,
            materialYouEnabled = true,
            amoledDarkWhenSystem = false,
            systemInDarkTheme = false
        )
        assertColorSchemeTokensEqual(dynamicDarkColorScheme(context), dynamicDark)

        val obsidianStatic = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.DARK,
            materialYouEnabled = false,
            amoledDarkWhenSystem = false,
            systemInDarkTheme = false
        )
        assertColorSchemeTokensEqual(RelayGateDarkColorScheme, obsidianStatic)
        assertEquals(ObsidianBg, obsidianStatic.background)

        val dynamicLight = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.LIGHT,
            materialYouEnabled = true,
            amoledDarkWhenSystem = false,
            systemInDarkTheme = true
        )
        assertColorSchemeTokensEqual(dynamicLightColorScheme(context), dynamicLight)
    }

    @Test
    fun preferencesRepositoryRoundTripsAppearanceSettings() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = GatewayPreferencesRepository(context)

        repo.updateConfig {
            it.copy(
                themeMode = ThemeMode.AMOLED,
                materialYouEnabled = false,
                amoledDarkWhenSystem = true
            )
        }

        val loaded = repo.configFlow.first()
        assertEquals(ThemeMode.AMOLED, loaded.themeMode)
        assertFalse(loaded.materialYouEnabled)
        assertTrue(loaded.amoledDarkWhenSystem)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class LegacyApiThemeFallbackUnitTest {

    @Test
    fun preAndroid12FallsBackToSignatureRelayGatePalettesEvenWhenMaterialYouEnabled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(isDynamicColorSupported())

        val amoled = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.AMOLED,
            materialYouEnabled = true,
            amoledDarkWhenSystem = false,
            systemInDarkTheme = false
        )
        assertColorSchemeTokensEqual(RelayGateAmoledColorScheme, amoled)
        assertEquals(Color.Black, amoled.background)
        assertEquals(SignalEmerald, amoled.primary)

        val obsidian = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.DARK,
            materialYouEnabled = true,
            amoledDarkWhenSystem = false,
            systemInDarkTheme = false
        )
        assertColorSchemeTokensEqual(RelayGateDarkColorScheme, obsidian)

        val daylight = resolveRelayGateColorScheme(
            context = context,
            themeMode = ThemeMode.LIGHT,
            materialYouEnabled = true,
            amoledDarkWhenSystem = false,
            systemInDarkTheme = true
        )
        assertColorSchemeTokensEqual(RelayGateLightColorScheme, daylight)
        assertEquals(DeepEmeraldLight, daylight.primary)
    }
}
