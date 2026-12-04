package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.HistoryEdu
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DohProvider
import com.example.model.GatewayConfig
import com.example.model.ThroughputProfile
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.SectionHeader
import com.example.ui.components.SpeedQosConfigCard
import com.example.ui.components.TonalIconBadge
import com.example.ui.theme.tabularNumbers

internal enum class ConfigSectionFilter(val id: String, val label: String) {
    ALL("all", "All"),
    CORE("core", "Core Proxy"),
    OPTIONAL("optional", "Optional Add-Ons"),
    PRIVACY("privacy", "Privacy & Rules"),
    SYSTEM("system", "Wi-Fi & Theme")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConfigLeanOverviewHeader(
    activeOptional: Int,
    onDisableAllOptionalModules: () -> Unit
) {
    RelayCardSurface(
        modifier = Modifier.testTag("config_optional_overview_card"),
        accentBorderColor = if (activeOptional == 0) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
        } else {
            null
        }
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
                    contentDescription = "Lean proxy and optional modules overview",
                    containerColor = if (activeOptional == 0) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    iconTint = if (activeOptional == 0) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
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
                            text = if (activeOptional == 0) "Lean Proxy Defaults Active" else "$activeOptional Optional Add-On${if (activeOptional == 1) "" else "s"} Active",
                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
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
internal fun ConfigSectionFilterBar(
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
internal fun ConfigDnsServerAndFailoverSection(
    cfg: GatewayConfig,
    onToggleDns: (Boolean) -> Unit,
    onSetDohBackupFailover: (Boolean, DohProvider?) -> Unit
) {
    val activeCount = (if (cfg.dnsEnabled) 1 else 0) + (if (cfg.dohBackupFailoverEnabled) 1 else 0)
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = "Private DNS & Failover",
            accentColor = MaterialTheme.colorScheme.tertiary,
            trailing = {
                ProtocolPill(
                    label = if (activeCount == 0) "OFF" else "$activeCount ON",
                    containerColor = if (activeCount > 0) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (activeCount > 0) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        )
        Spacer(Modifier.height(6.dp))
        RelayCardSurface(
            modifier = Modifier.testTag("config_dns_failover_card")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.Dns,
                        contentDescription = "Private DNS (DoH) Server",
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Private DNS (DoH) Server (:${cfg.dnsPort})",
                            style = MaterialTheme.typography.titleSmall.tabularNumbers(),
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

                HorizontalDivider(color = dividerColor)

                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TonalIconBadge(
                            icon = Icons.Rounded.SwapHoriz,
                            contentDescription = stringResource(R.string.cd_doh_backup_failover),
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            iconTint = MaterialTheme.colorScheme.onTertiaryContainer
                        )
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
            }
        }
    }
}

@Composable
internal fun ConfigTelemetryAndStandbySection(
    cfg: GatewayConfig,
    onToggleAuditLogging: (Boolean) -> Unit,
    onToggleAutoNetworkScan: (Boolean) -> Unit,
    onSetIdleStandbyMinutes: (Int) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val activeCount =
        (if (cfg.auditLoggingEnabled) 1 else 0) +
            (if (cfg.autoNetworkScanEnabled) 1 else 0) +
            (if (cfg.idleStandbyMinutes > 0) 1 else 0)
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = "Telemetry, LAN Scan & Standby",
            accentColor = MaterialTheme.colorScheme.primary,
            trailing = {
                ProtocolPill(
                    label = if (activeCount == 0) "ALL OFF" else "$activeCount ON",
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
        RelayCardSurface(
            modifier = Modifier.testTag("config_optional_engines_card")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1. Encrypted Local Audit Vault Logging
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.HistoryEdu,
                        contentDescription = stringResource(R.string.cd_audit_logging_toggle),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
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

                HorizontalDivider(color = dividerColor)

                // 2. Background LAN Auto-Discovery Scanner
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.Radar,
                        contentDescription = stringResource(R.string.cd_network_scanner),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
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

                HorizontalDivider(color = dividerColor)

                // 3. Idle Gateway Auto-Standby (Opt-in)
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        TonalIconBadge(
                            icon = Icons.Rounded.Timer,
                            contentDescription = stringResource(R.string.cd_idle_standby),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            iconTint = MaterialTheme.colorScheme.primary
                        )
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
internal fun ConfigZeroNetSection(
    cfg: GatewayConfig,
    onToggleZeroConfig: (Boolean) -> Unit,
    onToggleWpadMdns: (Boolean) -> Unit,
    onToggleLocalProxyHealthMonitor: (Boolean) -> Unit,
    onToggleLoopbackIsolation: (Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val activeCount = cfg.activeZeroNetFeatureCount
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_zero_net_config),
            accentColor = MaterialTheme.colorScheme.secondary,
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
        RelayCardSurface(
            modifier = Modifier.testTag("config_zero_net_section_card")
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
                    TonalIconBadge(
                        icon = Icons.Rounded.AutoAwesome,
                        contentDescription = stringResource(R.string.cd_zero_net_auto_detect),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer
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

                HorizontalDivider(color = dividerColor)

                // 2. WPAD & mDNS LAN Auto-Discovery
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.Lan,
                        contentDescription = stringResource(R.string.cd_zero_net_wpad_mdns),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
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

                HorizontalDivider(color = dividerColor)

                // 3. Local Proxy Health Monitor
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.MonitorHeart,
                        contentDescription = stringResource(R.string.cd_zero_net_local_proxy_monitor),
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        iconTint = MaterialTheme.colorScheme.onTertiaryContainer
                    )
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
                            style = MaterialTheme.typography.bodySmall.tabularNumbers(),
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

                HorizontalDivider(color = dividerColor)

                // 4. Loopback & Self-Proxy Isolation
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TonalIconBadge(
                        icon = Icons.Rounded.Security,
                        contentDescription = stringResource(R.string.cd_zero_net_loopback_isolation),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        iconTint = MaterialTheme.colorScheme.primary
                    )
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
internal fun ConfigSpeedQosSection(
    cfg: GatewayConfig,
    onToggleQos: (Boolean) -> Unit,
    onSelectThroughputProfile: (ThroughputProfile) -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_speed_qos),
            accentColor = MaterialTheme.colorScheme.tertiary
        )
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
