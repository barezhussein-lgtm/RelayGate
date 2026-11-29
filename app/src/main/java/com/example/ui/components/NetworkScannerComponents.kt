package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.TabletAndroid
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.NetworkDeviceType
import com.example.model.NetworkScannerState
import com.example.model.SignalStrengthLevel
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

/**
 * Returns a semantic Material Symbol icon matching the classified [NetworkDeviceType].
 */
fun deviceTypeIcon(deviceType: NetworkDeviceType): ImageVector = when (deviceType) {
    NetworkDeviceType.ROUTER -> Icons.Rounded.Router
    NetworkDeviceType.SMARTPHONE -> Icons.Rounded.Smartphone
    NetworkDeviceType.TABLET -> Icons.Rounded.TabletAndroid
    NetworkDeviceType.LAPTOP -> Icons.Rounded.Laptop
    NetworkDeviceType.SMART_TV -> Icons.Rounded.Tv
    NetworkDeviceType.PRINTER -> Icons.Rounded.Print
    NetworkDeviceType.IOT -> Icons.Rounded.Memory
    NetworkDeviceType.SERVER -> Icons.Rounded.Dns
    NetworkDeviceType.UNKNOWN -> Icons.Rounded.Devices
}

/**
 * Live background LAN auto-discovery control bar displaying active subnet, node discovery status,
 * progress indicator, Auto-Scan switch, and manual "Scan Now" trigger.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetworkDiscoveryBar(
    autoScanEnabled: Boolean,
    scannerState: NetworkScannerState,
    onToggleAutoScan: (Boolean) -> Unit,
    onScanNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("network_discovery_bar"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (scannerState.isScanningNow) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (autoScanEnabled || scannerState.isScanningNow) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Radar,
                                contentDescription = stringResource(R.string.cd_network_scanner),
                                tint = if (autoScanEnabled || scannerState.isScanningNow) {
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
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.section_network_discovery),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (scannerState.isScanningNow) {
                                StatusPulseDot(
                                    isActive = true,
                                    activeColor = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Text(
                            text = buildScannerSubtitle(autoScanEnabled, scannerState),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Switch(
                    checked = autoScanEnabled,
                    onCheckedChange = onToggleAutoScan,
                    modifier = Modifier.testTag("clients_auto_scan_switch")
                )
            }

            AnimatedVisibility(visible = scannerState.isScanningNow) {
                LinearProgressIndicator(
                    progress = { scannerState.scanProgress.coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    scannerState.scannedSubnet?.let { subnet ->
                        ProtocolPill(
                            label = subnet,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    val lastSeenText = scannerState.lastScanCompletedMillis?.let {
                        "Updated ${formatTimestamp(it)}"
                    } ?: if (autoScanEnabled) "Auto every 45s" else "Manual scan only"
                    Text(
                        text = lastSeenText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                }

                FilledTonalButton(
                    onClick = onScanNow,
                    enabled = !scannerState.isScanningNow,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("clients_scan_now_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WifiFind,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (scannerState.isScanningNow) "Scanning…" else stringResource(R.string.action_scan_network),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

/**
 * Compact pill displaying the classified [NetworkDeviceType] and optional vendor name.
 */
@Composable
fun DeviceTypeBadge(
    deviceType: NetworkDeviceType,
    vendorName: String?,
    modifier: Modifier = Modifier
) {
    val label = buildString {
        append(deviceType.label)
        if (!vendorName.isNullOrBlank() && vendorName != "Private MAC") {
            append(" • ")
            append(vendorName)
        }
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = deviceTypeIcon(deviceType),
                contentDescription = deviceType.label,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 4-bar estimated signal strength indicator with dBm and probe RTT readout.
 */
@Composable
fun DeviceSignalStrengthBadge(
    signalStrength: SignalStrengthLevel,
    estimatedSignalDbm: Int?,
    probeLatencyMs: Long?,
    modifier: Modifier = Modifier
) {
    if (signalStrength == SignalStrengthLevel.UNKNOWN && estimatedSignalDbm == null) return

    val activeColor = when (signalStrength) {
        SignalStrengthLevel.EXCELLENT, SignalStrengthLevel.GOOD -> MaterialTheme.colorScheme.primary
        SignalStrengthLevel.FAIR -> RelayTheme.semanticColors.warning
        SignalStrengthLevel.WEAK -> MaterialTheme.colorScheme.error
        SignalStrengthLevel.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val inactiveColor = MaterialTheme.colorScheme.outlineVariant
    val desc = buildString {
        append("Signal ")
        append(signalStrength.label)
        estimatedSignalDbm?.let { append(" $it dBm") }
        probeLatencyMs?.let { append(" ${it} ms") }
    }

    Surface(
        modifier = modifier.semantics { contentDescription = desc },
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Crisp 4-bar ascending signal strength meter
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(1.5.dp),
                modifier = Modifier.height(12.dp)
            ) {
                val barHeights = listOf(4.dp, 6.5.dp, 9.dp, 12.dp)
                barHeights.forEachIndexed { idx, height ->
                    val filled = (idx + 1) <= signalStrength.bars
                    Box(
                        modifier = Modifier
                            .width(2.5.dp)
                            .height(height)
                            .clip(RoundedCornerShape(1.dp))
                            .background(if (filled) activeColor else inactiveColor)
                    )
                }
            }

            val readout = buildString {
                if (estimatedSignalDbm != null) {
                    append("$estimatedSignalDbm dBm")
                } else {
                    append(signalStrength.label)
                }
                if (probeLatencyMs != null) {
                    append(" • ${probeLatencyMs}ms")
                }
            }
            Text(
                text = readout,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = activeColor,
                maxLines = 1
            )
        }
    }
}

private fun buildScannerSubtitle(
    autoScanEnabled: Boolean,
    state: NetworkScannerState
): String {
    return when {
        state.isScanningNow -> state.lastStatusMessage
        state.discoveredCount > 0 -> "${state.discoveredCount} LAN node${if (state.discoveredCount == 1) "" else "s"} discovered • ${if (autoScanEnabled) "Auto ON" else "Paused"}"
        autoScanEnabled -> state.lastStatusMessage
        else -> "Background auto-discovery paused"
    }
}
