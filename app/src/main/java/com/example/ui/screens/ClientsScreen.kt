package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.ClientConnectionStatus
import com.example.model.ClientPriority
import com.example.model.ConnectedClient
import com.example.model.DiscoverySource
import com.example.model.GatewayStatus
import com.example.model.NetworkDeviceType
import com.example.model.NetworkScannerState
import com.example.model.ProtocolType
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.GatewayUiState
import com.example.ui.components.AccessControlDialog
import com.example.ui.components.BindMacDialog
import com.example.ui.components.ClientPrioritySelectorRow
import com.example.ui.components.ClientQosLanePill
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.CopyableEndpointBar
import com.example.ui.components.DeviceSignalStrengthBadge
import com.example.ui.components.DeviceTypeBadge
import com.example.ui.components.NetworkDiscoveryBar
import com.example.ui.components.ProtocolPill
import com.example.ui.components.QosStatusStrip
import com.example.ui.components.RealTimeThroughputMonitorDashboard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.deviceSeriesColor
import com.example.ui.components.deviceTypeIcon
import com.example.ui.components.formatBytes
import com.example.ui.components.formatRate
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

private enum class SetupPlatform(val label: String) {
    AUTO_PAC("Auto PAC"),
    ANDROID("Android"),
    IOS_MAC("iOS / macOS"),
    WINDOWS_LINUX("Win / Linux")
}

private enum class DeviceStatusFilter(val label: String) {
    ALL("All"),
    ACTIVE("Connected"),
    DISCOVERED("LAN Nodes"),
    IDLE("Idle"),
    BLOCKED("Blocked")
}

