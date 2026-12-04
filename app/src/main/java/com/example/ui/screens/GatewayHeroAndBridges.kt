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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.example.R
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.network.DataPlaneEfficiencyState
import com.example.network.PowerModeCoordinator
import com.example.network.PowerPosture
import com.example.network.PowerPostureState
import com.example.ui.GatewayUiState
import com.example.ui.GatewayViewModel
import com.example.ui.components.CopyableEndpointBar
import com.example.ui.components.MetricTile
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.RelayInsetWell
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.ThroughputSparkline
import com.example.ui.components.TonalIconBadge
import com.example.ui.components.formatBytes
import com.example.ui.components.formatRate
import com.example.ui.components.formatUptime
import com.example.ui.theme.RelayTheme
import com.example.ui.theme.tabularMono
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HeroGatewayCard(
    uiState: GatewayUiState,
    isRunning: Boolean,
    isStarting: Boolean,
    liveMetricsFlow: StateFlow<GatewayViewModel.GatewayLiveMetrics>? = null,
    powerPosture: PowerPostureState = PowerPostureState(),
    dataPlaneEfficiency: DataPlaneEfficiencyState = DataPlaneEfficiencyState(),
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
        semantic.isAmoled -> if (isRunning) 0.72f else 0.86f
        else -> 0.50f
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
            width = if (isRunning) 1.5.dp else 0.75.dp,
            color = if (isRunning) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            }
        )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Image(
                painter = painterResource(id = R.drawable.img_gateway_mesh_1795170683703),
                contentDescription = stringResource(R.string.cd_gateway_banner),
                contentScale = ContentScale.Crop,
                alpha = when {
                    semantic.isAmoled -> if (isRunning) 0.24f else 0.12f
                    isRunning -> 0.42f
                    else -> 0.20f
                },
                modifier = Modifier.matchParentSize()
            )
            val surfaceContainerColor = MaterialTheme.colorScheme.surfaceContainer
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithCache {
                        val scrimBrush = Brush.verticalGradient(
                            colors = listOf(
                                surfaceContainerColor.copy(alpha = topScrimAlpha),
                                surfaceContainerColor.copy(alpha = bottomScrimAlpha)
                            )
                        )
                        onDrawBehind {
                            drawRect(brush = scrimBrush)
                        }
                    }
            )
            if (isRunning || isStarting) {
                val glowColor = if (isRunning) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.secondary
                }
                val glowAlpha = if (semantic.isAmoled) 0.16f else 0.12f
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithCache {
                            val radialBrush = Brush.radialGradient(
                                colors = listOf(
                                    glowColor.copy(alpha = glowAlpha),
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
                // Status + Capability Pills Row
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
                        HeroGatewayStatusText(
                            gatewayStatus = uiState.telemetry.status,
                            fallbackUptimeSeconds = uiState.telemetry.uptimeSeconds,
                            liveMetricsFlow = liveMetricsFlow,
                            isRunning = isRunning
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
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
                            modifier = Modifier.testTag("host_power_posture_pill")
                        )
                        if (isRunning || dataPlaneEfficiency.nioActiveSessions > 0) {
                            ProtocolPill(
                                label = "NIO ${dataPlaneEfficiency.nioActiveSessions}",
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("host_nio_efficiency_pill")
                            )
                        }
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

                // Concentric Power Button + LAN IP Cockpit
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
                    val coordinatorPower by PowerModeCoordinator.state.collectAsStateWithLifecycle()
                    val animateHalo = isRunning &&
                        lifecycleState.isAtLeast(Lifecycle.State.STARTED) &&
                        coordinatorPower.screenInteractive
                    Box(
                        modifier = Modifier.size(96.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isRunning) {
                            GatewayPowerRingHalo(ringColor = ringColor, animate = animateHalo)
                        }
                        Surface(
                            modifier = Modifier
                                .size(82.dp)
                                .graphicsLayer {
                                    scaleX = powerScale
                                    scaleY = powerScale
                                }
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
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (isRunning) "Gateway Active — Tap to Stop" else "Tap to Start Proxy Hotspot",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = uiState.displayLanIp,
                            style = MaterialTheme.typography.headlineMedium.tabularMono(FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        HeroGatewayClientsSubtitle(
                            fallbackClientCount = uiState.telemetry.clients.size,
                            fallbackActiveConnections = uiState.telemetry.activeConnections,
                            liveMetricsFlow = liveMetricsFlow
                        )
                    }
                }

                // Recessed 3-Tile Telemetry HUD (isolated leaf collector prevents card-tree 1 Hz recompositions)
                HeroGatewayLiveHudRow(
                    fallbackDownBps = uiState.telemetry.currentDownBps,
                    fallbackUpBps = uiState.telemetry.currentUpBps,
                    fallbackActiveConnections = uiState.telemetry.activeConnections,
                    liveMetricsFlow = liveMetricsFlow
                )
            }
        }
    }
}

