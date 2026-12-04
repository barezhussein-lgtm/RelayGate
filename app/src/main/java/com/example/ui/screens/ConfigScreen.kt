package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.AutoTuningGoal
import com.example.model.AutoTuningStatusState
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.DohProvider
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.model.InstalledAppEntry
import com.example.model.NetworkInterfaceInfo
import com.example.model.RefreshRateMode
import com.example.model.ServiceReachabilityState
import com.example.model.SpeedtestBypassPreset
import com.example.model.ThemeMode
import com.example.model.ThroughputProfile
import com.example.model.TrustedHotspotRule
import com.example.model.TrustedHotspotScannerState
import com.example.model.UpstreamVpnProbeState
import com.example.ui.AdaptiveLayoutSpec

@Composable
fun ConfigScreen(
    config: GatewayConfig,
    interfaces: List<NetworkInterfaceInfo>,
    displayLanIp: String,
    autoTuningState: AutoTuningStatusState = AutoTuningStatusState(),
    upstreamVpnProbeState: UpstreamVpnProbeState = UpstreamVpnProbeState(),
    serviceReachabilityState: ServiceReachabilityState = ServiceReachabilityState(),
    isWifiDirectActive: Boolean = false,
    clientTunnelState: ClientTunnelState = ClientTunnelState(),
    installedApps: List<InstalledAppEntry> = emptyList(),
    isIgnoringBatteryOptimizations: Boolean = true,
    initialCategory: SettingsCategory? = null,
    onConsumeInitialCategory: () -> Unit = {},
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
    trustedHotspotState: TrustedHotspotScannerState = TrustedHotspotScannerState(),
    onToggleTrustedHotspotAutoHandshake: (Boolean) -> Unit = {},
    onToggleTrustRelayGateDirectHotspots: (Boolean) -> Unit = {},
    onAddTrustedHotspot: (ssid: String, bssid: String?) -> Unit = { _, _ -> },
    onRemoveTrustedHotspot: (TrustedHotspotRule) -> Unit = {},
    onScanTrustedHotspotsNow: () -> Unit = {},
    onGrantTrustedHotspotWifiPermission: () -> Unit = {},
    onApproveTrustedHotspotVpnConsent: () -> Unit = {},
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
    onOpenAndroidVpnSettings: () -> Unit = {},
    onOpenBatterySettings: () -> Unit = {},
    onShowMessage: (String) -> Unit,
    adaptiveSpec: AdaptiveLayoutSpec = AdaptiveLayoutSpec(),
    modifier: Modifier = Modifier
) {
    val cfg = config

    var selectedCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var inactiveExpanded by rememberSaveable { mutableStateOf(false) }

    var httpPortText by rememberSaveable { mutableStateOf(cfg.httpPort.toString()) }
    var socksPortText by rememberSaveable { mutableStateOf(cfg.socksPort.toString()) }
    var dnsPortText by rememberSaveable { mutableStateOf(cfg.dnsPort.toString()) }
    var customDohText by rememberSaveable { mutableStateOf(cfg.customDohUrl) }
    var authUserText by rememberSaveable { mutableStateOf(cfg.authUsername) }
    var authPassText by rememberSaveable { mutableStateOf(cfg.authPassword) }
    var authFormExpanded by rememberSaveable { mutableStateOf(cfg.authEnabled) }
    var newDomainRule by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(initialCategory) {
        if (initialCategory != null) {
            selectedCategoryId = initialCategory.id
            if (initialCategory.scope != SettingsRoleScope.SHARED &&
                SettingsCatalog.sectionsForRole(cfg.appRole).inactiveCategories.contains(initialCategory)
            ) {
                inactiveExpanded = true
            }
            onConsumeInitialCategory()
        }
    }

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

    val handleQuickOrSearchToggle: (String, Boolean) -> Unit = { toggleId, enabled ->
        when (toggleId) {
            "qt_auto_tune", "auto_tuning_toggle" -> onToggleAutoTuning(enabled)
            "qt_force_doh", "force_doh_toggle" -> {
                onToggleForceDoh(enabled)
                onShowMessage(if (enabled) "Force DoH enabled" else "Strict Force DoH disabled")
            }
            "qt_ad_shield", "ad_shield_toggle" -> {
                onToggleAdShield(enabled)
                onShowMessage(if (enabled) "Ad & Tracker Privacy Shield active" else "Ad & Tracker Privacy Shield paused")
            }
            "qt_kill_switch", "kill_switch_toggle" -> onToggleKillSwitch(enabled)
            "qt_qos", "qos_toggle" -> {
                onToggleQos(enabled)
                onShowMessage(if (enabled) "Multi-Device Fair QoS enabled" else "Fair QoS disabled")
            }
            "qt_zero_config", "zero_config_toggle" -> onToggleZeroConfig(enabled)
            "qt_dns_server", "dns_server_toggle" -> onToggleDns(enabled)
            "qt_trusted_hotspot", "trusted_hotspot_toggle" -> onToggleTrustedHotspotAutoHandshake(enabled)
            "trust_wifi_direct_toggle" -> onToggleTrustRelayGateDirectHotspots(enabled)
            "qt_client_reconnect", "client_auto_reconnect_toggle" -> onToggleClientAutoReconnect(enabled)
            "qt_client_ipv6", "client_block_ipv6_toggle" -> onToggleClientBlockIpv6(enabled)
            "qt_client_bypass_lan", "client_bypass_lan_toggle" -> onToggleClientBypassLan(enabled)
            "client_quic_failover_toggle" -> onToggleClientQuicFailover(enabled)
            "client_metered_saver_toggle" -> onToggleClientMeteredDataSaver(enabled)
            "doh_backup_failover_toggle" -> onSetDohBackupFailover(enabled, cfg.dohBackupProvider)
            "wpad_mdns_toggle" -> onToggleWpadMdns(enabled)
            "local_proxy_monitor_toggle" -> onToggleLocalProxyHealthMonitor(enabled)
            "loopback_isolation_toggle" -> onToggleLoopbackIsolation(enabled)
            "audit_logging_toggle" -> onToggleAuditLogging(enabled)
            "auto_scan_toggle" -> onToggleAutoNetworkScan(enabled)
            "idle_standby_toggle" -> onSetIdleStandbyMinutes(if (enabled) 30 else 0)
            "bind_outbound_vpn_toggle" -> onToggleBindOutboundToVpn(enabled)
            "material_you_toggle" -> onToggleMaterialYou(enabled)
            "amoled_system_toggle" -> onToggleAmoledDarkWhenSystem(enabled)
        }
    }

    val selectedCategory = SettingsCategory.fromId(selectedCategoryId)

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        if (adaptiveSpec.useTwoPaneLayout) {
            val detailCategory = selectedCategory ?: SettingsCatalog.defaultCategoryForRole(cfg.appRole)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = adaptiveSpec.maxContentWidth)
            ) {
                SettingsHubPane(
                    config = cfg,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    selectedCategory = detailCategory,
                    inactiveExpanded = inactiveExpanded,
                    onToggleInactiveExpanded = { inactiveExpanded = !inactiveExpanded },
                    isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                    isTwoPane = true,
                    onSelectCategory = { cat -> selectedCategoryId = cat.id },
                    onQuickToggle = handleQuickOrSearchToggle,
                    onSearchToggle = handleQuickOrSearchToggle,
                    horizontalPadding = adaptiveSpec.horizontalPadding,
                    modifier = Modifier
                        .weight(0.44f)
                        .fillMaxHeight()
                )
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                ConfigSubPageHost(
                    category = detailCategory,
                    showBackHeader = false,
                    onBack = {},
                    cfg = cfg,
                    interfaces = interfaces,
                    displayLanIp = displayLanIp,
                    autoTuningState = autoTuningState,
                    upstreamVpnProbeState = upstreamVpnProbeState,
                    serviceReachabilityState = serviceReachabilityState,
                    isWifiDirectActive = isWifiDirectActive,
                    clientTunnelState = clientTunnelState,
                    installedApps = installedApps,
                    trustedHotspotState = trustedHotspotState,
                    isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                    httpPortText = httpPortText,
                    onHttpPortChange = { httpPortText = it },
                    socksPortText = socksPortText,
                    onSocksPortChange = { socksPortText = it },
                    dnsPortText = dnsPortText,
                    onDnsPortChange = { dnsPortText = it },
                    customDohText = customDohText,
                    onCustomDohChange = { customDohText = it },
                    authUserText = authUserText,
                    onAuthUserChange = { authUserText = it },
                    authPassText = authPassText,
                    onAuthPassChange = { authPassText = it },
                    authFormExpanded = authFormExpanded,
                    onAuthFormExpandedChange = { authFormExpanded = it },
                    newDomainRule = newDomainRule,
                    onNewDomainRuleChange = { newDomainRule = it },
                    onSelectBindAddress = onSelectBindAddress,
                    onRefreshInterfaces = onRefreshInterfaces,
                    onSavePorts = onSavePorts,
                    onResetPorts = onResetPorts,
                    onSaveUpstreamVpn = onSaveUpstreamVpn,
                    onResetUpstreamVpn = onResetUpstreamVpn,
                    onTestUpstreamVpn = onTestUpstreamVpn,
                    onSaveWifiDirectCredentials = onSaveWifiDirectCredentials,
                    onResetWifiDirectCredentials = onResetWifiDirectCredentials,
                    onToggleDns = onToggleDns,
                    onToggleAuditLogging = onToggleAuditLogging,
                    onToggleAutoNetworkScan = onToggleAutoNetworkScan,
                    onDisableAllOptionalModules = onDisableAllOptionalModules,
                    onToggleAutoTuning = onToggleAutoTuning,
                    onSelectAutoTuningGoal = onSelectAutoTuningGoal,
                    onToggleAutoTunePermissions = onToggleAutoTunePermissions,
                    onGrantAllAutoTunePermissions = onGrantAllAutoTunePermissions,
                    onRunAutoTuningNow = onRunAutoTuningNow,
                    onToggleForceDoh = onToggleForceDoh,
                    onToggleBindOutboundToVpn = onToggleBindOutboundToVpn,
                    onToggleKillSwitch = onToggleKillSwitch,
                    onToggleAdShield = onToggleAdShield,
                    onAddBlockedDomain = onAddBlockedDomain,
                    onRemoveBlockedDomain = onRemoveBlockedDomain,
                    onAddDomainRule = onAddDomainRule,
                    onRemoveDomainRule = onRemoveDomainRule,
                    onToggleDomainRuleAction = onToggleDomainRuleAction,
                    onCheckSpeedtestServices = onCheckSpeedtestServices,
                    onToggleSpeedtestPreset = onToggleSpeedtestPreset,
                    onSetAccessMode = onSetAccessMode,
                    onAddAccessRule = onAddAccessRule,
                    onRemoveAccessRule = onRemoveAccessRule,
                    onSaveAuth = onSaveAuth,
                    onSaveCustomDohUrl = onSaveCustomDohUrl,
                    onOpenDohProviders = onOpenDohProviders,
                    onSelectThemeMode = onSelectThemeMode,
                    onToggleMaterialYou = onToggleMaterialYou,
                    onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
                    onSelectRefreshRateMode = onSelectRefreshRateMode,
                    onToggleQos = onToggleQos,
                    onSelectThroughputProfile = onSelectThroughputProfile,
                    onToggleZeroConfig = onToggleZeroConfig,
                    onToggleWpadMdns = onToggleWpadMdns,
                    onToggleLocalProxyHealthMonitor = onToggleLocalProxyHealthMonitor,
                    onToggleLoopbackIsolation = onToggleLoopbackIsolation,
                    onSetDohBackupFailover = onSetDohBackupFailover,
                    onSetIdleStandbyMinutes = onSetIdleStandbyMinutes,
                    onToggleTrustedHotspotAutoHandshake = onToggleTrustedHotspotAutoHandshake,
                    onToggleTrustRelayGateDirectHotspots = onToggleTrustRelayGateDirectHotspots,
                    onAddTrustedHotspot = onAddTrustedHotspot,
                    onRemoveTrustedHotspot = onRemoveTrustedHotspot,
                    onScanTrustedHotspotsNow = onScanTrustedHotspotsNow,
                    onGrantTrustedHotspotWifiPermission = onGrantTrustedHotspotWifiPermission,
                    onApproveTrustedHotspotVpnConsent = onApproveTrustedHotspotVpnConsent,
                    onUpdateClientPorts = onUpdateClientPorts,
                    onSelectClientMtu = onSelectClientMtu,
                    onSelectClientDataLimitMb = onSelectClientDataLimitMb,
                    onToggleClientBlockIpv6 = onToggleClientBlockIpv6,
                    onToggleClientBypassLan = onToggleClientBypassLan,
                    onToggleClientAutoReconnect = onToggleClientAutoReconnect,
                    onToggleClientQuicFailover = onToggleClientQuicFailover,
                    onToggleClientMeteredDataSaver = onToggleClientMeteredDataSaver,
                    onSelectClientSplitMode = onSelectClientSplitMode,
                    onToggleClientSplitApp = onToggleClientSplitApp,
                    onClearClientSplitApps = onClearClientSplitApps,
                    onLoadInstalledApps = onLoadInstalledApps,
                    onOpenAndroidVpnSettings = onOpenAndroidVpnSettings,
                    onOpenBatterySettings = onOpenBatterySettings,
                    onShowMessage = onShowMessage,
                    horizontalPadding = adaptiveSpec.horizontalPadding,
                    modifier = Modifier
                        .weight(0.56f)
                        .fillMaxHeight()
                )
            }
        } else {
            if (selectedCategory != null) {
                BackHandler { selectedCategoryId = null }
            }
            AnimatedContent(
                targetState = selectedCategory,
                transitionSpec = {
                    if (targetState != null) {
                        (slideInHorizontally(animationSpec = tween(160)) { it / 5 } + fadeIn(tween(150)))
                            .togetherWith(fadeOut(tween(100)))
                    } else {
                        fadeIn(tween(140))
                            .togetherWith(slideOutHorizontally(animationSpec = tween(140)) { it / 5 } + fadeOut(tween(120)))
                    }
                },
                label = "settingsHubSubpage",
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = adaptiveSpec.maxContentWidth)
            ) { activeCat ->
                if (activeCat == null) {
                    SettingsHubPane(
                        config = cfg,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        selectedCategory = null,
                        inactiveExpanded = inactiveExpanded,
                        onToggleInactiveExpanded = { inactiveExpanded = !inactiveExpanded },
                        isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                        isTwoPane = false,
                        onSelectCategory = { cat -> selectedCategoryId = cat.id },
                        onQuickToggle = handleQuickOrSearchToggle,
                        onSearchToggle = handleQuickOrSearchToggle,
                        horizontalPadding = adaptiveSpec.horizontalPadding
                    )
                } else {
                    ConfigSubPageHost(
                        category = activeCat,
                        showBackHeader = true,
                        onBack = { selectedCategoryId = null },
                        cfg = cfg,
                        interfaces = interfaces,
                        displayLanIp = displayLanIp,
                        autoTuningState = autoTuningState,
                        upstreamVpnProbeState = upstreamVpnProbeState,
                        serviceReachabilityState = serviceReachabilityState,
                        isWifiDirectActive = isWifiDirectActive,
                        clientTunnelState = clientTunnelState,
                        installedApps = installedApps,
                        trustedHotspotState = trustedHotspotState,
                        isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                        httpPortText = httpPortText,
                        onHttpPortChange = { httpPortText = it },
                        socksPortText = socksPortText,
                        onSocksPortChange = { socksPortText = it },
                        dnsPortText = dnsPortText,
                        onDnsPortChange = { dnsPortText = it },
                        customDohText = customDohText,
                        onCustomDohChange = { customDohText = it },
                        authUserText = authUserText,
                        onAuthUserChange = { authUserText = it },
                        authPassText = authPassText,
                        onAuthPassChange = { authPassText = it },
                        authFormExpanded = authFormExpanded,
                        onAuthFormExpandedChange = { authFormExpanded = it },
                        newDomainRule = newDomainRule,
                        onNewDomainRuleChange = { newDomainRule = it },
                        onSelectBindAddress = onSelectBindAddress,
                        onRefreshInterfaces = onRefreshInterfaces,
                        onSavePorts = onSavePorts,
                        onResetPorts = onResetPorts,
                        onSaveUpstreamVpn = onSaveUpstreamVpn,
                        onResetUpstreamVpn = onResetUpstreamVpn,
                        onTestUpstreamVpn = onTestUpstreamVpn,
                        onSaveWifiDirectCredentials = onSaveWifiDirectCredentials,
                        onResetWifiDirectCredentials = onResetWifiDirectCredentials,
                        onToggleDns = onToggleDns,
                        onToggleAuditLogging = onToggleAuditLogging,
                        onToggleAutoNetworkScan = onToggleAutoNetworkScan,
                        onDisableAllOptionalModules = onDisableAllOptionalModules,
                        onToggleAutoTuning = onToggleAutoTuning,
                        onSelectAutoTuningGoal = onSelectAutoTuningGoal,
                        onToggleAutoTunePermissions = onToggleAutoTunePermissions,
                        onGrantAllAutoTunePermissions = onGrantAllAutoTunePermissions,
                        onRunAutoTuningNow = onRunAutoTuningNow,
                        onToggleForceDoh = onToggleForceDoh,
                        onToggleBindOutboundToVpn = onToggleBindOutboundToVpn,
                        onToggleKillSwitch = onToggleKillSwitch,
                        onToggleAdShield = onToggleAdShield,
                        onAddBlockedDomain = onAddBlockedDomain,
                        onRemoveBlockedDomain = onRemoveBlockedDomain,
                        onAddDomainRule = onAddDomainRule,
                        onRemoveDomainRule = onRemoveDomainRule,
                        onToggleDomainRuleAction = onToggleDomainRuleAction,
                        onCheckSpeedtestServices = onCheckSpeedtestServices,
                        onToggleSpeedtestPreset = onToggleSpeedtestPreset,
                        onSetAccessMode = onSetAccessMode,
                        onAddAccessRule = onAddAccessRule,
                        onRemoveAccessRule = onRemoveAccessRule,
                        onSaveAuth = onSaveAuth,
                        onSaveCustomDohUrl = onSaveCustomDohUrl,
                        onOpenDohProviders = onOpenDohProviders,
                        onSelectThemeMode = onSelectThemeMode,
                        onToggleMaterialYou = onToggleMaterialYou,
                        onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
                        onSelectRefreshRateMode = onSelectRefreshRateMode,
                        onToggleQos = onToggleQos,
                        onSelectThroughputProfile = onSelectThroughputProfile,
                        onToggleZeroConfig = onToggleZeroConfig,
                        onToggleWpadMdns = onToggleWpadMdns,
                        onToggleLocalProxyHealthMonitor = onToggleLocalProxyHealthMonitor,
                        onToggleLoopbackIsolation = onToggleLoopbackIsolation,
                        onSetDohBackupFailover = onSetDohBackupFailover,
                        onSetIdleStandbyMinutes = onSetIdleStandbyMinutes,
                        onToggleTrustedHotspotAutoHandshake = onToggleTrustedHotspotAutoHandshake,
                        onToggleTrustRelayGateDirectHotspots = onToggleTrustRelayGateDirectHotspots,
                        onAddTrustedHotspot = onAddTrustedHotspot,
                        onRemoveTrustedHotspot = onRemoveTrustedHotspot,
                        onScanTrustedHotspotsNow = onScanTrustedHotspotsNow,
                        onGrantTrustedHotspotWifiPermission = onGrantTrustedHotspotWifiPermission,
                        onApproveTrustedHotspotVpnConsent = onApproveTrustedHotspotVpnConsent,
                        onUpdateClientPorts = onUpdateClientPorts,
                        onSelectClientMtu = onSelectClientMtu,
                        onSelectClientDataLimitMb = onSelectClientDataLimitMb,
                        onToggleClientBlockIpv6 = onToggleClientBlockIpv6,
                        onToggleClientBypassLan = onToggleClientBypassLan,
                        onToggleClientAutoReconnect = onToggleClientAutoReconnect,
                        onToggleClientQuicFailover = onToggleClientQuicFailover,
                        onToggleClientMeteredDataSaver = onToggleClientMeteredDataSaver,
                        onSelectClientSplitMode = onSelectClientSplitMode,
                        onToggleClientSplitApp = onToggleClientSplitApp,
                        onClearClientSplitApps = onClearClientSplitApps,
                        onLoadInstalledApps = onLoadInstalledApps,
                        onOpenAndroidVpnSettings = onOpenAndroidVpnSettings,
                        onOpenBatterySettings = onOpenBatterySettings,
                        onShowMessage = onShowMessage,
                        horizontalPadding = adaptiveSpec.horizontalPadding
                    )
                }
            }
        }
    }
}
