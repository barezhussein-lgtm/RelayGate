package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ConnectedClient
import com.example.model.ThroughputSample
import com.example.ui.theme.JetBrainsMonoFontFamily
import kotlin.math.roundToInt

enum class ThroughputChartView(val id: String, val label: String) {
    LIVE_AREA("area", "Live Area"),
    STACKED_BARS("bars", "Usage Bars"),
    SHARE_DONUT("donut", "Share Donut")
}

enum class ThroughputDirectionFilter(val id: String, val label: String) {
    TOTAL("total", "Total"),
    DOWNLOAD("rx", "RX Down"),
    UPLOAD("tx", "TX Up")
}

data class ClientShareSlice(
    val ipAddress: String,
    val displayLabel: String,
    val colorIndex: Int,
    val totalBytes: Long,
    val downBytes: Long,
    val upBytes: Long,
    val currentBps: Long,
    val shareFraction: Float
)

/**
 * Pure-Kotlin analytics helper backing the Real-Time Network Throughput Monitor Dashboard.
 */
object ThroughputMonitorAnalytics {

    fun sampleValue(sample: ThroughputSample, direction: ThroughputDirectionFilter): Long = when (direction) {
        ThroughputDirectionFilter.TOTAL -> sample.downBytesPerSec + sample.upBytesPerSec
        ThroughputDirectionFilter.DOWNLOAD -> sample.downBytesPerSec
        ThroughputDirectionFilter.UPLOAD -> sample.upBytesPerSec
    }

    fun computeClientShares(clients: List<ConnectedClient>, maxSlices: Int = 8): List<ClientShareSlice> {
        val nonZero = clients.filter { it.totalBytes > 0L }.sortedByDescending { it.totalBytes }
        if (nonZero.isEmpty()) return emptyList()
        val grandTotal = nonZero.sumOf { it.totalBytes }.coerceAtLeast(1L).toDouble()
        return nonZero.take(maxSlices).map { client ->
            val label = client.hostname?.takeIf { it.isNotBlank() } ?: client.ipAddress
            ClientShareSlice(
                ipAddress = client.ipAddress,
                displayLabel = label,
                colorIndex = client.colorIndex,
                totalBytes = client.totalBytes,
                downBytes = client.totalBytesDown,
                upBytes = client.totalBytesUp,
                currentBps = client.currentTotalBps,
                shareFraction = (client.totalBytes.toDouble() / grandTotal).toFloat().coerceIn(0f, 1f)
            )
        }
    }

    fun computePeakRateBps(
        gatewayHistory: List<ThroughputSample>,
        visibleClients: List<ConnectedClient>,
        direction: ThroughputDirectionFilter,
        focusedClient: ConnectedClient?
    ): Long {
        val rawPeak = when {
            focusedClient != null -> focusedClient.bandwidthHistory.maxOfOrNull { s ->
                when (direction) {
                    ThroughputDirectionFilter.TOTAL -> maxOf(s.downBytesPerSec, s.upBytesPerSec)
                    ThroughputDirectionFilter.DOWNLOAD -> s.downBytesPerSec
                    ThroughputDirectionFilter.UPLOAD -> s.upBytesPerSec
                }
            } ?: 0L
            visibleClients.any { it.bandwidthHistory.size >= 2 } -> visibleClients.maxOfOrNull { c ->
                c.bandwidthHistory.maxOfOrNull { sampleValue(it, direction) } ?: 0L
            } ?: 0L
            else -> gatewayHistory.maxOfOrNull { sampleValue(it, direction) } ?: 0L
        }
        return rawPeak.coerceAtLeast(1024L)
    }
}

