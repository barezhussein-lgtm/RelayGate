package com.example.ui.display

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.model.RefreshRateMode
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
data class DisplayModeDescriptor(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRateHz: Float,
    val alternativeRefreshRatesHz: List<Float> = emptyList()
)

@Immutable
data class DisplayCapabilities(
    val activeRefreshRateHz: Float = 60f,
    val maxRefreshRateHz: Float = 60f,
    val supportedRefreshRatesHz: List<Int> = listOf(60),
    val supportsAdaptiveRefreshRate: Boolean = false,
    val hasHardwareArrHal: Boolean = false,
    val activeModeId: Int = 0,
    val physicalWidth: Int = 0,
    val physicalHeight: Int = 0
) {
    fun isRateSupported(targetHz: Int): Boolean {
        return supportedRefreshRatesHz.any { abs(it - targetHz) <= 2 } ||
            maxRefreshRateHz >= targetHz - 2f
    }

    fun isOptionSupported(mode: RefreshRateMode): Boolean {
        val target = mode.targetHz ?: return true
        return isRateSupported(target)
    }

    fun supportedRatesLabel(): String {
        return supportedRefreshRatesHz
            .distinct()
            .sorted()
            .joinToString(" / ") { "${it}Hz" }
    }

    fun statusBadge(): String {
        val activeInt = activeRefreshRateHz.roundToInt().coerceAtLeast(1)
        return if (supportsAdaptiveRefreshRate) {
            "${activeInt}Hz • ARR"
        } else {
            "${activeInt}Hz"
        }
    }
}

@Immutable
data class DisplayModeSelection(
    val preferredDisplayModeId: Int,
    val preferredRefreshRateHz: Float,
    val requestedViewFrameRate: Float,
    val powerSavingsBalanced: Boolean,
    val boostOnTouch: Boolean,
    val effectiveTargetHz: Float,
    val usedFallback: Boolean
)

val LocalDisplayCapabilities = staticCompositionLocalOf { DisplayCapabilities() }

/**
 * Manages Android Adaptive Refresh Rate (ARR) and explicit 60 / 90 / 120 / 144 / 165 Hz
 * high-refresh-rate display mode selection while preserving native physical screen resolution.
 */
object DisplayRefreshRateManager {

    private const val RATE_MATCH_TOLERANCE_HZ = 2.5f

