package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.example.R
import com.example.model.LocalProxyHealthState
import com.example.model.ProxyHealthStatus
import com.example.model.ProxyPingSample
import com.example.network.LocalProxyHealthMonitor
import com.example.network.PowerModeCoordinator
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme
import kotlinx.coroutines.delay

/**
 * Full diagnostic status monitor card that displays live periodic health checks of the local
 * loopback proxy port (`127.0.0.1:<port>`), latency readout, rolling ping sparkline, and automatic
 * health-check cadence — replacing manual Re-Detect actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalProxyHealthMonitorCard(
    state: LocalProxyHealthState,
    modifier: Modifier = Modifier
) {
    val accent by animateColorAsState(
        targetValue = statusAccentColor(state.status),
        label = "proxyHealthAccent"
    )
    val container by animateColorAsState(
        targetValue = statusContainerColor(state.status),
        label = "proxyHealthContainer"
    )

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.lastCheckedMillis, state.isAutoCheckActive) {
        if (state.lastCheckedMillis != null) {
            nowMillis = System.currentTimeMillis()
            while (state.isAutoCheckActive) {
                delay(1_000L)
                nowMillis = System.currentTimeMillis()
            }
        }
    }

    val cdMonitor = stringResource(R.string.cd_proxy_health_monitor)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = "$cdMonitor: ${state.status.badge}" }
            .testTag("local_proxy_health_monitor"),
        shape = RoundedCornerShape(12.dp),
        color = container,
        border = BorderStroke(
            width = 1.dp,
            color = if (state.status == ProxyHealthStatus.STANDBY) {
                MaterialTheme.colorScheme.outlineVariant
            } else {
                accent.copy(alpha = 0.55f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: Pulsing Indicator + Endpoint + Status & Auto Cadence Pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HealthPulseIndicator(
                    status = state.status,
                    accent = accent
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.proxy_health_monitor_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${state.targetHost}:${state.targetPort}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (state.isAutoCheckActive) {
                        ProtocolPill(
                            label = stringResource(
                                R.string.proxy_health_auto_badge,
                                state.autoCheckIntervalSec
                            ),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ProtocolPill(
                        label = state.status.badge,
                        containerColor = accent.copy(alpha = 0.2f),
                        contentColor = accent,
                        modifier = Modifier.testTag("proxy_health_status_badge")
                    )
                }
            }

            // Middle Metrics Row: Latency Readout + Streak + Rolling Sparkline Bars
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = state.latencyMs?.let { "${it} ms" } ?: "-- ms",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("proxy_health_latency_text")
                    )
                    val streakLabel = when {
                        state.consecutiveSuccesses > 0 -> "${state.consecutiveSuccesses} ok streak"
                        state.consecutiveFailures > 0 -> "${state.consecutiveFailures} missed"
                        else -> "auto-check idle"
                    }
                    Text(
                        text = streakLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.proxy_health_ping_history_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatRelativePingTime(state.lastCheckedMillis, nowMillis),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ProxyLatencySparkline(
                        samples = state.samples,
                        maxSlots = LocalProxyHealthMonitor.MAX_HISTORY_SAMPLES,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                    )
                }
            }

            // Footer Status Detail
            Text(
                text = state.statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("proxy_health_status_detail")
            )
        }
    }
}

/**
 * Compact live health monitor banner rendered directly on the Gateway screen so connection
 * status and loopback ping latency update visually in real time without opening the modal sheet.
 */