/**
 * Interactive native Jetpack Compose Real-Time Network Throughput Monitor Dashboard.
 *
 * Delivers Recharts/D3-style multi-series live area charts with touch scrubbing & crosshair
 * tooltips, RX/TX stacked per-device usage bars, and a proportional share donut chart,
 * rendered smoothly at 60 fps on native Compose Canvas with zero WebView overhead.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RealTimeThroughputMonitorDashboard(
    gatewayHistory: List<ThroughputSample>,
    currentDownBps: Long,
    currentUpBps: Long,
    totalBytesDown: Long,
    totalBytesUp: Long,
    clients: List<ConnectedClient>,
    selectedClientIp: String?,
    onSelectClientIp: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    var chartView by rememberSaveable { mutableStateOf(ThroughputChartView.LIVE_AREA) }
    var directionFilter by rememberSaveable { mutableStateOf(ThroughputDirectionFilter.TOTAL) }
    var scrubbedIndex by remember { mutableStateOf<Int?>(null) }

    val focusedClient = remember(clients, selectedClientIp) {
        clients.firstOrNull { it.ipAddress == selectedClientIp }
    }
    val peakGatewayBps = remember(gatewayHistory, currentDownBps, currentUpBps) {
        val histPeak = gatewayHistory.maxOfOrNull { it.downBytesPerSec + it.upBytesPerSec } ?: 0L
        maxOf(histPeak, currentDownBps + currentUpBps)
    }
    val topConsumer = remember(clients) {
        clients.filter { it.totalBytes > 0L }.maxByOrNull { it.totalBytes }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("realtime_throughput_monitor_dashboard"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header + Live Pulse + Active Target
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPulseDot(
                            isActive = (currentDownBps + currentUpBps) > 0L ||
                                clients.any { it.activeConnections > 0 }
                        )
                        Text(
                            text = if (focusedClient != null) {
                                focusedClient.hostname?.takeIf { it.isNotBlank() }
                                    ?: "Device ${focusedClient.ipAddress}"
                            } else {
                                "Real-Time Throughput Monitor"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (focusedClient != null) {
                            "${focusedClient.ipAddress} • RX ${formatRate(focusedClient.currentDownBps)} • TX ${formatRate(focusedClient.currentUpBps)}"
                        } else {
                            "Per-client live speed & data usage • Drag chart to scrub"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (focusedClient != null) {
                    CompactChoiceChip(
                        label = "All",
                        selected = false,
                        onClick = {
                            onSelectClientIp(null)
                            scrubbedIndex = null
                        },
                        modifier = Modifier.testTag("monitor_clear_focus")
                    )
                }
            }

            // Live Telemetry KPI Strip (RX / TX / Peak)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MonitorKpiTile(
                    label = "LIVE RX",
                    value = formatRate(focusedClient?.currentDownBps ?: currentDownBps),
                    sub = formatBytes(focusedClient?.totalBytesDown ?: totalBytesDown),
                    accentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MonitorKpiTile(
                    label = "LIVE TX",
                    value = formatRate(focusedClient?.currentUpBps ?: currentUpBps),
                    sub = formatBytes(focusedClient?.totalBytesUp ?: totalBytesUp),
                    accentColor = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.weight(1f)
                )
                MonitorKpiTile(
                    label = "PEAK RATE",
                    value = formatRate(peakGatewayBps),
                    sub = topConsumer?.let {
                        val tag = it.hostname?.takeIf { h -> h.isNotBlank() }?.take(10)
                            ?: ".${it.ipAddress.substringAfterLast('.')}"
                        "Top: $tag"
                    } ?: "${clients.size} nodes",
                    accentColor = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.weight(1f)
                )
            }

            // Visualization Mode Selector (Area / Stacked Bars / Share Donut) — 48dp accessible row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CompactChoiceChip(
                    label = ThroughputChartView.LIVE_AREA.label,
                    selected = chartView == ThroughputChartView.LIVE_AREA,
                    onClick = {
                        chartView = ThroughputChartView.LIVE_AREA
                        scrubbedIndex = null
                    },
                    leadingIcon = Icons.Rounded.ShowChart,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chart_mode_live")
                )
                CompactChoiceChip(
                    label = ThroughputChartView.STACKED_BARS.label,
                    selected = chartView == ThroughputChartView.STACKED_BARS,
                    onClick = {
                        chartView = ThroughputChartView.STACKED_BARS
                        scrubbedIndex = null
                    },
                    leadingIcon = Icons.Rounded.BarChart,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chart_mode_bars")
                )
                CompactChoiceChip(
                    label = ThroughputChartView.SHARE_DONUT.label,
                    selected = chartView == ThroughputChartView.SHARE_DONUT,
                    onClick = {
                        chartView = ThroughputChartView.SHARE_DONUT
                        scrubbedIndex = null
                    },
                    leadingIcon = Icons.Rounded.DonutLarge,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("chart_mode_donut")
                )
            }

            // Direction Filter Pills for Live Area Mode
            if (chartView == ThroughputChartView.LIVE_AREA) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ThroughputDirectionFilter.entries.forEach { dir ->
                        CompactChoiceChip(
                            label = dir.label,
                            selected = directionFilter == dir,
                            onClick = { directionFilter = dir },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("monitor_dir_${dir.id}")
                        )
                    }
                }
            }

            // Interactive Per-Device Legend Filter Row
            if (clients.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        CompactChoiceChip(
                            label = "All (${clients.size})",
                            selected = focusedClient == null,
                            onClick = {
                                onSelectClientIp(null)
                                scrubbedIndex = null
                            },
                            modifier = Modifier.testTag("chart_filter_all")
                        )
                    }
                    items(
                        items = clients,
                        key = { it.ipAddress },
                        contentType = { "client_chip" }
                    ) { client ->
                        val swatch = deviceSeriesColor(client.colorIndex)
                        val selected = focusedClient?.ipAddress == client.ipAddress
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onSelectClientIp(if (selected) null else client.ipAddress)
                                    scrubbedIndex = null
                                }
                                .testTag("chart_filter_${client.ipAddress}"),
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = BorderStroke(
                                width = if (selected) 1.25.dp else 1.dp,
                                color = if (selected) swatch else MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                )
                                Text(
                                    text = "${client.hostname?.take(12) ?: client.ipAddress} • ${formatRate(client.currentTotalBps)}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    ),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Main Visualization Surface
            when (chartView) {
                ThroughputChartView.LIVE_AREA -> {
                    MultiDeviceLiveAreaChart(
                        gatewayHistory = gatewayHistory,
                        clients = clients,
                        focusedClient = focusedClient,
                        direction = directionFilter,
                        scrubbedIndex = scrubbedIndex,
                        onScrubIndex = { scrubbedIndex = it }
                    )
                }
                ThroughputChartView.STACKED_BARS -> {
                    InteractiveClientUsageBars(
                        clients = clients,
                        focusedClientIp = focusedClient?.ipAddress,
                        onSelectClientIp = onSelectClientIp
                    )
                }
                ThroughputChartView.SHARE_DONUT -> {
                    ClientDataShareDonutChart(
                        clients = clients,
                        totalBytesAll = totalBytesDown + totalBytesUp,
                        focusedClientIp = focusedClient?.ipAddress,
                        onSelectClientIp = onSelectClientIp
                    )
                }
            }
        }
    }
}

@Composable
private fun MonitorKpiTile(
    label: String,
    value: String,
    sub: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = accentColor,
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
private fun MultiDeviceLiveAreaChart(
    gatewayHistory: List<ThroughputSample>,
    clients: List<ConnectedClient>,
    focusedClient: ConnectedClient?,
    direction: ThroughputDirectionFilter,
    scrubbedIndex: Int?,
    onScrubIndex: (Int?) -> Unit
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val crosshairColor = MaterialTheme.colorScheme.onSurfaceVariant

    val visibleClients = remember(clients, focusedClient) {
        if (focusedClient != null) listOf(focusedClient) else clients.take(6)
    }
    val hasPerClientHistory = remember(visibleClients) {
        visibleClients.any { it.bandwidthHistory.size >= 2 }
    }
    val maxSamples = remember(visibleClients, gatewayHistory, hasPerClientHistory) {
        if (hasPerClientHistory) {
            visibleClients.maxOfOrNull { it.bandwidthHistory.size } ?: 0
        } else {
            gatewayHistory.size
        }
    }
    val peakRate = remember(gatewayHistory, visibleClients, direction, focusedClient) {
        ThroughputMonitorAnalytics.computePeakRateBps(
            gatewayHistory = gatewayHistory,
            visibleClients = visibleClients,
            direction = direction,
            focusedClient = focusedClient
        )
    }
    val clampedScrub = scrubbedIndex?.coerceIn(0, (maxSamples - 1).coerceAtLeast(0))
    val density = LocalDensity.current
    val linePath = remember { Path() }
    val areaPath = remember { Path() }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f) }
    val lineStroke = remember(density) {
        Stroke(
            width = with(density) { 2.2.dp.toPx() },
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    }
    val gradientCache = remember { HashMap<Long, Brush>(12) }
    val lastGradientBounds = remember { FloatArray(2) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Floating Tooltip Readout while Scrubbing
        if (clampedScrub != null && maxSamples >= 2) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val sampleTs = if (hasPerClientHistory) {
                        visibleClients.firstNotNullOfOrNull { it.bandwidthHistory.getOrNull(clampedScrub)?.timestampMillis }
                    } else {
                        gatewayHistory.getOrNull(clampedScrub)?.timestampMillis
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = sampleTs?.let { "AT ${formatTimestamp(it)}" } ?: "INSPECTING",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Tap chart to resume live",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!hasPerClientHistory) {
                        gatewayHistory.getOrNull(clampedScrub)?.let { s ->
                            Text(
                                text = "Gateway   ↓ ${formatRate(s.downBytesPerSec)}   ↑ ${formatRate(s.upBytesPerSec)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else if (focusedClient != null) {
                        focusedClient.bandwidthHistory.getOrNull(clampedScrub)?.let { s ->
                            Text(
                                text = "${focusedClient.ipAddress}   ↓ ${formatRate(s.downBytesPerSec)}   ↑ ${formatRate(s.upBytesPerSec)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        visibleClients.forEach { c ->
                            c.bandwidthHistory.getOrNull(clampedScrub)?.let { s ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(deviceSeriesColor(c.colorIndex))
                                    )
                                    Text(
                                        text = "${c.ipAddress}: ${formatRate(ThroughputMonitorAnalytics.sampleValue(s, direction))} (↓${formatRate(s.downBytesPerSec)} / ↑${formatRate(s.upBytesPerSec)})",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Y-Axis Scale Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "MAX ${formatRate(peakRate)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "MID ${formatRate(peakRate / 2L)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .padding(horizontal = 10.dp, vertical = 10.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(maxSamples) {
                            if (maxSamples < 2) return@pointerInput
                            detectTapGestures { offset ->
                                val ratio = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                val idx = (ratio * (maxSamples - 1)).roundToInt()
                                onScrubIndex(if (scrubbedIndex == idx) null else idx)
                            }
                        }
                        .pointerInput(maxSamples) {
                            if (maxSamples < 2) return@pointerInput
                            detectHorizontalDragGestures(
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    val ratio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    val idx = (ratio * (maxSamples - 1)).roundToInt()
                                    onScrubIndex(idx)
                                }
                            )
                        }
                        .testTag("realtime_bandwidth_canvas")
                ) {
                    val w = size.width
                    val h = size.height
                    val padTop = 6.dp.toPx()
                    val padBottom = 6.dp.toPx()
                    val usableH = (h - padTop - padBottom).coerceAtLeast(1f)

                    for (step in 0..2) {
                        val y = padTop + (usableH * step / 2f)
                        drawLine(
                            color = gridColor.copy(alpha = if (step == 2) 0.7f else 0.35f),
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = if (step < 2) dashEffect else null
                        )
                    }
                    for (step in 1..3) {
                        val x = w * step / 4f
                        drawLine(
                            color = gridColor.copy(alpha = 0.22f),
                            start = Offset(x, padTop),
                            end = Offset(x, h - padBottom),
                            strokeWidth = 1.dp.toPx()
                        )
                    }

                    if (maxSamples < 2) {
                        drawLine(
                            color = primaryColor.copy(alpha = 0.35f),
                            start = Offset(0f, h - padBottom),
                            end = Offset(w, h - padBottom),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        return@Canvas
                    }

                    val stepX = w / (maxSamples - 1).coerceAtLeast(1)
                    val maxFloat = peakRate.toFloat()
                    val baselineY = h - padBottom
                    if (lastGradientBounds[0] != padTop || lastGradientBounds[1] != baselineY) {
                        gradientCache.clear()
                        lastGradientBounds[0] = padTop
                        lastGradientBounds[1] = baselineY
                    }
                    val glowRadius = 6.dp.toPx()
                    val tipRadius = 3.2.dp.toPx()

                    fun drawSmoothSeries(
                        count: Int,
                        strokeColor: Color,
                        fillAlpha: Float,
                        valueAt: (Int) -> Long
                    ) {
                        if (count < 2) return
                        val offsetSlots = (maxSamples - count).coerceAtLeast(0)
                        linePath.reset()
                        areaPath.reset()

                        val firstX = offsetSlots * stepX
                        var prevX = firstX
                        var prevY = baselineY - (valueAt(0).toFloat() / maxFloat).coerceIn(0f, 1f) * usableH
                        linePath.moveTo(prevX, prevY)

                        val scrubLocalIdx = if (clampedScrub != null) clampedScrub - offsetSlots else -1
                        var markerX = Float.NaN
                        var markerY = Float.NaN
                        if (scrubLocalIdx == 0) {
                            markerX = prevX
                            markerY = prevY
                        }

                        for (i in 1 until count) {
                            val x = (i + offsetSlots) * stepX
                            val y = baselineY - (valueAt(i).toFloat() / maxFloat).coerceIn(0f, 1f) * usableH
                            val midX = (prevX + x) * 0.5f
                            linePath.cubicTo(midX, prevY, midX, y, x, y)
                            if (i == scrubLocalIdx) {
                                markerX = x
                                markerY = y
                            }
                            prevX = x
                            prevY = y
                        }
                        if (clampedScrub == null) {
                            markerX = prevX
                            markerY = prevY
                        }

                        areaPath.addPath(linePath)
                        areaPath.lineTo(prevX, baselineY)
                        areaPath.lineTo(firstX, baselineY)
                        areaPath.close()

                        val brushKey = strokeColor.value.toLong() xor
                            (fillAlpha.toBits().toLong() shl 1)
                        val fillBrush = gradientCache.getOrPut(brushKey) {
                            Brush.verticalGradient(
                                colors = listOf(strokeColor.copy(alpha = fillAlpha), Color.Transparent),
                                startY = padTop,
                                endY = baselineY
                            )
                        }
                        drawPath(
                            path = areaPath,
                            brush = fillBrush
                        )
                        drawPath(
                            path = linePath,
                            color = strokeColor,
                            style = lineStroke
                        )
                        if (!markerX.isNaN()) {
                            val markerPt = Offset(markerX, markerY)
                            drawCircle(color = strokeColor.copy(alpha = 0.28f), radius = glowRadius, center = markerPt)
                            drawCircle(color = strokeColor, radius = tipRadius, center = markerPt)
                        }
                    }

                    if (!hasPerClientHistory) {
                        val count = gatewayHistory.size
                        when (direction) {
                            ThroughputDirectionFilter.TOTAL -> {
                                drawSmoothSeries(count, secondaryColor, 0.16f) { gatewayHistory[it].upBytesPerSec }
                                drawSmoothSeries(count, primaryColor, 0.28f) { gatewayHistory[it].downBytesPerSec }
                            }
                            ThroughputDirectionFilter.DOWNLOAD ->
                                drawSmoothSeries(count, primaryColor, 0.30f) { gatewayHistory[it].downBytesPerSec }
                            ThroughputDirectionFilter.UPLOAD ->
                                drawSmoothSeries(count, secondaryColor, 0.28f) { gatewayHistory[it].upBytesPerSec }
                        }
                    } else if (focusedClient != null) {
                        val hist = focusedClient.bandwidthHistory
                        val count = hist.size
                        when (direction) {
                            ThroughputDirectionFilter.TOTAL -> {
                                drawSmoothSeries(count, secondaryColor, 0.16f) { hist[it].upBytesPerSec }
                                drawSmoothSeries(count, primaryColor, 0.28f) { hist[it].downBytesPerSec }
                            }
                            ThroughputDirectionFilter.DOWNLOAD ->
                                drawSmoothSeries(count, primaryColor, 0.30f) { hist[it].downBytesPerSec }
                            ThroughputDirectionFilter.UPLOAD ->
                                drawSmoothSeries(count, secondaryColor, 0.28f) { hist[it].upBytesPerSec }
                        }
                    } else {
                        visibleClients.forEach { c ->
                            val hist = c.bandwidthHistory
                            drawSmoothSeries(
                                count = hist.size,
                                strokeColor = deviceSeriesColor(c.colorIndex),
                                fillAlpha = 0.18f
                            ) { ThroughputMonitorAnalytics.sampleValue(hist[it], direction) }
                        }
                    }

                    if (clampedScrub != null) {
                        val cx = clampedScrub * stepX
                        drawLine(
                            color = crosshairColor.copy(alpha = 0.85f),
                            start = Offset(cx, padTop),
                            end = Offset(cx, baselineY),
                            strokeWidth = 1.2.dp.toPx(),
                            pathEffect = dashEffect
                        )
                    }
                }

                if (maxSamples < 2) {
                    Text(
                        text = if (clients.isEmpty()) "Awaiting live client traffic…" else "Collecting live throughput samples…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("-45s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("-22s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("LIVE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InteractiveClientUsageBars(
    clients: List<ConnectedClient>,
    focusedClientIp: String?,
    onSelectClientIp: (String?) -> Unit
) {
    val shares = remember(clients) { ThroughputMonitorAnalytics.computeClientShares(clients, maxSlices = 8) }
    val visible = remember(shares, focusedClientIp) {
        if (focusedClientIp != null) shares.filter { it.ipAddress == focusedClientIp } else shares
    }

    if (visible.isEmpty()) {
        EmptyChartPlaceholder(message = "No per-device proxy data recorded yet. Traffic appears automatically as devices browse.")
        return
    }

    val maxBytes = visible.maxOf { it.totalBytes }.coerceAtLeast(1L).toFloat()
    val rxColor = MaterialTheme.colorScheme.primary
    val txColor = MaterialTheme.colorScheme.secondary
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ColorLegendDot(color = rxColor, label = "Download (RX)")
            ColorLegendDot(color = txColor, label = "Upload (TX)")
        }

        visible.forEach { slice ->
            val rxFrac = (slice.downBytes.toFloat() / maxBytes).coerceIn(0f, 1f)
            val txFrac = (slice.upBytes.toFloat() / maxBytes).coerceIn(0f, 1f)
            val swatch = deviceSeriesColor(slice.colorIndex)
            val pct = (slice.shareFraction * 100f).roundToInt()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        onSelectClientIp(if (focusedClientIp == slice.ipAddress) null else slice.ipAddress)
                    }
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(swatch))
                        Text(
                            text = "${slice.displayLabel} ($pct%)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = "${formatBytes(slice.totalBytes)} • ↓${formatBytes(slice.downBytes)} / ↑${formatBytes(slice.upBytes)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                ) {
                    val radius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                    drawRoundRect(color = trackColor, size = size, cornerRadius = radius)
                    val rxW = size.width * rxFrac
                    val txW = (size.width * txFrac).coerceAtMost(size.width - rxW)
                    if (rxW > 0f) {
                        drawRoundRect(color = rxColor, size = Size(rxW, size.height), cornerRadius = radius)
                    }
                    if (txW > 0f) {
                        drawRoundRect(
                            color = txColor,
                            topLeft = Offset(rxW, 0f),
                            size = Size(txW, size.height),
                            cornerRadius = radius
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClientDataShareDonutChart(
    clients: List<ConnectedClient>,
    totalBytesAll: Long,
    focusedClientIp: String?,
    onSelectClientIp: (String?) -> Unit
) {
    val slices = remember(clients) { ThroughputMonitorAnalytics.computeClientShares(clients, maxSlices = 7) }
    if (slices.isEmpty()) {
        EmptyChartPlaceholder(message = "Connect devices to see their proportional data usage breakdown here.")
        return
    }

    val ringTrack = MaterialTheme.colorScheme.surfaceContainerHigh
    val focusedSlice = slices.firstOrNull { it.ipAddress == focusedClientIp }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier.size(136.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .size(136.dp)
                    .testTag("realtime_share_donut_canvas")
            ) {
                val strokePx = 20.dp.toPx()
                val arcSize = Size(size.width - strokePx, size.height - strokePx)
                val topLeft = Offset(strokePx / 2f, strokePx / 2f)

                drawArc(
                    color = ringTrack,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx)
                )

                var startAngle = -90f
                slices.forEach { slice ->
                    val sweep = (slice.shareFraction * 360f).coerceAtLeast(2f)
                    val color = deviceSeriesColor(slice.colorIndex)
                    val dimmed = focusedClientIp != null && focusedClientIp != slice.ipAddress
                    drawArc(
                        color = if (dimmed) color.copy(alpha = 0.25f) else color,
                        startAngle = startAngle,
                        sweepAngle = (sweep - 1.5f).coerceAtLeast(1f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Butt)
                    )
                    startAngle += sweep
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (focusedSlice != null) "${(focusedSlice.shareFraction * 100f).roundToInt()}%" else "TOTAL",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatBytes(focusedSlice?.totalBytes ?: totalBytesAll),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            slices.forEach { slice ->
                val isSelected = focusedClientIp == slice.ipAddress
                val swatch = deviceSeriesColor(slice.colorIndex)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSelectClientIp(if (isSelected) null else slice.ipAddress) }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(swatch))
                    Text(
                        text = slice.displayLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${(slice.shareFraction * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyChartPlaceholder(message: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ColorLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
