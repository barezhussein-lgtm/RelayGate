package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DataSaverOn
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.ClientVpnDataSettings
import com.example.model.InstalledAppEntry
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClientLiveDataTelemetryCard(
    clientState: ClientTunnelState,
    dataSettings: ClientVpnDataSettings,
    onFlushDnsCache: () -> Unit,
    onResetStats: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activePorts = clientState.activePorts
    val totalBytes = clientState.totalSessionBytes
    val showCapBar = dataSettings.hasSessionDataLimit || clientState.dataLimitReached
    val capProgress = dataSettings.dataLimitProgress(totalBytes)
    val hitPercent = if (clientState.dnsQueriesForwarded > 0L) {
        ((clientState.dnsCacheHits * 100L) / clientState.dnsQueriesForwarded).coerceIn(0L, 100L)
    } else {
        0L
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("client_live_telemetry_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Live Rate Badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPulseDot(
                        isActive = clientState.isConnected,
                        activeColor = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = stringResource(R.string.section_client_live_telemetry),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    clientState.hostLatencyMs?.let { rtt ->
                        ProtocolPill(
                            label = "${rtt}ms RTT",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    ProtocolPill(
                        label = "MTU ${if (clientState.isConnected) clientState.activeMtu else dataSettings.normalizedMtu}",
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Live Down / Up Rates Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LiveRateChip(
                    label = "LIVE DOWN",
                    rate = formatRate(clientState.currentDownBps),
                    sub = "Peak ${formatRate(clientState.peakDownBps)} • ${formatBytes(clientState.tunnelBytesDown)}",
                    accent = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                LiveRateChip(
                    label = "LIVE UP",
                    rate = formatRate(clientState.currentUpBps),
                    sub = "Peak ${formatRate(clientState.peakUpBps)} • ${formatBytes(clientState.tunnelBytesUp)}",
                    accent = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
            }

            // Real-Time Throughput Sparkline
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    ThroughputSparkline(samples = clientState.throughputHistory)
                }
            }

            // Session Data Cap Progress Bar
            AnimatedVisibility(visible = showCapBar) {
                val capColor = when {
                    clientState.dataLimitReached || capProgress >= 0.95f -> MaterialTheme.colorScheme.error
                    capProgress >= 0.75f -> RelayTheme.semanticColors.warning
                    else -> MaterialTheme.colorScheme.primary
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (clientState.dataLimitReached) {
                                "SESSION DATA CAP REACHED"
                            } else {
                                "SESSION DATA CAP (${formatDataCapLabel(dataSettings.sessionDataLimitMb)})"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = capColor
                        )
                        Text(
                            text = "${formatBytes(totalBytes)} / ${formatDataCapLabel(dataSettings.sessionDataLimitMb)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    LinearProgressIndicator(
                        progress = { capProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = capColor,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round
                    )
                }
            }

            // Detailed Data Plane Counters
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactStatCell(
                    label = "STREAMS",
                    value = "${clientState.activeTcpSessions} live",
                    sub = "${clientState.tcpStreamsForwarded} total",
                    modifier = Modifier.weight(1f)
                )
                CompactStatCell(
                    label = "DNS CACHE",
                    value = if (activePorts.useDns) "$hitPercent% hit" else "OFF",
                    sub = if (activePorts.useDns) "${clientState.dnsQueriesForwarded} req • ${clientState.dnsCacheEntries} cached" else "native DNS",
                    modifier = Modifier.weight(1f)
                )
                CompactStatCell(
                    label = "LEAK GUARD",
                    value = "${clientState.ipv6PacketsBlocked} v6",
                    sub = "${clientState.quicPacketsRejected} QUIC->TCP",
                    modifier = Modifier.weight(1f)
                )
            }

            // Maintenance Actions (Flush DNS Cache & Reset Counters)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onFlushDnsCache,
                    enabled = clientState.isConnected && activePorts.useDns,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("client_flush_dns_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CleaningServices,
                        contentDescription = stringResource(R.string.cd_client_flush_dns),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_flush_client_dns),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onResetStats,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("client_reset_stats_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = stringResource(R.string.cd_client_reset_stats),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_reset_client_stats),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClientVpnDataHandlingCard(
    settings: ClientVpnDataSettings,
    isTunnelConnected: Boolean,
    isAlwaysOn: Boolean = false,
    isLockdownEnabled: Boolean = false,
    onSelectMtu: (Int) -> Unit,
    onSelectDataLimitMb: (Int) -> Unit,
    onToggleBlockIpv6: (Boolean) -> Unit,
    onToggleBypassLan: (Boolean) -> Unit,
    onToggleAutoReconnect: (Boolean) -> Unit,
    onToggleQuicFailover: (Boolean) -> Unit,
    onToggleMeteredDataSaver: (Boolean) -> Unit,
    onOpenAndroidVpnSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("client_data_handling_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.section_client_data_handling),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isTunnelConnected) {
                            "Changes apply automatically by refreshing the live tunnel."
                        } else {
                            "Packet sizing, leak guards, data cap, and reconnect resilience."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = isLockdownEnabled || isAlwaysOn) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isLockdownEnabled) {
                        RelayTheme.semanticColors.warningContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(
                            if (isLockdownEnabled) {
                                "client_lockdown_data_notice"
                            } else {
                                "client_always_on_data_notice"
                            }
                        )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VpnLock,
                            contentDescription = null,
                            tint = if (isLockdownEnabled) {
                                RelayTheme.semanticColors.onWarningContainer
                            } else {
                                MaterialTheme.colorScheme.secondary
                            },
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(
                                if (isLockdownEnabled) {
                                    R.string.lockdown_data_handling_notice
                                } else {
                                    R.string.always_on_active_notice
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isLockdownEnabled) {
                                RelayTheme.semanticColors.onWarningContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            }
                        )
                    }
                }
            }

            // 1. Tunnel MTU Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TUNNEL MTU",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    ProtocolPill(
                        label = "MSS ${settings.effectiveTcpMss()} B",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ClientVpnDataSettings.MTU_PRESETS.forEach { presetMtu ->
                        CompactChoiceChip(
                            label = "$presetMtu",
                            selected = settings.normalizedMtu == presetMtu,
                            onClick = { onSelectMtu(presetMtu) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("client_mtu_$presetMtu")
                        )
                    }
                }
                Text(
                    text = when (settings.normalizedMtu) {
                        1280 -> "1280 B — Safest for cellular / double-VPN / strict PPPoE uplinks (zero fragmentation)."
                        1380 -> "1380 B — Ideal for WireGuard/OpenVPN Host uplinks with low overhead."
                        1420 -> "1420 B (Recommended) — Best balance of speed and zero PMTUD stalls over Host VPN."
                        else -> "1500 B — Standard Ethernet/Wi-Fi MTU for maximum throughput on clean uplinks."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 2. Session Data Cap Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "SESSION DATA CAP (AUTO-DISCONNECT)",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ClientVpnDataSettings.DATA_LIMIT_PRESETS_MB.forEach { limitMb ->
                        CompactChoiceChip(
                            label = formatDataCapLabel(limitMb),
                            selected = settings.sessionDataLimitMb == limitMb,
                            onClick = { onSelectDataLimitMb(limitMb) },
                            modifier = Modifier.testTag("client_data_cap_$limitMb")
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 3. VPN Data & Leak Protection Switches
            ClientDataToggleRow(
                icon = Icons.Rounded.Shield,
                title = "Strict IPv6 Leak Protection",
                subtitle = "Captures and drops IPv6 inside TUN so dual-stack Wi-Fi never bypasses the IPv4 proxy.",
                checked = if (isLockdownEnabled) true else settings.blockIpv6Leaks,
                enabled = !isLockdownEnabled,
                onCheckedChange = onToggleBlockIpv6,
                testTag = "switch_client_ipv6_guard"
            )
            ClientDataToggleRow(
                icon = Icons.Rounded.Lan,
                title = "Bypass Local LAN",
                subtitle = "Keep local printers, routers & Chromecast reachable directly. Host IP is always excluded.",
                checked = if (isLockdownEnabled) false else settings.bypassLan,
                enabled = !isLockdownEnabled,
                onCheckedChange = onToggleBypassLan,
                testTag = "switch_client_bypass_lan"
            )
            ClientDataToggleRow(
                icon = Icons.Rounded.AutoMode,
                title = "Auto-Reconnect Watchdog",
                subtitle = "Monitors Host RTT every 6s and automatically rebuilds the tunnel after Wi-Fi blips.",
                checked = if (isAlwaysOn || isLockdownEnabled) true else settings.autoReconnect,
                enabled = !(isAlwaysOn || isLockdownEnabled),
                onCheckedChange = onToggleAutoReconnect,
                testTag = "switch_client_auto_reconnect"
            )
            ClientDataToggleRow(
                icon = Icons.Rounded.Bolt,
                title = "Fast QUIC-to-TCP Failover",
                subtitle = "Replies instantly to UDP :443 with ICMP Unreachable so Chrome & YouTube load without stalls.",
                checked = settings.quicFastFailover,
                onCheckedChange = onToggleQuicFailover,
                testTag = "switch_client_quic_failover"
            )
            ClientDataToggleRow(
                icon = Icons.Rounded.DataSaverOn,
                title = "Metered Data-Saver Hint",
                subtitle = "Marks VPN as metered (Android 10+) to pause heavy Play Store & cloud backups over Host data.",
                checked = settings.meteredDataSaver,
                onCheckedChange = onToggleMeteredDataSaver,
                testTag = "switch_client_metered_saver"
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 4. Android System Always-On VPN & Kill-Switch Shortcut
            OutlinedButton(
                onClick = onOpenAndroidVpnSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("client_always_on_vpn_button"),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.VpnLock,
                    contentDescription = stringResource(R.string.cd_client_always_on_vpn),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.action_android_always_on_vpn),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun ClientSplitTunnelingCard(
    mode: ClientSplitTunnelMode,
    selectedPackages: Set<String>,
    installedApps: List<InstalledAppEntry>,
    isLockdownEnabled: Boolean = false,
    onSelectMode: (ClientSplitTunnelMode) -> Unit,
    onToggleAppPackage: (String) -> Unit,
    onClearAllPackages: () -> Unit,
    onLoadInstalledApps: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAppPicker by rememberSaveable { mutableStateOf(false) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("client_split_tunnel_card"),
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_client_split_tunnel),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                ProtocolPill(
                    label = when {
                        isLockdownEnabled -> "LOCKDOWN • ALL"
                        mode == ClientSplitTunnelMode.OFF -> "ALL APPS"
                        mode == ClientSplitTunnelMode.EXCLUDE -> "${selectedPackages.size} EXCLUDED"
                        else -> "${selectedPackages.size} ONLY"
                    },
                    containerColor = when {
                        isLockdownEnabled -> RelayTheme.semanticColors.warningContainer
                        mode == ClientSplitTunnelMode.OFF -> MaterialTheme.colorScheme.surfaceContainerHigh
                        else -> MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = when {
                        isLockdownEnabled -> RelayTheme.semanticColors.onWarningContainer
                        mode == ClientSplitTunnelMode.OFF -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onSecondaryContainer
                    }
                )
            }

            AnimatedVisibility(visible = isLockdownEnabled) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = RelayTheme.semanticColors.warningContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("client_lockdown_split_notice")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VpnLock,
                            contentDescription = null,
                            tint = RelayTheme.semanticColors.onWarningContainer,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.lockdown_split_tunnel_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = RelayTheme.semanticColors.onWarningContainer
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ClientSplitTunnelMode.entries.forEach { item ->
                    CompactChoiceChip(
                        label = item.label,
                        selected = mode == item,
                        onClick = {
                            onSelectMode(item)
                            if (item != ClientSplitTunnelMode.OFF && installedApps.isEmpty()) {
                                onLoadInstalledApps()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("client_split_mode_${item.id}")
                    )
                }
            }

            Text(
                text = mode.summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            AnimatedVisibility(visible = mode != ClientSplitTunnelMode.OFF) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mode == ClientSplitTunnelMode.INCLUDE_ONLY && selectedPackages.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = RelayTheme.semanticColors.warningContainer
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Security,
                                    contentDescription = null,
                                    tint = RelayTheme.semanticColors.onWarningContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Pick at least 1 app below, otherwise RelayGate routes all apps by default.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = RelayTheme.semanticColors.onWarningContainer
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                onLoadInstalledApps()
                                showAppPicker = true
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("client_split_choose_apps_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Apps,
                                contentDescription = stringResource(R.string.cd_client_split_tunnel_picker),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "${stringResource(R.string.action_manage_split_apps)} (${selectedPackages.size})",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (selectedPackages.isNotEmpty()) {
                            OutlinedButton(
                                onClick = onClearAllPackages,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("client_split_clear_button")
                            ) {
                                Text("Clear")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAppPicker) {
        SplitTunnelAppPickerDialog(
            mode = mode,
            installedApps = installedApps,
            selectedPackages = selectedPackages,
            onToggleApp = onToggleAppPackage,
            onClearAll = onClearAllPackages,
            onDismiss = { showAppPicker = false }
        )
    }
}

@Composable
private fun SplitTunnelAppPickerDialog(
    mode: ClientSplitTunnelMode,
    installedApps: List<InstalledAppEntry>,
    selectedPackages: Set<String>,
    onToggleApp: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }

    val filtered = remember(installedApps, query, showSystemApps, selectedPackages) {
        val q = query.trim().lowercase()
        installedApps
            .filter { app ->
                (showSystemApps || !app.isSystemApp || app.packageName in selectedPackages) &&
                    (q.isEmpty() || app.appName.lowercase().contains(q) || app.packageName.lowercase().contains(q))
            }
            .sortedWith(
                compareByDescending<InstalledAppEntry> { it.packageName in selectedPackages }
                    .thenBy { it.appName.lowercase() }
            )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (mode == ClientSplitTunnelMode.EXCLUDE) {
                        "Exclude Apps from VPN"
                    } else {
                        "Tunnel Only Selected Apps"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${selectedPackages.size} selected • RelayGate is always excluded automatically",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("split_app_search_input"),
                    singleLine = true,
                    placeholder = { Text("Search apps or package…") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear search",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Show system apps",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Switch(
                        checked = showSystemApps,
                        onCheckedChange = { showSystemApps = it },
                        modifier = Modifier.testTag("split_show_system_switch")
                    )
                }

                if (filtered.isEmpty()) {
                    Text(
                        text = if (installedApps.isEmpty()) {
                            "Loading installed apps…"
                        } else {
                            "No matching apps found."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(
                            items = filtered,
                            key = { it.packageName },
                            contentType = { "split_app" }
                        ) { app ->
                            val checked = app.packageName in selectedPackages
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onToggleApp(app.packageName) }
                                    .padding(horizontal = 4.dp, vertical = 4.dp)
                                    .testTag("split_app_row_${app.packageName}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { onToggleApp(app.packageName) }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = app.appName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = app.packageName,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (selectedPackages.isNotEmpty()) {
                TextButton(onClick = onClearAll) {
                    Text("Clear All")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        }
    )
}

@Composable
private fun LiveRateChip(
    label: String,
    rate: String,
    sub: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = rate,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CompactStatCell(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ClientDataToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                }
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onSecondary,
                checkedTrackColor = MaterialTheme.colorScheme.secondary
            )
        )
    }
}

private fun formatDataCapLabel(mb: Int): String = when {
    mb <= 0 -> "Off"
    mb >= 1024 && mb % 1024 == 0 -> "${mb / 1024} GB"
    else -> "$mb MB"
}