    fun resolveDisplay(context: Context, activity: Activity? = null): Display? {
        if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display?.let { return it }
        }
        val displayManager = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        return displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: @Suppress("DEPRECATION") activity?.windowManager?.defaultDisplay
    }

    fun inspectCapabilities(context: Context, activity: Activity? = null): DisplayCapabilities {
        val display = resolveDisplay(context, activity) ?: return DisplayCapabilities()
        return inspectDisplay(display)
    }

    fun inspectDisplay(display: Display): DisplayCapabilities {
        val currentMode = display.mode
        val supportedModes = display.supportedModes
        val sameResModes = supportedModes.filter {
            it.physicalWidth == currentMode.physicalWidth &&
                it.physicalHeight == currentMode.physicalHeight
        }.ifEmpty { supportedModes.toList() }

        val allRates = buildSet {
            add(currentMode.refreshRate.roundToInt())
            sameResModes.forEach { mode ->
                add(mode.refreshRate.roundToInt())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    mode.alternativeRefreshRates.forEach { alt ->
                        if (alt > 1f) add(alt.roundToInt())
                    }
                }
            }
        }.filter { it > 0 }.sorted()

        val maxRate = maxOf(
            currentMode.refreshRate,
            sameResModes.maxOfOrNull { mode ->
                val altMax = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    mode.alternativeRefreshRates.maxOrNull() ?: 0f
                } else {
                    0f
                }
                maxOf(mode.refreshRate, altMax)
            } ?: currentMode.refreshRate
        )

        val hasHardwareArrHal = if (Build.VERSION.SDK_INT >= 36) {
            runCatching { display.hasArrSupport() }.getOrDefault(false)
        } else {
            false
        }

        val hasAlternativeRates = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            sameResModes.any { it.alternativeRefreshRates.isNotEmpty() }

        val supportsArr = hasHardwareArrHal ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && allRates.size > 1) ||
            hasAlternativeRates

        return DisplayCapabilities(
            activeRefreshRateHz = currentMode.refreshRate,
            maxRefreshRateHz = maxRate,
            supportedRefreshRatesHz = allRates.ifEmpty { listOf(currentMode.refreshRate.roundToInt().coerceAtLeast(60)) },
            supportsAdaptiveRefreshRate = supportsArr,
            hasHardwareArrHal = hasHardwareArrHal,
            activeModeId = currentMode.modeId,
            physicalWidth = currentMode.physicalWidth,
            physicalHeight = currentMode.physicalHeight
        )
    }

    fun toModeDescriptors(display: Display): List<DisplayModeDescriptor> {
        return display.supportedModes.map { mode ->
            val altRates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                mode.alternativeRefreshRates.toList()
            } else {
                emptyList()
            }
            DisplayModeDescriptor(
                modeId = mode.modeId,
                width = mode.physicalWidth,
                height = mode.physicalHeight,
                refreshRateHz = mode.refreshRate,
                alternativeRefreshRatesHz = altRates
            )
        }
    }

    /**
     * Pure-Kotlin display mode selector so all refresh-rate & ARR policies (60/90/120/144/165Hz,
     * Peak Max, Adaptive ARR, and native-resolution preservation) can be unit-tested on JVM.
     */
    fun selectBestDisplayMode(
        modes: List<DisplayModeDescriptor>,
        currentWidth: Int,
        currentHeight: Int,
        preference: RefreshRateMode
    ): DisplayModeSelection {
        if (modes.isEmpty()) {
            val fallbackRate = preference.targetHz?.toFloat() ?: 0f
            return DisplayModeSelection(
                preferredDisplayModeId = 0,
                preferredRefreshRateHz = fallbackRate,
                requestedViewFrameRate = if (preference == RefreshRateMode.ADAPTIVE) -1f else fallbackRate,
                powerSavingsBalanced = preference == RefreshRateMode.ADAPTIVE,
                boostOnTouch = preference != RefreshRateMode.HZ_60,
                effectiveTargetHz = if (fallbackRate > 0f) fallbackRate else 60f,
                usedFallback = false
            )
        }

        val sameResModes = modes.filter {
            it.width == currentWidth && it.height == currentHeight
        }.ifEmpty { modes }

        val peakMode = sameResModes.maxByOrNull { mode ->
            maxOf(mode.refreshRateHz, mode.alternativeRefreshRatesHz.maxOrNull() ?: 0f)
        } ?: sameResModes.first()
        val peakRateHz = maxOf(peakMode.refreshRateHz, peakMode.alternativeRefreshRatesHz.maxOrNull() ?: 0f)

        if (preference == RefreshRateMode.ADAPTIVE) {
            return DisplayModeSelection(
                preferredDisplayModeId = 0,
                preferredRefreshRateHz = 0f,
                requestedViewFrameRate = -1f, // Maps to View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
                powerSavingsBalanced = true,
                boostOnTouch = true,
                effectiveTargetHz = peakRateHz,
                usedFallback = false
            )
        }

        if (preference == RefreshRateMode.MAX_SUPPORTED) {
            return DisplayModeSelection(
                preferredDisplayModeId = peakMode.modeId,
                preferredRefreshRateHz = peakRateHz,
                requestedViewFrameRate = peakRateHz,
                powerSavingsBalanced = false,
                boostOnTouch = true,
                effectiveTargetHz = peakRateHz,
                usedFallback = false
            )
        }

        val desiredHz = (preference.targetHz ?: 60).toFloat()

        // 1. Exact physical mode match at native resolution
        val exactMode = sameResModes
            .filter { abs(it.refreshRateHz - desiredHz) <= RATE_MATCH_TOLERANCE_HZ }
            .minByOrNull { abs(it.refreshRateHz - desiredHz) }
        if (exactMode != null) {
            return DisplayModeSelection(
                preferredDisplayModeId = exactMode.modeId,
                preferredRefreshRateHz = exactMode.refreshRateHz,
                requestedViewFrameRate = exactMode.refreshRateHz,
                powerSavingsBalanced = false,
                boostOnTouch = preference != RefreshRateMode.HZ_60,
                effectiveTargetHz = exactMode.refreshRateHz,
                usedFallback = false
            )
        }

        // 2. Seamless alternative refresh rate advertised inside an LTPO / ARR Display.Mode
        val altMatchedMode = sameResModes.firstOrNull { mode ->
            mode.alternativeRefreshRatesHz.any { abs(it - desiredHz) <= RATE_MATCH_TOLERANCE_HZ }
        }
        if (altMatchedMode != null) {
            val matchedAltRate = altMatchedMode.alternativeRefreshRatesHz
                .minByOrNull { abs(it - desiredHz) } ?: desiredHz
            return DisplayModeSelection(
                preferredDisplayModeId = altMatchedMode.modeId,
                preferredRefreshRateHz = matchedAltRate,
                requestedViewFrameRate = matchedAltRate,
                powerSavingsBalanced = false,
                boostOnTouch = preference != RefreshRateMode.HZ_60,
                effectiveTargetHz = matchedAltRate,
                usedFallback = false
            )
        }

        // 3. Graceful fallback: pick the highest native-res mode <= desiredHz, otherwise lowest >= desiredHz
        val fallbackMode = sameResModes
            .filter { it.refreshRateHz <= desiredHz + RATE_MATCH_TOLERANCE_HZ }
            .maxByOrNull { it.refreshRateHz }
            ?: sameResModes.minByOrNull { abs(it.refreshRateHz - desiredHz) }
            ?: peakMode

        return DisplayModeSelection(
            preferredDisplayModeId = fallbackMode.modeId,
            preferredRefreshRateHz = fallbackMode.refreshRateHz,
            requestedViewFrameRate = fallbackMode.refreshRateHz,
            powerSavingsBalanced = false,
            boostOnTouch = preference != RefreshRateMode.HZ_60,
            effectiveTargetHz = fallbackMode.refreshRateHz,
            usedFallback = true
        )
    }

    /**
     * Applies the user's [RefreshRateMode] to the Activity's [android.view.Window] and root decor view.
     * Supports Android 15+ Adaptive Refresh Rate (ARR) window balancing, touch-boost, View voting,
     * and explicit 60 / 90 / 120 / 144 / 165 Hz display mode switching on Android 7.0–16+.
     */
    fun applyToActivity(
        activity: ComponentActivity,
        preference: RefreshRateMode
    ): DisplayCapabilities {
        val display = resolveDisplay(activity, activity) ?: return DisplayCapabilities()
        val currentMode = display.mode
        val descriptors = toModeDescriptors(display)
        val selection = selectBestDisplayMode(
            modes = descriptors,
            currentWidth = currentMode.physicalWidth,
            currentHeight = currentMode.physicalHeight,
            preference = preference
        )

        val window = activity.window
        val attrs = window.attributes
        val modeChanged = attrs.preferredDisplayModeId != selection.preferredDisplayModeId ||
            abs(attrs.preferredRefreshRate - selection.preferredRefreshRateHz) > 0.1f

        if (modeChanged) {
            attrs.preferredDisplayModeId = selection.preferredDisplayModeId
            attrs.preferredRefreshRate = selection.preferredRefreshRateHz
            window.attributes = attrs
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            runCatching {
                window.isFrameRatePowerSavingsBalanced = selection.powerSavingsBalanced
                window.setFrameRateBoostOnTouchEnabled(selection.boostOnTouch)
                window.decorView.requestedFrameRate = if (selection.requestedViewFrameRate > 0f) {
                    selection.requestedViewFrameRate
                } else {
                    View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
                }
            }
        }

        return inspectDisplay(display)
    }
}
