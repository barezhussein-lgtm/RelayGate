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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Https
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.example.R
import com.example.model.ClientPortSelection
import com.example.model.ClientTunnelState
import com.example.model.DiscoveredRelayHost
import com.example.network.DataPlaneEfficiencyState
import com.example.network.PowerModeCoordinator
import com.example.network.PowerPosture
import com.example.network.PowerPostureState
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.MetricTile
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.RelayInsetWell
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.TonalIconBadge
import com.example.ui.components.formatRate
import com.example.ui.components.formatUptime
import com.example.ui.theme.RelayTheme
import com.example.ui.theme.tabularMono

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClientTunnelHeroCard(
    clientState: ClientTunnelState,
    clientPortSelection: ClientPortSelection,
    targetHost: DiscoveredRelayHost?,
    isConnected: Boolean,
    isConnecting: Boolean,
    powerPosture: PowerPostureState = PowerPostureState(),
    dataPlaneEfficiency: DataPlaneEfficiencyState = DataPlaneEfficiencyState(),
    onToggleConnect: () -> Unit,
    onStopBackgroundWatch: () -> Unit = {}
) {
    val semantic = RelayTheme.semanticColors
    val effectivePorts = if (isConnected) clientState.activePorts else clientPortSelection
    val powerScale by animateFloatAsState(
        targetValue = if (isConnected) 1.03f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "clientPowerScale"
    )
    val hasBlockingIssue = !isConnected && targetHost?.hasBlockingIssueFor(clientPortSelection) == true
    val ringColor by animateColorAsState(
        targetValue = when {
            isConnected -> MaterialTheme.colorScheme.secondary
            hasBlockingIssue -> MaterialTheme.colorScheme.error
            isConnecting -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.outline
        },
        label = "clientRingColor"
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isConnected) 1.5.dp else 0.75.dp,
            color = if (isConnected) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            }
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            if (isConnected || isConnecting) {
                val glow = if (isConnected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                val glowAlpha = if (semantic.isAmoled) 0.16f else 0.12f
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithCache {
                            val radialBrush = Brush.radialGradient(
                                colors = listOf(
                                    glow.copy(alpha = glowAlpha),
                                    Color.Transparent
                                ),
                                center = Offset(64.dp.toPx(), size.height * 0.50f),
                                radius = size.minDimension * 0.85f
                            )
                            onDrawBehind {
                                drawCircle(brush = radialBrush)
                            }
                        }
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Uncluttered Status + Mode Badges Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPulseDot(
                            isActive = isConnected,
                            activeColor = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = if (isConnected) {
                                "CLIENT TUNNEL • ${formatUptime(clientState.uptimeSeconds)}"
                            } else {
                                clientState.status.label
                            },
                            style = MaterialTheme.typography.labelLarge.tabularMono(FontWeight.SemiBold),
                            color = if (isConnected) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (clientState.isAlwaysOn) {
                            ProtocolPill(
                                label = stringResource(R.string.badge_always_on),
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        if (clientState.isLockdownEnabled) {
                            ProtocolPill(
                                label = stringResource(R.string.badge_lockdown),
                                containerColor = semantic.warningContainer,
                                contentColor = semantic.onWarningContainer
                            )
                        }
                        if (!isConnected && clientState.autoConnectWatchActive) {
                            ProtocolPill(
                                label = "AUTO-WATCH",
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                        ProtocolPill(
                            label = effectivePorts.countBadge,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        val postureContainer = when (powerPosture.posture) {
                            PowerPosture.ACTIVE_BOOST -> MaterialTheme.colorScheme.surfaceContainerHigh
                            PowerPosture.TUNNEL_ECO_IDLE -> MaterialTheme.colorScheme.tertiaryContainer
                            PowerPosture.DEEP_EVENT_WAIT -> MaterialTheme.colorScheme.primaryContainer
                        }
                        val postureContent = when (powerPosture.posture) {
                            PowerPosture.ACTIVE_BOOST -> MaterialTheme.colorScheme.onSurfaceVariant
                            PowerPosture.TUNNEL_ECO_IDLE -> MaterialTheme.colorScheme.onTertiaryContainer
                            PowerPosture.DEEP_EVENT_WAIT -> MaterialTheme.colorScheme.onPrimaryContainer
                        }
                        val postureLabel = when (powerPosture.posture) {
                            PowerPosture.ACTIVE_BOOST -> stringResource(R.string.power_posture_boost)
                            PowerPosture.TUNNEL_ECO_IDLE -> stringResource(R.string.power_posture_eco)
                            PowerPosture.DEEP_EVENT_WAIT -> stringResource(R.string.power_posture_deep)
                        }
                        ProtocolPill(
                            label = postureLabel,
                            containerColor = postureContainer,
                            contentColor = postureContent,
                            modifier = Modifier.testTag("client_power_posture_pill")
                        )
                        if (isConnected || dataPlaneEfficiency.nioActiveSessions > 0) {
                            ProtocolPill(
                                label = "NIO ${dataPlaneEfficiency.nioActiveSessions}",
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.testTag("client_nio_efficiency_pill")
                            )
                        }
                    }
                }

                // Power Ring + Selected Host IP Cockpit
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
                    val coordinatorPower by PowerModeCoordinator.state.collectAsStateWithLifecycle()
                    val animateHalo = isConnected &&
                        lifecycleState.isAtLeast(Lifecycle.State.STARTED) &&
                        coordinatorPower.screenInteractive
                    Box(
                        modifier = Modifier.size(96.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isConnected) {
                            ClientPowerRingHalo(ringColor = ringColor, animate = animateHalo)
                        }
                        Surface(
                            modifier = Modifier
                                .size(82.dp)
                                .graphicsLayer {
                                    scaleX = powerScale
                                    scaleY = powerScale
                                }
                                .clip(CircleShape)
                                .clickable(onClick = onToggleConnect)
                                .testTag("client_vpn_power_button"),
                            shape = CircleShape,
                            color = if (isConnected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(2.5.dp, ringColor)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.PowerSettingsNew,
                                    contentDescription = stringResource(R.string.cd_client_vpn_toggle),
                                    tint = if (isConnected) {
                                        MaterialTheme.colorScheme.secondary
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
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = when {
                                isConnected -> "Connected (${effectivePorts.activePortNames.joinToString(" + ")})"
                                clientState.isWaitingForHost && clientState.isLockdownEnabled -> "Lockdown Active • Waiting for Host…"
                                clientState.isWaitingForHost -> "Always-On Waiting for Host…"
                                clientState.isReconnecting -> "Reconnecting (Attempt ${clientState.reconnectAttempts})…"
                                isConnecting -> "Establishing Tunnel…"
                                clientState.autoConnectWatchActive -> "Auto-Scanning for Hosts…"
                                hasBlockingIssue -> "Adjust Host or Port Selection"
                                targetHost != null -> "Tap to Connect (${effectivePorts.activePortNames.joinToString(" + ")})"
                                else -> "Scan to Find Host Phone"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = if (hasBlockingIssue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = targetHost?.let { "${it.hostIp}:${effectivePorts.primaryPortFor(it)}" } ?: "No Host Selected",
                            style = MaterialTheme.typography.headlineSmall.tabularMono(FontWeight.Bold),
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = clientState.statusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!isConnected && clientState.autoConnectWatchActive) {
                            TextButton(
                                onClick = onStopBackgroundWatch,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("client_stop_background_watch_button")
                            ) {
                                Text(
                                    text = "Stop Background Scan",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }

                // Recessed 3-Tile Telemetry HUD
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MetricTile(
                        label = "DOWN",
                        value = formatRate(clientState.currentDownBps),
                        accentColor = MaterialTheme.colorScheme.secondary,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f),
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "UP",
                        value = formatRate(clientState.currentUpBps),
                        accentColor = MaterialTheme.colorScheme.primary,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f),
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "CHANNELS",
                        value = effectivePorts.shortLabel,
                        accentColor = MaterialTheme.colorScheme.tertiary,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ClientPowerRingHalo(ringColor: Color, animate: Boolean = true) {
    Box(
        modifier = Modifier
            .size(88.dp)
            .border(1.5.dp, ringColor.copy(alpha = 0.22f), CircleShape)
    )
    if (!animate) return
    val haloTransition = rememberInfiniteTransition(label = "clientHalo")
    val haloScale by haloTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "clientHaloScale"
    )
    val haloAlpha by haloTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "clientHaloAlpha"
    )
    Box(
        modifier = Modifier
            .size(80.dp)
            .graphicsLayer {
                scaleX = haloScale
                scaleY = haloScale
                alpha = haloAlpha
            }
            .background(ringColor, CircleShape)
    )
}

@Composable
internal fun ClientPortSelectorCard(
    selection: ClientPortSelection,
    httpPort: Int,
    socksPort: Int,
    dnsPort: Int,
    isConnected: Boolean,
    onUpdatePorts: (useHttp: Boolean, useSocks: Boolean, useDns: Boolean) -> Unit
) {
    RelayCardSurface(
        modifier = Modifier.testTag("client_port_selector_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.section_client_routing_ports),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                ProtocolPill(
                    label = selection.countBadge,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactChoiceChip(
                    label = stringResource(R.string.client_ports_one),
                    selected = selection.activeCount == 1,
                    onClick = {
                        val next = selection.withTargetCount(1)
                        onUpdatePorts(next.useHttp, next.useSocks, next.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_count_1")
                )
                CompactChoiceChip(
                    label = stringResource(R.string.client_ports_two),
                    selected = selection.activeCount == 2,
                    onClick = {
                        val next = selection.withTargetCount(2)
                        onUpdatePorts(next.useHttp, next.useSocks, next.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_count_2")
                )
                CompactChoiceChip(
                    label = stringResource(R.string.client_ports_all_three),
                    selected = selection.activeCount == 3,
                    onClick = {
                        val next = selection.withTargetCount(3)
                        onUpdatePorts(next.useHttp, next.useSocks, next.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_count_3")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ClientPortChannelToggle(
                    title = "HTTP",
                    portText = ":$httpPort",
                    icon = Icons.Rounded.Https,
                    selected = selection.useHttp,
                    onClick = {
                        onUpdatePorts(!selection.useHttp, selection.useSocks, selection.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_toggle_http")
                )
                ClientPortChannelToggle(
                    title = "SOCKS5",
                    portText = ":$socksPort",
                    icon = Icons.Rounded.Hub,
                    selected = selection.useSocks,
                    onClick = {
                        onUpdatePorts(selection.useHttp, !selection.useSocks, selection.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_toggle_socks")
                )
                ClientPortChannelToggle(
                    title = "DoH DNS",
                    portText = ":$dnsPort",
                    icon = Icons.Rounded.Dns,
                    selected = selection.useDns,
                    onClick = {
                        onUpdatePorts(selection.useHttp, selection.useSocks, !selection.useDns)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("client_port_toggle_dns")
                )
            }

            RelayInsetWell(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = selection.routingExplanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isConnected) {
                        Text(
                            text = "Tunnel is live — changing ports reconnects automatically.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClientPortChannelToggle(
    title: String,
    portText: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = if (selected) 1.25.dp else 0.75.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.secondary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.Check else icon,
                    contentDescription = stringResource(R.string.cd_client_port_toggle),
                    tint = if (selected) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (selected) portText else "OFF",
                style = MaterialTheme.typography.labelSmall.tabularMono(FontWeight.SemiBold),
                color = if (selected) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                },
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun ClientAlertBanner(
    text: String,
    isBlocking: Boolean = false,
    testTag: String? = null
) {
    val semantic = RelayTheme.semanticColors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (testTag != null) it.testTag(testTag) else it },
        shape = MaterialTheme.shapes.medium,
        color = if (isBlocking) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
        } else {
            semantic.warningContainer.copy(alpha = if (semantic.isDark) 0.52f else 0.75f)
        },
        border = BorderStroke(
            0.75.dp,
            if (isBlocking) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
            } else {
                semantic.warning.copy(alpha = 0.45f)
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = if (isBlocking) MaterialTheme.colorScheme.error else semantic.warning,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (isBlocking) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoveredHostCard(
    host: DiscoveredRelayHost,
    selectedPorts: ClientPortSelection,
    selected: Boolean,
    connected: Boolean,
    onSelect: () -> Unit
) {
    RelayCardSurface(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onSelect)
            .testTag("discovered_host_${host.hostIp}"),
        containerColor = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.38f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        accentBorderColor = if (selected) MaterialTheme.colorScheme.secondary else null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TonalIconBadge(
                icon = if (host.vpnActive) Icons.Rounded.Lock else Icons.Rounded.Router,
                contentDescription = null,
                containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.14f),
                iconTint = if (host.vpnActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                size = 42.dp
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "${host.hostIp}:${selectedPorts.primaryPortFor(host)}",
                    style = MaterialTheme.typography.titleSmall.tabularMono(FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ProtocolPill(
                        label = host.source.badge,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (host.vpnActive) {
                        ProtocolPill(
                            label = "HOST VPN ON",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    ProtocolPill(
                        label = "${host.latencyMs}ms",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    if (host.authRequired && (selectedPorts.useHttp || selectedPorts.useSocks)) {
                        ProtocolPill(
                            label = "AUTH ON",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    }
                    if (!host.httpRunning && selectedPorts.useHttp) {
                        ProtocolPill(
                            label = "HTTP OFF",
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    }
                    if (!host.socksRunning && selectedPorts.useSocks) {
                        val warn = RelayTheme.semanticColors
                        ProtocolPill(
                            label = "SOCKS5 OFF",
                            containerColor = if (!selectedPorts.useHttp && !selectedPorts.useDns) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                warn.warningContainer
                            },
                            contentColor = if (!selectedPorts.useHttp && !selectedPorts.useDns) {
                                MaterialTheme.colorScheme.error
                            } else {
                                warn.warning
                            }
                        )
                    }
                    if (!host.dnsRunning && selectedPorts.useDns) {
                        val warn = RelayTheme.semanticColors
                        ProtocolPill(
                            label = "DoH OFF",
                            containerColor = if (!selectedPorts.useHttp && !selectedPorts.useSocks) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                warn.warningContainer
                            },
                            contentColor = if (!selectedPorts.useHttp && !selectedPorts.useSocks) {
                                MaterialTheme.colorScheme.error
                            } else {
                                warn.warning
                            }
                        )
                    }
                }
                Text(
                    text = "HTTP :${host.httpPort} • SOCKS5 :${host.socksPort} • DoH :${host.dnsPort} (${host.dohProviderName})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (connected || selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = if (connected) "Connected host" else "Selected host",
                    tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
internal fun ManualHostFallbackCard(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    manualIp: String,
    onManualIpChange: (String) -> Unit,
    manualHttpPort: String,
    onManualHttpPortChange: (String) -> Unit,
    manualSocksPort: String,
    onManualSocksPortChange: (String) -> Unit,
    manualDnsPort: String,
    onManualDnsPortChange: (String) -> Unit,
    clientPortSelection: ClientPortSelection,
    onVerifyManualHost: () -> Unit
) {
    RelayCardSurface {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("client_manual_host_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(
                    icon = Icons.Rounded.SettingsEthernet,
                    contentDescription = null,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    iconTint = MaterialTheme.colorScheme.secondary,
                    size = 38.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Manual Host IP Fallback",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Use only if router blocks UDP auto-discovery",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = "Toggle manual host entry",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    OutlinedTextField(
                        value = manualIp,
                        onValueChange = onManualIpChange,
                        label = { Text("Host LAN / Wi-Fi Direct IP") },
                        placeholder = { Text("192.168.49.1") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.tabularMono(FontWeight.Medium),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("client_manual_ip_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = manualHttpPort,
                            onValueChange = { onManualHttpPortChange(it.filter(Char::isDigit).take(5)) },
                            label = { Text(if (clientPortSelection.useHttp) "HTTP" else "HTTP (off)") },
                            enabled = clientPortSelection.useHttp,
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.bodyMedium.tabularMono(FontWeight.Medium),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = manualSocksPort,
                            onValueChange = { onManualSocksPortChange(it.filter(Char::isDigit).take(5)) },
                            label = { Text(if (clientPortSelection.useSocks) "SOCKS5" else "SOCKS (off)") },
                            enabled = clientPortSelection.useSocks,
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.bodyMedium.tabularMono(FontWeight.Medium),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = manualDnsPort,
                            onValueChange = { onManualDnsPortChange(it.filter(Char::isDigit).take(5)) },
                            label = { Text(if (clientPortSelection.useDns) "DoH" else "DoH (off)") },
                            enabled = clientPortSelection.useDns,
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = MaterialTheme.typography.bodyMedium.tabularMono(FontWeight.Medium),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Button(
                        onClick = onVerifyManualHost,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("client_verify_manual_host_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        )
                    ) {
                        Text("Verify & Select Host")
                    }
                }
            }
        }
    }
}

@Composable
internal fun ManualScanRefreshCircleButton(
    isScanning: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor by animateColorAsState(
        targetValue = if (isScanning) {
            MaterialTheme.colorScheme.secondary
        } else {
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
        },
        label = "manualScanCircleBorder"
    )
    IconButton(
        onClick = onClick,
        enabled = !isScanning,
        modifier = modifier
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            border = BorderStroke(
                width = if (isScanning) 1.5.dp else 1.dp,
                color = borderColor
            ),
            modifier = Modifier.size(36.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.secondary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cd_client_manual_scan_refresh),
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
