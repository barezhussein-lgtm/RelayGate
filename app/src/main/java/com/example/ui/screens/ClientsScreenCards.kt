package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PersonAddAlt1
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AccessControlMode
import com.example.model.ClientConnectionStatus
import com.example.model.ClientPriority
import com.example.model.ConnectedClient
import com.example.model.NetworkDeviceType
import com.example.model.ProtocolType
import com.example.ui.components.ClientPrioritySelectorRow
import com.example.ui.components.ClientQosLanePill
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.CopyableEndpointBar
import com.example.ui.components.DeviceSignalStrengthBadge
import com.example.ui.components.DeviceTypeBadge
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.RelayInsetWell
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.TonalIconBadge
import com.example.ui.components.deviceSeriesColor
import com.example.ui.components.deviceTypeIcon
import com.example.ui.components.formatBytes
import com.example.ui.components.formatRate
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.RelayTheme
import com.example.ui.theme.tabularMono
import com.example.ui.theme.tabularNumbers

internal enum class SetupPlatform(val label: String) {
    AUTO_PAC("Auto PAC"),
    ANDROID("Android"),
    IOS_MAC("iOS / macOS"),
    WINDOWS_LINUX("Win / Linux")
}

internal enum class DeviceStatusFilter(val label: String) {
    ALL("All"),
    ACTIVE("Connected"),
    DISCOVERED("LAN Nodes"),
    IDLE("Idle"),
    BLOCKED("Blocked")
}

@Composable
internal fun ClientsSummaryStripCard(
    activeCount: Int,
    totalClients: Int,
    aggregateRateBps: Long,
    totalBytes: Long,
    accessControlMode: AccessControlMode,
    activePolicyRuleCount: Int
) {
    RelayCardSurface(
        modifier = Modifier.testTag("dashboard_summary_strip")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "ONLINE NODES",
                    value = "$activeCount / $totalClients",
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "LIVE RATE",
                    value = formatRate(aggregateRateBps),
                    accentColor = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "SESSION DATA",
                    value = formatBytes(totalBytes),
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "${accessControlMode.label.uppercase()} RULES",
                    value = activePolicyRuleCount.toString(),
                    accentColor = if (accessControlMode == AccessControlMode.WHITELIST) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        RelayTheme.semanticColors.warning
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
internal fun ClientsSetupGuideToggleHeader(
    lanIp: String,
    httpPort: Int,
    showSetupGuide: Boolean,
    onToggle: () -> Unit
) {
    RelayCardSurface(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle)
            .testTag("toggle_setup_guide"),
        accentBorderColor = if (showSetupGuide) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        } else {
            null
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TonalIconBadge(
                icon = Icons.Rounded.Router,
                contentDescription = null,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                iconTint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.section_client_setup),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Connect phones, tablets & laptops via $lanIp:$httpPort or Auto PAC",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = if (showSetupGuide) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (showSetupGuide) "Collapse setup guide" else "Expand setup guide",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun ClientsSetupGuideBody(
    showSetupGuide: Boolean,
    selectedPlatform: SetupPlatform,
    onSelectPlatform: (SetupPlatform) -> Unit,
    lanIp: String,
    httpPort: Int,
    socksPort: Int,
    dnsPort: Int,
    forceDoh: Boolean,
    authEnabled: Boolean,
    onCopy: (String, String) -> Unit
) {
    AnimatedVisibility(visible = showSetupGuide) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SetupPlatform.entries, key = { it.name }, contentType = { "setup_platform" }) { platform ->
                    FilterChip(
                        selected = selectedPlatform == platform,
                        onClick = { onSelectPlatform(platform) },
                        label = { Text(platform.label) },
                        modifier = Modifier.testTag("setup_tab_${platform.name.lowercase()}")
                    )
                }
            }

            SetupGuideCard(
                platform = selectedPlatform,
                lanIp = lanIp,
                httpPort = httpPort,
                socksPort = socksPort,
                dnsPort = dnsPort,
                forceDoh = forceDoh,
                authEnabled = authEnabled,
                onCopy = onCopy
            )
        }
    }
}

