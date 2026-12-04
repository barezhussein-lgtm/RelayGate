package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AutoTuningGoal
import com.example.model.AutoTuningStatusState
import com.example.model.GatewayConfig
import com.example.ui.theme.JetBrainsMonoFontFamily

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoTuningConfigSection(
    config: GatewayConfig,
    autoTuningState: AutoTuningStatusState,
    onToggleAutoTuning: (Boolean) -> Unit,
    onSelectGoal: (AutoTuningGoal) -> Unit,
    onTogglePermission: (proxyQos: Boolean?, clientVpn: Boolean?, dohProvider: Boolean?, safetyDiscovery: Boolean?) -> Unit,
    onGrantAllPermissions: () -> Unit,
    onRunOptimizeNow: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_auto_tuning),
            trailing = {
                val pillLabel = when {
                    !config.autoTuningEnabled -> "OFF • MANUAL"
                    autoTuningState.isEvaluating -> "TUNING…"
                    else -> "AUTO • ${config.autoTuningGoal.shortLabel}"
                }
                ProtocolPill(
                    label = pillLabel,
                    containerColor = if (config.autoTuningEnabled) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    contentColor = if (config.autoTuningEnabled) {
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
                .testTag("config_auto_tuning_card"),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(
                width = 1.dp,
                color = if (config.autoTuningEnabled) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
            )
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Master Manual Turn-On Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (config.autoTuningEnabled) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = stringResource(R.string.cd_auto_tuning_toggle),
                                tint = if (config.autoTuningEnabled) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "Best-Effort Auto Tuning",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (config.autoTuningEnabled) {
                                autoTuningState.statusSummary
                            } else {
                                "Off by default. Turn ON manually to grant full in-app permission to optimize speed, DoH latency, and connection stability — auto-restores your saved manual settings when turned OFF."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (config.autoTuningEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Switch(
                        checked = config.autoTuningEnabled,
                        onCheckedChange = onToggleAutoTuning,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("config_toggle_auto_tuning")
                    )
                }

                AnimatedVisibility(
                    visible = config.autoTuningEnabled,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Target Priority Selector
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Optimization Strategy",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AutoTuningGoal.entries.forEach { goal ->
                                    CompactChoiceChip(
                                        label = goal.shortLabel,
                                        selected = config.autoTuningGoal == goal,
                                        onClick = { onSelectGoal(goal) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("autotune_goal_${goal.id}")
                                    )
                                }
                            }
                            Text(
                                text = config.autoTuningGoal.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Granular In-App Tuning Authority Scopes
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "In-App Modification Permissions (${config.activeAutoTunePermissionsCount}/4)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "No Android system popups required — choose what Auto Tuning can adjust by itself.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (config.activeAutoTunePermissionsCount < 4) {
                                    OutlinedButton(
                                        onClick = onGrantAllPermissions,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("autotune_grant_all_button"),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text(stringResource(R.string.action_grant_all_tuning))
                                    }
                                }
                            }

                            AutoTunePermissionRow(
                                icon = Icons.Rounded.Speed,
                                title = "Host Proxy QoS & Buffers",
                                subtitle = "Tunes 128/256 KB TCP windows, backpressure pool (2–10 MB), eviction-aware HTTP sockets (8–40), and Fair QoS.",
                                checked = config.autoTuneProxyQos,
                                onCheckedChange = { onTogglePermission(it, null, null, null) },
                                testTag = "autotune_perm_proxy_qos"
                            )
                            AutoTunePermissionRow(
                                icon = Icons.Rounded.VpnLock,
                                title = "Client VPN MTU & Failover",
                                subtitle = "Adjusts MTU (1280–1420 B) with RTT spike smoothing, QUIC failover, LAN bypass, and auto-reconnect.",
                                checked = config.autoTuneClientVpn,
                                onCheckedChange = { onTogglePermission(null, it, null, null) },
                                testTag = "autotune_perm_client_vpn"
                            )
                            AutoTunePermissionRow(
                                icon = Icons.Rounded.Dns,
                                title = "DoH Provider & Backup Failover",
                                subtitle = "Benchmarks encrypted resolvers while active, switches on ≥15ms lead, and pins the 2nd-fastest DoH as backup.",
                                checked = config.autoTuneDohProvider,
                                onCheckedChange = { onTogglePermission(null, null, it, null) },
                                testTag = "autotune_perm_doh"
                            )
                            AutoTunePermissionRow(
                                icon = Icons.Rounded.Security,
                                title = "Best-Effort Safety & Health Probe",
                                subtitle = "Manages VPN socket pinning, fail-open continuity, and role/idle-aware loopback RTT monitoring.",
                                checked = config.autoTuneSafetyDiscovery,
                                onCheckedChange = { onTogglePermission(null, null, null, it) },
                                testTag = "autotune_perm_safety"
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Snapshot Status, Active Diffs, Optimize Now, and Decision Feed
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Restore,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = if (autoTuningState.hasBaselineSnapshot) {
                                                "Manual snapshot protected — restores when turned OFF"
                                            } else {
                                                "Snapshot standby"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }

                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        val poolText = autoTuningState.httpPoolStatusLabel.ifBlank {
                                            "Pool cap ${config.httpUpstreamPoolMaxTotal} (${config.httpUpstreamPoolIdleTtlSec}s)"
                                        }
                                        ProtocolPill(
                                            label = poolText,
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurface
                                        )
                                        val backupText = autoTuningState.dohBackupSummary.ifBlank {
                                            if (config.dohBackupFailoverEnabled) {
                                                "Backup: ${config.dohBackupProvider.displayName}"
                                            } else {
                                                "Auto failover"
                                            }
                                        }
                                        ProtocolPill(
                                            label = backupText,
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurface
                                        )
                                        val secs = (autoTuningState.recommendedIntervalMs / 1000L).coerceAtLeast(1L)
                                        val cadenceText = if (secs >= 120L) {
                                            "Deep idle ${secs}s"
                                        } else {
                                            "Event + ${secs}s"
                                        }
                                        ProtocolPill(
                                            label = cadenceText,
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    if (autoTuningState.activeDiffSummary.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            autoTuningState.activeDiffSummary.forEach { diff ->
                                                ProtocolPill(
                                                    label = diff,
                                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                                )
                                            }
                                        }
                                    } else {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Text(
                                                text = "Current settings already match best-effort optimal target.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }

                            FilledTonalButton(
                                onClick = onRunOptimizeNow,
                                enabled = !autoTuningState.isEvaluating && config.activeAutoTunePermissionsCount > 0,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("autotune_run_now_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                if (autoTuningState.isEvaluating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Benchmarking & Optimizing…")
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.Speed,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.action_optimize_now))
                                }
                            }

                            if (autoTuningState.decisionLog.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "Recent Auto-Tuning Adjustments",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    autoTuningState.decisionLog.take(4).forEach { entry ->
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = entry.changeSummary,
                                                        style = MaterialTheme.typography.labelSmall.copy(
                                                            fontFamily = JetBrainsMonoFontFamily,
                                                            fontWeight = FontWeight.SemiBold
                                                        ),
                                                        color = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    Text(
                                                        text = "${entry.domain.label} • ${formatTimestamp(entry.timestampMillis)}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                Text(
                                                    text = entry.reason,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutoTunePermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = stringResource(R.string.cd_auto_tuning_permission),
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag(testTag)
        )
    }
}