@Composable
fun ClientsScreen(
    uiState: GatewayUiState,
    scannerState: NetworkScannerState = NetworkScannerState(),
    onCopy: (label: String, value: String) -> Unit,
    onSetAccessMode: (AccessControlMode) -> Unit,
    onAddAccessRule: (rawAddress: String, listType: AccessListType, label: String) -> String?,
    onRemoveAccessRule: (AccessControlRule) -> Unit,
    onToggleDeviceAccess: (clientIp: String, resolvedMac: String?) -> Unit,
    onBindDeviceMac: (clientIp: String, rawMac: String) -> String?,
    onToggleQos: (Boolean) -> Unit = {},
    onSetClientPriority: (clientIp: String, priority: ClientPriority) -> Unit = { _, _ -> },
    onToggleAutoScan: (Boolean) -> Unit = {},
    onScanNetworkNow: () -> Unit = {},
    onRunDiagnostics: () -> Unit,
    onShowMessage: (String) -> Unit,
    adaptiveSpec: AdaptiveLayoutSpec = AdaptiveLayoutSpec(),
    modifier: Modifier = Modifier
) {
    var selectedPlatform by rememberSaveable { mutableStateOf(SetupPlatform.AUTO_PAC) }
    var statusFilter by rememberSaveable { mutableStateOf(DeviceStatusFilter.ALL) }
    var focusedClientIp by rememberSaveable { mutableStateOf<String?>(null) }
    var showSetupGuide by rememberSaveable { mutableStateOf(false) }
    var showToolsPanel by rememberSaveable { mutableStateOf(false) }
    var showAccessControlDialog by rememberSaveable { mutableStateOf(false) }
    var macDialogClientIp by rememberSaveable { mutableStateOf<String?>(null) }

    val lanIp = uiState.displayLanIp
    val cfg = uiState.config
    val gatewayRunning = uiState.telemetry.status == GatewayStatus.RUNNING
    val allClients = uiState.telemetry.clients
    val activeCount = remember(allClients, gatewayRunning) {
        allClients.count { it.effectiveConnectionStatus(gatewayRunning) == ClientConnectionStatus.ACTIVE }
    }
    val totalSessionBytes = (uiState.telemetry.totalBytesDown + uiState.telemetry.totalBytesUp).coerceAtLeast(1L)
    val aggregateRateBps = uiState.telemetry.currentDownBps + uiState.telemetry.currentUpBps
    val activePolicyRuleCount = remember(cfg.accessControlMode, cfg.blacklistedRules, cfg.whitelistedRules, cfg.accessRules) {
        when (cfg.accessControlMode) {
            AccessControlMode.BLACKLIST -> cfg.blacklistedRules.size
            AccessControlMode.WHITELIST -> cfg.whitelistedRules.size
            AccessControlMode.DISABLED -> cfg.accessRules.size
        }
    }

    val filteredClients = remember(allClients, statusFilter, gatewayRunning) {
        if (statusFilter == DeviceStatusFilter.ALL) {
            allClients
        } else {
            allClients.filter { client ->
                val effectiveStatus = client.effectiveConnectionStatus(gatewayRunning)
                when (statusFilter) {
                    DeviceStatusFilter.ALL -> true
                    DeviceStatusFilter.ACTIVE -> effectiveStatus == ClientConnectionStatus.ACTIVE
                    DeviceStatusFilter.DISCOVERED -> effectiveStatus == ClientConnectionStatus.DISCOVERED
                    DeviceStatusFilter.IDLE -> effectiveStatus == ClientConnectionStatus.IDLE
                    DeviceStatusFilter.BLOCKED -> effectiveStatus == ClientConnectionStatus.BLOCKED
                }
            }
        }
    }
    val clientPairs = remember(filteredClients, adaptiveSpec.cardColumns) {
        if (adaptiveSpec.cardColumns >= 2) filteredClients.chunked(2) else emptyList()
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
                // Left Pane: Summary KPI, Live Bandwidth Graph, Access Policy, Setup Blueprint
                LazyColumn(
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "clients_summary_strip", contentType = "summary") {
                        ClientsSummaryStripCard(
                            activeCount = activeCount,
                            totalClients = allClients.size,
                            aggregateRateBps = aggregateRateBps,
                            totalBytes = uiState.telemetry.totalBytesDown + uiState.telemetry.totalBytesUp,
                            accessControlMode = cfg.accessControlMode,
                            activePolicyRuleCount = activePolicyRuleCount
                        )
                    }
                    item(key = "clients_qos_strip", contentType = "qos") {
                        QosStatusStrip(
                            qosEnabled = cfg.qosEnabled,
                            throughputProfile = cfg.throughputProfile,
                            snapshot = uiState.telemetry.qosSnapshot,
                            onToggleQos = { enabled ->
                                onToggleQos(enabled)
                                onShowMessage(
                                    if (enabled) "Fair QoS enabled: max burst + reserved floor"
                                    else "Fair QoS paused (raw passthrough)"
                                )
                            },
                            switchTag = "clients_qos_switch"
                        )
                    }
                    item(key = "clients_throughput_dashboard", contentType = "dashboard") {
                        SectionHeader(title = stringResource(R.string.section_device_bandwidth))
                        Spacer(Modifier.height(4.dp))
                        RealTimeThroughputMonitorDashboard(
                            gatewayHistory = uiState.telemetry.throughputHistory,
                            currentDownBps = uiState.telemetry.currentDownBps,
                            currentUpBps = uiState.telemetry.currentUpBps,
                            totalBytesDown = uiState.telemetry.totalBytesDown,
                            totalBytesUp = uiState.telemetry.totalBytesUp,
                            clients = allClients,
                            selectedClientIp = focusedClientIp,
                            onSelectClientIp = { focusedClientIp = it }
                        )
                    }
                    item(key = "clients_access_policy", contentType = "access_policy") {
                        AccessPolicySummaryBar(
                            mode = cfg.accessControlMode,
                            blacklistCount = cfg.blacklistedRules.size,
                            whitelistCount = cfg.whitelistedRules.size,
                            onSelectMode = { mode ->
                                onSetAccessMode(mode)
                                onShowMessage("Access policy: ${mode.label} mode")
                            },
                            onManageRulesClick = { showAccessControlDialog = true }
                        )
                    }
                    item(key = "clients_setup_guide_header", contentType = "setup_header") {
                        ClientsSetupGuideToggleHeader(
                            lanIp = lanIp,
                            httpPort = cfg.httpPort,
                            showSetupGuide = showSetupGuide,
                            onToggle = { showSetupGuide = !showSetupGuide }
                        )
                    }
                    item(key = "clients_setup_guide_body", contentType = "setup_body") {
                        ClientsSetupGuideBody(
                            showSetupGuide = showSetupGuide,
                            selectedPlatform = selectedPlatform,
                            onSelectPlatform = { selectedPlatform = it },
                            lanIp = lanIp,
                            httpPort = cfg.httpPort,
                            socksPort = cfg.socksPort,
                            dnsPort = cfg.dnsPort,
                            forceDoh = cfg.proxyDnsViaDoh,
                            authEnabled = cfg.authEnabled,
                            onCopy = onCopy
                        )
                    }
                    item(key = "clients_left_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
                }

                // Right Pane: LAN Auto-Discovery & Local Network Devices List
                LazyColumn(
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "clients_discovery_bar", contentType = "discovery_bar") {
                        NetworkDiscoveryBar(
                            autoScanEnabled = cfg.autoNetworkScanEnabled,
                            scannerState = scannerState,
                            onToggleAutoScan = { enabled ->
                                onToggleAutoScan(enabled)
                                onShowMessage(
                                    if (enabled) "Background LAN auto-discovery enabled"
                                    else "Background LAN auto-discovery paused"
                                )
                            },
                            onScanNow = {
                                onScanNetworkNow()
                                onShowMessage("Scanning local network for devices…")
                            }
                        )
                    }
                    item(key = "clients_devices_header", contentType = "devices_header") {
                        ClientsDevicesHeaderAndFilters(
                            activeConnections = uiState.telemetry.activeConnections,
                            statusFilter = statusFilter,
                            onSelectFilter = { statusFilter = it }
                        )
                    }

                    if (filteredClients.isEmpty()) {
                        item(key = "clients_empty", contentType = "empty_state") {
                            EmptyClientsCard(
                                hasAnyClients = allClients.isNotEmpty(),
                                isScanningNow = scannerState.isScanningNow,
                                lanIp = lanIp,
                                httpPort = cfg.httpPort,
                                onScanNow = {
                                    onScanNetworkNow()
                                    onShowMessage("Scanning local network for devices…")
                                },
                                onRunDiagnostics = onRunDiagnostics
                            )
                        }
                    } else {
                        items(
                            items = filteredClients,
                            key = { it.ipAddress },
                            contentType = { "client_card" }
                        ) { client ->
                            val isFocused = focusedClientIp == client.ipAddress
                            ConnectedClientCard(
                                client = client,
                                gatewayRunning = gatewayRunning,
                                accessMode = cfg.accessControlMode,
                                qosEnabled = cfg.qosEnabled,
                                trafficShare = (client.totalBytes.toFloat() / totalSessionBytes.toFloat()).coerceIn(0f, 1f),
                                isFocusedOnGraph = isFocused,
                                onFocusClick = {
                                    focusedClientIp = if (isFocused) null else client.ipAddress
                                },
                                onToggleAccess = { onToggleDeviceAccess(client.ipAddress, client.macAddress) },
                                onBindMacClick = { macDialogClientIp = client.ipAddress },
                                onSelectPriority = { tier ->
                                    onSetClientPriority(client.ipAddress, tier)
                                    onShowMessage("${client.ipAddress} priority set to ${tier.label}")
                                }
                            )
                        }
                    }

                    item(key = "clients_right_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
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
                item(key = "clients_summary_strip", contentType = "summary") {
                    ClientsSummaryStripCard(
                        activeCount = activeCount,
                        totalClients = allClients.size,
                        aggregateRateBps = aggregateRateBps,
                        totalBytes = uiState.telemetry.totalBytesDown + uiState.telemetry.totalBytesUp,
                        accessControlMode = cfg.accessControlMode,
                        activePolicyRuleCount = activePolicyRuleCount
                    )
                }

                // Real-Time Throughput Monitor front-and-center for smartphone workflow
                item(key = "clients_throughput_dashboard", contentType = "dashboard") {
                    RealTimeThroughputMonitorDashboard(
                        gatewayHistory = uiState.telemetry.throughputHistory,
                        currentDownBps = uiState.telemetry.currentDownBps,
                        currentUpBps = uiState.telemetry.currentUpBps,
                        totalBytesDown = uiState.telemetry.totalBytesDown,
                        totalBytesUp = uiState.telemetry.totalBytesUp,
                        clients = allClients,
                        selectedClientIp = focusedClientIp,
                        onSelectClientIp = { focusedClientIp = it }
                    )
                }

                // One-Handed Smartphone Quick Actions Strip (reduces scroll clutter)
                item(key = "clients_phone_quick_actions", contentType = "quick_actions") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("monitor_phone_quick_actions"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CompactChoiceChip(
                            label = if (scannerState.isScanningNow) "Scanning…" else "Scan LAN",
                            selected = scannerState.isScanningNow,
                            onClick = {
                                onScanNetworkNow()
                                onShowMessage("Scanning local network for devices…")
                            },
                            leadingIcon = Icons.Rounded.WifiFind,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_action_scan_lan")
                        )
                        CompactChoiceChip(
                            label = "Access ($activePolicyRuleCount)",
                            selected = cfg.accessControlMode == AccessControlMode.WHITELIST,
                            onClick = { showAccessControlDialog = true },
                            leadingIcon = Icons.Rounded.AdminPanelSettings,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_action_access_rules")
                        )
                        CompactChoiceChip(
                            label = if (showToolsPanel) "Hide QoS" else "QoS & Scan",
                            selected = showToolsPanel,
                            onClick = { showToolsPanel = !showToolsPanel },
                            leadingIcon = if (showToolsPanel) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_action_toggle_tools")
                        )
                    }
                }

                // Collapsible QoS, Access Policy & LAN Scanner Controls on Smartphones
                item(key = "clients_tools_panel", contentType = "tools_panel") {
                    AnimatedVisibility(visible = showToolsPanel) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            QosStatusStrip(
                                qosEnabled = cfg.qosEnabled,
                                throughputProfile = cfg.throughputProfile,
                                snapshot = uiState.telemetry.qosSnapshot,
                                onToggleQos = { enabled ->
                                    onToggleQos(enabled)
                                    onShowMessage(
                                        if (enabled) "Fair QoS enabled: max burst + reserved floor"
                                        else "Fair QoS paused (raw passthrough)"
                                    )
                                },
                                switchTag = "clients_qos_switch"
                            )
                            AccessPolicySummaryBar(
                                mode = cfg.accessControlMode,
                                blacklistCount = cfg.blacklistedRules.size,
                                whitelistCount = cfg.whitelistedRules.size,
                                onSelectMode = { mode ->
                                    onSetAccessMode(mode)
                                    onShowMessage("Access policy: ${mode.label} mode")
                                },
                                onManageRulesClick = { showAccessControlDialog = true }
                            )
                            NetworkDiscoveryBar(
                                autoScanEnabled = cfg.autoNetworkScanEnabled,
                                scannerState = scannerState,
                                onToggleAutoScan = { enabled ->
                                    onToggleAutoScan(enabled)
                                    onShowMessage(
                                        if (enabled) "Background LAN auto-discovery enabled"
                                        else "Background LAN auto-discovery paused"
                                    )
                                },
                                onScanNow = {
                                    onScanNetworkNow()
                                    onShowMessage("Scanning local network for devices…")
                                }
                            )
                        }
                    }
                }

                item(key = "clients_devices_header", contentType = "devices_header") {
                    ClientsDevicesHeaderAndFilters(
                        activeConnections = uiState.telemetry.activeConnections,
                        statusFilter = statusFilter,
                        onSelectFilter = { statusFilter = it }
                    )
                }

                if (filteredClients.isEmpty()) {
                    item(key = "clients_empty", contentType = "empty_state") {
                        EmptyClientsCard(
                            hasAnyClients = allClients.isNotEmpty(),
                            isScanningNow = scannerState.isScanningNow,
                            lanIp = lanIp,
                            httpPort = cfg.httpPort,
                            onScanNow = {
                                onScanNetworkNow()
                                onShowMessage("Scanning local network for devices…")
                            },
                            onRunDiagnostics = onRunDiagnostics
                        )
                    }
                } else if (adaptiveSpec.cardColumns >= 2) {
                    items(
                        items = clientPairs,
                        key = { pair -> pair.joinToString("|") { it.ipAddress } },
                        contentType = { "client_pair" }
                    ) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            pair.forEach { client ->
                                val isFocused = focusedClientIp == client.ipAddress
                                Box(modifier = Modifier.weight(1f)) {
                                    ConnectedClientCard(
                                        client = client,
                                        gatewayRunning = gatewayRunning,
                                        accessMode = cfg.accessControlMode,
                                        qosEnabled = cfg.qosEnabled,
                                        trafficShare = (client.totalBytes.toFloat() / totalSessionBytes.toFloat()).coerceIn(0f, 1f),
                                        isFocusedOnGraph = isFocused,
                                        onFocusClick = {
                                            focusedClientIp = if (isFocused) null else client.ipAddress
                                        },
                                        onToggleAccess = { onToggleDeviceAccess(client.ipAddress, client.macAddress) },
                                        onBindMacClick = { macDialogClientIp = client.ipAddress },
                                        onSelectPriority = { tier ->
                                            onSetClientPriority(client.ipAddress, tier)
                                            onShowMessage("${client.ipAddress} priority set to ${tier.label}")
                                        }
                                    )
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    items(
                        items = filteredClients,
                        key = { it.ipAddress },
                        contentType = { "client_card" }
                    ) { client ->
                        val isFocused = focusedClientIp == client.ipAddress
                        ConnectedClientCard(
                            client = client,
                            gatewayRunning = gatewayRunning,
                            accessMode = cfg.accessControlMode,
                            qosEnabled = cfg.qosEnabled,
                            trafficShare = (client.totalBytes.toFloat() / totalSessionBytes.toFloat()).coerceIn(0f, 1f),
                            isFocusedOnGraph = isFocused,
                            onFocusClick = {
                                focusedClientIp = if (isFocused) null else client.ipAddress
                            },
                            onToggleAccess = { onToggleDeviceAccess(client.ipAddress, client.macAddress) },
                            onBindMacClick = { macDialogClientIp = client.ipAddress },
                            onSelectPriority = { tier ->
                                onSetClientPriority(client.ipAddress, tier)
                                onShowMessage("${client.ipAddress} priority set to ${tier.label}")
                            }
                        )
                    }
                }

                item(key = "clients_setup_guide_header", contentType = "setup_header") {
                    Spacer(Modifier.height(2.dp))
                    ClientsSetupGuideToggleHeader(
                        lanIp = lanIp,
                        httpPort = cfg.httpPort,
                        showSetupGuide = showSetupGuide,
                        onToggle = { showSetupGuide = !showSetupGuide }
                    )
                }

                item(key = "clients_setup_guide_body", contentType = "setup_body") {
                    ClientsSetupGuideBody(
                        showSetupGuide = showSetupGuide,
                        selectedPlatform = selectedPlatform,
                        onSelectPlatform = { selectedPlatform = it },
                        lanIp = lanIp,
                        httpPort = cfg.httpPort,
                        socksPort = cfg.socksPort,
                        dnsPort = cfg.dnsPort,
                        forceDoh = cfg.proxyDnsViaDoh,
                        authEnabled = cfg.authEnabled,
                        onCopy = onCopy
                    )
                }

                item(key = "clients_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
            }
        }
    }

    if (showAccessControlDialog) {
        AccessControlDialog(
            mode = cfg.accessControlMode,
            rules = cfg.accessRules,
            onSelectMode = onSetAccessMode,
            onAddRule = onAddAccessRule,
            onRemoveRule = onRemoveAccessRule,
            onShowMessage = onShowMessage,
            onDismiss = { showAccessControlDialog = false }
        )
    }

    macDialogClientIp?.let { targetIp ->
        val existingMac = allClients.firstOrNull { it.ipAddress == targetIp }?.macAddress
        BindMacDialog(
            clientIp = targetIp,
            initialMac = existingMac,
            onConfirmBind = { rawMac ->
                val err = onBindDeviceMac(targetIp, rawMac)
                if (err == null) {
                    onShowMessage("Bound MAC to $targetIp")
                }
                err
            },
            onDismiss = { macDialogClientIp = null }
        )
    }
}