@Composable
fun CompactProxyHealthMonitorBar(
    state: LocalProxyHealthState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent by animateColorAsState(
        targetValue = statusAccentColor(state.status),
        label = "compactHealthAccent"
    )
    val container by animateColorAsState(
        targetValue = statusContainerColor(state.status),
        label = "compactHealthContainer"
    )
    val cdMonitor = stringResource(R.string.cd_proxy_health_monitor)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "$cdMonitor: ${state.status.badge}" }
            .testTag("compact_proxy_health_monitor"),
        shape = MaterialTheme.shapes.medium,
        color = container,
        border = BorderStroke(
            width = 1.dp,
            color = if (state.status == ProxyHealthStatus.STANDBY) {
                MaterialTheme.colorScheme.outlineVariant
            } else {
                accent.copy(alpha = 0.5f)
            }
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
                        imageVector = Icons.Rounded.MonitorHeart,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HealthPulseIndicator(
                        status = state.status,
                        accent = accent,
                        compact = true
                    )
                    Text(
                        text = "${state.targetHost}:${state.targetPort}",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (state.samples.isNotEmpty()) {
                ProxyLatencySparkline(
                    samples = state.samples.takeLast(8),
                    maxSlots = 8,
                    modifier = Modifier
                        .width(56.dp)
                        .height(20.dp)
                )
            }

            ProtocolPill(
                label = when {
                    state.status == ProxyHealthStatus.HEALTHY && state.latencyMs != null ->
                        "${state.latencyMs}ms"
                    else -> state.status.badge
                },
                containerColor = accent.copy(alpha = 0.18f),
                contentColor = accent
            )

            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "Open Auto-Connect diagnostic details",
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun HealthPulseIndicator(
    status: ProxyHealthStatus,
    accent: Color,
    compact: Boolean = false
) {
    val isStatusAnimated = status == ProxyHealthStatus.HEALTHY ||
        status == ProxyHealthStatus.CHECKING ||
        status == ProxyHealthStatus.DEGRADED ||
        status == ProxyHealthStatus.UNREACHABLE
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val powerState by PowerModeCoordinator.state.collectAsStateWithLifecycle()
    val isAnimated = isStatusAnimated &&
        lifecycleState.isAtLeast(Lifecycle.State.STARTED) &&
        powerState.screenInteractive

    val outerSize = if (compact) 14.dp else 20.dp
    val coreSize = if (compact) 7.dp else 10.dp

    Box(
        modifier = Modifier.size(outerSize),
        contentAlignment = Alignment.Center
    ) {
        if (isAnimated) {
            HealthPulseHalo(
                accent = accent,
                coreSize = coreSize,
                durationMillis = if (status == ProxyHealthStatus.CHECKING) 700 else 1350
            )
        }
        Box(
            modifier = Modifier
                .size(coreSize)
                .background(accent, CircleShape)
        )
    }
}

@Composable
private fun HealthPulseHalo(
    accent: Color,
    coreSize: androidx.compose.ui.unit.Dp,
    durationMillis: Int
) {
    val infiniteTransition = rememberInfiniteTransition(label = "proxyHealthPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = durationMillis,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "proxyPulseScale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = durationMillis,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "proxyPulseAlpha"
    )
    Box(
        modifier = Modifier
            .size(coreSize)
            .graphicsLayer {
                scaleX = pulseScale
                scaleY = pulseScale
                alpha = pulseAlpha
            }
            .background(accent, CircleShape)
    )
}

@Composable
private fun ProxyLatencySparkline(
    samples: List<ProxyPingSample>,
    maxSlots: Int,
    modifier: Modifier = Modifier
) {
    val healthyColor = MaterialTheme.colorScheme.primary
    val degradedColor = RelayTheme.semanticColors.warning
    val failedColor = MaterialTheme.colorScheme.error
    val emptySlotColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val cdSparkline = stringResource(R.string.cd_proxy_health_sparkline)

    Canvas(
        modifier = modifier.semantics { contentDescription = cdSparkline }
    ) {
        if (maxSlots <= 0 || size.width <= 0f || size.height <= 0f) return@Canvas
        val gap = (size.width * 0.03f).coerceIn(2f, 5f)
        val totalGap = gap * (maxSlots - 1)
        val barWidth = ((size.width - totalGap) / maxSlots).coerceAtLeast(3f)
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

        val visible = samples.takeLast(maxSlots)
        val maxLatency = visible
            .filter { it.status != ProxyHealthStatus.UNREACHABLE }
            .maxOfOrNull { it.latencyMs }
            ?.coerceAtLeast(20L) ?: 20L

        val emptyCount = (maxSlots - visible.size).coerceAtLeast(0)
        for (slot in 0 until maxSlots) {
            val left = slot * (barWidth + gap)
            val sampleIndex = slot - emptyCount
            if (sampleIndex < 0) {
                val barH = (size.height * 0.22f).coerceAtLeast(3f)
                drawRoundRect(
                    color = emptySlotColor,
                    topLeft = Offset(left, size.height - barH),
                    size = Size(barWidth, barH),
                    cornerRadius = corner
                )
            } else {
                val sample = visible[sampleIndex]
                val barColor = when (sample.status) {
                    ProxyHealthStatus.HEALTHY -> healthyColor
                    ProxyHealthStatus.DEGRADED -> degradedColor
                    ProxyHealthStatus.UNREACHABLE -> failedColor
                    else -> emptySlotColor
                }
                val fraction = when (sample.status) {
                    ProxyHealthStatus.UNREACHABLE -> 0.28f
                    else -> (0.32f + 0.68f * (sample.latencyMs.toFloat() / maxLatency.toFloat()))
                        .coerceIn(0.32f, 1.0f)
                }
                val barH = (size.height * fraction).coerceAtLeast(4f)
                drawRoundRect(
                    color = barColor,
                    topLeft = Offset(left, size.height - barH),
                    size = Size(barWidth, barH),
                    cornerRadius = corner
                )
            }
        }
    }
}

@Composable
private fun statusAccentColor(status: ProxyHealthStatus): Color = when (status) {
    ProxyHealthStatus.HEALTHY -> MaterialTheme.colorScheme.primary
    ProxyHealthStatus.CHECKING -> MaterialTheme.colorScheme.secondary
    ProxyHealthStatus.DEGRADED -> RelayTheme.semanticColors.warning
    ProxyHealthStatus.UNREACHABLE -> MaterialTheme.colorScheme.error
    ProxyHealthStatus.STANDBY -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun statusContainerColor(status: ProxyHealthStatus): Color = when (status) {
    ProxyHealthStatus.HEALTHY -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.36f)
    ProxyHealthStatus.CHECKING -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.36f)
    ProxyHealthStatus.DEGRADED -> RelayTheme.semanticColors.warningContainer.copy(alpha = 0.55f)
    ProxyHealthStatus.UNREACHABLE -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
    ProxyHealthStatus.STANDBY -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
}

private fun formatRelativePingTime(lastCheckedMillis: Long?, nowMillis: Long): String {
    if (lastCheckedMillis == null) return "Standby"
    val diffSec = ((nowMillis - lastCheckedMillis) / 1_000L).coerceAtLeast(0L)
    return when {
        diffSec <= 1L -> "Just now"
        diffSec < 60L -> "${diffSec}s ago"
        else -> "${diffSec / 60L}m ago"
    }
}
