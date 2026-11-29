package com.example

import com.example.model.AppThemeConfig
import com.example.model.GatewayConfig
import com.example.model.RefreshRateMode
import com.example.ui.display.DisplayCapabilities
import com.example.ui.display.DisplayModeDescriptor
import com.example.ui.display.DisplayRefreshRateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayRefreshRateUnitTest {

    private val fullHighHzPanelModes = listOf(
        DisplayModeDescriptor(modeId = 1, width = 1080, height = 2400, refreshRateHz = 60f),
        DisplayModeDescriptor(modeId = 2, width = 1080, height = 2400, refreshRateHz = 90f),
        DisplayModeDescriptor(modeId = 3, width = 1080, height = 2400, refreshRateHz = 120f),
        DisplayModeDescriptor(modeId = 4, width = 1080, height = 2400, refreshRateHz = 144f),
        DisplayModeDescriptor(modeId = 5, width = 1080, height = 2400, refreshRateHz = 165f),
        // Secondary resolution mode should never override native 1080x2400 resolution
        DisplayModeDescriptor(modeId = 6, width = 720, height = 1600, refreshRateHz = 165f)
    )

    @Test
    fun refreshRateModeDefaultsAndIdLookup() {
        assertEquals(RefreshRateMode.ADAPTIVE, RefreshRateMode.fromId("adaptive"))
        assertEquals(RefreshRateMode.MAX_SUPPORTED, RefreshRateMode.fromId("max"))
        assertEquals(RefreshRateMode.HZ_90, RefreshRateMode.fromId("90"))
        assertEquals(RefreshRateMode.HZ_120, RefreshRateMode.fromId("120"))
        assertEquals(RefreshRateMode.HZ_144, RefreshRateMode.fromId("144"))
        assertEquals(RefreshRateMode.HZ_165, RefreshRateMode.fromId("165"))
        assertEquals(RefreshRateMode.HZ_60, RefreshRateMode.fromId("60"))
        assertEquals(RefreshRateMode.ADAPTIVE, RefreshRateMode.fromId(null))
        assertEquals(RefreshRateMode.ADAPTIVE, RefreshRateMode.fromId("invalid"))

        assertEquals(RefreshRateMode.ADAPTIVE, GatewayConfig().refreshRateMode)
        assertEquals(RefreshRateMode.ADAPTIVE, AppThemeConfig().refreshRateMode)
    }

    @Test
    fun adaptiveArrModeEnablesPowerSavingsBalancedAndTouchBoost() {
        val selection = DisplayRefreshRateManager.selectBestDisplayMode(
            modes = fullHighHzPanelModes,
            currentWidth = 1080,
            currentHeight = 2400,
            preference = RefreshRateMode.ADAPTIVE
        )
        assertEquals(0, selection.preferredDisplayModeId)
        assertEquals(0f, selection.preferredRefreshRateHz, 0.01f)
        assertTrue(selection.powerSavingsBalanced)
        assertTrue(selection.boostOnTouch)
        assertEquals(165f, selection.effectiveTargetHz, 0.01f)
        assertFalse(selection.usedFallback)
    }

    @Test
    fun selectsExact90_120_144_165_And60HzAtNativeResolution() {
        val expectations = listOf(
            RefreshRateMode.HZ_90 to (2 to 90f),
            RefreshRateMode.HZ_120 to (3 to 120f),
            RefreshRateMode.HZ_144 to (4 to 144f),
            RefreshRateMode.HZ_165 to (5 to 165f),
            RefreshRateMode.HZ_60 to (1 to 60f),
            RefreshRateMode.MAX_SUPPORTED to (5 to 165f)
        )
        for ((pref, expected) in expectations) {
            val (expectedModeId, expectedHz) = expected
            val sel = DisplayRefreshRateManager.selectBestDisplayMode(
                modes = fullHighHzPanelModes,
                currentWidth = 1080,
                currentHeight = 2400,
                preference = pref
            )
            assertEquals("Mode ID mismatch for $pref", expectedModeId, sel.preferredDisplayModeId)
            assertEquals("Hz mismatch for $pref", expectedHz, sel.preferredRefreshRateHz, 0.1f)
            assertEquals("View frame rate mismatch for $pref", expectedHz, sel.requestedViewFrameRate, 0.1f)
            assertFalse("Power savings balance should be off for fixed $pref", sel.powerSavingsBalanced)
            assertEquals(pref != RefreshRateMode.HZ_60, sel.boostOnTouch)
            assertFalse(sel.usedFallback)
        }
    }

    @Test
    fun matchesSeamlessLtpoAlternativeRefreshRates() {
        val ltpoModes = listOf(
            DisplayModeDescriptor(
                modeId = 10,
                width = 1440,
                height = 3120,
                refreshRateHz = 120f,
                alternativeRefreshRatesHz = listOf(24f, 30f, 48f, 60f, 80f, 90f, 120f)
            )
        )
        val sel90 = DisplayRefreshRateManager.selectBestDisplayMode(
            modes = ltpoModes,
            currentWidth = 1440,
            currentHeight = 3120,
            preference = RefreshRateMode.HZ_90
        )
        assertEquals(10, sel90.preferredDisplayModeId)
        assertEquals(90f, sel90.preferredRefreshRateHz, 0.1f)
        assertEquals(90f, sel90.requestedViewFrameRate, 0.1f)
        assertFalse(sel90.usedFallback)
    }

    @Test
    fun unsupported165HzFallsBackToHighestSupportedRateBelowTarget() {
        val modes120 = listOf(
            DisplayModeDescriptor(modeId = 1, width = 1080, height = 2400, refreshRateHz = 60f),
            DisplayModeDescriptor(modeId = 2, width = 1080, height = 2400, refreshRateHz = 90f),
            DisplayModeDescriptor(modeId = 3, width = 1080, height = 2400, refreshRateHz = 120f)
        )
        val sel165 = DisplayRefreshRateManager.selectBestDisplayMode(
            modes = modes120,
            currentWidth = 1080,
            currentHeight = 2400,
            preference = RefreshRateMode.HZ_165
        )
        assertEquals(3, sel165.preferredDisplayModeId)
        assertEquals(120f, sel165.effectiveTargetHz, 0.1f)
        assertTrue(sel165.usedFallback)
    }

    @Test
    fun displayCapabilitiesReportsSupportedOptionsAccurately() {
        val caps144 = DisplayCapabilities(
            activeRefreshRateHz = 144f,
            maxRefreshRateHz = 144f,
            supportedRefreshRatesHz = listOf(60, 90, 120, 144),
            supportsAdaptiveRefreshRate = true
        )
        assertTrue(caps144.isOptionSupported(RefreshRateMode.ADAPTIVE))
        assertTrue(caps144.isOptionSupported(RefreshRateMode.MAX_SUPPORTED))
        assertTrue(caps144.isOptionSupported(RefreshRateMode.HZ_90))
        assertTrue(caps144.isOptionSupported(RefreshRateMode.HZ_120))
        assertTrue(caps144.isOptionSupported(RefreshRateMode.HZ_144))
        assertFalse(caps144.isOptionSupported(RefreshRateMode.HZ_165))
        assertEquals("144Hz • ARR", caps144.statusBadge())
    }
}