@Composable
internal fun ClientsDevicesHeaderAndFilters(
    activeConnections: Int,
    statusFilter: DeviceStatusFilter,
    onSelectFilter: (DeviceStatusFilter) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_connected_clients),
            trailing = {
                ProtocolPill(
                    label = "$activeConnections TUNNELS",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        )
        Spacer(Modifier.height(4.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(DeviceStatusFilter.entries, key = { it.name }, contentType = { "device_filter" }) { filter ->
                FilterChip(
                    selected = statusFilter == filter,
                    onClick = { onSelectFilter(filter) },
                    label = { Text(filter.label) },
                    modifier = Modifier.testTag("device_filter_${filter.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
internal fun AccessPolicySummaryBar(
    mode: AccessControlMode,
    blacklistCount: Int,
    whitelistCount: Int,
    onSelectMode: (AccessControlMode) -> Unit,
    onManageRulesClick: () -> Unit
) {
    RelayCardSurface(
        modifier = Modifier.testTag("dashboard_access_control_bar"),
        accentBorderColor = when (mode) {
            AccessControlMode.WHITELIST -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            AccessControlMode.BLACKLIST -> RelayTheme.semanticColors.warning.copy(alpha = 0.45f)
            AccessControlMode.DISABLED -> null
        }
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
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TonalIconBadge(
                    icon = when (mode) {
                        AccessControlMode.WHITELIST -> Icons.Rounded.VerifiedUser
                        AccessControlMode.BLACKLIST -> Icons.Rounded.Block
                        AccessControlMode.DISABLED -> Icons.Rounded.AdminPanelSettings
                    },
                    contentDescription = "Access Control Policy",
                    containerColor = when (mode) {
                        AccessControlMode.WHITELIST -> MaterialTheme.colorScheme.primaryContainer
                        AccessControlMode.BLACKLIST -> RelayTheme.semanticColors.warningContainer
                        AccessControlMode.DISABLED -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    iconTint = when (mode) {
                        AccessControlMode.WHITELIST -> MaterialTheme.colorScheme.primary
                        AccessControlMode.BLACKLIST -> RelayTheme.semanticColors.warning
                        AccessControlMode.DISABLED -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.section_access_control),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "$blacklistCount blacklisted  •  $whitelistCount whitelisted",
                        style = MaterialTheme.typography.labelSmall.tabularMono(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                FilledTonalButton(
                    onClick = onManageRulesClick,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("dashboard_manage_ip_mac_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("IP / MAC Rules", textAlign = TextAlign.Center)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AccessControlMode.entries.forEach { option ->
                    CompactChoiceChip(
                        label = option.label,
                        selected = mode == option,
                        onClick = { onSelectMode(option) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("dashboard_access_mode_${option.id}")
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyClientsCard(
    hasAnyClients: Boolean,
    isScanningNow: Boolean,
    lanIp: String,
    httpPort: Int,
    onScanNow: () -> Unit,
    onRunDiagnostics: () -> Unit
) {
    if (hasAnyClients) {
        EmptyStatePanel(
            icon = Icons.Rounded.Devices,
            title = "No Devices Match Filter",
            subtitle = "Switch the status filter above to see all discovered local network devices.",
            iconTint = MaterialTheme.colorScheme.secondary,
            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        )
    } else {
        RelayCardSurface(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Devices,
                            contentDescription = "No connected client devices yet",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Text(
                    text = "Waiting for Local Network Devices",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Background LAN discovery automatically scans your Wi-Fi or Hotspot subnet for active nodes. Connect devices to $lanIp:$httpPort (or Auto PAC) for live proxy telemetry.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(2.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = onScanNow,
                        enabled = !isScanningNow,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("empty_scan_network_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WifiFind,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (isScanningNow) "Scanning…" else "Scan LAN")
                    }
                    FilledTonalButton(
                        onClick = onRunDiagnostics,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("dashboard_run_diagnostics_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Probe Bridges")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConnectedClientCard(
    client: ConnectedClient,
    gatewayRunning: Boolean,
    accessMode: AccessControlMode,
    qosEnabled: Boolean,
    trafficShare: Float,
    isFocusedOnGraph: Boolean,
    onFocusClick: () -> Unit,
    onToggleAccess: () -> Unit,
    onBindMacClick: () -> Unit,
    onSelectPriority: (ClientPriority) -> Unit
) {
    val status = client.effectiveConnectionStatus(gatewayRunning)
    val seriesColor = deviceSeriesColor(client.colorIndex)

    val (statusBg, statusFg) = when (status) {
        ClientConnectionStatus.ACTIVE ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ClientConnectionStatus.DISCOVERED ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        ClientConnectionStatus.IDLE ->
            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
        ClientConnectionStatus.BLOCKED ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }

    val isWhitelistMode = accessMode == AccessControlMode.WHITELIST
    val actionIcon = when {
        isWhitelistMode && client.isWhitelisted -> Icons.Rounded.VerifiedUser
        isWhitelistMode -> Icons.Rounded.PersonAddAlt1
        client.isBlocked -> Icons.Rounded.CheckCircleOutline
        else -> Icons.Rounded.Block
    }
    val actionTint = when {
        isWhitelistMode && client.isWhitelisted -> MaterialTheme.colorScheme.primary
        isWhitelistMode -> MaterialTheme.colorScheme.secondary
        client.isBlocked -> MaterialTheme.colorScheme.primary
        else -> RelayTheme.semanticColors.warning
    }
    val actionDesc = when {
        isWhitelistMode && client.isWhitelisted -> "Remove ${client.ipAddress} from Whitelist"
        isWhitelistMode -> "Whitelist ${client.ipAddress}"
        client.isBlocked -> "Remove ${client.ipAddress} from Blacklist"
        else -> "Blacklist ${client.ipAddress}"
    }

    RelayCardSurface(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onFocusClick)
            .testTag("client_card_${client.ipAddress}"),
        containerColor = when {
            client.isBlocked -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.22f)
            isFocusedOnGraph -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainer
        },
        accentBorderColor = when {
            client.isBlocked -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
            isFocusedOnGraph -> seriesColor.copy(alpha = 0.85f)
            client.priority == ClientPriority.HIGH && qosEnabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            status == ClientConnectionStatus.ACTIVE -> seriesColor.copy(alpha = 0.35f)
            else -> null
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                        shape = RoundedCornerShape(12.dp),
                        color = seriesColor.copy(alpha = 0.16f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            val resolvedIcon = if (client.deviceType != NetworkDeviceType.UNKNOWN) {
                                deviceTypeIcon(client.deviceType)
                            } else if (client.protocols.contains(ProtocolType.SOCKS5)) {
                                Icons.Rounded.Laptop
                            } else {
                                Icons.Rounded.Smartphone
                            }
                            Icon(
                                imageVector = resolvedIcon,
                                contentDescription = client.deviceType.label,
                                tint = if (client.isBlocked) MaterialTheme.colorScheme.error else seriesColor,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (!client.hostname.isNullOrBlank()) {
                            Text(
                                text = client.hostname,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.align(Alignment.CenterVertically),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(seriesColor)
                                )
                                Text(
                                    text = client.ipAddress,
                                    style = MaterialTheme.typography.titleMedium.tabularMono(FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            ProtocolPill(
                                label = status.label,
                                containerColor = statusBg,
                                contentColor = statusFg
                            )
                        }
                        Text(
                            text = if (status == ClientConnectionStatus.DISCOVERED) {
                                "Discovered via ${client.discoverySource.label} • Ready for proxy routing"
                            } else {
                                "↓ ${formatRate(client.currentDownBps)}  •  ↑ ${formatRate(client.currentUpBps)}  •  ${client.activeConnections} open"
                            },
                            style = MaterialTheme.typography.bodySmall.tabularMono(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (status == ClientConnectionStatus.ACTIVE) {
                        StatusPulseDot(isActive = true, activeColor = seriesColor)
                    }
                    IconButton(
                        onClick = onToggleAccess,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("toggle_access_client_${client.ipAddress}")
                    ) {
                        Icon(
                            imageVector = actionIcon,
                            contentDescription = actionDesc,
                            tint = actionTint
                        )
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onBindMacClick)
                        .testTag("bind_mac_chip_${client.ipAddress}"),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = stringResource(R.string.cd_bind_mac),
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = client.macAddress ?: "Bind MAC",
                            style = MaterialTheme.typography.labelSmall.tabularMono(),
                            color = if (client.macAddress != null) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }

                if (client.isWhitelisted) {
                    ProtocolPill(
                        label = "WHITELISTED",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }

                Text(
                    text = "Seen ${formatTimestamp(client.lastSeenMillis)}",
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }

            val hasDiscoveryMetadata = client.deviceType != NetworkDeviceType.UNKNOWN ||
                client.estimatedSignalDbm != null ||
                client.vendorName != null
            if (hasDiscoveryMetadata) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    DeviceTypeBadge(
                        deviceType = client.deviceType,
                        vendorName = client.vendorName
                    )
                    DeviceSignalStrengthBadge(
                        signalStrength = client.signalStrength,
                        estimatedSignalDbm = client.estimatedSignalDbm,
                        probeLatencyMs = client.probeLatencyMs
                    )
                }
            }

            val protocolList = remember(client.protocols) { client.protocols.toList() }
            val topHints = remember(client.openServiceHints) { client.openServiceHints.take(3) }
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item(key = "qos_lane", contentType = "qos_lane") {
                    ClientQosLanePill(
                        lane = client.qosLane,
                        qosEnabled = qosEnabled
                    )
                }
                items(protocolList, key = { it.name }, contentType = { "protocol_pill" }) { proto ->
                    val (bg, fg) = when (proto) {
                        ProtocolType.HTTPS, ProtocolType.HTTP, ProtocolType.PAC ->
                            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                        ProtocolType.SOCKS5 ->
                            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                        ProtocolType.DOH ->
                            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
                    }
                    ProtocolPill(label = proto.badge, containerColor = bg, contentColor = fg)
                }
                items(topHints, key = { it }, contentType = { "service_hint" }) { hint ->
                    ProtocolPill(
                        label = hint.uppercase(),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!client.isBlocked) {
                ClientPrioritySelectorRow(
                    clientIp = client.ipAddress,
                    selectedPriority = client.priority,
                    qosEnabled = qosEnabled,
                    onSelectPriority = onSelectPriority
                )
            }

            LinearProgressIndicator(
                progress = { trafficShare },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = if (client.isBlocked) MaterialTheme.colorScheme.error else seriesColor,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )

            RelayInsetWell(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Total ${formatBytes(client.totalBytes)} (↓${formatBytes(client.totalBytesDown)} / ↑${formatBytes(client.totalBytesUp)})",
                        style = MaterialTheme.typography.labelSmall.tabularMono(),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (client.lastHost.isNotBlank()) {
                        Text(
                            text = "Last: ${client.lastHost}",
                            style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun SetupGuideCard(
    platform: SetupPlatform,
    lanIp: String,
    httpPort: Int,
    socksPort: Int,
    dnsPort: Int,
    forceDoh: Boolean,
    authEnabled: Boolean,
    onCopy: (String, String) -> Unit
) {
    val pacUrl = "http://$lanIp:$httpPort/proxy.pac"

    val steps = when (platform) {
        SetupPlatform.AUTO_PAC -> listOf(
            "1. Connect your VPN app, turn on Mobile Hotspot, and start RelayGate.",
            "2. Join this hotspot from any phone, tablet, or laptop.",
            "3. Set Wi-Fi Proxy to Auto-Config (PAC) and paste the PAC URL below.",
            "4. Traffic routes seamlessly through your VPN with ${if (forceDoh) "strict encrypted DoH forced before routing" else "local proxy routing"}."
        )
        SetupPlatform.ANDROID -> listOf(
            "1. Connect the client Android device to this phone's Wi-Fi Hotspot.",
            "2. Wi-Fi Network Details -> Edit -> Advanced Options -> Proxy.",
            "3. Select 'Proxy Auto-Config' with the PAC URL below, or Manual ($lanIp : $httpPort).",
            "4. For SOCKS5 apps, configure socks5h://$lanIp:$socksPort for remote DoH resolution."
        )
        SetupPlatform.IOS_MAC -> listOf(
            "1. Connect your iPhone, iPad, or Mac to this phone's Wi-Fi Hotspot.",
            "2. Wi-Fi -> (i) -> Configure Proxy -> Automatic (paste PAC URL) or Manual ($lanIp:$httpPort).",
            "3. On macOS, you can also enable SOCKS Proxy under System Settings -> Network -> Proxies.",
            "4. All DNS lookups encrypt over HTTP/2 DoH on your phone before leaving the VPN."
        )
        SetupPlatform.WINDOWS_LINUX -> listOf(
            "1. Join this phone's Wi-Fi Hotspot or USB Tether from your PC.",
            "2. Windows: Settings -> Network & Internet -> Proxy -> Use setup script (PAC URL below).",
            "3. Linux/CLI: export https_proxy=http://$lanIp:$httpPort all_proxy=socks5h://$lanIp:$socksPort",
            "4. Local DNS tools can query Private DoH directly at $lanIp port $dnsPort (UDP/TCP)."
        )
    }

    RelayCardSurface {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "${platform.label} Routing Blueprint",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            steps.forEach { step ->
                Text(
                    text = step,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (authEnabled) {
                ProtocolPill(
                    label = "AUTH REQUIRED ON CLIENT",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            CopyableEndpointBar(
                label = "AUTO-CONFIG PAC URL",
                value = pacUrl,
                onCopy = { onCopy("PAC URL", pacUrl) },
                testTag = "guide_copy_pac"
            )
            CopyableEndpointBar(
                label = "HTTP / HTTPS PROXY",
                value = "$lanIp:$httpPort",
                onCopy = { onCopy("HTTPS Proxy", "$lanIp:$httpPort") },
                testTag = "guide_copy_http"
            )
            CopyableEndpointBar(
                label = "SOCKS5 PROXY (REMOTE DoH)",
                value = "socks5h://$lanIp:$socksPort",
                onCopy = { onCopy("SOCKS5 Proxy", "socks5h://$lanIp:$socksPort") },
                testTag = "guide_copy_socks"
            )
            CopyableEndpointBar(
                label = "PRIVATE DNS RELAY (UDP/TCP)",
                value = "$lanIp:$dnsPort",
                onCopy = { onCopy("Private DNS Relay", "$lanIp:$dnsPort") },
                testTag = "guide_copy_dns"
            )
        }
    }
}
