package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.ClientConnectionStatus
import com.example.model.ClientPriority
import com.example.model.GatewayStatus
import com.example.model.NetworkScannerState
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.GatewayUiState
import com.example.ui.components.AccessControlDialog
import com.example.ui.components.BindMacDialog
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.NetworkDiscoveryBar
import com.example.ui.components.QosStatusStrip
import com.example.ui.components.RealTimeThroughputMonitorDashboard
import com.example.ui.components.SectionHeader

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
                        SectionHeader(
                            title = stringResource(R.string.section_device_bandwidth),
                            accentColor = MaterialTheme.colorScheme.primary
                        )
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
