package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.RefreshRateMode
import com.example.model.ThemeMode
import com.example.ui.display.LocalDisplayCapabilities
import com.example.ui.theme.AmoledBg
import com.example.ui.theme.AmoledOutlineSubtle
import com.example.ui.theme.AmoledSurfaceContainer
import com.example.ui.theme.DaylightBg
import com.example.ui.theme.DaylightOutline
import com.example.ui.theme.DaylightSurface
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurfaceContainer
import com.example.ui.theme.RelayTheme
import com.example.ui.theme.isDynamicColorSupported

/**
 * Stylish Appearance, Material You Dynamic Color & AMOLED Pitch-Black selector card.
 * Reused across ConfigScreen, ClientModeScreen, and the Quick Appearance Bottom Sheet.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceSettingsCard(
    themeMode: ThemeMode,
    materialYouEnabled: Boolean,
    amoledDarkWhenSystem: Boolean,
    refreshRateMode: RefreshRateMode = RefreshRateMode.ADAPTIVE,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleMaterialYou: (Boolean) -> Unit,
    onToggleAmoledDarkWhenSystem: (Boolean) -> Unit,
    onSelectRefreshRateMode: (RefreshRateMode) -> Unit = {},
    tagPrefix: String = "",
    modifier: Modifier = Modifier
) {
    val dynamicSupported = isDynamicColorSupported()
    val semantic = RelayTheme.semanticColors
    val displayCaps = LocalDisplayCapabilities.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}appearance_settings_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top summary + live color palette dots
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Palette,
                                contentDescription = stringResource(R.string.section_appearance),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = buildString {
                                append(themeMode.label)
                                if (semantic.isAmoled && themeMode != ThemeMode.AMOLED) {
                                    append(" • AMOLED")
                                }
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (semantic.isDynamicColorActive) {
                                "Material You active"
                            } else {
                                "RelayGate signature palette"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Live 4-swatch palette indicator
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PaletteDot(MaterialTheme.colorScheme.primary)
                    PaletteDot(MaterialTheme.colorScheme.secondary)
                    PaletteDot(MaterialTheme.colorScheme.tertiary)
                    PaletteDot(
                        color = MaterialTheme.colorScheme.background,
                        borderColor = MaterialTheme.colorScheme.outline
                    )
                }
            }

            // 2x2 Visual Theme Mode Swatch Grid
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val modes = ThemeMode.entries
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    modes.take(2).forEach { mode ->
                        ThemeModePreviewTile(
                            mode = mode,
                            selected = themeMode == mode,
                            onClick = { onSelectThemeMode(mode) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("${tagPrefix}theme_mode_${mode.id}")
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    modes.drop(2).forEach { mode ->
                        ThemeModePreviewTile(
                            mode = mode,
                            selected = themeMode == mode,
                            onClick = { onSelectThemeMode(mode) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("${tagPrefix}theme_mode_${mode.id}")
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Material You (Dynamic Color) Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = dynamicSupported) {
                        onToggleMaterialYou(!materialYouEnabled)
                    }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (materialYouEnabled && dynamicSupported) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = stringResource(R.string.material_you_title),
                            tint = if (materialYouEnabled && dynamicSupported) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.material_you_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        ProtocolPill(
                            label = when {
                                !dynamicSupported -> "ANDROID 12+"
                                materialYouEnabled -> "DYNAMIC"
                                else -> "PRESET"
                            },
                            containerColor = if (dynamicSupported && materialYouEnabled) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (dynamicSupported && materialYouEnabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = stringResource(
                            if (dynamicSupported) R.string.material_you_desc_supported
                            else R.string.material_you_desc_unsupported
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Switch(
                    checked = materialYouEnabled && dynamicSupported,
                    enabled = dynamicSupported,
                    onCheckedChange = onToggleMaterialYou,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${tagPrefix}material_you_switch"),
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
            }

            // Conditional AMOLED System Dark option when ThemeMode.SYSTEM is active
            AnimatedVisibility(
                visible = themeMode == ThemeMode.SYSTEM,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleAmoledDarkWhenSystem(!amoledDarkWhenSystem) }
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AmoledBg,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Contrast,
                                    contentDescription = stringResource(R.string.amoled_system_dark_title),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.amoled_system_dark_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.amoled_system_dark_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = amoledDarkWhenSystem,
                            onCheckedChange = onToggleAmoledDarkWhenSystem,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("${tagPrefix}amoled_system_dark_switch"),
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                            )
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Adaptive Refresh Rate (ARR) & 90 / 120 / 144 / 165 Hz Display Controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (refreshRateMode != RefreshRateMode.HZ_60) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = stringResource(R.string.refresh_rate_title),
                                tint = if (refreshRateMode != RefreshRateMode.HZ_60) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.refresh_rate_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                            ProtocolPill(
                                label = displayCaps.statusBadge(),
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Text(
                            text = stringResource(
                                if (refreshRateMode == RefreshRateMode.ADAPTIVE) {
                                    R.string.refresh_rate_desc_arr
                                } else {
                                    R.string.refresh_rate_desc_fixed
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RefreshRateMode.entries.forEach { mode ->
                        val supported = displayCaps.isOptionSupported(mode)
                        val selected = refreshRateMode == mode
                        CompactChoiceChip(
                            label = if (supported) mode.label else "${mode.label} (N/A)",
                            selected = selected,
                            enabled = supported || selected,
                            onClick = { onSelectRefreshRateMode(mode) },
                            modifier = Modifier.testTag("${tagPrefix}refresh_rate_${mode.id}")
                        )
                    }
                }

                val arrCapabilitySummary = if (displayCaps.supportsAdaptiveRefreshRate) {
                    "Adaptive Refresh Rate ready"
                } else {
                    "Standard VSync"
                }
                Text(
                    text = "Panel modes: ${displayCaps.supportedRatesLabel()} • $arrCapabilitySummary",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ThemeModePreviewTile(
    mode: ThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant
        },
        animationSpec = tween(200),
        label = "themeTileBorder"
    )
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        animationSpec = tween(200),
        label = "themeTileBg"
    )

    val subtitle = when (mode) {
        ThemeMode.DARK -> "Deep slate"
        ThemeMode.AMOLED -> "True #000000"
        ThemeMode.LIGHT -> "Crisp light"
        ThemeMode.SYSTEM -> "Follows OS"
    }
    val modeIcon = when (mode) {
        ThemeMode.DARK -> Icons.Rounded.DarkMode
        ThemeMode.AMOLED -> Icons.Rounded.Contrast
        ThemeMode.LIGHT -> Icons.Rounded.LightMode
        ThemeMode.SYSTEM -> Icons.Rounded.PhoneAndroid
    }

    Surface(
        modifier = modifier
            .heightIn(min = 68.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ThemeMiniSwatch(mode = mode)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = modeIcon,
                        contentDescription = null,
                        tint = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Selected theme",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun ThemeMiniSwatch(mode: ThemeMode) {
    val accent = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    Box(
        modifier = Modifier
            .size(width = 34.dp, height = 42.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(
                width = 1.dp,
                color = when (mode) {
                    ThemeMode.AMOLED -> AmoledOutlineSubtle
                    ThemeMode.LIGHT -> DaylightOutline
                    else -> ObsidianOutline
                },
                shape = RoundedCornerShape(8.dp)
            )
    ) {
        when (mode) {
            ThemeMode.SYSTEM -> {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(DaylightBg)
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(AmoledBg)
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(width = 22.dp, height = 12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(accent)
                )
            }
            else -> {
                val bg = when (mode) {
                    ThemeMode.AMOLED -> AmoledBg
                    ThemeMode.LIGHT -> DaylightBg
                    ThemeMode.DARK -> ObsidianBg
                    ThemeMode.SYSTEM -> ObsidianBg
                }
                val card = when (mode) {
                    ThemeMode.AMOLED -> AmoledSurfaceContainer
                    ThemeMode.LIGHT -> DaylightSurface
                    ThemeMode.DARK -> ObsidianSurfaceContainer
                    ThemeMode.SYSTEM -> ObsidianSurfaceContainer
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bg)
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(accent)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(4.dp))
                            .background(card)
                            .padding(3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(secondary)
                                .align(Alignment.BottomEnd)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PaletteDot(
    color: Color,
    borderColor: Color? = null
) {
    Box(
        modifier = Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(color)
            .then(
                if (borderColor != null) {
                    Modifier.border(1.dp, borderColor, CircleShape)
                } else {
                    Modifier
                }
            )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceQuickSheet(
    themeMode: ThemeMode,
    materialYouEnabled: Boolean,
    amoledDarkWhenSystem: Boolean,
    refreshRateMode: RefreshRateMode = RefreshRateMode.ADAPTIVE,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleMaterialYou: (Boolean) -> Unit,
    onToggleAmoledDarkWhenSystem: (Boolean) -> Unit,
    onSelectRefreshRateMode: (RefreshRateMode) -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.testTag("appearance_quick_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.appearance_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "Switch between Obsidian Dark, pure #000000 AMOLED Black, Daylight, Material You, and Adaptive / 90–165 Hz refresh rates.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            AppearanceSettingsCard(
                themeMode = themeMode,
                materialYouEnabled = materialYouEnabled,
                amoledDarkWhenSystem = amoledDarkWhenSystem,
                refreshRateMode = refreshRateMode,
                onSelectThemeMode = onSelectThemeMode,
                onToggleMaterialYou = onToggleMaterialYou,
                onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
                onSelectRefreshRateMode = onSelectRefreshRateMode,
                tagPrefix = "sheet_"
            )
            Spacer(Modifier.height(4.dp))
        }
    }
}
