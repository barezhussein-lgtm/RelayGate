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
import androidx.compose.foundation.Image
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Https
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppRole
import com.example.model.AutoTuningGoal
import com.example.model.AutoTuningStatusState
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.model.HotspotTopologySnapshot
import com.example.model.InstalledAppEntry
import com.example.model.LocalProxyHealthState
import com.example.model.MemoryHealthState
import com.example.model.RefreshRateMode
import com.example.model.ThemeMode
import com.example.model.WifiDirectHotspotState
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.GatewayUiState
import com.example.ui.components.AppRoleSwitcherBar
import com.example.ui.components.AutoTuningConfigSection
import com.example.ui.components.CompactProxyHealthMonitorBar
import com.example.ui.components.CopyableEndpointBar
import com.example.ui.components.MemoryHealthBadge
import com.example.ui.components.ProtocolPill
import com.example.ui.components.QosStatusStrip
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.ThroughputSparkline
import com.example.ui.components.VpnFailOpenWarningBanner
import com.example.ui.components.WifiDirectHotspotCard
import com.example.ui.components.ZeroConfigStatusStrip
import com.example.ui.components.formatBytes
import com.example.ui.components.formatRate
import com.example.ui.components.formatUptime
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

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
    onShareConfig: () -> Unit,
    onRefreshNetwork: () -> Unit,
    isIgnoringBatteryOptimizations: Boolean = true,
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
            autoTuningState = autoTuningState,
            clientPortSelection = uiState.config.clientPortSelection,
            clientDataSettings = uiState.config.clientDataSettings,
            installedApps = installedApps,
            hostRunning = isRunning,
            lastSavedHostIp = uiState.config.lastClientHostIp,
            lastSavedHttpPort = uiState.config.lastClientHttpPort,
            lastSavedSocksPort = uiState.config.lastClientSocksPort,
            lastSavedDnsPort = uiState.config.lastClientDnsPort,
            themeMode = uiState.config.themeMode,
            materialYouEnabled = uiState.config.materialYouEnabled,
            amoledDarkWhenSystem = uiState.config.amoledDarkWhenSystem,
            refreshRateMode = uiState.config.refreshRateMode,
            onSelectRole = onSelectRole,
            onScanHosts = onClientScanHosts,
            onSelectHost = onClientSelectHost,
            onToggleConnect = onClientToggleConnect,
            onVerifyManualHost = onClientVerifyManualHost,
            onUpdateClientPorts = onClientUpdatePorts,
            onSelectClientMtu = onClientSelectMtu,
            onSelectClientDataLimitMb = onClientSelectDataLimitMb,
            onToggleClientBlockIpv6 = onClientToggleBlockIpv6,
            onToggleClientBypassLan = onClientToggleBypassLan,
            onToggleClientAutoReconnect = onClientToggleAutoReconnect,
            onToggleClientQuicFailover = onClientToggleQuicFailover,
            onToggleClientMeteredDataSaver = onClientToggleMeteredDataSaver,
            onSelectClientSplitMode = onClientSelectSplitMode,
            onToggleClientSplitApp = onClientToggleSplitApp,
            onClearClientSplitApps = onClientClearSplitApps,
            onLoadInstalledApps = onClientLoadInstalledApps,
            onFlushClientDnsCache = onClientFlushDnsCache,
            onResetClientStats = onClientResetStats,
            onOpenAndroidVpnSettings = onOpenVpnSettings,
            onSelectThemeMode = onSelectThemeMode,
            onToggleMaterialYou = onToggleMaterialYou,
            onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
            onSelectRefreshRateMode = onSelectRefreshRateMode,
            onToggleAutoTuning = onToggleAutoTuning,
            onSelectAutoTuningGoal = onSelectAutoTuningGoal,
            onToggleAutoTunePermissions = onToggleAutoTunePermissions,
            onGrantAllAutoTunePermissions = onGrantAllAutoTunePermissions,
            onRunAutoTuningNow = onRunAutoTuningNow,
            adaptiveSpec = adaptiveSpec,
            modifier = modifier
        )
        return
    }

    val hasActiveGatewayAddons = uiState.config.autoTuningEnabled ||
        uiState.config.dnsEnabled ||
        uiState.config.zeroConfigEnabled ||
        uiState.config.qosEnabled ||
        uiState.config.localProxyHealthMonitorEnabled
    var optionalAddonsExpanded by rememberSaveable { mutableStateOf(hasActiveGatewayAddons) }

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
                // Left Pane: Role, Hero Power, Hotspot Sharing, Actions & Optional Add-Ons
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
                        SectionHeader(title = "2. Share Hotspot & Quick Actions")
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
                    item(key = "gw_optional_addons_header", contentType = "addons_header") {
                        GatewayOptionalAddonsHeaderCard(
                            config = uiState.config,
                            expanded = optionalAddonsExpanded,
                            onToggleExpand = { optionalAddonsExpanded = !optionalAddonsExpanded }
                        )
                    }
                    if (optionalAddonsExpanded || hasActiveGatewayAddons) {
                        item(key = "gw_auto_tuning", contentType = "auto_tuning") {
                            AutoTuningConfigSection(
                                config = uiState.config,
                                autoTuningState = autoTuningState,
                                onToggleAutoTuning = onToggleAutoTuning,
                                onSelectGoal = onSelectAutoTuningGoal,
                                onTogglePermission = onToggleAutoTunePermissions,
                                onGrantAllPermissions = onGrantAllAutoTunePermissions,
                                onRunOptimizeNow = onRunAutoTuningNow
                            )
                        }
                        item(key = "gw_zero_config", contentType = "zero_config") {
                            ZeroConfigStatusStrip(
                                enabled = uiState.config.zeroConfigEnabled,
                                gatewayRunning = isRunning,
                                topology = hotspotTopology,
                                onToggleZeroConfig = onToggleZeroConfig,
                                onQuickDiagnose = onOpenOneTapDiagnostics,
                                onOpenSheet = onOpenAutoConnectSheet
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
                        item(key = "gw_qos_strip", contentType = "qos_strip") {
                            QosStatusStrip(
                                qosEnabled = uiState.config.qosEnabled,
                                throughputProfile = uiState.config.throughputProfile,
                                snapshot = uiState.telemetry.qosSnapshot,
                                onToggleQos = onToggleQos,
                                switchTag = "gateway_qos_switch"
                            )
                        }
                        item(key = "gw_memory_health", contentType = "memory_health") {
                            MemoryHealthBadge(
                                health = memoryHealth,
                                onClick = onOpenMemoryHealth
                            )
                        }
                    }
                    item(key = "gw_left_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
                }

                // Right Pane: 1. Core Proxy Endpoints + VPN Tunnel + 3. Telemetry + Optional DoH
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "gw_core_header", contentType = "section_header") {
                        SectionHeader(title = "1. Core Proxy Endpoints")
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
                        TelemetrySparklineCard(uiState = uiState)
                    }
                    if (optionalAddonsExpanded || uiState.config.dnsEnabled) {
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

                // Step 1: Core Proxy Endpoints & VPN Tunnel Path
                item(key = "gw_core_header", contentType = "section_header") {
                    SectionHeader(title = "1. Core Proxy Endpoints")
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

                // Step 2: Hotspot Sharing & Quick Actions
                item(key = "gw_hotspot_header", contentType = "section_header") {
                    SectionHeader(title = "2. Share Hotspot & Actions")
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

                // Step 3: Live Tunnel Telemetry
                item(key = "gw_telemetry_sparkline", contentType = "telemetry") {
                    SectionHeader(title = stringResource(R.string.section_telemetry))
                    Spacer(Modifier.height(4.dp))
                    TelemetrySparklineCard(uiState = uiState)
                }

                // Step 4: Optional Engines & Add-Ons (Off by default, 1-tap expand)
                item(key = "gw_optional_addons_header", contentType = "addons_header") {
                    GatewayOptionalAddonsHeaderCard(
                        config = uiState.config,
                        expanded = optionalAddonsExpanded,
                        onToggleExpand = { optionalAddonsExpanded = !optionalAddonsExpanded }
                    )
                }

                if (optionalAddonsExpanded || hasActiveGatewayAddons) {
                    item(key = "gw_auto_tuning", contentType = "auto_tuning") {
                        AutoTuningConfigSection(
                            config = uiState.config,
                            autoTuningState = autoTuningState,
                            onToggleAutoTuning = onToggleAutoTuning,
                            onSelectGoal = onSelectAutoTuningGoal,
                            onTogglePermission = onToggleAutoTunePermissions,
                            onGrantAllPermissions = onGrantAllAutoTunePermissions,
                            onRunOptimizeNow = onRunAutoTuningNow
                        )
                    }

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

                    item(key = "gw_zero_config", contentType = "zero_config") {
                        ZeroConfigStatusStrip(
                            enabled = uiState.config.zeroConfigEnabled,
                            gatewayRunning = isRunning,
                            topology = hotspotTopology,
                            onToggleZeroConfig = onToggleZeroConfig,
                            onQuickDiagnose = onOpenOneTapDiagnostics,
                            onOpenSheet = onOpenAutoConnectSheet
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

                    item(key = "gw_qos_strip", contentType = "qos_strip") {
                        QosStatusStrip(
                            qosEnabled = uiState.config.qosEnabled,
                            throughputProfile = uiState.config.throughputProfile,
                            snapshot = uiState.telemetry.qosSnapshot,
                            onToggleQos = onToggleQos,
                            switchTag = "gateway_qos_switch"
                        )
                    }

                    item(key = "gw_memory_health", contentType = "memory_health") {
                        MemoryHealthBadge(
                            health = memoryHealth,
                            onClick = onOpenMemoryHealth
                        )
                    }
                }

                item(key = "gw_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
            }
        }
    }
}

@Composable
private fun GatewayHttpBridgeCard(
    config: GatewayConfig,
    httpRunning: Boolean,
    lanIp: String,
    onToggleHttp: (Boolean) -> Unit,
    onCopy: (String, String) -> Unit
) {
    ProtocolBridgeCard(
        title = "HTTPS & HTTP",
        portBadge = ":${config.httpPort}",
        subtitle = if (config.proxyDnsViaDoh) {
            "CONNECT TLS tunnel + PAC • Forced DoH"
        } else {
            "CONNECT TLS tunnel + built-in PAC script"
        },
        icon = Icons.Rounded.Https,
        accentColor = MaterialTheme.colorScheme.primary,
        enabled = config.httpEnabled,
        isLive = httpRunning,
        switchTag = "toggle_http_proxy",
        onToggle = onToggleHttp
    ) {
        CopyableEndpointBar(
            label = "PROXY HOST : PORT",
            value = "$lanIp:${config.httpPort}",
            onCopy = { onCopy("HTTPS Proxy", "$lanIp:${config.httpPort}") },
            testTag = "copy_http_endpoint"
        )
        Spacer(Modifier.height(6.dp))
        CopyableEndpointBar(
            label = "SEAMLESS AUTO-CONFIG (PAC URL)",
            value = "http://$lanIp:${config.httpPort}/proxy.pac",
            onCopy = {
                onCopy("PAC Auto-Config URL", "http://$lanIp:${config.httpPort}/proxy.pac")
            },
            testTag = "copy_pac_url"
        )
    }
}

@Composable
private fun GatewaySocksBridgeCard(
    config: GatewayConfig,
    socksRunning: Boolean,
    lanIp: String,
    onToggleSocks: (Boolean) -> Unit,
    onCopy: (String, String) -> Unit
) {
    ProtocolBridgeCard(
        title = "SOCKS5",
        portBadge = ":${config.socksPort}",
        subtitle = if (config.proxyDnsViaDoh) {
            "RFC 1928 TCP • Remote DoH enforced"
        } else {
            "RFC 1928 TCP • IPv4, IPv6 & Domain"
        },
        icon = Icons.Rounded.Hub,
        accentColor = MaterialTheme.colorScheme.secondary,
        enabled = config.socksEnabled,
        isLive = socksRunning,
        switchTag = "toggle_socks_proxy",
        onToggle = onToggleSocks
    ) {
        CopyableEndpointBar(
            label = "SOCKS5 ENDPOINT",
            value = "socks5h://$lanIp:${config.socksPort}",
            onCopy = { onCopy("SOCKS5 Proxy", "socks5h://$lanIp:${config.socksPort}") },
            testTag = "copy_socks_endpoint"
        )
    }
}

@Composable
private fun GatewayDnsBridgeCard(
    config: GatewayConfig,
    dnsRunning: Boolean,
    lanIp: String,
    onToggleDns: (Boolean) -> Unit,
    onOpenDohProviders: () -> Unit,
    onCopy: (String, String) -> Unit
) {
    ProtocolBridgeCard(
        title = "Private DNS (DoH)",
        portBadge = ":${config.dnsPort}",
        subtitle = "${config.effectiveDohDisplayName()} • HTTP/2 pooled UDP+TCP",
        icon = Icons.Rounded.Dns,
        accentColor = MaterialTheme.colorScheme.tertiary,
        enabled = config.dnsEnabled,
        isLive = dnsRunning,
        switchTag = "toggle_dns_proxy",
        onToggle = onToggleDns
    ) {
        CopyableEndpointBar(
            label = "LOCAL PRIVATE DNS RELAY (UDP/TCP)",
            value = "$lanIp:${config.dnsPort}",
            onCopy = { onCopy("Private DNS Relay", "$lanIp:${config.dnsPort}") },
            testTag = "copy_dns_endpoint"
        )
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(
            onClick = onOpenDohProviders,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("gateway_manage_doh_button"),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Dns,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Manage DoH Providers (${config.effectiveDohDisplayName()})",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun GatewayOptionalAddonsHeaderCard(
    config: GatewayConfig,
    expanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val activeGatewayAddonsCount =
        (if (config.autoTuningEnabled) 1 else 0) +
            (if (config.dnsEnabled) 1 else 0) +
            (if (config.zeroConfigEnabled) 1 else 0) +
            (if (config.qosEnabled) 1 else 0) +
            (if (config.localProxyHealthMonitorEnabled) 1 else 0)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggleExpand)
            .testTag("gateway_optional_addons_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (activeGatewayAddonsCount > 0) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (activeGatewayAddonsCount > 0) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.size(38.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Optional engines and add-ons",
                        tint = if (activeGatewayAddonsCount > 0) {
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
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.section_optional_addons),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    ProtocolPill(
                        label = if (activeGatewayAddonsCount == 0) "ALL OFF" else "$activeGatewayAddonsCount ON",
                        containerColor = if (activeGatewayAddonsCount > 0) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (activeGatewayAddonsCount > 0) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Text(
                    text = "Auto Tuning, Private DNS (DoH), Zero-Config Beacon, Fair QoS & RAM monitor — off by default.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Collapse optional add-ons" else "Expand optional add-ons",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("expand_optional_addons_button")
            )
        }
    }
}

@Composable
private fun GatewayErrorBanner(errorMessage: String?) {
    AnimatedVisibility(visible = !errorMessage.isNullOrBlank()) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
        ) {
            Text(
                text = errorMessage.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            )
        }
    }
}

@Composable
private fun QuickActionsStrip(
    singleRow: Boolean,
    onOpenHotspotSettings: () -> Unit,
    onOpenSpeedTest: () -> Unit,
    onRunDiagnostics: () -> Unit,
    onShareConfig: () -> Unit
) {
    if (singleRow) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = onOpenHotspotSettings,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("open_hotspot_settings_button"),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WifiTethering,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Hotspot",
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            FilledTonalButton(
                onClick = onOpenSpeedTest,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("open_speed_test_button"),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Speed,
                    contentDescription = stringResource(R.string.cd_speed_test),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Speed Test",
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(
                onClick = onRunDiagnostics,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("run_diagnostics_button"),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Icon(
                    imageVector = Icons.Rounded.NetworkCheck,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "Diagnose",
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            OutlinedButton(
                onClick = onShareConfig,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("share_config_button"),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = stringResource(R.string.action_share_config),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(text = "Share", maxLines = 1)
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenHotspotSettings,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_hotspot_settings_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WifiTethering,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Hotspot",
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onOpenSpeedTest,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_speed_test_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = stringResource(R.string.cd_speed_test),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Speed Test",
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRunDiagnostics,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("run_diagnostics_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Diagnose",
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onShareConfig,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("share_config_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = stringResource(R.string.action_share_config),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(text = "Share", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun HeroGatewayCard(
    uiState: GatewayUiState,
    isRunning: Boolean,
    isStarting: Boolean,
    onToggleGateway: () -> Unit,
    onRefreshNetwork: () -> Unit
) {
    val semantic = RelayTheme.semanticColors
    val powerScale by animateFloatAsState(
        targetValue = if (isRunning) 1.03f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "powerScale"
    )
    val ringColor by animateColorAsState(
        targetValue = when {
            isRunning -> MaterialTheme.colorScheme.primary
            isStarting -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.outline
        },
        label = "ringColor"
    )

    val topScrimAlpha = when {
        semantic.isAmoled -> if (isRunning) 0.72f else 0.84f
        else -> 0.46f
    }
    val bottomScrimAlpha = when {
        semantic.isAmoled -> 0.97f
        else -> 0.94f
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isRunning) 1.5.dp else 1.dp,
            color = if (isRunning) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.58f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Box(
            modifier = Modifier.fillMaxWidth()
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_gateway_mesh_1795170683703),
                contentDescription = stringResource(R.string.cd_gateway_banner),
                contentScale = ContentScale.Crop,
                alpha = when {
                    semantic.isAmoled -> if (isRunning) 0.24f else 0.12f
                    isRunning -> 0.44f
                    else -> 0.22f
                },
                modifier = Modifier.matchParentSize()
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = topScrimAlpha),
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = bottomScrimAlpha)
                            )
                        )
                    )
            )
            if (isRunning || isStarting) {
                val glowColor = if (isRunning) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.secondary
                }
                Canvas(modifier = Modifier.matchParentSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glowColor.copy(alpha = if (semantic.isAmoled) 0.16f else 0.12f),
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPulseDot(isActive = isRunning)
                        Text(
                            text = when (uiState.telemetry.status) {
                                GatewayStatus.RUNNING -> "ONLINE • ${formatUptime(uiState.telemetry.uptimeSeconds)}"
                                GatewayStatus.STARTING -> stringResource(R.string.status_starting)
                                GatewayStatus.ERROR -> stringResource(R.string.status_error)
                                GatewayStatus.STOPPED -> stringResource(R.string.status_standby)
                            },
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = if (isRunning) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (uiState.config.activeOptionalFeaturesCount == 0) {
                            ProtocolPill(
                                label = "LEAN",
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (uiState.config.hasUpstreamVpnProxyConfigured) {
                            ProtocolPill(
                                label = "VPN CHAIN",
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.secondary
                            )
                        }
                        if (uiState.config.proxyDnsViaDoh) {
                            ProtocolPill(
                                label = "DoH",
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        if (uiState.config.adTrackerShieldEnabled) {
                            ProtocolPill(
                                label = "SHIELD",
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        IconButton(
                            onClick = onRefreshNetwork,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("refresh_network_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.cd_refresh_interfaces),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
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
                        if (isRunning) {
                            GatewayPowerRingHalo(ringColor = ringColor)
                        }
                        Surface(
                            modifier = Modifier
                                .size(80.dp)
                                .scale(powerScale)
                                .clip(CircleShape)
                                .clickable(onClick = onToggleGateway)
                                .testTag("master_power_button"),
                            shape = CircleShape,
                            color = if (isRunning) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(2.5.dp, ringColor)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.PowerSettingsNew,
                                    contentDescription = stringResource(R.string.cd_power_toggle),
                                    tint = if (isRunning) {
                                        MaterialTheme.colorScheme.primary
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
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = if (isRunning) "Gateway Active — Tap to Stop" else "Tap to Start Proxy Hotspot",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = uiState.displayLanIp,
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${uiState.telemetry.clients.size} devices • ${uiState.telemetry.activeConnections} active tunnels",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Live compact HUD footer inside Hero card
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HeroHudMetric(
                        label = "DOWN",
                        value = formatRate(uiState.telemetry.currentDownBps),
                        accentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    HeroHudMetric(
                        label = "UP",
                        value = formatRate(uiState.telemetry.currentUpBps),
                        accentColor = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                    HeroHudMetric(
                        label = "TUNNELS",
                        value = "${uiState.telemetry.activeConnections} live",
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun GatewayPowerRingHalo(ringColor: Color) {
    val haloTransition = rememberInfiniteTransition(label = "powerHalo")
    val haloScale by haloTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "haloScale"
    )
    val haloAlpha by haloTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "haloAlpha"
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

@Composable
private fun HeroHudMetric(
    label: String,
    value: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = accentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun VpnStatusBanner(
    isVpnActive: Boolean,
    vpnInterfaceName: String?,
    upstreamTransport: String,
    killSwitchEnabled: Boolean,
    forceDohEnabled: Boolean,
    hasUpstreamVpnChain: Boolean = false,
    upstreamVpnHost: String = "",
    onOpenVpnSettings: () -> Unit
) {
    val semantic = RelayTheme.semanticColors
    val isProtected = isVpnActive || hasUpstreamVpnChain
    val containerColor = if (isProtected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        semantic.warningContainer.copy(alpha = if (semantic.isDark) 0.55f else 0.72f)
    }
    val borderColor = if (isProtected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    } else {
        semantic.warning.copy(alpha = 0.55f)
    }
    val iconTint = if (isProtected) MaterialTheme.colorScheme.primary else semantic.warning

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpenVpnSettings)
            .testTag("vpn_status_banner"),
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (isProtected) Icons.Rounded.Lock else Icons.Rounded.VpnKey,
                contentDescription = "VPN tunnel status",
                tint = iconTint,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        isVpnActive && hasUpstreamVpnChain ->
                            "VPN Active (${vpnInterfaceName ?: "tun0"}) + Proxy Chain ($upstreamVpnHost)"
                        isVpnActive ->
                            "VPN Active (${vpnInterfaceName ?: "tun0"}) • $upstreamTransport"
                        hasUpstreamVpnChain ->
                            "VPN Proxy Chaining Active ($upstreamVpnHost)"
                        else ->
                            "No Active VPN Detected ($upstreamTransport)"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = when {
                        hasUpstreamVpnChain && !isVpnActive ->
                            "Client traffic chains directly through your VPN app's local SOCKS5/HTTP proxy ports."
                        isVpnActive && forceDohEnabled ->
                            "Strict DoH encrypts all DNS before routing client traffic through VPN."
                        isVpnActive ->
                            "All client proxy traffic tunnels automatically through your phone's VPN."
                        killSwitchEnabled ->
                            "Kill Switch ON: Client traffic paused until VPN connects. Tap for VPN Settings."
                        else ->
                            "Connect your VPN app so hotspot clients tunnel through it. Tap for VPN Settings."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun BackgroundProtectionBanner(
    onOpenBatterySettings: () -> Unit
) {
    val semantic = RelayTheme.semanticColors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpenBatterySettings)
            .testTag("battery_protection_banner"),
        shape = MaterialTheme.shapes.medium,
        color = semantic.warningContainer.copy(alpha = if (semantic.isDark) 0.50f else 0.72f),
        border = BorderStroke(1.dp, semantic.warning.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.BatteryAlert,
                contentDescription = stringResource(R.string.cd_battery_protection),
                tint = semantic.warning,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Battery Optimization Active",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Android may pause proxy bridges when the screen is off. Tap to set Battery -> Unrestricted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            ProtocolPill(
                label = "FIX",
                containerColor = semantic.warning.copy(alpha = 0.22f),
                contentColor = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun TelemetrySparklineCard(uiState: GatewayUiState) {
    val t = uiState.telemetry
    val hitPct = if (t.dnsQueriesTotal > 0) {
        ((t.dnsCacheHits * 100L) / t.dnsQueriesTotal).toInt()
    } else {
        0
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricCell(
                    label = "RX DOWN",
                    value = formatRate(t.currentDownBps),
                    sub = formatBytes(t.totalBytesDown),
                    valueColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "TX UP",
                    value = formatRate(t.currentUpBps),
                    sub = formatBytes(t.totalBytesUp),
                    valueColor = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
                MetricCell(
                    label = "TUNNEL RTT",
                    value = if (t.avgTunnelLatencyMs > 0) "${t.avgTunnelLatencyMs} ms" else "-- ms",
                    sub = "DoH: ${if (t.avgDnsLatencyMs > 0) "${t.avgDnsLatencyMs}ms" else "--"}",
                    valueColor = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
            }

            ThroughputSparkline(samples = t.throughputHistory)

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MiniStat(label = "DNS Queries", value = t.dnsQueriesTotal.toString(), modifier = Modifier.weight(1f))
                MiniStat(label = "Cache Hit", value = "$hitPct%", modifier = Modifier.weight(1f))
                MiniStat(label = "Cached", value = t.dnsCacheEntries.toString(), modifier = Modifier.weight(1f))
                MiniStat(label = "Blocked", value = t.blockedCount.toString(), modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun MetricCell(
    label: String,
    value: String,
    sub: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = valueColor
        )
        Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MiniStat(
    label: String,
    value: String,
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
            color = MaterialTheme.colorScheme.onSurface,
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
private fun ProtocolBridgeCard(
    title: String,
    portBadge: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    enabled: Boolean,
    isLive: Boolean,
    switchTag: String,
    onToggle: (Boolean) -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (isLive) accentColor.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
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
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = accentColor.copy(alpha = 0.14f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = title,
                            tint = accentColor,
                            modifier = Modifier.size(21.dp)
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
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        ProtocolPill(
                            label = portBadge,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        )
                        if (isLive) {
                            ProtocolPill(
                                label = "LIVE",
                                containerColor = accentColor.copy(alpha = 0.18f),
                                contentColor = accentColor
                            )
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag(switchTag),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = accentColor
                    )
                )
            }

            if (enabled) {
                content()
            }
        }
    }
}
