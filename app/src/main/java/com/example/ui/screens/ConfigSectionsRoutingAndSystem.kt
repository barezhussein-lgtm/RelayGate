package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.DohProvider
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.model.NetworkInterfaceInfo
import com.example.model.RefreshRateMode
import com.example.model.ServiceReachabilityState
import com.example.model.SpeedtestBypassPreset
import com.example.model.ThemeMode
import com.example.model.UpstreamVpnProbeState
import com.example.network.ProxySecurityGuard
import com.example.network.UpstreamVpnProxyDialer
import com.example.ui.components.AccessControlManagerCard
import com.example.ui.components.AppearanceSettingsCard
import com.example.ui.components.DomainRoutingManagerCard
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.RelayInsetWell
import com.example.ui.components.SectionHeader
import com.example.ui.components.TonalIconBadge
import com.example.ui.components.UpstreamVpnProxyConfigCard
import com.example.ui.components.WifiDirectIdentityConfigCard
import com.example.ui.theme.tabularMono
import com.example.ui.theme.tabularNumbers

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConfigDnsPrivacyAndShieldSection(
    cfg: GatewayConfig,
    newDomainRule: String,
    onNewDomainRuleChange: (String) -> Unit,
    onToggleForceDoh: (Boolean) -> Unit,
    onToggleAdShield: (Boolean) -> Unit,
    onAddBlockedDomain: (String) -> String?,
    onRemoveBlockedDomain: (String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val sortedBlockedDomains = remember(cfg.customBlockedDomains) {
        cfg.customBlockedDomains.sorted()
    }
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = "DNS Privacy & Filtering",
            accentColor = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(6.dp))
        RelayCardSurface {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Force DNS-over-HTTPS (DoH) Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.EnhancedEncryption,
                        contentDescription = "Force DNS-over-HTTPS",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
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
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_force_doh_switch"),
                        colors = SwitchDefaults.colors(
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }

                HorizontalDivider(color = dividerColor)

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
                        TonalIconBadge(
                            icon = Icons.Rounded.GppGood,
                            contentDescription = "Ad and Tracker Shield",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            iconTint = MaterialTheme.colorScheme.onTertiaryContainer
                        )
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
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("config_ad_shield_switch")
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
                            shape = RoundedCornerShape(14.dp),
                            textStyle = MaterialTheme.typography.bodySmall.tabularMono(),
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
                                            style = MaterialTheme.typography.labelSmall.tabularMono()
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
            }
        }
    }
}

