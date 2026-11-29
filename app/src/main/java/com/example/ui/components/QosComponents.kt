package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ClientPriority
import com.example.model.ClientQosLane
import com.example.model.QosTelemetrySnapshot
import com.example.model.ThroughputProfile
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

/**
 * Interactive live Multi-Device QoS & Max Speed status strip shown on Gateway & Clients screens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QosStatusStrip(
    qosEnabled: Boolean,
    throughputProfile: ThroughputProfile,
    snapshot: QosTelemetrySnapshot,
    onToggleQos: (Boolean) -> Unit,
    switchTag: String,
    modifier: Modifier = Modifier
) {
    val multiDeviceActive = qosEnabled && snapshot.activeTransferClients >= 2
    val accent by animateColorAsState(
        targetValue = when {
            !qosEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
            multiDeviceActive -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.secondary
        },
        label = "qosStripAccent"
    )
    val container by animateColorAsState(
        targetValue = when {
            !qosEnabled -> MaterialTheme.colorScheme.surfaceContainer
            multiDeviceActive -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        },
        label = "qosStripContainer"
    )

    val statusPillLabel = when {
        !qosEnabled -> "RAW PASSTHROUGH"
        multiDeviceActive -> "FLOOR ACTIVE • ${snapshot.activeTransferClients}"
        else -> "MAX BURST"
    }
    val subtitleText = when {
        !qosEnabled -> "Unscheduled raw relay • ${throughputProfile.label}"
        multiDeviceActive -> "Protecting ${snapshot.activeTransferClients} active devices • Fast-Lane + Reserved Floor"
        else -> "${throughputProfile.label} • 100% burst on demand, reserved floor ready"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("${switchTag}_strip"),
        shape = MaterialTheme.shapes.medium,
        color = container,
        border = BorderStroke(
            width = 1.dp,
            color = if (qosEnabled) accent.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = accent.copy(alpha = 0.16f),
                modifier = Modifier.size(36.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (qosEnabled) Icons.Rounded.Bolt else Icons.Rounded.Speed,
                        contentDescription = stringResource(R.string.cd_qos_engine),
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Fair Speed QoS",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                    ProtocolPill(
                        label = statusPillLabel,
                        containerColor = accent.copy(alpha = 0.18f),
                        contentColor = accent
                    )
                }
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Switch(
                checked = qosEnabled,
                onCheckedChange = onToggleQos,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag(switchTag),
                colors = SwitchDefaults.colors(
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                )
            )
        }
    }
}

/**
 * Live QoS scheduling lane badge displayed on each active ConnectedClientCard.
 */
@Composable
fun ClientQosLanePill(
    lane: ClientQosLane,
    qosEnabled: Boolean
) {
    if (lane == ClientQosLane.IDLE) return
    val effectiveLane = if (!qosEnabled) ClientQosLane.FULL_SPEED else lane
    val (bg, fg) = when (effectiveLane) {
        ClientQosLane.FULL_SPEED ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ClientQosLane.FAST_LANE ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        ClientQosLane.RESERVED_FLOOR ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        ClientQosLane.PACED ->
            RelayTheme.semanticColors.warningContainer to RelayTheme.semanticColors.onWarningContainer
        ClientQosLane.IDLE ->
            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    ProtocolPill(
        label = effectiveLane.badge,
        containerColor = bg,
        contentColor = fg
    )
}

/**
 * Accessible 3-way per-device QoS priority selector (`High`, `Normal`, `Low`) rendered inline on
 * connected device cards so users can boost gaming/video devices or demote background downloaders.
 */
@Composable
fun ClientPrioritySelectorRow(
    clientIp: String,
    selectedPriority: ClientPriority,
    qosEnabled: Boolean,
    onSelectPriority: (ClientPriority) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "PRIORITY",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        ClientPriority.entries.forEach { tier ->
            val selected = selectedPriority == tier
            val chipBg by animateColorAsState(
                targetValue = when {
                    selected && tier == ClientPriority.HIGH -> MaterialTheme.colorScheme.primaryContainer
                    selected && tier == ClientPriority.NORMAL -> MaterialTheme.colorScheme.secondaryContainer
                    selected && tier == ClientPriority.LOW -> RelayTheme.semanticColors.warningContainer
                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                },
                label = "priorityBg_${tier.id}"
            )
            val chipFg by animateColorAsState(
                targetValue = when {
                    selected && tier == ClientPriority.HIGH -> MaterialTheme.colorScheme.onPrimaryContainer
                    selected && tier == ClientPriority.NORMAL -> MaterialTheme.colorScheme.onSecondaryContainer
                    selected && tier == ClientPriority.LOW -> RelayTheme.semanticColors.onWarningContainer
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                label = "priorityFg_${tier.id}"
            )
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = qosEnabled) { onSelectPriority(tier) }
                    .testTag("priority_${tier.id}_$clientIp"),
                shape = RoundedCornerShape(8.dp),
                color = if (qosEnabled) chipBg else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f),
                border = BorderStroke(
                    width = if (selected) 1.dp else 0.5.dp,
                    color = if (selected && qosEnabled) chipFg.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tier.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        ),
                        color = if (qosEnabled) chipFg else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Dedicated Speed & Multi-Device QoS card in ConfigScreen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeedQosConfigCard(
    qosEnabled: Boolean,
    throughputProfile: ThroughputProfile,
    backpressureBudgetMb: Int,
    onToggleQos: (Boolean) -> Unit,
    onSelectProfile: (ThroughputProfile) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("config_speed_qos_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 1. Master Fair QoS Toggle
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
                            imageVector = Icons.Rounded.FlashOn,
                            contentDescription = stringResource(R.string.cd_qos_engine),
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Multi-Device Fair QoS",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        if (qosEnabled) {
                            ProtocolPill(
                                label = "BURST + FLOOR",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Text(
                        text = "Lets any single device hit 100% max internet speed on demand while guaranteeing reserved bandwidth, slots, and zero-delay Fast-Lane for other devices.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = qosEnabled,
                    onCheckedChange = onToggleQos,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("config_qos_switch"),
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // 2. Throughput & Socket Buffer Profile Selector
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Throughput & Buffer Profile",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThroughputProfile.entries.forEach { profile ->
                        CompactChoiceChip(
                            label = profile.label,
                            selected = throughputProfile == profile,
                            onClick = { onSelectProfile(profile) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("throughput_profile_${profile.id}")
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = throughputProfile.summary,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Isolated Control/DNS Pool (96 workers) • Elastic Relay Pool (512 workers) • Active ceiling: ${backpressureBudgetMb} MB",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
