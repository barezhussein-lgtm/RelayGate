package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.AutoTuningGoal
import com.example.model.AutoTuningStatusState
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.ClientTunnelStatus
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
import com.example.ui.components.AutoTuningConfigSection
import com.example.ui.components.ClientSplitTunnelingCard
import com.example.ui.components.ClientVpnDataHandlingCard
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.SectionHeader
import com.example.ui.components.TonalIconBadge
import com.example.ui.components.TrustedHotspotAutoHandshakeCard

@Composable
internal fun ConfigSubPageHost(
    category: SettingsCategory,
    showBackHeader: Boolean,
    onBack: () -> Unit,
    cfg: GatewayConfig,
    interfaces: List<NetworkInterfaceInfo>,
    displayLanIp: String,
    autoTuningState: AutoTuningStatusState,
    upstreamVpnProbeState: UpstreamVpnProbeState,
    serviceReachabilityState: ServiceReachabilityState,
    isWifiDirectActive: Boolean,
    clientTunnelState: ClientTunnelState,
    installedApps: List<InstalledAppEntry>,
    trustedHotspotState: TrustedHotspotScannerState,
    isIgnoringBatteryOptimizations: Boolean,
    httpPortText: String,
    onHttpPortChange: (String) -> Unit,
    socksPortText: String,
    onSocksPortChange: (String) -> Unit,
    dnsPortText: String,
    onDnsPortChange: (String) -> Unit,
    customDohText: String,
    onCustomDohChange: (String) -> Unit,
    authUserText: String,
    onAuthUserChange: (String) -> Unit,
    authPassText: String,
    onAuthPassChange: (String) -> Unit,
    authFormExpanded: Boolean,
    onAuthFormExpandedChange: (Boolean) -> Unit,
    newDomainRule: String,
    onNewDomainRuleChange: (String) -> Unit,
    onSelectBindAddress: (String) -> Unit,
    onRefreshInterfaces: () -> Unit,
    onSavePorts: (Int, Int, Int) -> Unit,
    onResetPorts: () -> Unit,
    onSaveUpstreamVpn: (Boolean, String, Int?, Int?) -> Unit,
    onResetUpstreamVpn: () -> Unit,
    onTestUpstreamVpn: (String, Int?, Int?) -> Unit,
    onSaveWifiDirectCredentials: (String, String, Boolean) -> Unit,
    onResetWifiDirectCredentials: (Boolean) -> Unit,
    onToggleDns: (Boolean) -> Unit,
    onToggleAuditLogging: (Boolean) -> Unit,
    onToggleAutoNetworkScan: (Boolean) -> Unit,
    onDisableAllOptionalModules: () -> Unit,
    onToggleAutoTuning: (Boolean) -> Unit,
    onSelectAutoTuningGoal: (AutoTuningGoal) -> Unit,
    onToggleAutoTunePermissions: (Boolean?, Boolean?, Boolean?, Boolean?) -> Unit,
    onGrantAllAutoTunePermissions: () -> Unit,
    onRunAutoTuningNow: () -> Unit,
    onToggleForceDoh: (Boolean) -> Unit,
    onToggleBindOutboundToVpn: (Boolean) -> Unit,
    onToggleKillSwitch: (Boolean) -> Unit,
    onToggleAdShield: (Boolean) -> Unit,
    onAddBlockedDomain: (String) -> String?,
    onRemoveBlockedDomain: (String) -> Unit,
    onAddDomainRule: (String, DomainRouteAction, String) -> String?,
    onRemoveDomainRule: (DomainRoutingRule) -> Unit,
    onToggleDomainRuleAction: (DomainRoutingRule) -> Unit,
    onCheckSpeedtestServices: () -> Unit,
    onToggleSpeedtestPreset: (SpeedtestBypassPreset) -> Unit,
    onSetAccessMode: (AccessControlMode) -> Unit,
    onAddAccessRule: (String, AccessListType, String) -> String?,
    onRemoveAccessRule: (AccessControlRule) -> Unit,
    onSaveAuth: (Boolean, String, String) -> Unit,
    onSaveCustomDohUrl: (String) -> Unit,
    onOpenDohProviders: () -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleMaterialYou: (Boolean) -> Unit,
    onToggleAmoledDarkWhenSystem: (Boolean) -> Unit,
    onSelectRefreshRateMode: (RefreshRateMode) -> Unit,
    onToggleQos: (Boolean) -> Unit,
    onSelectThroughputProfile: (ThroughputProfile) -> Unit,
    onToggleZeroConfig: (Boolean) -> Unit,
    onToggleWpadMdns: (Boolean) -> Unit,
    onToggleLocalProxyHealthMonitor: (Boolean) -> Unit,
    onToggleLoopbackIsolation: (Boolean) -> Unit,
    onSetDohBackupFailover: (Boolean, DohProvider?) -> Unit,
    onSetIdleStandbyMinutes: (Int) -> Unit,
    onToggleTrustedHotspotAutoHandshake: (Boolean) -> Unit,
    onToggleTrustRelayGateDirectHotspots: (Boolean) -> Unit,
    onAddTrustedHotspot: (String, String?) -> Unit,
    onRemoveTrustedHotspot: (TrustedHotspotRule) -> Unit,
    onScanTrustedHotspotsNow: () -> Unit,
    onGrantTrustedHotspotWifiPermission: () -> Unit,
    onApproveTrustedHotspotVpnConsent: () -> Unit,
    onUpdateClientPorts: (Boolean, Boolean, Boolean) -> Unit,
    onSelectClientMtu: (Int) -> Unit,
    onSelectClientDataLimitMb: (Int) -> Unit,
    onToggleClientBlockIpv6: (Boolean) -> Unit,
    onToggleClientBypassLan: (Boolean) -> Unit,
    onToggleClientAutoReconnect: (Boolean) -> Unit,
    onToggleClientQuicFailover: (Boolean) -> Unit,
    onToggleClientMeteredDataSaver: (Boolean) -> Unit,
    onSelectClientSplitMode: (ClientSplitTunnelMode) -> Unit,
    onToggleClientSplitApp: (String) -> Unit,
    onClearClientSplitApps: () -> Unit,
    onLoadInstalledApps: () -> Unit,
    onOpenAndroidVpnSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onShowMessage: (String) -> Unit,
    horizontalPadding: Dp,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        SubPageHeader(
            category = category,
            showBackHeader = showBackHeader,
            onBack = onBack,
            horizontalPadding = horizontalPadding
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            when (category) {
                SettingsCategory.HOST_PORTS_BINDING -> {
                    item(key = "sub_ports", contentType = "service_ports") {
                        ConfigServicePortsSection(
                            cfg = cfg,
                            httpPortText = httpPortText,
                            onHttpPortChange = onHttpPortChange,
                            socksPortText = socksPortText,
                            onSocksPortChange = onSocksPortChange,
                            dnsPortText = dnsPortText,
                            onDnsPortChange = onDnsPortChange,
                            onSavePorts = onSavePorts,
                            onResetPorts = onResetPorts,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "sub_binding", contentType = "network_binding") {
                        ConfigNetworkBindingSection(
                            bindAddress = cfg.bindAddress,
                            interfaces = interfaces,
                            onSelectBindAddress = onSelectBindAddress,
                            onRefreshInterfaces = onRefreshInterfaces
                        )
                    }
                    item(key = "sub_wifi_direct", contentType = "wifi_direct") {
                        ConfigWifiDirectIdentitySection(
                            cfg = cfg,
                            isWifiDirectActive = isWifiDirectActive,
                            onSaveWifiDirectCredentials = onSaveWifiDirectCredentials,
                            onResetWifiDirectCredentials = onResetWifiDirectCredentials,
                            onShowMessage = onShowMessage
                        )
                    }
                }

                SettingsCategory.HOST_DNS_PRIVACY -> {
                    item(key = "sub_dns_server_failover", contentType = "dns_failover") {
                        ConfigDnsServerAndFailoverSection(
                            cfg = cfg,
                            onToggleDns = onToggleDns,
                            onSetDohBackupFailover = onSetDohBackupFailover
                        )
                    }
                    item(key = "sub_custom_doh", contentType = "custom_doh") {
                        ConfigCustomDohSection(
                            cfg = cfg,
                            customDohText = customDohText,
                            onCustomDohChange = onCustomDohChange,
                            onOpenDohProviders = onOpenDohProviders,
                            onSaveCustomDohUrl = onSaveCustomDohUrl,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "sub_dns_privacy_shield", contentType = "dns_shield") {
                        ConfigDnsPrivacyAndShieldSection(
                            cfg = cfg,
                            newDomainRule = newDomainRule,
                            onNewDomainRuleChange = onNewDomainRuleChange,
                            onToggleForceDoh = onToggleForceDoh,
                            onToggleAdShield = onToggleAdShield,
                            onAddBlockedDomain = onAddBlockedDomain,
                            onRemoveBlockedDomain = onRemoveBlockedDomain,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "sub_domain_routing", contentType = "domain_routing") {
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
                }

                SettingsCategory.HOST_UPSTREAM_ENGINES -> {
                    item(key = "sub_upstream_vpn", contentType = "upstream_vpn") {
                        ConfigUpstreamVpnSection(
                            cfg = cfg,
                            upstreamVpnProbeState = upstreamVpnProbeState,
                            onSaveUpstreamVpn = onSaveUpstreamVpn,
                            onResetUpstreamVpn = onResetUpstreamVpn,
                            onTestUpstreamVpn = onTestUpstreamVpn,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "sub_auto_tuning", contentType = "auto_tuning") {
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
                    item(key = "sub_speed_qos", contentType = "speed_qos") {
                        ConfigSpeedQosSection(
                            cfg = cfg,
                            onToggleQos = onToggleQos,
                            onSelectThroughputProfile = onSelectThroughputProfile,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "sub_zero_net", contentType = "zero_net") {
                        ConfigZeroNetSection(
                            cfg = cfg,
                            onToggleZeroConfig = onToggleZeroConfig,
                            onToggleWpadMdns = onToggleWpadMdns,
                            onToggleLocalProxyHealthMonitor = onToggleLocalProxyHealthMonitor,
                            onToggleLoopbackIsolation = onToggleLoopbackIsolation,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "sub_telemetry_standby", contentType = "telemetry_standby") {
                        ConfigTelemetryAndStandbySection(
                            cfg = cfg,
                            onToggleAuditLogging = onToggleAuditLogging,
                            onToggleAutoNetworkScan = onToggleAutoNetworkScan,
                            onSetIdleStandbyMinutes = onSetIdleStandbyMinutes,
                            onShowMessage = onShowMessage
                        )
                    }
                }

                SettingsCategory.HOST_ACCESS_SECURITY -> {
                    item(key = "sub_security_auth", contentType = "security_auth") {
                        ConfigSecurityAndAuthSection(
                            cfg = cfg,
                            authUserText = authUserText,
                            onAuthUserChange = onAuthUserChange,
                            authPassText = authPassText,
                            onAuthPassChange = onAuthPassChange,
                            authFormExpanded = authFormExpanded,
                            onAuthFormExpandedChange = onAuthFormExpandedChange,
                            onToggleKillSwitch = onToggleKillSwitch,
                            onToggleBindOutboundToVpn = onToggleBindOutboundToVpn,
                            onSaveAuth = onSaveAuth,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "sub_access_control", contentType = "access_control") {
                        ConfigAccessControlSection(
                            cfg = cfg,
                            onSetAccessMode = onSetAccessMode,
                            onAddAccessRule = onAddAccessRule,
                            onRemoveAccessRule = onRemoveAccessRule,
                            onShowMessage = onShowMessage
                        )
                    }
                }

                SettingsCategory.CLIENT_TUNNEL_DATA -> {
                    val activeOrSelected = clientTunnelState.activeHost ?: clientTunnelState.selectedHost
                    item(key = "sub_client_ports", contentType = "client_ports") {
                        ClientPortSelectorCard(
                            selection = cfg.clientPortSelection,
                            httpPort = activeOrSelected?.httpPort ?: cfg.lastClientHttpPort,
                            socksPort = activeOrSelected?.socksPort ?: cfg.lastClientSocksPort,
                            dnsPort = activeOrSelected?.dnsPort ?: cfg.lastClientDnsPort,
                            isConnected = clientTunnelState.status == ClientTunnelStatus.CONNECTED,
                            onUpdatePorts = onUpdateClientPorts
                        )
                    }
                    item(key = "sub_client_data_handling", contentType = "client_data_handling") {
                        ClientVpnDataHandlingCard(
                            settings = cfg.clientDataSettings,
                            isTunnelConnected = clientTunnelState.status == ClientTunnelStatus.CONNECTED,
                            isAlwaysOn = clientTunnelState.isAlwaysOn,
                            isLockdownEnabled = clientTunnelState.isLockdownEnabled,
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
                }

                SettingsCategory.CLIENT_SPLIT_TUNNELING -> {
                    item(key = "sub_client_split_tunnel", contentType = "client_split_tunnel") {
                        ClientSplitTunnelingCard(
                            mode = cfg.clientDataSettings.splitTunnelMode,
                            selectedPackages = cfg.clientDataSettings.splitTunnelPackages,
                            installedApps = installedApps,
                            isLockdownEnabled = clientTunnelState.isLockdownEnabled,
                            onSelectMode = onSelectClientSplitMode,
                            onToggleAppPackage = onToggleClientSplitApp,
                            onClearAllPackages = onClearClientSplitApps,
                            onLoadInstalledApps = onLoadInstalledApps
                        )
                    }
                }

                SettingsCategory.CLIENT_TRUSTED_HOTSPOTS -> {
                    item(key = "sub_client_trusted_hotspots", contentType = "trusted_hotspots") {
                        TrustedHotspotAutoHandshakeCard(
                            config = cfg,
                            scannerState = trustedHotspotState,
                            onToggleAutoHandshake = onToggleTrustedHotspotAutoHandshake,
                            onToggleTrustDirectHotspots = onToggleTrustRelayGateDirectHotspots,
                            onAddTrustedHotspot = onAddTrustedHotspot,
                            onRemoveTrustedHotspot = onRemoveTrustedHotspot,
                            onScanNow = onScanTrustedHotspotsNow,
                            onGrantWifiPermission = onGrantTrustedHotspotWifiPermission,
                            onApproveVpnConsent = onApproveTrustedHotspotVpnConsent,
                            tagPrefix = "settings_"
                        )
                    }
                }

                SettingsCategory.CLIENT_TUNING_DNS -> {
                    item(key = "sub_client_auto_tuning", contentType = "auto_tuning") {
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
                    item(key = "sub_client_custom_doh", contentType = "custom_doh") {
                        ConfigCustomDohSection(
                            cfg = cfg,
                            customDohText = customDohText,
                            onCustomDohChange = onCustomDohChange,
                            onOpenDohProviders = onOpenDohProviders,
                            onSaveCustomDohUrl = onSaveCustomDohUrl,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "sub_client_ad_shield", contentType = "ad_shield") {
                        RelayCardSurface {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Ad & Tracker Privacy Shield",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Filter ad networks and trackers across encrypted DNS.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = cfg.adTrackerShieldEnabled,
                                    onCheckedChange = onToggleAdShield,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("client_settings_ad_shield_switch")
                                )
                            }
                        }
                    }
                }

                SettingsCategory.SHARED_APPEARANCE -> {
                    item(key = "sub_appearance", contentType = "appearance") {
                        ConfigAppearanceSection(
                            cfg = cfg,
                            onSelectThemeMode = onSelectThemeMode,
                            onToggleMaterialYou = onToggleMaterialYou,
                            onToggleAmoledDarkWhenSystem = onToggleAmoledDarkWhenSystem,
                            onSelectRefreshRateMode = onSelectRefreshRateMode
                        )
                    }
                }

                SettingsCategory.SHARED_SYSTEM_RESET -> {
                    item(key = "sub_lean_overview", contentType = "overview") {
                        ConfigLeanOverviewHeader(
                            activeOptional = cfg.activeOptionalFeaturesCount,
                            onDisableAllOptionalModules = onDisableAllOptionalModules
                        )
                    }
                    item(key = "sub_battery_exemption", contentType = "battery") {
                        BatteryExemptionSettingsCard(
                            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                            onOpenBatterySettings = onOpenBatterySettings
                        )
                    }
                    item(key = "sub_quick_tile", contentType = "quick_tile") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SectionHeader(
                                title = "Quick Settings Tile",
                                accentColor = MaterialTheme.colorScheme.primary
                            )
                            ConfigQuickTileCard()
                        }
                    }
                }
            }
            item(key = "sub_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(14.dp)) }
        }
    }
}

@Composable
private fun SubPageHeader(
    category: SettingsCategory,
    showBackHeader: Boolean,
    onBack: () -> Unit,
    horizontalPadding: Dp
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (showBackHeader) 4.dp else horizontalPadding, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (showBackHeader) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("settings_subpage_back")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_settings_back)
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = category.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = category.shortHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val scopeLabel = when (category.scope) {
                    SettingsRoleScope.HOST -> "HOST"
                    SettingsRoleScope.CLIENT -> "CLIENT"
                    SettingsRoleScope.SHARED -> "SHARED"
                }
                ProtocolPill(
                    label = scopeLabel,
                    containerColor = when (category.scope) {
                        SettingsRoleScope.HOST -> MaterialTheme.colorScheme.primaryContainer
                        SettingsRoleScope.CLIENT -> MaterialTheme.colorScheme.secondaryContainer
                        SettingsRoleScope.SHARED -> MaterialTheme.colorScheme.tertiaryContainer
                    },
                    contentColor = when (category.scope) {
                        SettingsRoleScope.HOST -> MaterialTheme.colorScheme.onPrimaryContainer
                        SettingsRoleScope.CLIENT -> MaterialTheme.colorScheme.onSecondaryContainer
                        SettingsRoleScope.SHARED -> MaterialTheme.colorScheme.onTertiaryContainer
                    }
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        }
    }
}

@Composable
private fun BatteryExemptionSettingsCard(
    isIgnoringBatteryOptimizations: Boolean,
    onOpenBatterySettings: () -> Unit
) {
    RelayCardSurface(modifier = Modifier.testTag("settings_battery_exemption_card")) {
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
                    icon = Icons.Rounded.BatteryChargingFull,
                    contentDescription = stringResource(R.string.cd_battery_protection),
                    containerColor = if (isIgnoringBatteryOptimizations) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    },
                    iconTint = if (isIgnoringBatteryOptimizations) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isIgnoringBatteryOptimizations) {
                            "Unrestricted Background Execution"
                        } else {
                            "Battery Optimization Enabled"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isIgnoringBatteryOptimizations) {
                            "Android will not throttle RelayGate background services while adaptive standby saves battery."
                        } else {
                            "Exempt RelayGate from battery optimization so hotspot and client VPN tunnels stay stable when locked."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            FilledTonalButton(
                onClick = onOpenBatterySettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("settings_open_battery_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    if (isIgnoringBatteryOptimizations) "Review Battery Settings"
                    else "Allow Unrestricted Battery"
                )
            }
        }
    }
}