@Composable
internal fun ConfigSecurityAndAuthSection(
    cfg: GatewayConfig,
    authUserText: String,
    onAuthUserChange: (String) -> Unit,
    authPassText: String,
    onAuthPassChange: (String) -> Unit,
    authFormExpanded: Boolean,
    onAuthFormExpandedChange: (Boolean) -> Unit,
    onToggleKillSwitch: (Boolean) -> Unit,
    onToggleBindOutboundToVpn: (Boolean) -> Unit,
    onSaveAuth: (Boolean, String, String) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = "Tunnel Guard & Authentication",
            accentColor = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(6.dp))
        RelayCardSurface {
            Column(modifier = Modifier.fillMaxWidth()) {
                // VPN Kill Switch Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.Shield,
                        contentDescription = "VPN Kill Switch",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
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
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_vpn_killswitch_switch")
                    )
                }

                HorizontalDivider(color = dividerColor)

                // Pin Outbound Sockets to Active VPN Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.Lock,
                        contentDescription = "Pin Outbound Sockets to Active VPN",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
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
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_bind_outbound_vpn_switch")
                    )
                }

                HorizontalDivider(color = dividerColor)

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
                        TonalIconBadge(
                            icon = Icons.Rounded.Lock,
                            contentDescription = "Proxy authentication",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            iconTint = MaterialTheme.colorScheme.onSurface
                        )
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
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("config_auth_switch")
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
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("auth_username_input")
                            )
                            OutlinedTextField(
                                value = authPassText,
                                onValueChange = onAuthPassChange,
                                label = { Text("Password") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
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
internal fun ConfigDomainRoutingSection(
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
        SectionHeader(
            title = stringResource(R.string.section_domain_routing),
            accentColor = MaterialTheme.colorScheme.secondary
        )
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
internal fun ConfigAccessControlSection(
    cfg: GatewayConfig,
    onSetAccessMode: (AccessControlMode) -> Unit,
    onAddAccessRule: (String, AccessListType, String) -> String?,
    onRemoveAccessRule: (AccessControlRule) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_access_control),
            accentColor = MaterialTheme.colorScheme.primary
        )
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
internal fun ConfigNetworkBindingSection(
    bindAddress: String,
    interfaces: List<NetworkInterfaceInfo>,
    onSelectBindAddress: (String) -> Unit,
    onRefreshInterfaces: () -> Unit
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_network_binding),
            accentColor = MaterialTheme.colorScheme.secondary,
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
        RelayCardSurface {
            Column(modifier = Modifier.fillMaxWidth()) {
                interfaces.forEachIndexed { idx, iface ->
                    val selected = bindAddress == iface.ipAddress
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(10.dp))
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
                                style = MaterialTheme.typography.titleSmall.tabularMono(FontWeight.Bold),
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
                        HorizontalDivider(color = dividerColor)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConfigUpstreamVpnSection(
    cfg: GatewayConfig,
    upstreamVpnProbeState: UpstreamVpnProbeState,
    onSaveUpstreamVpn: (Boolean, String, Int?, Int?) -> Unit,
    onResetUpstreamVpn: () -> Unit,
    onTestUpstreamVpn: (String, Int?, Int?) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_upstream_vpn_proxy),
            accentColor = MaterialTheme.colorScheme.primary
        )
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
internal fun ConfigWifiDirectIdentitySection(
    cfg: GatewayConfig,
    isWifiDirectActive: Boolean,
    onSaveWifiDirectCredentials: (String, String, Boolean) -> Unit,
    onResetWifiDirectCredentials: (Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_wifi_direct_identity),
            accentColor = MaterialTheme.colorScheme.secondary
        )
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
internal fun ConfigServicePortsSection(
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
            accentColor = MaterialTheme.colorScheme.primary,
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
        RelayCardSurface {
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
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.tabularMono(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("port_http_input")
                    )
                    OutlinedTextField(
                        value = socksPortText,
                        onValueChange = { onSocksPortChange(it.filter(Char::isDigit).take(5)) },
                        label = { Text("SOCKS5") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.tabularMono(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("port_socks_input")
                    )
                    OutlinedTextField(
                        value = dnsPortText,
                        onValueChange = { onDnsPortChange(it.filter(Char::isDigit).take(5)) },
                        label = { Text("DoH DNS") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.tabularMono(),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("port_dns_input")
                    )
                }
                Text(
                    text = "Defaults: ${GatewayConfig.DEFAULT_HTTP_PORT} / ${GatewayConfig.DEFAULT_SOCKS_PORT} / ${GatewayConfig.DEFAULT_DNS_PORT}. Use distinct ports (1024–65535) that don't clash with upstream VPN ports.",
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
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
internal fun ConfigCustomDohSection(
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
            accentColor = MaterialTheme.colorScheme.secondary,
            trailing = {
                ProtocolPill(
                    label = "${DohProvider.builtInPresets.size + cfg.customDohProviders.size} AVAILABLE",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        )
        Spacer(Modifier.height(6.dp))
        RelayCardSurface {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RelayInsetWell(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                style = MaterialTheme.typography.labelSmall.tabularMono(),
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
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

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                OutlinedTextField(
                    value = customDohText,
                    onValueChange = onCustomDohChange,
                    label = { Text("Quick Custom HTTPS DoH URL") },
                    placeholder = { Text("https://dns.nextdns.io/your-id") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.tabularMono(),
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
internal fun ConfigAppearanceSection(
    cfg: GatewayConfig,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleMaterialYou: (Boolean) -> Unit,
    onToggleAmoledDarkWhenSystem: (Boolean) -> Unit,
    onSelectRefreshRateMode: (RefreshRateMode) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_appearance),
            accentColor = MaterialTheme.colorScheme.tertiary
        )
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
internal fun ConfigQuickTileCard() {
    RelayCardSurface {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TonalIconBadge(
                icon = Icons.Rounded.Widgets,
                contentDescription = "Quick Settings Tile",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                iconTint = MaterialTheme.colorScheme.primary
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
