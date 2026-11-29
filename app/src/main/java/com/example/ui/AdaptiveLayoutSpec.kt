package com.example.ui

import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Canonical Material 3 navigation chrome selected from [WindowSizeClass] and orientation.
 */
enum class AdaptiveNavigationType {
    BOTTOM_BAR,
    NAVIGATION_RAIL,
    PERMANENT_DRAWER
}

/**
 * Single source of truth for responsive screen layout decisions across phones (portrait/landscape),
 * foldables, tablets, and multi-window containers.
 */
@Immutable
data class AdaptiveLayoutSpec(
    val widthSizeClass: WindowWidthSizeClass = WindowWidthSizeClass.Compact,
    val heightSizeClass: WindowHeightSizeClass = WindowHeightSizeClass.Medium,
    val availableWidth: Dp = 360.dp,
    val availableHeight: Dp = 800.dp,
    val isLandscape: Boolean = false,
    val navigationType: AdaptiveNavigationType = AdaptiveNavigationType.BOTTOM_BAR,
    val useCompactTopBar: Boolean = false,
    val useTwoPaneLayout: Boolean = false,
    val cardColumns: Int = 1,
    val actionButtonsPerRow: Int = 2,
    val horizontalPadding: Dp = 16.dp,
    val paneSpacing: Dp = 16.dp,
    val maxContentWidth: Dp = 720.dp
) {
    companion object {
        /**
         * Resolves [AdaptiveLayoutSpec] from official Material 3 [WindowSizeClass] plus the
         * live container dimensions (accurately reflecting rotation, split-screen, and folding).
         */
        fun from(
            windowSizeClass: WindowSizeClass,
            availableWidth: Dp,
            availableHeight: Dp
        ): AdaptiveLayoutSpec = resolve(
            widthSizeClass = windowSizeClass.widthSizeClass,
            heightSizeClass = windowSizeClass.heightSizeClass,
            availableWidth = availableWidth,
            availableHeight = availableHeight
        )

        /**
         * Pure deterministic resolver used both at runtime and in unit tests.
         */
        fun resolve(
            widthSizeClass: WindowWidthSizeClass,
            heightSizeClass: WindowHeightSizeClass,
            availableWidth: Dp,
            availableHeight: Dp
        ): AdaptiveLayoutSpec {
            val isLandscape = availableWidth > availableHeight
            val isCompactHeight = heightSizeClass == WindowHeightSizeClass.Compact

            // In multi-window/split-screen, respect the actual container width as well as WindowSizeClass
            val effectiveWidthClass = when {
                availableWidth < 600.dp -> WindowWidthSizeClass.Compact
                availableWidth < 840.dp -> WindowWidthSizeClass.Medium
                else -> widthSizeClass
            }

            val navigationType = when {
                effectiveWidthClass == WindowWidthSizeClass.Expanded && !isCompactHeight ->
                    AdaptiveNavigationType.PERMANENT_DRAWER
                effectiveWidthClass != WindowWidthSizeClass.Compact ->
                    AdaptiveNavigationType.NAVIGATION_RAIL
                else ->
                    AdaptiveNavigationType.BOTTOM_BAR
            }

            val useTwoPaneLayout = when {
                effectiveWidthClass == WindowWidthSizeClass.Expanded -> true
                effectiveWidthClass == WindowWidthSizeClass.Medium && isLandscape -> true
                else -> false
            }

            val cardColumns = when {
                effectiveWidthClass == WindowWidthSizeClass.Expanded -> 2
                effectiveWidthClass == WindowWidthSizeClass.Medium -> 2
                else -> 1
            }

            val actionButtonsPerRow = when {
                effectiveWidthClass == WindowWidthSizeClass.Expanded -> 4
                effectiveWidthClass == WindowWidthSizeClass.Medium -> 4
                isLandscape && availableWidth >= 520.dp -> 4
                else -> 2
            }

            val horizontalPadding = when (effectiveWidthClass) {
                WindowWidthSizeClass.Compact -> 16.dp
                WindowWidthSizeClass.Medium -> 20.dp
                WindowWidthSizeClass.Expanded -> 24.dp
                else -> 16.dp
            }

            val maxContentWidth = when {
                useTwoPaneLayout -> 1320.dp
                effectiveWidthClass == WindowWidthSizeClass.Medium -> 840.dp
                else -> 720.dp
            }

            return AdaptiveLayoutSpec(
                widthSizeClass = effectiveWidthClass,
                heightSizeClass = heightSizeClass,
                availableWidth = availableWidth,
                availableHeight = availableHeight,
                isLandscape = isLandscape,
                navigationType = navigationType,
                useCompactTopBar = isCompactHeight,
                useTwoPaneLayout = useTwoPaneLayout,
                cardColumns = cardColumns,
                actionButtonsPerRow = actionButtonsPerRow,
                horizontalPadding = horizontalPadding,
                paneSpacing = if (effectiveWidthClass == WindowWidthSizeClass.Expanded) 18.dp else 14.dp,
                maxContentWidth = maxContentWidth
            )
        }
    }
}
