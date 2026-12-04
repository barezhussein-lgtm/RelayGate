package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AppRole
import com.example.model.ClientPortSelection
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.ClientTunnelStatus
import com.example.model.ClientVpnDataSettings
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayConfig
import com.example.model.TrustedHotspotScannerState
import com.example.model.TrustedHotspotServiceStatus
import com.example.network.DataPlaneEfficiencyState
import com.example.network.PowerPostureState
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.components.AppRoleSwitcherBar
import com.example.ui.components.ClientLiveDataTelemetryCard
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.SectionHeader
import com.example.ui.components.TonalIconBadge

/**
 * 1-Tap Client Companion Mode dashboard for connected Android phones & tablets.
 *
 * Uses RelayGate's secondary Electric Cyan accent so users can immediately distinguish a Client
 * device from a Host Gateway phone, and keeps configuration deep-linked into Settings.
 */
@Composable
fun ClientModeDashboard(
    clientState: ClientTunnelState,
    config: GatewayConfig = GatewayConfig(),
    clientPortSelection: ClientPortSelection = ClientPortSelection(),
    clientDataSettings: ClientVpnDataSettings = ClientVpnDataSettings(),
    hostRunning: Boolean,
    lastSavedHostIp: String,
    lastSavedHttpPort: Int,
    lastSavedSocksPort: Int,
    lastSavedDnsPort: Int,
    onSelectRole: (AppRole) -> Unit,
    onScanHosts: () -> Unit,
    onSelectHost: (DiscoveredRelayHost) -> Unit,
    onToggleConnect: (DiscoveredRelayHost?) -> Unit,
    onStopBackgroundWatch: () -> Unit = {},
    onVerifyManualHost: (ip: String, httpPort: Int, socksPort: Int, dnsPort: Int) -> Unit,
    onUpdateClientPorts: (useHttp: Boolean, useSocks: Boolean, useDns: Boolean) -> Unit = { _, _, _ -> },
    onFlushClientDnsCache: () -> Unit = {},
    onResetClientStats: () -> Unit = {},
    trustedHotspotState: TrustedHotspotScannerState = TrustedHotspotScannerState(),
    onOpenSettingsCategory: (SettingsCategory) -> Unit = {},
    powerPosture: PowerPostureState = PowerPostureState(),
    dataPlaneEfficiency: DataPlaneEfficiencyState = DataPlaneEfficiencyState(),
    adaptiveSpec: AdaptiveLayoutSpec = AdaptiveLayoutSpec(),
    modifier: Modifier = Modifier
) {
    val isConnected = clientState.status == ClientTunnelStatus.CONNECTED
    val isConnecting = clientState.status == ClientTunnelStatus.CONNECTING || clientState.isReconnecting
    val activeOrSelected = clientState.activeHost ?: clientState.selectedHost
    val displayHttpPort = activeOrSelected?.httpPort ?: lastSavedHttpPort
    val displaySocksPort = activeOrSelected?.socksPort ?: lastSavedSocksPort
    val displayDnsPort = activeOrSelected?.dnsPort ?: lastSavedDnsPort

    var showManualEntry by remember { mutableStateOf(false) }
    var manualIp by remember(lastSavedHostIp) {
        mutableStateOf(lastSavedHostIp.ifBlank { "192.168.49.1" })
    }
    var manualHttpPort by remember(lastSavedHttpPort) { mutableStateOf(lastSavedHttpPort.toString()) }
    var manualSocksPort by remember(lastSavedSocksPort) { mutableStateOf(lastSavedSocksPort.toString()) }
    var manualDnsPort by remember(lastSavedDnsPort) { mutableStateOf(lastSavedDnsPort.toString()) }
    val compatibilityWarning = remember(activeOrSelected, clientPortSelection) {
        activeOrSelected?.compatibilityWarningFor(clientPortSelection)
    }
    val isBlockingCompatibilityIssue = remember(activeOrSelected, clientPortSelection) {
        activeOrSelected?.hasBlockingIssueFor(clientPortSelection) == true
    }
    val onToggleConnectForSelected = remember(activeOrSelected, onToggleConnect) {
        { onToggleConnect(activeOrSelected) }
    }

    val primaryControlItems: LazyListScope.() -> Unit = {
        item(key = "client_role_switcher", contentType = "role_switcher") {
            AppRoleSwitcherBar(
                selectedRole = AppRole.CLIENT,
                hostRunning = hostRunning,
                clientConnected = isConnected,
                onSelectRole = onSelectRole
            )
        }
        item(key = "client_hero_card", contentType = "hero") {
            ClientTunnelHeroCard(
                clientState = clientState,
                clientPortSelection = clientPortSelection,
                targetHost = activeOrSelected,
                isConnected = isConnected,
                isConnecting = isConnecting,
                powerPosture = powerPosture,
                dataPlaneEfficiency = dataPlaneEfficiency,
                onToggleConnect = onToggleConnectForSelected,
                onStopBackgroundWatch = onStopBackgroundWatch
            )
        }
        item(key = "client_port_selector", contentType = "port_selector") {
            ClientPortSelectorCard(
                selection = clientPortSelection,
                httpPort = displayHttpPort,
                socksPort = displaySocksPort,
                dnsPort = displayDnsPort,
                isConnected = isConnected,
                onUpdatePorts = onUpdateClientPorts
            )
        }
        if (!compatibilityWarning.isNullOrBlank()) {
            item(key = "client_compat_warning", contentType = "banner") {
                ClientAlertBanner(
                    text = compatibilityWarning,
                    isBlocking = isBlockingCompatibilityIssue,
                    testTag = "client_host_compatibility_warning"
                )
            }
        }
        if (!clientState.errorMessage.isNullOrBlank()) {
            item(key = "client_error_banner", contentType = "banner") {
                ClientAlertBanner(text = clientState.errorMessage)
            }
        }
        if (isConnected || clientState.totalSessionBytes > 0L || clientState.dataLimitReached) {
            item(key = "client_live_telemetry", contentType = "telemetry") {
                ClientLiveDataTelemetryCard(
                    clientState = clientState,
                    dataSettings = clientDataSettings,
                    onFlushDnsCache = onFlushClientDnsCache,
                    onResetStats = onResetClientStats
                )
            }
        }
    }

    val discoveryAndShortcutsItems: LazyListScope.() -> Unit = {
        item(key = "client_hosts_header", contentType = "section_header") {
            SectionHeader(
                title = "Discovered RelayGate Hosts",
                accentColor = MaterialTheme.colorScheme.secondary,
                trailing = {
                    ManualScanRefreshCircleButton(
                        isScanning = clientState.isScanning,
                        onClick = onScanHosts,
                        modifier = Modifier.testTag("client_scan_hosts_button")
                    )
                }
            )
        }

        if (clientState.discoveredHosts.isEmpty()) {
            item(key = "client_hosts_empty", contentType = "empty_state") {
                EmptyStatePanel(
                    icon = Icons.Rounded.Radar,
                    iconTint = MaterialTheme.colorScheme.secondary,
                    iconContainerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    title = if (clientState.isScanning) {
                        "Searching Wi-Fi Direct & Hotspot gateway…"
                    } else {
                        "No RelayGate Host found on current Wi-Fi"
                    },
                    subtitle = "1. On the Host phone, turn on VPN, start Wi-Fi Direct or System Hotspot, and tap Start Gateway.\n2. Join that Wi-Fi network here and scan.",
                    actionLabel = if (!clientState.isScanning) "Scan for Hosts" else null,
                    onAction = if (!clientState.isScanning) onScanHosts else null
                )
            }
        } else {
            items(
                count = clientState.discoveredHosts.size,
                key = { idx -> clientState.discoveredHosts[idx].key },
                contentType = { "discovered_host" }
            ) { idx ->
                val host = clientState.discoveredHosts[idx]
                val selected = activeOrSelected?.key == host.key
                val onSelectItem = remember(host, onSelectHost) { { onSelectHost(host) } }
                DiscoveredHostCard(
                    host = host,
                    selectedPorts = clientPortSelection,
                    selected = selected,
                    connected = isConnected && clientState.activeHost?.key == host.key,
                    onSelect = onSelectItem
                )
            }
        }

        item(key = "client_manual_host", contentType = "manual_host") {
            ManualHostFallbackCard(
                expanded = showManualEntry,
                onToggleExpanded = { showManualEntry = !showManualEntry },
                manualIp = manualIp,
                onManualIpChange = { manualIp = it },
                manualHttpPort = manualHttpPort,
                onManualHttpPortChange = { manualHttpPort = it },
                manualSocksPort = manualSocksPort,
                onManualSocksPortChange = { manualSocksPort = it },
                manualDnsPort = manualDnsPort,
                onManualDnsPortChange = { manualDnsPort = it },
                clientPortSelection = clientPortSelection,
                onVerifyManualHost = {
                    onVerifyManualHost(
                        manualIp.trim(),
                        manualHttpPort.toIntOrNull() ?: 8080,
                        manualSocksPort.toIntOrNull() ?: 1080,
                        manualDnsPort.toIntOrNull() ?: 5353
                    )
                }
            )
        }

        item(key = "client_settings_shortcut", contentType = "settings_shortcut") {
            ClientSettingsQuickSummaryCard(
                config = config,
                clientDataSettings = clientDataSettings,
                trustedHotspotState = trustedHotspotState,
                onOpenSettingsCategory = onOpenSettingsCategory
            )
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        if (adaptiveSpec.useTwoPaneLayout) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = adaptiveSpec.maxContentWidth)
                    .padding(horizontal = adaptiveSpec.horizontalPadding),
                horizontalArrangement = Arrangement.spacedBy(adaptiveSpec.paneSpacing)
            ) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    primaryControlItems()
                    item(key = "client_left_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    discoveryAndShortcutsItems()
                    item(key = "client_right_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = adaptiveSpec.maxContentWidth),
                contentPadding = PaddingValues(horizontal = adaptiveSpec.horizontalPadding, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                primaryControlItems()
                discoveryAndShortcutsItems()
                item(key = "client_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClientSettingsQuickSummaryCard(
    config: GatewayConfig,
    clientDataSettings: ClientVpnDataSettings,
    trustedHotspotState: TrustedHotspotScannerState,
    onOpenSettingsCategory: (SettingsCategory) -> Unit
) {
    val splitSummary = when (clientDataSettings.splitTunnelMode) {
        ClientSplitTunnelMode.OFF -> "All Apps"
        ClientSplitTunnelMode.EXCLUDE -> "Exclude ${clientDataSettings.splitTunnelPackages.size}"
        ClientSplitTunnelMode.INCLUDE_ONLY -> "Only ${clientDataSettings.splitTunnelPackages.size}"
    }
    val hotspotLabel = if (config.trustedHotspotAutoHandshakeEnabled) {
        if (trustedHotspotState.status == TrustedHotspotServiceStatus.SCANNING) {
            "Auto Watching"
        } else {
            "Auto ${trustedHotspotState.status.badge}"
        }
    } else {
        "Manual Wi-Fi"
    }

    RelayCardSurface(
        modifier = Modifier.testTag("client_settings_shortcut_card"),
        accentBorderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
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
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(
                    icon = Icons.Rounded.Tune,
                    contentDescription = null,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    size = 38.dp
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Tunnel, Split-Apps & Wi-Fi Rules",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ProtocolPill(
                            label = "MTU ${clientDataSettings.normalizedMtu}B",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ProtocolPill(
                            label = splitSummary,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ProtocolPill(
                            label = hotspotLabel,
                            containerColor = if (config.trustedHotspotAutoHandshakeEnabled) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (config.trustedHotspotAutoHandshakeEnabled) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = { onOpenSettingsCategory(SettingsCategory.CLIENT_TUNNEL_DATA) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("client_open_tunnel_settings"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text("Tunnel Data", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = { onOpenSettingsCategory(SettingsCategory.CLIENT_SPLIT_TUNNELING) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("client_open_split_settings"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text("Split Apps", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = { onOpenSettingsCategory(SettingsCategory.CLIENT_TRUSTED_HOTSPOTS) },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("client_open_hotspot_settings"),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Text("Trusted Wi-Fi", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
