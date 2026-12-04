package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.AppRole
import com.example.model.AutoTuningGoal
import com.example.model.AutoTuningStatusState
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayStatus
import com.example.model.HotspotTopologySnapshot
import com.example.model.InstalledAppEntry
import com.example.model.LocalProxyHealthState
import com.example.model.MemoryHealthState
import com.example.model.QosTelemetrySnapshot
import com.example.model.RefreshRateMode
import com.example.model.ThemeMode
import com.example.model.ThroughputProfile
import com.example.model.WifiDirectHotspotState
import com.example.network.DataPlaneEfficiencyState
import com.example.network.PowerPostureState
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.GatewayUiState
import com.example.ui.GatewayViewModel
import com.example.ui.components.AppRoleSwitcherBar
import com.example.ui.components.CompactProxyHealthMonitorBar
import com.example.ui.components.ProtocolPill
import com.example.ui.components.QosStatusStrip
import com.example.ui.components.SectionHeader
import com.example.ui.components.VpnFailOpenWarningBanner
import com.example.ui.components.WifiDirectHotspotCard
import kotlinx.coroutines.flow.StateFlow

@Composable
fun GatewayScreen(
    uiState: GatewayUiState,
    memoryHealth: MemoryHealthState,
    hotspotTopology: HotspotTopologySnapshot = HotspotTopologySnapshot(),
    proxyHealthState: LocalProxyHealthState = LocalProxyHealthState(),
    wifiDirectState: WifiDirectHotspotState = WifiDirectHotspotState(),
    clientTunnelState: ClientTunnelState = ClientTunnelState(),
    autoTuningState: AutoTuningStatusState = AutoTuningStatusState(),
    installedApps: List<InstalledAppEntry> = emptyList(),
    onSelectRole: (AppRole) -> Unit = {},
    onToggleWifiDirect: (Boolean) -> Unit = {},
    onShowWifiDirectQr: () -> Unit = {},
    onSaveWifiDirectCredentials: (ssidSuffix: String, customPassphrase: String, restartIfActive: Boolean) -> Unit = { _, _, _ -> },
    onResetWifiDirectCredentials: (restartIfActive: Boolean) -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    onClientScanHosts: () -> Unit = {},
    onClientSelectHost: (DiscoveredRelayHost) -> Unit = {},
    onClientToggleConnect: (DiscoveredRelayHost?) -> Unit = {},
    onClientVerifyManualHost: (ip: String, httpPort: Int, socksPort: Int, dnsPort: Int) -> Unit = { _, _, _, _ -> },
    onClientUpdatePorts: (useHttp: Boolean, useSocks: Boolean, useDns: Boolean) -> Unit = { _, _, _ -> },
    onClientSelectMtu: (Int) -> Unit = {},
    onClientSelectDataLimitMb: (Int) -> Unit = {},
    onClientToggleBlockIpv6: (Boolean) -> Unit = {},
    onClientToggleBypassLan: (Boolean) -> Unit = {},
    onClientToggleAutoReconnect: (Boolean) -> Unit = {},
    onClientToggleQuicFailover: (Boolean) -> Unit = {},
    onClientToggleMeteredDataSaver: (Boolean) -> Unit = {},
    onClientSelectSplitMode: (ClientSplitTunnelMode) -> Unit = {},
    onClientToggleSplitApp: (String) -> Unit = {},
    onClientClearSplitApps: () -> Unit = {},
    onClientLoadInstalledApps: () -> Unit = {},
    onClientFlushDnsCache: () -> Unit = {},
    onClientResetStats: () -> Unit = {},
    onToggleAutoTuning: (Boolean) -> Unit = {},
    onSelectAutoTuningGoal: (AutoTuningGoal) -> Unit = {},
    onToggleAutoTunePermissions: (proxyQos: Boolean?, clientVpn: Boolean?, dohProvider: Boolean?, safetyDiscovery: Boolean?) -> Unit = { _, _, _, _ -> },
    onGrantAllAutoTunePermissions: () -> Unit = {},
    onRunAutoTuningNow: () -> Unit = {},
    onSelectThemeMode: (ThemeMode) -> Unit = {},
    onToggleMaterialYou: (Boolean) -> Unit = {},
    onToggleAmoledDarkWhenSystem: (Boolean) -> Unit = {},
    onSelectRefreshRateMode: (RefreshRateMode) -> Unit = {},
    onToggleGateway: () -> Unit,
    onToggleHttp: (Boolean) -> Unit,
    onToggleSocks: (Boolean) -> Unit,
    onToggleDns: (Boolean) -> Unit,
    onCopy: (label: String, value: String) -> Unit,
    onOpenHotspotSettings: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    onRecheckVpn: () -> Unit = {},
    onOpenBatterySettings: () -> Unit = {},
    onOpenOneTapDiagnostics: () -> Unit = {},
    onOpenSpeedTest: () -> Unit,
    onOpenMemoryHealth: () -> Unit,
    onToggleQos: (Boolean) -> Unit = {},
    onToggleZeroConfig: (Boolean) -> Unit = {},
    onOpenAutoConnectSheet: () -> Unit = {},
    onOpenDohProviders: () -> Unit = {},
    onOpenSettingsCategory: (SettingsCategory) -> Unit = {},
    onShareConfig: () -> Unit,
    onRefreshNetwork: () -> Unit,
    isIgnoringBatteryOptimizations: Boolean = true,
    liveMetricsFlow: StateFlow<GatewayViewModel.GatewayLiveMetrics>? = null,
    powerPosture: PowerPostureState = PowerPostureState(),
    dataPlaneEfficiency: DataPlaneEfficiencyState = DataPlaneEfficiencyState(),
    adaptiveSpec: AdaptiveLayoutSpec = AdaptiveLayoutSpec(),
    modifier: Modifier = Modifier
) {
    val isRunning = uiState.telemetry.status == GatewayStatus.RUNNING
    val isStarting = uiState.telemetry.status == GatewayStatus.STARTING
    val lanIp = uiState.displayLanIp

    if (uiState.config.appRole == AppRole.CLIENT) {
        ClientModeDashboard(
            clientState = clientTunnelState,
            config = uiState.config,
            clientPortSelection = uiState.config.clientPortSelection,
            clientDataSettings = uiState.config.clientDataSettings,
            hostRunning = isRunning,
            lastSavedHostIp = uiState.config.lastClientHostIp,
            lastSavedHttpPort = uiState.config.lastClientHttpPort,
            lastSavedSocksPort = uiState.config.lastClientSocksPort,
            lastSavedDnsPort = uiState.config.lastClientDnsPort,
            onSelectRole = onSelectRole,
            onScanHosts = onClientScanHosts,
            onSelectHost = onClientSelectHost,
            onToggleConnect = onClientToggleConnect,
            onVerifyManualHost = onClientVerifyManualHost,
            onUpdateClientPorts = onClientUpdatePorts,
            onFlushClientDnsCache = onClientFlushDnsCache,
            onResetClientStats = onClientResetStats,
            onOpenSettingsCategory = onOpenSettingsCategory,
            powerPosture = powerPosture,
            dataPlaneEfficiency = dataPlaneEfficiency,
            adaptiveSpec = adaptiveSpec,
            modifier = modifier
        )
        return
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
                // Left Pane: Role, Hero Cockpit, Hotspot Sharing, Actions & Optional Add-Ons
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "gw_role_switcher", contentType = "role_switcher") {
                        AppRoleSwitcherBar(
                            selectedRole = uiState.config.appRole,
                            hostRunning = isRunning,
                            clientConnected = clientTunnelState.isConnected,
                            onSelectRole = onSelectRole
                        )
                    }
                    item(key = "gw_hero_card", contentType = "hero") {
                        HeroGatewayCard(
                            uiState = uiState,
                            isRunning = isRunning,
                            isStarting = isStarting,
                            liveMetricsFlow = liveMetricsFlow,
                            powerPosture = powerPosture,
                            dataPlaneEfficiency = dataPlaneEfficiency,
                            onToggleGateway = onToggleGateway,
                            onRefreshNetwork = onRefreshNetwork
                        )
                    }
                    item(key = "gw_vpn_failopen", contentType = "banner") {
                        VpnFailOpenWarningBanner(
                            topology = hotspotTopology,
                            onRecheckVpn = onRecheckVpn,
                            onOpenVpnSettings = onOpenVpnSettings
                        )
                    }
                    item(key = "gw_error_banner", contentType = "banner") {
                        GatewayErrorBanner(errorMessage = uiState.telemetry.errorMessage)
                    }
                    item(key = "gw_hotspot_share", contentType = "hotspot_card") {
                        SectionHeader(title = "Hotspot & Quick Tools")
                        Spacer(Modifier.height(4.dp))
                        WifiDirectHotspotCard(
                            state = wifiDirectState,
                            httpPort = uiState.config.httpPort,
                            configuredSsidSuffix = uiState.config.wifiDirectSsidSuffix,
                            configuredPassphrase = uiState.config.wifiDirectPassphrase,
                            onToggleWifiDirect = onToggleWifiDirect,
                            onShowJoinQr = onShowWifiDirectQr,
                            onCopy = onCopy,
                            onSaveCredentials = onSaveWifiDirectCredentials,
                            onResetCredentials = onResetWifiDirectCredentials,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "gw_quick_actions", contentType = "quick_actions") {
                        QuickActionsStrip(
                            singleRow = false,
                            onOpenHotspotSettings = onOpenHotspotSettings,
                            onOpenSpeedTest = onOpenSpeedTest,
                            onRunDiagnostics = onOpenOneTapDiagnostics,
                            onShareConfig = onShareConfig
                        )
                    }
                    if (!isIgnoringBatteryOptimizations) {
                        item(key = "gw_battery_banner", contentType = "banner") {
                            BackgroundProtectionBanner(onOpenBatterySettings = onOpenBatterySettings)
                        }
                    }
                    item(key = "gw_engines_shortcut", contentType = "settings_shortcut") {
                        GatewaySettingsEnginesShortcutCard(
                            config = uiState.config,
                            onOpenEnginesSettings = {
                                onOpenSettingsCategory(SettingsCategory.HOST_UPSTREAM_ENGINES)
                            },
                            onOpenDnsSettings = {
                                onOpenSettingsCategory(SettingsCategory.HOST_DNS_PRIVACY)
                            },
                            onOpenMemoryHealth = onOpenMemoryHealth
                        )
                    }
                    if (uiState.config.localProxyHealthMonitorEnabled) {
                        item(key = "gw_proxy_health", contentType = "proxy_health") {
                            CompactProxyHealthMonitorBar(
                                state = proxyHealthState,
                                onClick = onOpenAutoConnectSheet
                            )
                        }
                    }
                    if (uiState.config.qosEnabled) {
                        item(key = "gw_qos_strip", contentType = "qos_strip") {
                            GatewayQosStripLiveSlot(
                                qosEnabled = uiState.config.qosEnabled,
                                throughputProfile = uiState.config.throughputProfile,
                                fallbackSnapshot = uiState.telemetry.qosSnapshot,
                                liveMetricsFlow = liveMetricsFlow,
                                onToggleQos = onToggleQos
                            )
                        }
                    }
                    item(key = "gw_left_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
                }

                // Right Pane: Core Proxy Bridges + VPN Path + Live Telemetry
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "gw_core_header", contentType = "section_header") {
                        SectionHeader(
                            title = "Core Proxy Bridges",
                            trailing = {
                                val liveCount = (if (uiState.telemetry.httpRunning) 1 else 0) +
                                    (if (uiState.telemetry.socksRunning) 1 else 0)
                                ProtocolPill(
                                    label = if (liveCount > 0) "$liveCount LIVE" else "READY",
                                    containerColor = if (liveCount > 0) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    contentColor = if (liveCount > 0) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        )
                    }
                    item(key = "gw_http_bridge", contentType = "bridge_card") {
                        GatewayHttpBridgeCard(
                            config = uiState.config,
                            httpRunning = uiState.telemetry.httpRunning,
                            lanIp = lanIp,
                            onToggleHttp = onToggleHttp,
                            onCopy = onCopy
                        )
                    }
                    item(key = "gw_socks_bridge", contentType = "bridge_card") {
                        GatewaySocksBridgeCard(
                            config = uiState.config,
                            socksRunning = uiState.telemetry.socksRunning,
                            lanIp = lanIp,
                            onToggleSocks = onToggleSocks,
                            onCopy = onCopy
                        )
                    }
                    item(key = "gw_vpn_status_banner", contentType = "vpn_banner") {
                        VpnStatusBanner(
                            isVpnActive = uiState.vpnStatus.isVpnActive,
                            vpnInterfaceName = uiState.vpnStatus.vpnInterfaceName,
                            upstreamTransport = uiState.vpnStatus.upstreamTransport,
                            killSwitchEnabled = uiState.config.requireVpnKillSwitch,
                            forceDohEnabled = uiState.config.proxyDnsViaDoh,
                            hasUpstreamVpnChain = uiState.config.hasUpstreamVpnProxyConfigured,
                            upstreamVpnHost = uiState.config.upstreamVpnHost,
                            onOpenVpnSettings = onOpenVpnSettings
                        )
                    }
                    item(key = "gw_telemetry_sparkline", contentType = "telemetry") {
                        SectionHeader(title = stringResource(R.string.section_telemetry))
                        Spacer(Modifier.height(4.dp))
                        TelemetrySparklineCard(
                            uiState = uiState,
                            liveMetricsFlow = liveMetricsFlow
                        )
                    }
                    if (uiState.config.dnsEnabled) {
                        item(key = "gw_dns_bridge", contentType = "bridge_card") {
                            GatewayDnsBridgeCard(
                                config = uiState.config,
                                dnsRunning = uiState.telemetry.dnsRunning,
                                lanIp = lanIp,
                                onToggleDns = onToggleDns,
                                onOpenDohProviders = onOpenDohProviders,
                                onCopy = onCopy
                            )
                        }
                    }
                    item(key = "gw_right_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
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
                item(key = "gw_role_switcher", contentType = "role_switcher") {
                    AppRoleSwitcherBar(
                        selectedRole = uiState.config.appRole,
                        hostRunning = isRunning,
                        clientConnected = clientTunnelState.isConnected,
                        onSelectRole = onSelectRole
                    )
                }

                item(key = "gw_hero_card", contentType = "hero") {
                    HeroGatewayCard(
                        uiState = uiState,
                        isRunning = isRunning,
                        isStarting = isStarting,
                        liveMetricsFlow = liveMetricsFlow,
                        powerPosture = powerPosture,
                        dataPlaneEfficiency = dataPlaneEfficiency,
                        onToggleGateway = onToggleGateway,
                        onRefreshNetwork = onRefreshNetwork
                    )
                }

                item(key = "gw_vpn_failopen", contentType = "banner") {
                    VpnFailOpenWarningBanner(
                        topology = hotspotTopology,
                        onRecheckVpn = onRecheckVpn,
                        onOpenVpnSettings = onOpenVpnSettings
                    )
                }

                item(key = "gw_error_banner", contentType = "banner") {
                    GatewayErrorBanner(errorMessage = uiState.telemetry.errorMessage)
                }

                item(key = "gw_core_header", contentType = "section_header") {
                    SectionHeader(
                        title = "Core Proxy Bridges",
                        trailing = {
                            val liveCount = (if (uiState.telemetry.httpRunning) 1 else 0) +
                                (if (uiState.telemetry.socksRunning) 1 else 0)
                            ProtocolPill(
                                label = if (liveCount > 0) "$liveCount LIVE" else "READY",
                                containerColor = if (liveCount > 0) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                contentColor = if (liveCount > 0) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    )
                }

                if (adaptiveSpec.cardColumns >= 2) {
                    item(key = "gw_bridge_pair", contentType = "bridge_pair") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                GatewayHttpBridgeCard(
                                    config = uiState.config,
                                    httpRunning = uiState.telemetry.httpRunning,
                                    lanIp = lanIp,
                                    onToggleHttp = onToggleHttp,
                                    onCopy = onCopy
                                )
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                GatewaySocksBridgeCard(
                                    config = uiState.config,
                                    socksRunning = uiState.telemetry.socksRunning,
                                    lanIp = lanIp,
                                    onToggleSocks = onToggleSocks,
                                    onCopy = onCopy
                                )
                            }
                        }
                    }
                } else {
                    item(key = "gw_http_bridge", contentType = "bridge_card") {
                        GatewayHttpBridgeCard(
                            config = uiState.config,
                            httpRunning = uiState.telemetry.httpRunning,
                            lanIp = lanIp,
                            onToggleHttp = onToggleHttp,
                            onCopy = onCopy
                        )
                    }
                    item(key = "gw_socks_bridge", contentType = "bridge_card") {
                        GatewaySocksBridgeCard(
                            config = uiState.config,
                            socksRunning = uiState.telemetry.socksRunning,
                            lanIp = lanIp,
                            onToggleSocks = onToggleSocks,
                            onCopy = onCopy
                        )
                    }
                }

                item(key = "gw_vpn_status_banner", contentType = "vpn_banner") {
                    VpnStatusBanner(
                        isVpnActive = uiState.vpnStatus.isVpnActive,
                        vpnInterfaceName = uiState.vpnStatus.vpnInterfaceName,
                        upstreamTransport = uiState.vpnStatus.upstreamTransport,
                        killSwitchEnabled = uiState.config.requireVpnKillSwitch,
                        forceDohEnabled = uiState.config.proxyDnsViaDoh,
                        hasUpstreamVpnChain = uiState.config.hasUpstreamVpnProxyConfigured,
                        upstreamVpnHost = uiState.config.upstreamVpnHost,
                        onOpenVpnSettings = onOpenVpnSettings
                    )
                }

                if (!isIgnoringBatteryOptimizations) {
                    item(key = "gw_battery_banner", contentType = "banner") {
                        BackgroundProtectionBanner(onOpenBatterySettings = onOpenBatterySettings)
                    }
                }

                item(key = "gw_hotspot_header", contentType = "section_header") {
                    SectionHeader(title = "Hotspot & Quick Tools")
                }

                item(key = "gw_hotspot_card", contentType = "hotspot_card") {
                    WifiDirectHotspotCard(
                        state = wifiDirectState,
                        httpPort = uiState.config.httpPort,
                        configuredSsidSuffix = uiState.config.wifiDirectSsidSuffix,
                        configuredPassphrase = uiState.config.wifiDirectPassphrase,
                        onToggleWifiDirect = onToggleWifiDirect,
                        onShowJoinQr = onShowWifiDirectQr,
                        onCopy = onCopy,
                        onSaveCredentials = onSaveWifiDirectCredentials,
                        onResetCredentials = onResetWifiDirectCredentials,
                        onShowMessage = onShowMessage
                    )
                }

                item(key = "gw_quick_actions", contentType = "quick_actions") {
                    QuickActionsStrip(
                        singleRow = adaptiveSpec.actionButtonsPerRow >= 4,
                        onOpenHotspotSettings = onOpenHotspotSettings,
                        onOpenSpeedTest = onOpenSpeedTest,
                        onRunDiagnostics = onOpenOneTapDiagnostics,
                        onShareConfig = onShareConfig
                    )
                }

                item(key = "gw_telemetry_sparkline", contentType = "telemetry") {
                    SectionHeader(title = stringResource(R.string.section_telemetry))
                    Spacer(Modifier.height(4.dp))
                    TelemetrySparklineCard(
                        uiState = uiState,
                        liveMetricsFlow = liveMetricsFlow
                    )
                }

                if (uiState.config.dnsEnabled) {
                    item(key = "gw_dns_bridge", contentType = "bridge_card") {
                        GatewayDnsBridgeCard(
                            config = uiState.config,
                            dnsRunning = uiState.telemetry.dnsRunning,
                            lanIp = lanIp,
                            onToggleDns = onToggleDns,
                            onOpenDohProviders = onOpenDohProviders,
                            onCopy = onCopy
                        )
                    }
                }

                if (uiState.config.localProxyHealthMonitorEnabled) {
                    item(key = "gw_proxy_health", contentType = "proxy_health") {
                        CompactProxyHealthMonitorBar(
                            state = proxyHealthState,
                            onClick = onOpenAutoConnectSheet
                        )
                    }
                }

                if (uiState.config.qosEnabled) {
                    item(key = "gw_qos_strip", contentType = "qos_strip") {
                        GatewayQosStripLiveSlot(
                            qosEnabled = uiState.config.qosEnabled,
                            throughputProfile = uiState.config.throughputProfile,
                            fallbackSnapshot = uiState.telemetry.qosSnapshot,
                            liveMetricsFlow = liveMetricsFlow,
                            onToggleQos = onToggleQos
                        )
                    }
                }

                item(key = "gw_engines_shortcut", contentType = "settings_shortcut") {
                    GatewaySettingsEnginesShortcutCard(
                        config = uiState.config,
                        onOpenEnginesSettings = {
                            onOpenSettingsCategory(SettingsCategory.HOST_UPSTREAM_ENGINES)
                        },
                        onOpenDnsSettings = {
                            onOpenSettingsCategory(SettingsCategory.HOST_DNS_PRIVACY)
                        },
                        onOpenMemoryHealth = onOpenMemoryHealth
                    )
                }

                item(key = "gw_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
            }
        }
    }
}

@Composable
private fun GatewayQosStripLiveSlot(
    qosEnabled: Boolean,
    throughputProfile: ThroughputProfile,
    fallbackSnapshot: QosTelemetrySnapshot,
    liveMetricsFlow: StateFlow<GatewayViewModel.GatewayLiveMetrics>?,
    onToggleQos: (Boolean) -> Unit
) {
    val live = liveMetricsFlow?.collectAsStateWithLifecycle()?.value
    QosStatusStrip(
        qosEnabled = qosEnabled,
        throughputProfile = throughputProfile,
        snapshot = live?.qosSnapshot ?: fallbackSnapshot,
        onToggleQos = onToggleQos,
        switchTag = "gateway_qos_switch"
    )
}