@Composable
private fun ClientsSummaryStripCard(
    activeCount: Int,
    totalClients: Int,
    aggregateRateBps: Long,
    totalBytes: Long,
    accessControlMode: AccessControlMode,
    activePolicyRuleCount: Int
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_summary_strip"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ClientStatColumn(
                label = "ONLINE",
                value = "$activeCount/$totalClients",
                accent = true,
                modifier = Modifier.weight(1f)
            )
            ClientStatColumn(
                label = "LIVE RATE",
                value = formatRate(aggregateRateBps),
                accent = false,
                modifier = Modifier.weight(1f)
            )
            ClientStatColumn(
                label = "TOTAL DATA",
                value = formatBytes(totalBytes),
                accent = false,
                modifier = Modifier.weight(1f)
            )
            ClientStatColumn(
                label = accessControlMode.label.uppercase(),
                value = activePolicyRuleCount.toString(),
                accent = accessControlMode == AccessControlMode.WHITELIST,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ClientsSetupGuideToggleHeader(
    lanIp: String,
    httpPort: Int,
    showSetupGuide: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle)
            .testTag("toggle_setup_guide"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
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
                    style = MaterialTheme.typography.bodySmall,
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
private fun ClientsSetupGuideBody(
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
private fun ClientsDevicesHeaderAndFilters(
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
private fun AccessPolicySummaryBar(
    mode: AccessControlMode,
    blacklistCount: Int,
    whitelistCount: Int,
    onSelectMode: (AccessControlMode) -> Unit,
    onManageRulesClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_access_control_bar"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = when (mode) {
                AccessControlMode.WHITELIST -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                AccessControlMode.BLACKLIST -> MaterialTheme.colorScheme.outlineVariant
                AccessControlMode.DISABLED -> MaterialTheme.colorScheme.outlineVariant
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
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = when (mode) {
                            AccessControlMode.WHITELIST -> Icons.Rounded.VerifiedUser
                            AccessControlMode.BLACKLIST -> Icons.Rounded.Block
                            AccessControlMode.DISABLED -> Icons.Rounded.AdminPanelSettings
                        },
                        contentDescription = "Access Control Policy",
                        tint = when (mode) {
                            AccessControlMode.WHITELIST -> MaterialTheme.colorScheme.primary
                            AccessControlMode.BLACKLIST -> RelayTheme.semanticColors.warning
                            AccessControlMode.DISABLED -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.section_access_control),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$blacklistCount blacklisted  •  $whitelistCount whitelisted",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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

@Composable
private fun ClientStatColumn(
    label: String,
    value: String,
    accent: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyClientsCard(
    hasAnyClients: Boolean,
    isScanningNow: Boolean,
    lanIp: String,
    httpPort: Int,
    onScanNow: () -> Unit,
    onRunDiagnostics: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Devices,
                contentDescription = "No connected client devices yet",
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(32.dp)
            )
            Text(
                text = if (hasAnyClients) "No Devices Match Filter" else "Waiting for Local Network Devices",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = if (hasAnyClients) {
                    "Switch the status filter above to see all discovered local network devices."
                } else {
                    "Background LAN discovery automatically scans your Wi-Fi or Hotspot subnet for active nodes. You can also connect devices to $lanIp:$httpPort (or Auto PAC) for live proxy telemetry."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (!hasAnyClients) {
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
private fun ConnectedClientCard(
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

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onFocusClick)
            .testTag("client_card_${client.ipAddress}"),
        shape = MaterialTheme.shapes.medium,
        color = when {
            client.isBlocked -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
            isFocusedOnGraph -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = if (isFocusedOnGraph || client.priority == ClientPriority.HIGH) 1.5.dp else 1.dp,
            color = when {
                client.isBlocked -> MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                isFocusedOnGraph -> seriesColor.copy(alpha = 0.85f)
                client.priority == ClientPriority.HIGH && qosEnabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                status == ClientConnectionStatus.ACTIVE -> seriesColor.copy(alpha = 0.4f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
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
                        shape = RoundedCornerShape(10.dp),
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
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold
                                    ),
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
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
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

            // Hardware MAC identity + Whitelist badge row
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onBindMacClick)
                        .testTag("bind_mac_chip_${client.ipAddress}"),
                    shape = RoundedCornerShape(6.dp),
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
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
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
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }

            // Discovered device type + estimated signal strength row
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

            // Protocol chips + discovered service hints + live QoS Lane badge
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

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Total ${formatBytes(client.totalBytes)} (↓${formatBytes(client.totalBytesDown)} / ↑${formatBytes(client.totalBytesUp)})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (client.lastHost.isNotBlank()) {
                    Text(
                        text = "Last: ${client.lastHost}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupGuideCard(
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

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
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