@Composable
private fun HeroGatewayStatusText(
    gatewayStatus: GatewayStatus,
    fallbackUptimeSeconds: Long,
    liveMetricsFlow: StateFlow<GatewayViewModel.GatewayLiveMetrics>?,
    isRunning: Boolean
) {
    val liveMetrics = liveMetricsFlow?.collectAsStateWithLifecycle()?.value
    val uptime = liveMetrics?.uptimeSeconds ?: fallbackUptimeSeconds
    Text(
        text = when (gatewayStatus) {
            GatewayStatus.RUNNING -> "ONLINE • ${formatUptime(uptime)}"
            GatewayStatus.STARTING -> stringResource(R.string.status_starting)
            GatewayStatus.ERROR -> stringResource(R.string.status_error)
            GatewayStatus.STOPPED -> stringResource(R.string.status_standby)
        },
        style = MaterialTheme.typography.labelLarge.tabularMono(FontWeight.SemiBold),
        color = if (isRunning) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    )
}

@Composable
private fun HeroGatewayClientsSubtitle(
    fallbackClientCount: Int,
    fallbackActiveConnections: Int,
    liveMetricsFlow: StateFlow<GatewayViewModel.GatewayLiveMetrics>?
) {
    val liveMetrics = liveMetricsFlow?.collectAsStateWithLifecycle()?.value
    val clientsCount = liveMetrics?.clientCount ?: fallbackClientCount
    val activeConns = liveMetrics?.activeConnections ?: fallbackActiveConnections
    Text(
        text = "$clientsCount devices • $activeConns active tunnels",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun HeroGatewayLiveHudRow(
    fallbackDownBps: Long,
    fallbackUpBps: Long,
    fallbackActiveConnections: Int,
    liveMetricsFlow: StateFlow<GatewayViewModel.GatewayLiveMetrics>?
) {
    val liveMetrics = liveMetricsFlow?.collectAsStateWithLifecycle()?.value
    val downBps = liveMetrics?.currentDownBps ?: fallbackDownBps
    val upBps = liveMetrics?.currentUpBps ?: fallbackUpBps
    val activeConns = liveMetrics?.activeConnections ?: fallbackActiveConnections
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MetricTile(
            label = "DOWN",
            value = formatRate(downBps),
            accentColor = MaterialTheme.colorScheme.primary,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f),
            modifier = Modifier.weight(1f)
        )
        MetricTile(
            label = "UP",
            value = formatRate(upBps),
            accentColor = MaterialTheme.colorScheme.secondary,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f),
            modifier = Modifier.weight(1f)
        )
        MetricTile(
            label = "TUNNELS",
            value = "$activeConns live",
            accentColor = MaterialTheme.colorScheme.tertiary,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.78f),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun GatewayPowerRingHalo(ringColor: Color, animate: Boolean = true) {
    Box(
        modifier = Modifier
            .size(88.dp)
            .border(1.5.dp, ringColor.copy(alpha = 0.22f), CircleShape)
    )
    if (!animate) return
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
internal fun GatewayHttpBridgeCard(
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
internal fun GatewaySocksBridgeCard(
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
internal fun GatewayDnsBridgeCard(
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
            shape = RoundedCornerShape(12.dp),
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
internal fun GatewaySettingsEnginesShortcutCard(
    config: GatewayConfig,
    onOpenEnginesSettings: () -> Unit,
    onOpenDnsSettings: () -> Unit,
    onOpenMemoryHealth: () -> Unit = {}
) {
    val activeEngines = buildList {
        if (config.autoTuningEnabled) add("Auto-Tuning")
        if (config.dnsEnabled) add("Private DoH")
        if (config.zeroConfigEnabled) add("Zero-Config")
        if (config.qosEnabled) add("Fair QoS")
        if (config.localProxyHealthMonitorEnabled) add("Health Monitor")
        if (config.auditLoggingEnabled) add("Audit Vault")
    }

    RelayCardSurface(
        modifier = Modifier.testTag("gateway_engines_shortcut_card"),
        accentBorderColor = if (activeEngines.isNotEmpty()) {
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)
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
                    contentDescription = null,
                    containerColor = if (activeEngines.isNotEmpty()) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    iconTint = if (activeEngines.isNotEmpty()) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    size = 38.dp
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Engines & Advanced Settings",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        ProtocolPill(
                            label = if (activeEngines.isEmpty()) "LEAN" else "${activeEngines.size} ON",
                            containerColor = if (activeEngines.isNotEmpty()) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (activeEngines.isNotEmpty()) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = if (activeEngines.isEmpty()) {
                            "Core HTTP & SOCKS5 only. Configure DoH, QoS, Auto-Tuning & ports in Settings."
                        } else {
                            "Active: ${activeEngines.joinToString(" • ")}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpenEnginesSettings,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("gateway_open_engines_settings_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text("Engines", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FilledTonalButton(
                    onClick = onOpenDnsSettings,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("gateway_open_dns_settings_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Text("DNS & Privacy", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onOpenMemoryHealth,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("gateway_open_memory_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text("RAM", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun GatewayErrorBanner(errorMessage: String?) {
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
internal fun QuickActionsStrip(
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
            QuickDockButton(
                label = "Hotspot",
                icon = Icons.Rounded.WifiTethering,
                contentDescription = null,
                tonal = true,
                onClick = onOpenHotspotSettings,
                modifier = Modifier
                    .weight(1f)
                    .testTag("open_hotspot_settings_button")
            )
            QuickDockButton(
                label = "Speed Test",
                icon = Icons.Rounded.Speed,
                contentDescription = stringResource(R.string.cd_speed_test),
                tonal = true,
                onClick = onOpenSpeedTest,
                modifier = Modifier
                    .weight(1f)
                    .testTag("open_speed_test_button")
            )
            QuickDockButton(
                label = "Diagnose",
                icon = Icons.Rounded.NetworkCheck,
                contentDescription = null,
                tonal = false,
                onClick = onRunDiagnostics,
                modifier = Modifier
                    .weight(1f)
                    .testTag("run_diagnostics_button")
            )
            QuickDockButton(
                label = "Share",
                icon = Icons.Rounded.Share,
                contentDescription = stringResource(R.string.action_share_config),
                tonal = false,
                onClick = onShareConfig,
                modifier = Modifier.testTag("share_config_button")
            )
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickDockButton(
                    label = "Hotspot",
                    icon = Icons.Rounded.WifiTethering,
                    contentDescription = null,
                    tonal = true,
                    onClick = onOpenHotspotSettings,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("open_hotspot_settings_button")
                )
                QuickDockButton(
                    label = "Speed Test",
                    icon = Icons.Rounded.Speed,
                    contentDescription = stringResource(R.string.cd_speed_test),
                    tonal = true,
                    onClick = onOpenSpeedTest,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("open_speed_test_button")
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickDockButton(
                    label = "Diagnose",
                    icon = Icons.Rounded.NetworkCheck,
                    contentDescription = null,
                    tonal = false,
                    onClick = onRunDiagnostics,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("run_diagnostics_button")
                )
                QuickDockButton(
                    label = "Share",
                    icon = Icons.Rounded.Share,
                    contentDescription = stringResource(R.string.action_share_config),
                    tonal = false,
                    onClick = onShareConfig,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("share_config_button")
                )
            }
        }
    }
}

@Composable
private fun QuickDockButton(
    label: String,
    icon: ImageVector,
    contentDescription: String?,
    tonal: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (tonal) {
        FilledTonalButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Icon(imageVector = icon, contentDescription = contentDescription, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(text = label, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
        ) {
            Icon(imageVector = icon, contentDescription = contentDescription, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(text = label, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun VpnStatusBanner(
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
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
    } else {
        semantic.warningContainer.copy(alpha = if (semantic.isDark) 0.52f else 0.72f)
    }
    val borderColor = if (isProtected) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    } else {
        semantic.warning.copy(alpha = 0.45f)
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
        border = BorderStroke(0.75.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TonalIconBadge(
                icon = if (isProtected) Icons.Rounded.Lock else Icons.Rounded.VpnKey,
                contentDescription = "VPN tunnel status",
                containerColor = iconTint.copy(alpha = 0.14f),
                iconTint = iconTint,
                size = 38.dp
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
internal fun BackgroundProtectionBanner(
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
        color = semantic.warningContainer.copy(alpha = if (semantic.isDark) 0.48f else 0.72f),
        border = BorderStroke(0.75.dp, semantic.warning.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TonalIconBadge(
                icon = Icons.Rounded.BatteryAlert,
                contentDescription = stringResource(R.string.cd_battery_protection),
                containerColor = semantic.warning.copy(alpha = 0.16f),
                iconTint = semantic.warning,
                size = 38.dp
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
internal fun TelemetrySparklineCard(
    uiState: GatewayUiState,
    liveMetricsFlow: StateFlow<GatewayViewModel.GatewayLiveMetrics>? = null
) {
    val live = liveMetricsFlow?.collectAsStateWithLifecycle()?.value
    val t = uiState.telemetry
    val downBps = live?.currentDownBps ?: t.currentDownBps
    val upBps = live?.currentUpBps ?: t.currentUpBps
    val totalDown = live?.totalBytesDown ?: t.totalBytesDown
    val totalUp = live?.totalBytesUp ?: t.totalBytesUp
    val avgRtt = live?.avgTunnelLatencyMs ?: t.avgTunnelLatencyMs
    val avgDns = live?.avgDnsLatencyMs ?: t.avgDnsLatencyMs
    val history = live?.throughputHistory ?: t.throughputHistory
    val dnsQueries = live?.dnsQueriesTotal ?: t.dnsQueriesTotal
    val dnsHits = live?.dnsCacheHits ?: t.dnsCacheHits
    val dnsEntries = live?.dnsCacheEntries ?: t.dnsCacheEntries
    val blockedCount = live?.blockedCount ?: t.blockedCount
    val hitPct = if (dnsQueries > 0L) {
        ((dnsHits * 100L) / dnsQueries).toInt()
    } else {
        0
    }

    RelayCardSurface {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "RX DOWN",
                    value = formatRate(downBps),
                    subtitle = formatBytes(totalDown),
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "TX UP",
                    value = formatRate(upBps),
                    subtitle = formatBytes(totalUp),
                    accentColor = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "TUNNEL RTT",
                    value = if (avgRtt > 0) "$avgRtt ms" else "-- ms",
                    subtitle = "DoH ${if (avgDns > 0) "${avgDns}ms" else "--"}",
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
            }

            RelayInsetWell(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    ThroughputSparkline(samples = history)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                MiniStat(label = "DNS Queries", value = dnsQueries.toString(), modifier = Modifier.weight(1f))
                MiniStat(label = "Cache Hit", value = "$hitPct%", modifier = Modifier.weight(1f))
                MiniStat(label = "Cached", value = dnsEntries.toString(), modifier = Modifier.weight(1f))
                MiniStat(label = "Blocked", value = blockedCount.toString(), modifier = Modifier.weight(1f))
            }
        }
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
            style = MaterialTheme.typography.titleSmall.tabularMono(FontWeight.Bold),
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
    RelayCardSurface(
        accentBorderColor = if (isLive) accentColor.copy(alpha = 0.45f) else null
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
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(
                    icon = icon,
                    contentDescription = title,
                    containerColor = accentColor.copy(alpha = 0.14f),
                    iconTint = accentColor,
                    size = 40.dp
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
