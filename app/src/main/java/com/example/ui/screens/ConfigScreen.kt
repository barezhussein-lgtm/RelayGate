package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.HistoryEdu
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.AutoTuningGoal
import com.example.model.AutoTuningStatusState
import com.example.model.DohProvider
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.model.NetworkInterfaceInfo
import com.example.model.RefreshRateMode
import com.example.model.ServiceReachabilityState
import com.example.model.SpeedtestBypassPreset
import com.example.model.ThemeMode
import com.example.model.ThroughputProfile
import com.example.model.UpstreamVpnProbeState
import com.example.network.ProxySecurityGuard
import com.example.network.UpstreamVpnProxyDialer
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.components.AccessControlManagerCard
import com.example.ui.components.AppearanceSettingsCard
import com.example.ui.components.AutoTuningConfigSection
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.DomainRoutingManagerCard
import com.example.ui.components.ProtocolPill
import com.example.ui.components.SectionHeader
import com.example.ui.components.SpeedQosConfigCard
import com.example.ui.components.UpstreamVpnProxyConfigCard
import com.example.ui.components.WifiDirectIdentityConfigCard
import com.example.ui.theme.JetBrainsMonoFontFamily

private enum class ConfigSectionFilter(val id: String, val label: String) {
    ALL("all", "All"),
    CORE("core", "Core Proxy"),
    OPTIONAL("optional", "Optional Add-Ons"),
    PRIVACY("privacy", "Privacy & Rules"),
    SYSTEM("system", "Wi-Fi & Theme")
}

