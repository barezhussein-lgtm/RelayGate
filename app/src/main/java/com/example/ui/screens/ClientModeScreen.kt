package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Https
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppRole
import com.example.model.AutoTuningGoal
import com.example.model.AutoTuningStatusState
import com.example.model.ClientPortSelection
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.ClientTunnelStatus
import com.example.model.ClientVpnDataSettings
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayConfig
import com.example.model.InstalledAppEntry
import com.example.model.RefreshRateMode
import com.example.model.ThemeMode
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.components.AppRoleSwitcherBar
import com.example.ui.components.AppearanceSettingsCard
import com.example.ui.components.AutoTuningConfigSection
import com.example.ui.components.ClientLiveDataTelemetryCard
import com.example.ui.components.ClientSplitTunnelingCard
import com.example.ui.components.ClientVpnDataHandlingCard
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.ProtocolPill
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.formatRate
import com.example.ui.components.formatUptime
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 1-Tap Client Companion Mode dashboard for connected Android phones & tablets.
 *
 * Uses RelayGate's secondary Electric Cyan accent so users can immediately distinguish a Client
 * device from a Host Gateway phone. Auto-discovers the Host over Wi-Fi Direct / Hotspot and
 * routes HTTP/HTTPS + DoH DNS + raw TCP through the Host phone's VPN with zero manual proxy setup.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClientModeDashboard(
    clientState: ClientTunnelState,
    config: GatewayConfig = GatewayConfig(),
    autoTuningState: AutoTuningStatusState = AutoTuningStatusState(),
    clientPortSelection: ClientPortSelection = ClientPortSelection(),
    clientDataSettings: ClientVpnDataSettings = ClientVpnDataSettings(),
    installedApps: List<InstalledAppEntry> = emptyList(),
    hostRunning: Boolean,
    lastSavedHostIp: String,
    lastSavedHttpPort: Int,
    lastSavedSocksPort: Int,
    lastSavedDnsPort: Int,
    themeMode: ThemeMode = ThemeMode.DARK,
    materialYouEnabled: Boolean = true,
    amoledDarkWhenSystem: Boolean = false,
    refreshRateMode: RefreshRateMode = RefreshRateMode.ADAPTIVE,
    onSelectRole: (AppRole) -> Unit,
    onScanHosts: () -> Unit,
    onSelectHost: (DiscoveredRelayHost) -> Unit,
    onToggleConnect: (DiscoveredRelayHost?) -> Unit,
    onVerifyManualHost: (ip: String, httpPort: Int, socksPort: Int, dnsPort: Int) -> Unit,
    onUpdateClientPorts: (useHttp: Boolean, useSocks: Boolean, useDns: Boolean) -> Unit = { _, _, _ -> },
    onSelectClientMtu: (Int) -> Unit = {},
    onSelectClientDataLimitMb: (Int) -> Unit = {},
    onToggleClientBlockIpv6: (Boolean) -> Unit = {},
    onToggleClientBypassLan: (Boolean) -> Unit = {},
    onToggleClientAutoReconnect: (Boolean) -> Unit = {},
    onToggleClientQuicFailover: (Boolean) -> Unit = {},
    onToggleClientMeteredDataSaver: (Boolean) -> Unit = {},
    onSelectClientSplitMode: (ClientSplitTunnelMode) -> Unit = {},
    onToggleClientSplitApp: (String) -> Unit = {},
    onClearClientSplitApps: () -> Unit = {},
    onLoadInstalledApps: () -> Unit = {},
    onFlushClientDnsCache: () -> Unit = {},
    onResetClientStats: () -> Unit = {},
    onOpenAndroidVpnSettings: () -> Unit = {},
    onSelectThemeMode: (ThemeMode) -> Unit = {},
    onToggleMaterialYou: (Boolean) -> Unit = {},
    onToggleAmoledDarkWhenSystem: (Boolean) -> Unit = {},
    onSelectRefreshRateMode: (RefreshRateMode) -> Unit = {},
    onToggleAutoTuning: (Boolean) -> Unit = {},
    onSelectAutoTuningGoal: (AutoTuningGoal) -> Unit = {},
    onToggleAutoTunePermissions: (proxyQos: Boolean?, clientVpn: Boolean?, dohProvider: Boolean?, safetyDiscovery: Boolean?) -> Unit = { _, _, _, _ -> },
    onGrantAllAutoTunePermissions: () -> Unit = {},
    onRunAutoTuningNow: () -> Unit = {},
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

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = adaptiveSpec.maxContentWidth),
            contentPadding = PaddingValues(horizontal = adaptiveSpec.horizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "client_role_switcher", contentType = "role_switcher") {
                AppRoleSwitcherBar(
                    selectedRole = AppRole.CLIENT,
                    hostRunning = hostRunning,
                    clientConnected = isConnected,
                    onSelectRole = onSelectRole
                )
            }

            // Hero Client Tunnel Power Ring Card
            item(key = "client_hero_card", contentType = "hero") {
                ClientTunnelHeroCard(
                    clientState = clientState,
                    clientPortSelection = clientPortSelection,
                    targetHost = activeOrSelected,
                    isConnected = isConnected,
                    isConnecting = isConnecting,
                    onScanHosts = onScanHosts,
                    onToggleConnect = onToggleConnectForSelected
                )
            }

            // Client Port Count & Channel Selector (1 Port, 2 Ports, or All 3 Ports)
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

            // Host Compatibility Warning Banner (scoped dynamically to the selected 1 / 2 / 3 ports)
            if (!compatibilityWarning.isNullOrBlank()) {
                val isBlocking = isBlockingCompatibilityIssue
                item(key = "client_compat_warning", contentType = "banner") {
                    val semantic = RelayTheme.semanticColors
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("client_host_compatibility_warning"),
                        shape = MaterialTheme.shapes.medium,
                        color = if (isBlocking) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
                        } else {
                            semantic.warningContainer.copy(alpha = if (semantic.isDark) 0.55f else 0.75f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isBlocking) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.65f)
                            } else {
                                semantic.warning.copy(alpha = 0.55f)
                            }
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (isBlocking) MaterialTheme.colorScheme.error else semantic.warning,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = compatibilityWarning,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isBlocking) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            }

            // Error Banner if any
            if (!clientState.errorMessage.isNullOrBlank()) {
                item(key = "client_error_banner", contentType = "banner") {
                    val semantic = RelayTheme.semanticColors
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = semantic.warningContainer.copy(alpha = if (semantic.isDark) 0.55f else 0.75f),
                        border = BorderStroke(1.dp, semantic.warning.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = semantic.warning,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = clientState.errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Live Speed, Sparkline, Data Cap & Leak Guard Telemetry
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

            // Auto-Discovered RelayGate Hosts
            item(key = "client_hosts_header", contentType = "section_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    SectionHeader(title = "Discovered RelayGate Hosts")
                    ManualScanRefreshCircleButton(
                        isScanning = clientState.isScanning,
                        onClick = onScanHosts,
                        modifier = Modifier.testTag("client_scan_hosts_button")
                    )
                }
            }

            if (clientState.discoveredHosts.isEmpty()) {
                item(key = "client_hosts_empty", contentType = "empty_state") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (clientState.isScanning) {
                                    "Searching Wi-Fi Direct & Hotspot gateway…"
                                } else {
                                    "No RelayGate Host found on current Wi-Fi"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "1. On your sharing Host phone, turn on your VPN app, start Wi-Fi Direct Hotspot (or System Hotspot), and tap Start Gateway.\n2. Join that Wi-Fi network on this device, then tap the refresh button to scan.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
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

            // Collapsible Manual Host Fallback
            item(key = "client_manual_host", contentType = "manual_host") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showManualEntry = !showManualEntry }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("client_manual_host_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SettingsEthernet,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Manual Host IP Fallback",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Use only if router blocks UDP auto-discovery",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (showManualEntry) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = "Toggle manual host entry",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(visible = showManualEntry) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                OutlinedTextField(
                                    value = manualIp,
                                    onValueChange = { manualIp = it },
                                    label = { Text("Host LAN / Wi-Fi Direct IP") },
                                    placeholder = { Text("192.168.49.1") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("client_manual_ip_input")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = manualHttpPort,
                                        onValueChange = { manualHttpPort = it.filter(Char::isDigit).take(5) },
                                        label = { Text(if (clientPortSelection.useHttp) "HTTP" else "HTTP (off)") },
                                        enabled = clientPortSelection.useHttp,
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = manualSocksPort,
                                        onValueChange = { manualSocksPort = it.filter(Char::isDigit).take(5) },
                                        label = { Text(if (clientPortSelection.useSocks) "SOCKS5" else "SOCKS (off)") },
                                        enabled = clientPortSelection.useSocks,
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = manualDnsPort,
                                        onValueChange = { manualDnsPort = it.filter(Char::isDigit).take(5) },
                                        label = { Text(if (clientPortSelection.useDns) "DoH" else "DoH (off)") },
                                        enabled = clientPortSelection.useDns,
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Button(
                                    onClick = {
                                        onVerifyManualHost(
                                            manualIp.trim(),
                                            manualHttpPort.toIntOrNull() ?: 8080,
                                            manualSocksPort.toIntOrNull() ?: 1080,
                                            manualDnsPort.toIntOrNull() ?: 5353
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("client_verify_manual_host_button"),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.onSecondary
                                    )
                                ) {
                                    Text("Verify & Select Host")
                                }
                            }
                        }
                    }
                }
            }

            // VPN Data Handling, MTU, Data Cap, Leak Protection & Always-On Shortcut
            item(key = "client_vpn_data_handling", contentType = "data_handling") {
                ClientVpnDataHandlingCard(
                    settings = clientDataSettings,
                    isTunnelConnected = isConnected,
                    isAlwaysOn = clientState.isAlwaysOn,
                    isLockdownEnabled = clientState.isLockdownEnabled,
                    onSelectMtu = onSelectClientMtu,
                    onSelectDataLimitMb = onSelectClientDataLimitMb,
                    onToggleBlockIpv6 = onToggleClientBlockIpv6,
                    onToggleBypassLan = onToggleClientBypassLan,
                    onToggleAutoReconnect = onToggleClientAutoReconnect,
                    onToggleQuicFailover = onToggleClientQuicFailover,
                    onToggleMeteredDataSaver = onToggleClientMeteredDataSaver,
                    onOpenAndroidVpnSettings = onOpenAndroidVpnSettings
                )
            }

            // Best-Effort Auto Tuning (Manual Opt-In)
            item(key = "client_auto_tuning", contentType = "auto_tuning") {
                AutoTuningConfigSection(
                    config = config,
                    autoTuningState = autoTuningState,
                    onToggleAutoTuning = onToggleAutoTuning,
                    onSelectGoal = onSelectAutoTuningGoal,
                    onTogglePermission = onToggleAutoTunePermissions,
                    onGrantAllPermissions = onGrantAllAutoTunePermissions,
                    onRunOptimizeNow = onRunAutoTuningNow
                )
            }

            // Per-App Split Tunneling (Play-Compliant Launcher App Selector)
            item(key = "client_split_tunneling", contentType = "split_tunneling") {
                ClientSplitTunnelingCard(
                    mode = clientDataSettings.splitTunnelMode,
                    selectedPackages = clientDataSettings.splitTunnelPackages,
                    installedApps = installedApps,
                    isLockdownEnabled = clientState.isLockdownEnabled,
                    onSelectMode = onSelectClientSplitMode,
                    onToggleAppPackage = onToggleClientSplitApp,
                    onClearAllPackages = onClearClientSplitApps,
                    onLoadInstalledApps = onLoadInstalledApps
                )
            }

            // Inline Appearance, AMOLED & Material You Switcher (replaces Host Config tab while in Client Mode)
            item(key = "client_appearance", contentType = "appearance") {
                SectionHeader(title = stringResource(R.string.section_appearance))
                Spacer(Modifier.height(4.dp))
                AppearanceSettingsCard(
                    themeMode = themeMode,
                    materialYouEnabled = materialYouEnabled,
                    amoledDarkWhenSystem = amoledDarkWhenSystem,
                    refreshRateMode = refreshRateMode,
                    onSelectThemeMode = onSelectThemeMode,
                    onToggleMaterialYou = onToggleMaterialYou,
                    onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
                    onSelectRefreshRateMode = onSelectRefreshRateMode,
                    tagPrefix = "client_"
                )
            }

            item(key = "client_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun ClientPortSelectorCard(
    selection: ClientPortSelection,
    httpPort: Int,
    socksPort: Int,
    dnsPort: Int,
    isConnected: Boolean,
    onUpdatePorts: (useHttp: Boolean, useSocks: Boolean, useDns: Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("client_port_selector_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_client_routing_ports),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                ProtocolPill(
                    label = selection.countBadge,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.secondary
                )
            }

            // Quick Count Selector: 1 Port / 2 Ports / All 3
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactChoiceChip(
                    label = stringResource(R.string.client_ports_one),
                    selected = selection.activeCount == 1,
                    onClick = {
                        val next = selection.withTargetCount(1)
                        onUpdatePorts(next.useHttp, next.useSocks, next.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_count_1")
                )
                CompactChoiceChip(
                    label = stringResource(R.string.client_ports_two),
                    selected = selection.activeCount == 2,
                    onClick = {
                        val next = selection.withTargetCount(2)
                        onUpdatePorts(next.useHttp, next.useSocks, next.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_count_2")
                )
                CompactChoiceChip(
                    label = stringResource(R.string.client_ports_all_three),
                    selected = selection.activeCount == 3,
                    onClick = {
                        val next = selection.withTargetCount(3)
                        onUpdatePorts(next.useHttp, next.useSocks, next.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_count_3")
                )
            }

            // Individual Port Toggle Pills (pick exact 1, 2, or 3 ports)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ClientPortChannelToggle(
                    title = "HTTP",
                    portText = ":$httpPort",
                    icon = Icons.Rounded.Https,
                    selected = selection.useHttp,
                    onClick = {
                        onUpdatePorts(!selection.useHttp, selection.useSocks, selection.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_toggle_http")
                )
                ClientPortChannelToggle(
                    title = "SOCKS5",
                    portText = ":$socksPort",
                    icon = Icons.Rounded.Hub,
                    selected = selection.useSocks,
                    onClick = {
                        onUpdatePorts(selection.useHttp, !selection.useSocks, selection.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_toggle_socks")
                )
                ClientPortChannelToggle(
                    title = "DoH DNS",
                    portText = ":$dnsPort",
                    icon = Icons.Rounded.Dns,
                    selected = selection.useDns,
                    onClick = {
                        onUpdatePorts(selection.useHttp, selection.useSocks, !selection.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_toggle_dns")
                )
            }

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = selection.routingExplanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isConnected) {
                        Text(
                            text = "Tunnel is live — changing ports reconnects automatically.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClientPortChannelToggle(
    title: String,
    portText: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.secondary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.Check else icon,
                    contentDescription = stringResource(R.string.cd_client_port_toggle),
                    tint = if (selected) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (selected) portText else "OFF",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                },
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClientTunnelHeroCard(
    clientState: ClientTunnelState,
    clientPortSelection: ClientPortSelection,
    targetHost: DiscoveredRelayHost?,
    isConnected: Boolean,
    isConnecting: Boolean,
    onScanHosts: () -> Unit,
    onToggleConnect: () -> Unit
) {
    val semantic = RelayTheme.semanticColors
    val effectivePorts = if (isConnected) clientState.activePorts else clientPortSelection
    val powerScale by animateFloatAsState(
        targetValue = if (isConnected) 1.03f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "clientPowerScale"
    )
    val hasBlockingIssue = !isConnected && targetHost?.hasBlockingIssueFor(clientPortSelection) == true
    val ringColor by animateColorAsState(
        targetValue = when {
            isConnected -> MaterialTheme.colorScheme.secondary
            hasBlockingIssue -> MaterialTheme.colorScheme.error
            isConnecting -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.outline
        },
        label = "clientRingColor"
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isConnected) 1.5.dp else 1.dp,
            color = if (isConnected) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (isConnected || isConnecting) {
                val glow = if (isConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                Canvas(modifier = Modifier.matchParentSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glow.copy(alpha = if (semantic.isAmoled) 0.16f else 0.12f),
                                Color.Transparent
                            ),
                            center = androidx.compose.ui.geometry.Offset(64.dp.toPx(), size.height * 0.55f),
                            radius = size.minDimension * 0.85f
                        )
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPulseDot(
                            isActive = isConnected,
                            activeColor = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = if (isConnected) {
                                "CLIENT TUNNEL • ${formatUptime(clientState.uptimeSeconds)}"
                            } else {
                                clientState.status.label
                            },
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = if (isConnected) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (clientState.isAlwaysOn) {
                            ProtocolPill(
                                label = stringResource(R.string.badge_always_on),
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        if (clientState.isLockdownEnabled) {
                            ProtocolPill(
                                label = stringResource(R.string.badge_lockdown),
                                containerColor = semantic.warningContainer,
                                contentColor = semantic.onWarningContainer
                            )
                        }
                        ProtocolPill(
                            label = effectivePorts.countBadge,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    ManualScanRefreshCircleButton(
                        isScanning = clientState.isScanning,
                        onClick = onScanHosts,
                        modifier = Modifier.testTag("client_hero_scan_refresh_button")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Box(
                        modifier = Modifier.size(94.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isConnected) {
                            ClientPowerRingHalo(ringColor = ringColor)
                        }
                        Surface(
                            modifier = Modifier
                                .size(80.dp)
                                .scale(powerScale)
                                .clip(CircleShape)
                                .clickable(onClick = onToggleConnect)
                                .testTag("client_vpn_power_button"),
                            shape = CircleShape,
                            color = if (isConnected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(2.5.dp, ringColor)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.PowerSettingsNew,
                                    contentDescription = stringResource(R.string.cd_client_vpn_toggle),
                                    tint = if (isConnected) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = when {
                                isConnected -> "Connected (${effectivePorts.activePortNames.joinToString(" + ")})"
                                clientState.isWaitingForHost && clientState.isLockdownEnabled -> "Lockdown Active • Waiting for Host…"
                                clientState.isWaitingForHost -> "Always-On Waiting for Host…"
                                clientState.isReconnecting -> "Reconnecting (Attempt ${clientState.reconnectAttempts})…"
                                isConnecting -> "Establishing Tunnel…"
                                hasBlockingIssue -> "Adjust Host or Port Selection"
                                targetHost != null -> "Tap to Connect (${effectivePorts.activePortNames.joinToString(" + ")})"
                                else -> "Scan to Find Host Phone"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = if (hasBlockingIssue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = targetHost?.let { "${it.hostIp}:${effectivePorts.primaryPortFor(it)}" } ?: "No Host Selected",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = clientState.statusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "DOWN",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatRate(clientState.currentDownBps),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "UP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatRate(clientState.currentUpBps),
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "CHANNELS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = effectivePorts.shortLabel,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClientPowerRingHalo(ringColor: Color) {
    val haloTransition = rememberInfiniteTransition(label = "clientHalo")
    val haloScale by haloTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "clientHaloScale"
    )
    val haloAlpha by haloTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "clientHaloAlpha"
    )
    Box(
        modifier = Modifier
            .size(86.dp)
            .border(1.5.dp, ringColor.copy(alpha = 0.22f), CircleShape)
    )
    Box(
        modifier = Modifier
            .size(78.dp)
            .graphicsLayer {
                scaleX = haloScale
                scaleY = haloScale
                alpha = haloAlpha
            }
            .background(ringColor, CircleShape)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveredHostCard(
    host: DiscoveredRelayHost,
    selectedPorts: ClientPortSelection,
    selected: Boolean,
    connected: Boolean,
    onSelect: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onSelect)
            .testTag("discovered_host_${host.hostIp}"),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.40f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (host.vpnActive) Icons.Rounded.Lock else Icons.Rounded.Router,
                        contentDescription = null,
                        tint = if (host.vpnActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${host.hostIp}:${selectedPorts.primaryPortFor(host)}",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ProtocolPill(
                        label = host.source.badge,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (host.vpnActive) {
                        ProtocolPill(
                            label = "HOST VPN ON",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                    ProtocolPill(
                        label = "${host.latencyMs}ms",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.secondary
                    )
                    if (host.authRequired && (selectedPorts.useHttp || selectedPorts.useSocks)) {
                        ProtocolPill(
                            label = "AUTH ON",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    }
                    if (!host.httpRunning && selectedPorts.useHttp) {
                        ProtocolPill(
                            label = "HTTP OFF",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    }
                    if (!host.socksRunning && selectedPorts.useSocks) {
                        val warn = RelayTheme.semanticColors
                        ProtocolPill(
                            label = "SOCKS5 OFF",
                            containerColor = if (!selectedPorts.useHttp && !selectedPorts.useDns) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                warn.warningContainer
                            },
                            contentColor = if (!selectedPorts.useHttp && !selectedPorts.useDns) {
                                MaterialTheme.colorScheme.error
                            } else {
                                warn.warning
                            }
                        )
                    }
                    if (!host.dnsRunning && selectedPorts.useDns) {
                        val warn = RelayTheme.semanticColors
                        ProtocolPill(
                            label = "DoH OFF",
                            containerColor = if (!selectedPorts.useHttp && !selectedPorts.useSocks) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                warn.warningContainer
                            },
                            contentColor = if (!selectedPorts.useHttp && !selectedPorts.useSocks) {
                                MaterialTheme.colorScheme.error
                            } else {
                                warn.warning
                            }
                        )
                    }
                }
                Text(
                    text = "HTTP :${host.httpPort} • SOCKS5 :${host.socksPort} • DoH :${host.dnsPort} (${host.dohProviderName})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (connected || selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = if (connected) "Connected host" else "Selected host",
                    tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun ManualScanRefreshCircleButton(
    isScanning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor by animateColorAsState(
        targetValue = if (isScanning) {
            MaterialTheme.colorScheme.secondary
        } else {
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
        },
        label = "manualScanCircleBorder"
    )
    IconButton(
        onClick = onClick,
        enabled = !isScanning,
        modifier = modifier
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            border = BorderStroke(
                width = if (isScanning) 1.5.dp else 1.dp,
                color = borderColor
            ),
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.secondary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_client_manual_scan_refresh),
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