@Composable
fun ConfigScreen(
    config: GatewayConfig,
    interfaces: List<NetworkInterfaceInfo>,
    displayLanIp: String,
    autoTuningState: AutoTuningStatusState = AutoTuningStatusState(),
    upstreamVpnProbeState: UpstreamVpnProbeState = UpstreamVpnProbeState(),
    serviceReachabilityState: ServiceReachabilityState = ServiceReachabilityState(),
    isWifiDirectActive: Boolean = false,
    onSelectBindAddress: (String) -> Unit,
    onRefreshInterfaces: () -> Unit,
    onSavePorts: (httpPort: Int, socksPort: Int, dnsPort: Int) -> Unit,
    onResetPorts: () -> Unit = {},
    onSaveUpstreamVpn: (enabled: Boolean, host: String, socksPort: Int?, httpPort: Int?) -> Unit = { _, _, _, _ -> },
    onResetUpstreamVpn: () -> Unit = {},
    onTestUpstreamVpn: (host: String, socksPort: Int?, httpPort: Int?) -> Unit = { _, _, _ -> },
    onSaveWifiDirectCredentials: (ssidSuffix: String, customPassphrase: String, restartIfActive: Boolean) -> Unit = { _, _, _ -> },
    onResetWifiDirectCredentials: (restartIfActive: Boolean) -> Unit = {},
    onToggleDns: (Boolean) -> Unit = {},
    onToggleAuditLogging: (Boolean) -> Unit = {},
    onToggleAutoNetworkScan: (Boolean) -> Unit = {},
    onDisableAllOptionalModules: () -> Unit = {},
    onToggleAutoTuning: (Boolean) -> Unit = {},
    onSelectAutoTuningGoal: (AutoTuningGoal) -> Unit = {},
    onToggleAutoTunePermissions: (proxyQos: Boolean?, clientVpn: Boolean?, dohProvider: Boolean?, safetyDiscovery: Boolean?) -> Unit = { _, _, _, _ -> },
    onGrantAllAutoTunePermissions: () -> Unit = {},
    onRunAutoTuningNow: () -> Unit = {},
    onToggleForceDoh: (Boolean) -> Unit,
    onToggleBindOutboundToVpn: (Boolean) -> Unit = {},
    onToggleKillSwitch: (Boolean) -> Unit,
    onToggleAdShield: (Boolean) -> Unit,
    onAddBlockedDomain: (String) -> String?,
    onRemoveBlockedDomain: (String) -> Unit,
    onAddDomainRule: (rawPattern: String, action: DomainRouteAction, note: String) -> String?,
    onRemoveDomainRule: (DomainRoutingRule) -> Unit,
    onToggleDomainRuleAction: (DomainRoutingRule) -> Unit,
    onCheckSpeedtestServices: () -> Unit = {},
    onToggleSpeedtestPreset: (SpeedtestBypassPreset) -> Unit = {},
    onSetAccessMode: (AccessControlMode) -> Unit,
    onAddAccessRule: (rawAddress: String, listType: AccessListType, label: String) -> String?,
    onRemoveAccessRule: (AccessControlRule) -> Unit,
    onSaveAuth: (enabled: Boolean, username: String, password: String) -> Unit,
    onSaveCustomDohUrl: (String) -> Unit,
    onOpenDohProviders: () -> Unit = {},
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleMaterialYou: (Boolean) -> Unit = {},
    onToggleAmoledDarkWhenSystem: (Boolean) -> Unit = {},
    onSelectRefreshRateMode: (RefreshRateMode) -> Unit = {},
    onToggleQos: (Boolean) -> Unit = {},
    onSelectThroughputProfile: (ThroughputProfile) -> Unit = {},
    onToggleZeroConfig: (Boolean) -> Unit = {},
    onToggleWpadMdns: (Boolean) -> Unit = {},
    onToggleLocalProxyHealthMonitor: (Boolean) -> Unit = {},
    onToggleLoopbackIsolation: (Boolean) -> Unit = {},
    onSetDohBackupFailover: (enabled: Boolean, backupProvider: DohProvider?) -> Unit = { _, _ -> },
    onSetIdleStandbyMinutes: (minutes: Int) -> Unit = {},
    onShowMessage: (String) -> Unit,
    adaptiveSpec: AdaptiveLayoutSpec = AdaptiveLayoutSpec(),
    modifier: Modifier = Modifier
) {
    val cfg = config

    var selectedSectionFilter by rememberSaveable { mutableStateOf(ConfigSectionFilter.ALL) }
    var httpPortText by rememberSaveable { mutableStateOf(cfg.httpPort.toString()) }
    var socksPortText by rememberSaveable { mutableStateOf(cfg.socksPort.toString()) }
    var dnsPortText by rememberSaveable { mutableStateOf(cfg.dnsPort.toString()) }
    var customDohText by rememberSaveable { mutableStateOf(cfg.customDohUrl) }
    var authUserText by rememberSaveable { mutableStateOf(cfg.authUsername) }
    var authPassText by rememberSaveable { mutableStateOf(cfg.authPassword) }
    var authFormExpanded by rememberSaveable { mutableStateOf(cfg.authEnabled) }
    var newDomainRule by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(cfg.httpPort, cfg.socksPort, cfg.dnsPort) {
        httpPortText = cfg.httpPort.toString()
        socksPortText = cfg.socksPort.toString()
        dnsPortText = cfg.dnsPort.toString()
    }
    LaunchedEffect(cfg.customDohUrl) {
        customDohText = cfg.customDohUrl
    }
    LaunchedEffect(cfg.authUsername, cfg.authPassword, cfg.authEnabled) {
        authUserText = cfg.authUsername
        authPassText = cfg.authPassword
        if (cfg.authEnabled) {
            authFormExpanded = true
        }
    }

    val showCore = selectedSectionFilter == ConfigSectionFilter.ALL ||
        selectedSectionFilter == ConfigSectionFilter.CORE
    val showOptional = selectedSectionFilter == ConfigSectionFilter.ALL ||
        selectedSectionFilter == ConfigSectionFilter.OPTIONAL
    val showPrivacy = selectedSectionFilter == ConfigSectionFilter.ALL ||
        selectedSectionFilter == ConfigSectionFilter.PRIVACY
    val showSystem = selectedSectionFilter == ConfigSectionFilter.ALL ||
        selectedSectionFilter == ConfigSectionFilter.SYSTEM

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
                // Left Pane: Overview, Filter Chips, Optional Engines, Zero-Net, Speed & QoS, Privacy & Rules
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    item(key = "cfg_overview", contentType = "overview") {
                        ConfigLeanOverviewHeader(
                            activeOptional = cfg.activeOptionalFeaturesCount,
                            onDisableAllOptionalModules = onDisableAllOptionalModules
                        )
                    }
                    item(key = "cfg_filter_bar", contentType = "filter_row") {
                        ConfigSectionFilterBar(
                            selectedSectionFilter = selectedSectionFilter,
                            onSelectFilter = { selectedSectionFilter = it }
                        )
                    }
                    if (showCore || showOptional) {
                        item(key = "cfg_auto_tuning", contentType = "auto_tuning") {
                            AutoTuningConfigSection(
                                config = cfg,
                                autoTuningState = autoTuningState,
                                onToggleAutoTuning = onToggleAutoTuning,
                                onSelectGoal = onSelectAutoTuningGoal,
                                onTogglePermission = onToggleAutoTunePermissions,
                                onGrantAllPermissions = onGrantAllAutoTunePermissions,
                                onRunOptimizeNow = onRunAutoTuningNow
                            )
                        }
                    }
                    if (showOptional) {
                        item(key = "cfg_optional_engines", contentType = "optional_engines") {
                            ConfigOptionalEnginesSection(
                                cfg = cfg,
                                onToggleDns = onToggleDns,
                                onToggleAuditLogging = onToggleAuditLogging,
                                onToggleAutoNetworkScan = onToggleAutoNetworkScan,
                                onSetDohBackupFailover = onSetDohBackupFailover,
                                onSetIdleStandbyMinutes = onSetIdleStandbyMinutes,
                                onShowMessage = onShowMessage
                            )
                        }
                        item(key = "cfg_zero_net", contentType = "zero_net") {
                            ConfigZeroNetSection(
                                cfg = cfg,
                                onToggleZeroConfig = onToggleZeroConfig,
                                onToggleWpadMdns = onToggleWpadMdns,
                                onToggleLocalProxyHealthMonitor = onToggleLocalProxyHealthMonitor,
                                onToggleLoopbackIsolation = onToggleLoopbackIsolation,
                                onShowMessage = onShowMessage
                            )
                        }
                        item(key = "cfg_speed_qos", contentType = "speed_qos") {
                            ConfigSpeedQosSection(
                                cfg = cfg,
                                onToggleQos = onToggleQos,
                                onSelectThroughputProfile = onSelectThroughputProfile,
                                onShowMessage = onShowMessage
                            )
                        }
                    }
                    if (showPrivacy) {
                        item(key = "cfg_routing_privacy", contentType = "routing_privacy") {
                            ConfigRoutingAndPrivacySection(
                                cfg = cfg,
                                newDomainRule = newDomainRule,
                                onNewDomainRuleChange = { newDomainRule = it },
                                authUserText = authUserText,
                                onAuthUserChange = { authUserText = it },
                                authPassText = authPassText,
                                onAuthPassChange = { authPassText = it },
                                authFormExpanded = authFormExpanded,
                                onAuthFormExpandedChange = { authFormExpanded = it },
                                onToggleForceDoh = onToggleForceDoh,
                                onToggleKillSwitch = onToggleKillSwitch,
                                onToggleBindOutboundToVpn = onToggleBindOutboundToVpn,
                                onToggleAdShield = onToggleAdShield,
                                onAddBlockedDomain = onAddBlockedDomain,
                                onRemoveBlockedDomain = onRemoveBlockedDomain,
                                onSaveAuth = onSaveAuth,
                                onShowMessage = onShowMessage
                            )
                        }
                        item(key = "cfg_domain_routing", contentType = "domain_routing") {
                            ConfigDomainRoutingSection(
                                cfg = cfg,
                                displayLanIp = displayLanIp,
                                serviceReachabilityState = serviceReachabilityState,
                                onAddDomainRule = onAddDomainRule,
                                onRemoveDomainRule = onRemoveDomainRule,
                                onToggleDomainRuleAction = onToggleDomainRuleAction,
                                onCheckSpeedtestServices = onCheckSpeedtestServices,
                                onToggleSpeedtestPreset = onToggleSpeedtestPreset,
                                onShowMessage = onShowMessage
                            )
                        }
                        item(key = "cfg_access_control", contentType = "access_control") {
                            ConfigAccessControlSection(
                                cfg = cfg,
                                onSetAccessMode = onSetAccessMode,
                                onAddAccessRule = onAddAccessRule,
                                onRemoveAccessRule = onRemoveAccessRule,
                                onShowMessage = onShowMessage
                            )
                        }
                    }
                    item(key = "cfg_left_spacer", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
                }

                // Right Pane: Core Proxy Ports & Binding, Upstream VPN, DoH Providers, Wi-Fi Direct & Theme
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (showCore) {
                        item(key = "cfg_service_ports", contentType = "service_ports") {
                            ConfigServicePortsSection(
                                cfg = cfg,
                                httpPortText = httpPortText,
                                onHttpPortChange = { httpPortText = it },
                                socksPortText = socksPortText,
                                onSocksPortChange = { socksPortText = it },
                                dnsPortText = dnsPortText,
                                onDnsPortChange = { dnsPortText = it },
                                onSavePorts = onSavePorts,
                                onResetPorts = onResetPorts,
                                onShowMessage = onShowMessage
                            )
                        }
                        item(key = "cfg_network_binding", contentType = "network_binding") {
                            ConfigNetworkBindingSection(
                                bindAddress = cfg.bindAddress,
                                interfaces = interfaces,
                                onSelectBindAddress = onSelectBindAddress,
                                onRefreshInterfaces = onRefreshInterfaces
                            )
                        }
                    }
                    if (showOptional) {
                        item(key = "cfg_upstream_vpn", contentType = "upstream_vpn") {
                            ConfigUpstreamVpnSection(
                                cfg = cfg,
                                upstreamVpnProbeState = upstreamVpnProbeState,
                                onSaveUpstreamVpn = onSaveUpstreamVpn,
                                onResetUpstreamVpn = onResetUpstreamVpn,
                                onTestUpstreamVpn = onTestUpstreamVpn,
                                onShowMessage = onShowMessage
                            )
                        }
                    }
                    if (showPrivacy) {
                        item(key = "cfg_custom_doh", contentType = "custom_doh") {
                            ConfigCustomDohSection(
                                cfg = cfg,
                                customDohText = customDohText,
                                onCustomDohChange = { customDohText = it },
                                onOpenDohProviders = onOpenDohProviders,
                                onSaveCustomDohUrl = onSaveCustomDohUrl,
                                onShowMessage = onShowMessage
                            )
                        }
                    }
                    if (showSystem) {
                        item(key = "cfg_wifi_direct", contentType = "wifi_direct") {
                            ConfigWifiDirectIdentitySection(
                                cfg = cfg,
                                isWifiDirectActive = isWifiDirectActive,
                                onSaveWifiDirectCredentials = onSaveWifiDirectCredentials,
                                onResetWifiDirectCredentials = onResetWifiDirectCredentials,
                                onShowMessage = onShowMessage
                            )
                        }
                        item(key = "cfg_appearance", contentType = "appearance") {
                            ConfigAppearanceSection(
                                cfg = cfg,
                                onSelectThemeMode = onSelectThemeMode,
                                onToggleMaterialYou = onToggleMaterialYou,
                                onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
                                onSelectRefreshRateMode = onSelectRefreshRateMode
                            )
                        }
                        item(key = "cfg_quick_tile", contentType = "quick_tile") {
                            ConfigQuickTileCard()
                        }
                    }
                    item(key = "cfg_right_spacer", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = adaptiveSpec.maxContentWidth),
                contentPadding = PaddingValues(horizontal = adaptiveSpec.horizontalPadding, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item(key = "cfg_overview", contentType = "overview") {
                    ConfigLeanOverviewHeader(
                        activeOptional = cfg.activeOptionalFeaturesCount,
                        onDisableAllOptionalModules = onDisableAllOptionalModules
                    )
                }
                item(key = "cfg_filter_bar", contentType = "filter_row") {
                    ConfigSectionFilterBar(
                        selectedSectionFilter = selectedSectionFilter,
                        onSelectFilter = { selectedSectionFilter = it }
                    )
                }
                if (showCore || showOptional) {
                    item(key = "cfg_auto_tuning", contentType = "auto_tuning") {
                        AutoTuningConfigSection(
                            config = cfg,
                            autoTuningState = autoTuningState,
                            onToggleAutoTuning = onToggleAutoTuning,
                            onSelectGoal = onSelectAutoTuningGoal,
                            onTogglePermission = onToggleAutoTunePermissions,
                            onGrantAllPermissions = onGrantAllAutoTunePermissions,
                            onRunOptimizeNow = onRunAutoTuningNow
                        )
                    }
                }
                if (showCore) {
                    item(key = "cfg_service_ports", contentType = "service_ports") {
                        ConfigServicePortsSection(
                            cfg = cfg,
                            httpPortText = httpPortText,
                            onHttpPortChange = { httpPortText = it },
                            socksPortText = socksPortText,
                            onSocksPortChange = { socksPortText = it },
                            dnsPortText = dnsPortText,
                            onDnsPortChange = { dnsPortText = it },
                            onSavePorts = onSavePorts,
                            onResetPorts = onResetPorts,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "cfg_network_binding", contentType = "network_binding") {
                        ConfigNetworkBindingSection(
                            bindAddress = cfg.bindAddress,
                            interfaces = interfaces,
                            onSelectBindAddress = onSelectBindAddress,
                            onRefreshInterfaces = onRefreshInterfaces
                        )
                    }
                }
                if (showOptional) {
                    item(key = "cfg_optional_engines", contentType = "optional_engines") {
                        ConfigOptionalEnginesSection(
                            cfg = cfg,
                            onToggleDns = onToggleDns,
                            onToggleAuditLogging = onToggleAuditLogging,
                            onToggleAutoNetworkScan = onToggleAutoNetworkScan,
                            onSetDohBackupFailover = onSetDohBackupFailover,
                            onSetIdleStandbyMinutes = onSetIdleStandbyMinutes,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "cfg_zero_net", contentType = "zero_net") {
                        ConfigZeroNetSection(
                            cfg = cfg,
                            onToggleZeroConfig = onToggleZeroConfig,
                            onToggleWpadMdns = onToggleWpadMdns,
                            onToggleLocalProxyHealthMonitor = onToggleLocalProxyHealthMonitor,
                            onToggleLoopbackIsolation = onToggleLoopbackIsolation,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "cfg_speed_qos", contentType = "speed_qos") {
                        ConfigSpeedQosSection(
                            cfg = cfg,
                            onToggleQos = onToggleQos,
                            onSelectThroughputProfile = onSelectThroughputProfile,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "cfg_upstream_vpn", contentType = "upstream_vpn") {
                        ConfigUpstreamVpnSection(
                            cfg = cfg,
                            upstreamVpnProbeState = upstreamVpnProbeState,
                            onSaveUpstreamVpn = onSaveUpstreamVpn,
                            onResetUpstreamVpn = onResetUpstreamVpn,
                            onTestUpstreamVpn = onTestUpstreamVpn,
                            onShowMessage = onShowMessage
                        )
                    }
                }
                if (showPrivacy) {
                    item(key = "cfg_routing_privacy", contentType = "routing_privacy") {
                        ConfigRoutingAndPrivacySection(
                            cfg = cfg,
                            newDomainRule = newDomainRule,
                            onNewDomainRuleChange = { newDomainRule = it },
                            authUserText = authUserText,
                            onAuthUserChange = { authUserText = it },
                            authPassText = authPassText,
                            onAuthPassChange = { authPassText = it },
                            authFormExpanded = authFormExpanded,
                            onAuthFormExpandedChange = { authFormExpanded = it },
                            onToggleForceDoh = onToggleForceDoh,
                            onToggleKillSwitch = onToggleKillSwitch,
                            onToggleBindOutboundToVpn = onToggleBindOutboundToVpn,
                            onToggleAdShield = onToggleAdShield,
                            onAddBlockedDomain = onAddBlockedDomain,
                            onRemoveBlockedDomain = onRemoveBlockedDomain,
                            onSaveAuth = onSaveAuth,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "cfg_custom_doh", contentType = "custom_doh") {
                        ConfigCustomDohSection(
                            cfg = cfg,
                            customDohText = customDohText,
                            onCustomDohChange = { customDohText = it },
                            onOpenDohProviders = onOpenDohProviders,
                            onSaveCustomDohUrl = onSaveCustomDohUrl,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "cfg_domain_routing", contentType = "domain_routing") {
                        ConfigDomainRoutingSection(
                            cfg = cfg,
                            displayLanIp = displayLanIp,
                            serviceReachabilityState = serviceReachabilityState,
                            onAddDomainRule = onAddDomainRule,
                            onRemoveDomainRule = onRemoveDomainRule,
                            onToggleDomainRuleAction = onToggleDomainRuleAction,
                            onCheckSpeedtestServices = onCheckSpeedtestServices,
                            onToggleSpeedtestPreset = onToggleSpeedtestPreset,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "cfg_access_control", contentType = "access_control") {
                        ConfigAccessControlSection(
                            cfg = cfg,
                            onSetAccessMode = onSetAccessMode,
                            onAddAccessRule = onAddAccessRule,
                            onRemoveAccessRule = onRemoveAccessRule,
                            onShowMessage = onShowMessage
                        )
                    }
                }
                if (showSystem) {
                    item(key = "cfg_wifi_direct", contentType = "wifi_direct") {
                        ConfigWifiDirectIdentitySection(
                            cfg = cfg,
                            isWifiDirectActive = isWifiDirectActive,
                            onSaveWifiDirectCredentials = onSaveWifiDirectCredentials,
                            onResetWifiDirectCredentials = onResetWifiDirectCredentials,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "cfg_appearance", contentType = "appearance") {
                        ConfigAppearanceSection(
                            cfg = cfg,
                            onSelectThemeMode = onSelectThemeMode,
                            onToggleMaterialYou = onToggleMaterialYou,
                            onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
                            onSelectRefreshRateMode = onSelectRefreshRateMode
                        )
                    }
                    item(key = "cfg_quick_tile", contentType = "quick_tile") {
                        ConfigQuickTileCard()
                    }
                }
                item(key = "cfg_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigLeanOverviewHeader(
    activeOptional: Int,
    onDisableAllOptionalModules: () -> Unit
) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("config_optional_overview_card"),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                width = 1.dp,
                color = if (activeOptional == 0) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (activeOptional == 0) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = "Lean proxy and optional modules overview",
                                tint = if (activeOptional == 0) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.size(22.dp)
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
                                text = if (activeOptional == 0) "Lean Proxy Defaults Active" else "$activeOptional Optional Add-On${if (activeOptional == 1) "" else "s"} Active",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                            ProtocolPill(
                                label = if (activeOptional == 0) "OPTIMAL" else "CUSTOM",
                                containerColor = if (activeOptional == 0) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                },
                                contentColor = if (activeOptional == 0) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                }
                            )
                        }
                        Text(
                            text = "Only HTTP/HTTPS, SOCKS5 & VPN socket pinning run by default. Enable extra engines manually below when needed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (activeOptional > 0) {
                    OutlinedButton(
                        onClick = onDisableAllOptionalModules,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("reset_optional_modules_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_reset_optional_modules))
                    }
                }
        }
    }
}

@Composable
private fun ConfigSectionFilterBar(
    selectedSectionFilter: ConfigSectionFilter,
    onSelectFilter: (ConfigSectionFilter) -> Unit
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ConfigSectionFilter.entries, key = { it.id }, contentType = { "section_filter_chip" }) { filter ->
            FilterChip(
                selected = selectedSectionFilter == filter,
                onClick = { onSelectFilter(filter) },
                label = { Text(filter.label) },
                modifier = Modifier.testTag("config_filter_${filter.id}")
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigOptionalEnginesSection(
    cfg: GatewayConfig,
    onToggleDns: (Boolean) -> Unit,
    onToggleAuditLogging: (Boolean) -> Unit,
    onToggleAutoNetworkScan: (Boolean) -> Unit,
    onSetDohBackupFailover: (Boolean, DohProvider?) -> Unit,
    onSetIdleStandbyMinutes: (Int) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val enginesActiveCount =
        (if (cfg.dnsEnabled) 1 else 0) +
            (if (cfg.auditLoggingEnabled) 1 else 0) +
            (if (cfg.autoNetworkScanEnabled) 1 else 0) +
            (if (cfg.dohBackupFailoverEnabled) 1 else 0) +
            (if (cfg.idleStandbyMinutes > 0) 1 else 0)
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_optional_addons),
            trailing = {
                ProtocolPill(
                    label = if (enginesActiveCount == 0) "ALL OFF" else "$enginesActiveCount ON",
                    containerColor = if (enginesActiveCount > 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (enginesActiveCount > 0) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("config_optional_engines_card"),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1. Private DNS (DoH) Relay Server
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Dns,
                                contentDescription = "Private DNS (DoH) Server",
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Private DNS (DoH) Server (:${cfg.dnsPort})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Runs a dedicated UDP/TCP encrypted DoH listener on port ${cfg.dnsPort}. Off by default so HTTP/SOCKS5 run leaner.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.dnsEnabled,
                        onCheckedChange = onToggleDns,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_toggle_dns_server")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 2. Encrypted Local Audit Vault Logging
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.HistoryEdu,
                                contentDescription = stringResource(R.string.cd_audit_logging_toggle),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.section_audit_logging),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Persists AES-256-GCM encrypted connection, DNS & volume history in SQLite. Off by default for zero disk I/O.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.auditLoggingEnabled,
                        onCheckedChange = onToggleAuditLogging,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_toggle_audit_logging")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 3. Background LAN Auto-Discovery Scanner
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Radar,
                                contentDescription = stringResource(R.string.cd_network_scanner),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Background LAN Auto-Discovery",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Periodically sweeps hotspot subnets every 45s to classify idle LAN devices. Off by default — use Monitor -> Scan Now manually.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.autoNetworkScanEnabled,
                        onCheckedChange = { enabled ->
                            onToggleAutoNetworkScan(enabled)
                            onShowMessage(
                                if (enabled) "Background LAN Auto-Discovery enabled"
                                else "Background LAN Auto-Discovery paused"
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_toggle_auto_scan")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 4. Pinned Backup DoH Failover (Opt-in)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapHoriz,
                                    contentDescription = stringResource(R.string.cd_doh_backup_failover),
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.section_doh_backup_failover),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Built-in encrypted auto-failover across healthy DoH presets is always active. Opt in here to pin a specific secondary DoH resolver first on failover.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cfg.dohBackupFailoverEnabled,
                            onCheckedChange = { enabled ->
                                onSetDohBackupFailover(enabled, cfg.dohBackupProvider)
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("config_toggle_doh_backup_failover")
                        )
                    }
                    AnimatedVisibility(
                        visible = cfg.dohBackupFailoverEnabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            DohProvider.builtInPresets.forEach { preset ->
                                CompactChoiceChip(
                                    label = preset.displayName,
                                    selected = cfg.dohBackupProvider == preset,
                                    onClick = { onSetDohBackupFailover(true, preset) },
                                    modifier = Modifier.testTag("doh_backup_chip_${preset.id}")
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 5. Idle Gateway Auto-Standby (Opt-in)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Timer,
                                    contentDescription = stringResource(R.string.cd_idle_standby),
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.section_idle_standby),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (cfg.idleStandbyMinutes > 0) {
                                    "Automatically puts Host Gateway into standby after ${cfg.idleStandbyMinutes} min with zero connected clients or traffic."
                                } else {
                                    "Off by default — Host Gateway stays running indefinitely until you stop it manually."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cfg.idleStandbyMinutes > 0,
                            onCheckedChange = { enabled ->
                                onSetIdleStandbyMinutes(if (enabled) 30 else 0)
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("config_toggle_idle_standby")
                        )
                    }
                    AnimatedVisibility(
                        visible = cfg.idleStandbyMinutes > 0,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(15, 30, 60).forEach { minutes ->
                                CompactChoiceChip(
                                    label = "$minutes min",
                                    selected = cfg.idleStandbyMinutes == minutes,
                                    onClick = { onSetIdleStandbyMinutes(minutes) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("idle_standby_chip_$minutes")
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigZeroNetSection(
    cfg: GatewayConfig,
    onToggleZeroConfig: (Boolean) -> Unit,
    onToggleWpadMdns: (Boolean) -> Unit,
    onToggleLocalProxyHealthMonitor: (Boolean) -> Unit,
    onToggleLoopbackIsolation: (Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val activeCount = cfg.activeZeroNetFeatureCount
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_zero_net_config),
            trailing = {
                ProtocolPill(
                    label = if (activeCount == 0) "MANUAL OFF" else "$activeCount ACTIVE",
                    containerColor = if (activeCount > 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (activeCount > 0) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("config_zero_net_section_card"),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1. Zero-Config Auto-Detect & Beacon
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = stringResource(R.string.cd_zero_net_auto_detect),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp)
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
                                text = "Zero-Config Auto-Detect & Beacon",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                            ProtocolPill(
                                label = if (cfg.zeroConfigEnabled) "ON" else "MANUAL",
                                containerColor = if (cfg.zeroConfigEnabled) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                contentColor = if (cfg.zeroConfigEnabled) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        Text(
                            text = if (cfg.authEnabled) {
                                "Paused while Proxy Authentication is ON. Turn off Proxy Auth to enable automatic hotspot detection, PAC serving, and UDP host beacons."
                            } else {
                                "Manually enables background hotspot interface detection, PAC/QR auto-setup endpoint, and UDP host beacons for 1-Tap Client Mode."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.zeroConfigEnabled,
                        onCheckedChange = onToggleZeroConfig,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_toggle_zero_config"),
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 2. WPAD & mDNS LAN Auto-Discovery
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Lan,
                                contentDescription = stringResource(R.string.cd_zero_net_wpad_mdns),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "WPAD & mDNS LAN Discovery",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Broadcasts _wpad._tcp mDNS announcements on the hotspot LAN and resolves wpad.* queries automatically when active.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.wpadMdnsEnabled,
                        onCheckedChange = { enabled ->
                            onToggleWpadMdns(enabled)
                            onShowMessage(
                                if (enabled) "WPAD & mDNS LAN discovery turned ON"
                                else "WPAD & mDNS LAN discovery turned OFF"
                            )
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_toggle_wpad_mdns")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 3. Local Proxy Health Monitor
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.MonitorHeart,
                                contentDescription = stringResource(R.string.cd_zero_net_local_proxy_monitor),
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Local Proxy Health Monitor",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Periodically pings your local loopback proxy port (127.0.0.1:${cfg.httpPort}) every 5s when the Gateway is running and shows live latency on Gateway.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.localProxyHealthMonitorEnabled,
                        onCheckedChange = onToggleLocalProxyHealthMonitor,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_toggle_local_proxy_monitor")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 4. Loopback & Self-Proxy Isolation
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Security,
                                contentDescription = stringResource(R.string.cd_zero_net_loopback_isolation),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Loopback & Self-Proxy Isolation",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Prevents recursive loopback self-proxying to RelayGate's own listening ports and hides 127.0.0.1 / ::1 probes from the connected clients list.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.loopbackIsolationEnabled,
                        onCheckedChange = onToggleLoopbackIsolation,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_toggle_loopback_isolation")
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigSpeedQosSection(
    cfg: GatewayConfig,
    onToggleQos: (Boolean) -> Unit,
    onSelectThroughputProfile: (ThroughputProfile) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.section_speed_qos))
        Spacer(Modifier.height(6.dp))
        SpeedQosConfigCard(
            qosEnabled = cfg.qosEnabled,
            throughputProfile = cfg.throughputProfile,
            backpressureBudgetMb = cfg.backpressureBudgetMb,
            onToggleQos = { enabled ->
                onToggleQos(enabled)
                onShowMessage(
                    if (enabled) "Multi-Device Fair QoS enabled"
                    else "Fair QoS disabled (Raw Passthrough)"
                )
            },
            onSelectProfile = { profile ->
                onSelectThroughputProfile(profile)
                onShowMessage("Throughput profile: ${profile.label}")
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigRoutingAndPrivacySection(
    cfg: GatewayConfig,
    newDomainRule: String,
    onNewDomainRuleChange: (String) -> Unit,
    authUserText: String,
    onAuthUserChange: (String) -> Unit,
    authPassText: String,
    onAuthPassChange: (String) -> Unit,
    authFormExpanded: Boolean,
    onAuthFormExpandedChange: (Boolean) -> Unit,
    onToggleForceDoh: (Boolean) -> Unit,
    onToggleKillSwitch: (Boolean) -> Unit,
    onToggleBindOutboundToVpn: (Boolean) -> Unit,
    onToggleAdShield: (Boolean) -> Unit,
    onAddBlockedDomain: (String) -> String?,
    onRemoveBlockedDomain: (String) -> Unit,
    onSaveAuth: (Boolean, String, String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val sortedBlockedDomains = remember(cfg.customBlockedDomains) {
        cfg.customBlockedDomains.sorted()
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.section_routing_security))
        Spacer(Modifier.height(6.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Force DNS-over-HTTPS (DoH) Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.EnhancedEncryption,
                                contentDescription = "Force DNS-over-HTTPS",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(22.dp)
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
                                text = "Force DNS-over-HTTPS (DoH)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                            if (cfg.proxyDnsViaDoh) {
                                ProtocolPill(
                                    label = "STRICT",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Text(
                            text = "Forces encrypted HTTP/2 DoH resolution for all connected client devices before routing, disables plaintext fallback, and blocks port 53 bypasses.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.proxyDnsViaDoh,
                        onCheckedChange = { enabled ->
                            onToggleForceDoh(enabled)
                            onShowMessage(
                                if (enabled) "Force DoH enabled for all connected devices"
                                else "Strict Force DoH disabled"
                            )
                        },
                        modifier = Modifier.testTag("config_force_doh_switch"),
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // VPN Kill Switch Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = "VPN Kill Switch",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "VPN Kill Switch",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (cfg.requireVpnKillSwitch) {
                                "Strict ON: blocks all hotspot traffic & DNS unless an OS VPN tunnel or Upstream VPN Chaining is active."
                            } else {
                                "OFF (Warn-Only Fail-Open): warns you if VPN drops while keeping hotspot connected."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.requireVpnKillSwitch,
                        onCheckedChange = onToggleKillSwitch,
                        modifier = Modifier.testTag("config_vpn_killswitch_switch")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Pin Outbound Sockets to Active VPN Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Pin Outbound Sockets to Active VPN",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pin Outbound Traffic to Active VPN",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (cfg.hasUpstreamVpnProxyConfigured) {
                                "Upstream VPN Chaining takes priority when active; pinning applies to non-chained and fallback traffic."
                            } else {
                                "Binds HTTP/HTTPS, SOCKS5, and DoH upstream sockets directly to your phone's active VPN interface so hotspot clients stay inside the tunnel."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = cfg.bindOutboundToVpn,
                        onCheckedChange = { enabled ->
                            onToggleBindOutboundToVpn(enabled)
                            onShowMessage(
                                if (enabled) "Outbound proxy sockets pinned to active VPN"
                                else "Outbound sockets use default system routing"
                            )
                        },
                        modifier = Modifier.testTag("config_bind_outbound_vpn_switch")
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Ad & Tracker Shield + Custom Blocklist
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
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.GppGood,
                                    contentDescription = "Ad and Tracker Shield",
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Ad & Tracker Privacy Shield",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Blocks common ad networks and telemetry across DoH, HTTPS, and SOCKS5 for all clients.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cfg.adTrackerShieldEnabled,
                            onCheckedChange = onToggleAdShield,
                            modifier = Modifier.testTag("config_ad_shield_switch")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newDomainRule,
                            onValueChange = onNewDomainRuleChange,
                            label = { Text("Block custom domain") },
                            placeholder = { Text("ads.example.com") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("custom_block_domain_input")
                        )
                        Button(
                            onClick = {
                                val error = onAddBlockedDomain(newDomainRule)
                                if (error == null) {
                                    onShowMessage("Added blocked domain: ${newDomainRule.trim()}")
                                    onNewDomainRuleChange("")
                                } else {
                                    onShowMessage(error)
                                }
                            },
                            modifier = Modifier
                                .height(54.dp)
                                .testTag("add_block_domain_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Add blocked domain"
                            )
                        }
                    }

                    if (sortedBlockedDomains.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            sortedBlockedDomains.forEach { domain ->
                                InputChip(
                                    selected = true,
                                    onClick = { onRemoveBlockedDomain(domain) },
                                    label = {
                                        Text(
                                            text = domain,
                                            fontFamily = JetBrainsMonoFontFamily,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Remove $domain",
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Proxy Authentication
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
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = "Proxy authentication",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Require Proxy Authentication",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Protects HTTPS (Basic Auth) & SOCKS5. Pauses Zero-Config Assist and is incompatible with 1-Tap Client Mode.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = cfg.authEnabled || authFormExpanded,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    onAuthFormExpandedChange(true)
                                    if (authPassText.isBlank()) {
                                        onShowMessage("Enter and save a password below to activate Proxy Auth")
                                    } else {
                                        onSaveAuth(true, authUserText, authPassText)
                                    }
                                } else {
                                    onAuthFormExpandedChange(false)
                                    onSaveAuth(false, authUserText, authPassText)
                                }
                            },
                            modifier = Modifier.testTag("config_auth_switch")
                        )
                    }

                    if (cfg.authEnabled || authFormExpanded) {
                        if (!cfg.authEnabled) {
                            Text(
                                text = "Not active yet — enter a non-empty password and tap Enable & Save so clients aren't locked out.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = authUserText,
                                onValueChange = onAuthUserChange,
                                label = { Text("Username") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auth_username_input")
                            )
                            OutlinedTextField(
                                value = authPassText,
                                onValueChange = onAuthPassChange,
                                label = { Text("Password") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auth_password_input")
                            )
                        }
                        Button(
                            onClick = {
                                if (authPassText.isEmpty()) {
                                    onShowMessage("Password cannot be empty when Proxy Auth is enabled")
                                } else {
                                    onSaveAuth(true, authUserText, authPassText)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("save_auth_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(if (cfg.authEnabled) "Save Credentials" else "Enable & Save Credentials")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigDomainRoutingSection(
    cfg: GatewayConfig,
    displayLanIp: String,
    serviceReachabilityState: ServiceReachabilityState,
    onAddDomainRule: (String, DomainRouteAction, String) -> String?,
    onRemoveDomainRule: (DomainRoutingRule) -> Unit,
    onToggleDomainRuleAction: (DomainRoutingRule) -> Unit,
    onCheckSpeedtestServices: () -> Unit,
    onToggleSpeedtestPreset: (SpeedtestBypassPreset) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.section_domain_routing))
        Spacer(Modifier.height(6.dp))
        DomainRoutingManagerCard(
            config = cfg,
            lanIp = displayLanIp,
            serviceReachabilityState = serviceReachabilityState,
            onAddRule = onAddDomainRule,
            onRemoveRule = onRemoveDomainRule,
            onToggleRuleAction = onToggleDomainRuleAction,
            onCheckSpeedtestServices = onCheckSpeedtestServices,
            onToggleSpeedtestPreset = onToggleSpeedtestPreset,
            onShowMessage = onShowMessage
        )
    }
}

@Composable
private fun ConfigAccessControlSection(
    cfg: GatewayConfig,
    onSetAccessMode: (AccessControlMode) -> Unit,
    onAddAccessRule: (String, AccessListType, String) -> String?,
    onRemoveAccessRule: (AccessControlRule) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.section_access_control))
        Spacer(Modifier.height(6.dp))
        AccessControlManagerCard(
            mode = cfg.accessControlMode,
            rules = cfg.accessRules,
            onSelectMode = onSetAccessMode,
            onAddRule = onAddAccessRule,
            onRemoveRule = onRemoveAccessRule,
            onShowMessage = onShowMessage
        )
    }
}

@Composable
private fun ConfigNetworkBindingSection(
    bindAddress: String,
    interfaces: List<NetworkInterfaceInfo>,
    onSelectBindAddress: (String) -> Unit,
    onRefreshInterfaces: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_network_binding),
            trailing = {
                IconButton(
                    onClick = onRefreshInterfaces,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("config_refresh_interfaces_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_refresh_interfaces),
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                interfaces.forEachIndexed { idx, iface ->
                    val selected = bindAddress == iface.ipAddress
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectBindAddress(iface.ipAddress) }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("bind_iface_${iface.ipAddress}"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelectBindAddress(iface.ipAddress) }
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = iface.ipAddress,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${iface.kind.label} (${iface.name})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (idx < interfaces.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfigUpstreamVpnSection(
    cfg: GatewayConfig,
    upstreamVpnProbeState: UpstreamVpnProbeState,
    onSaveUpstreamVpn: (Boolean, String, Int?, Int?) -> Unit,
    onResetUpstreamVpn: () -> Unit,
    onTestUpstreamVpn: (String, Int?, Int?) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.section_upstream_vpn_proxy))
        Spacer(Modifier.height(6.dp))
        UpstreamVpnProxyConfigCard(
            config = cfg,
            probeState = upstreamVpnProbeState,
            onSaveUpstreamVpn = onSaveUpstreamVpn,
            onResetUpstreamVpn = onResetUpstreamVpn,
            onTestUpstreamVpn = onTestUpstreamVpn,
            onShowMessage = onShowMessage
        )
    }
}

@Composable
private fun ConfigWifiDirectIdentitySection(
    cfg: GatewayConfig,
    isWifiDirectActive: Boolean,
    onSaveWifiDirectCredentials: (String, String, Boolean) -> Unit,
    onResetWifiDirectCredentials: (Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.section_wifi_direct_identity))
        Spacer(Modifier.height(6.dp))
        WifiDirectIdentityConfigCard(
            config = cfg,
            isApCurrentlyActive = isWifiDirectActive,
            onSaveCredentials = onSaveWifiDirectCredentials,
            onResetCredentials = onResetWifiDirectCredentials,
            onShowMessage = onShowMessage
        )
    }
}

@Composable
private fun ConfigServicePortsSection(
    cfg: GatewayConfig,
    httpPortText: String,
    onHttpPortChange: (String) -> Unit,
    socksPortText: String,
    onSocksPortChange: (String) -> Unit,
    dnsPortText: String,
    onDnsPortChange: (String) -> Unit,
    onSavePorts: (Int, Int, Int) -> Unit,
    onResetPorts: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_ports),
            trailing = {
                if (cfg.hasCustomGatewayPorts) {
                    ProtocolPill(
                        label = "CUSTOM",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        )
        Spacer(Modifier.height(6.dp))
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
                    OutlinedTextField(
                        value = httpPortText,
                        onValueChange = { onHttpPortChange(it.filter(Char::isDigit).take(5)) },
                        label = { Text("HTTPS") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("port_http_input")
                    )
                    OutlinedTextField(
                        value = socksPortText,
                        onValueChange = { onSocksPortChange(it.filter(Char::isDigit).take(5)) },
                        label = { Text("SOCKS5") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("port_socks_input")
                    )
                    OutlinedTextField(
                        value = dnsPortText,
                        onValueChange = { onDnsPortChange(it.filter(Char::isDigit).take(5)) },
                        label = { Text("DoH DNS") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("port_dns_input")
                    )
                }
                Text(
                    text = "Defaults: ${GatewayConfig.DEFAULT_HTTP_PORT} / ${GatewayConfig.DEFAULT_SOCKS_PORT} / ${GatewayConfig.DEFAULT_DNS_PORT}. Use distinct ports (1024–65535) that don't clash with upstream VPN ports.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = {
                        val hp = httpPortText.toIntOrNull()
                        val sp = socksPortText.toIntOrNull()
                        val dp = dnsPortText.toIntOrNull()
                        val upstreamCollision = if (hp != null && sp != null && dp != null && cfg.hasUpstreamVpnProxyConfigured) {
                            UpstreamVpnProxyDialer.findPortCollision(
                                upstreamHost = cfg.upstreamVpnHost,
                                upstreamSocksPort = cfg.upstreamVpnSocksPort,
                                upstreamHttpPort = cfg.upstreamVpnHttpPort,
                                config = cfg.copy(httpPort = hp, socksPort = sp, dnsPort = dp)
                            )
                        } else {
                            null
                        }
                        when {
                            hp == null || sp == null || dp == null ->
                                onShowMessage("Enter valid numeric ports.")
                            hp !in 1024..65535 || sp !in 1024..65535 || dp !in 1024..65535 ->
                                onShowMessage("Ports must be between 1024 and 65535.")
                            setOf(hp, sp, dp).size < 3 ->
                                onShowMessage("HTTPS, SOCKS5, and DoH DNS ports must be unique.")
                            upstreamCollision != null ->
                                onShowMessage(upstreamCollision)
                            else -> {
                                onSavePorts(hp, sp, dp)
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("save_ports_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Apply Port Configuration")
                }
                val isPortsDraftModified = httpPortText != GatewayConfig.DEFAULT_HTTP_PORT.toString() ||
                    socksPortText != GatewayConfig.DEFAULT_SOCKS_PORT.toString() ||
                    dnsPortText != GatewayConfig.DEFAULT_DNS_PORT.toString()
                OutlinedButton(
                    onClick = {
                        onHttpPortChange(GatewayConfig.DEFAULT_HTTP_PORT.toString())
                        onSocksPortChange(GatewayConfig.DEFAULT_SOCKS_PORT.toString())
                        onDnsPortChange(GatewayConfig.DEFAULT_DNS_PORT.toString())
                        onResetPorts()
                    },
                    enabled = cfg.hasCustomGatewayPorts || isPortsDraftModified,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("reset_ports_defaults_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Reset to Defaults (${GatewayConfig.DEFAULT_HTTP_PORT} / ${GatewayConfig.DEFAULT_SOCKS_PORT} / ${GatewayConfig.DEFAULT_DNS_PORT})"
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigCustomDohSection(
    cfg: GatewayConfig,
    customDohText: String,
    onCustomDohChange: (String) -> Unit,
    onOpenDohProviders: () -> Unit,
    onSaveCustomDohUrl: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = "DNS-over-HTTPS (DoH) Providers",
            trailing = {
                ProtocolPill(
                    label = "${DohProvider.builtInPresets.size + cfg.customDohProviders.size} AVAILABLE",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        )
        Spacer(Modifier.height(6.dp))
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
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Active: ${cfg.effectiveDohDisplayName()}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = cfg.effectiveDohUrl(),
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    ProtocolPill(
                        label = if (cfg.proxyDnsViaDoh) "STRICT" else "AUTO",
                        containerColor = if (cfg.proxyDnsViaDoh) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        contentColor = if (cfg.proxyDnsViaDoh) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                Button(
                    onClick = onOpenDohProviders,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("config_manage_doh_providers_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Manage DoH Providers (Cloudflare, Google, Quad9 & Custom)")
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                OutlinedTextField(
                    value = customDohText,
                    onValueChange = onCustomDohChange,
                    label = { Text("Quick Custom HTTPS DoH URL") },
                    placeholder = { Text("https://dns.nextdns.io/your-id") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_doh_url_input")
                )
                OutlinedButton(
                    onClick = {
                        val trimmed = customDohText.trim()
                        val validationErr = ProxySecurityGuard.validateDohEndpointUrl(trimmed)
                        if (validationErr != null) {
                            onShowMessage(validationErr)
                        } else {
                            onSaveCustomDohUrl(trimmed)
                            onShowMessage(
                                if (cfg.dohProvider == DohProvider.CUSTOM) {
                                    "Custom DoH URL active"
                                } else {
                                    "Saved! Open Manage DoH Providers to activate or add named endpoints"
                                }
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("save_custom_doh_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Save Quick Custom URL")
                }
            }
        }
    }
}

@Composable
private fun ConfigAppearanceSection(
    cfg: GatewayConfig,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleMaterialYou: (Boolean) -> Unit,
    onToggleAmoledDarkWhenSystem: (Boolean) -> Unit,
    onSelectRefreshRateMode: (RefreshRateMode) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.section_appearance))
        Spacer(Modifier.height(6.dp))
        AppearanceSettingsCard(
            themeMode = cfg.themeMode,
            materialYouEnabled = cfg.materialYouEnabled,
            amoledDarkWhenSystem = cfg.amoledDarkWhenSystem,
            refreshRateMode = cfg.refreshRateMode,
            onSelectThemeMode = onSelectThemeMode,
            onToggleMaterialYou = onToggleMaterialYou,
            onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
            onSelectRefreshRateMode = onSelectRefreshRateMode
        )
    }
}

@Composable
private fun ConfigQuickTileCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Widgets,
                contentDescription = "Quick Settings Tile",
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.quick_tile_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Pull down Quick Settings and add the RelayGate tile to toggle Host Gateway or Client Mode VPN with live throughput subtitles.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
