package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.ConnectedClient
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CoralError
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SignalEmerald
import com.example.ui.theme.TelemetryViolet
import kotlin.math.roundToInt

enum class BandwidthChartMode {
    LIVE_SERIES,
    USAGE_BARS
}

private val deviceSeriesPalette = listOf(
    SignalEmerald,
    ElectricCyan,
    TelemetryViolet,
    AmberWarning,
    CoralError,
    Color(0xFF2DD4BF),
    Color(0xFF60A5FA),
    Color(0xFFF472B6)
)

fun deviceSeriesColor(colorIndex: Int): Color {
    val safeIdx = ((colorIndex % deviceSeriesPalette.size) + deviceSeriesPalette.size) % deviceSeriesPalette.size
    return deviceSeriesPalette[safeIdx]
}

@Composable
fun DeviceBandwidthGraphCard(
    clients: List<ConnectedClient>,
    selectedClientIp: String?,
    onSelectClientIp: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    var chartMode by remember { mutableStateOf(BandwidthChartMode.LIVE_SERIES) }
    var scrubbedIndex by remember { mutableStateOf<Int?>(null) }

    val focusedClient = remember(clients, selectedClientIp) {
        clients.firstOrNull { it.ipAddress == selectedClientIp }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("device_bandwidth_graph_card"),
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
            // Card Header + Mode Toggle (Live Stream vs Usage Bars)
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
                        StatusPulseDot(isActive = clients.any { it.currentTotalBps > 0L || it.activeConnections > 0 })
                        Text(
                            text = if (focusedClient != null) {
                                "Device ${focusedClient.ipAddress}"
                            } else {
                                "Live Bandwidth by Device"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = if (chartMode == BandwidthChartMode.LIVE_SERIES) {
                            if (focusedClient != null) {
                                "RX ${formatRate(focusedClient.currentDownBps)} • TX ${formatRate(focusedClient.currentUpBps)} (touch graph to scrub)"
                            } else {
                                "Real-time per-device throughput (B/s) • Drag graph to inspect"
                            }
                        } else {
                            "Cumulative RX + TX consumption per connected device"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(Modifier.width(8.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = chartMode == BandwidthChartMode.LIVE_SERIES,
                        onClick = {
                            chartMode = BandwidthChartMode.LIVE_SERIES
                            scrubbedIndex = null
                        },
                        label = {
                            Icon(
                                imageVector = Icons.Rounded.ShowChart,
                                contentDescription = "Live time-series bandwidth graph",
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.testTag("chart_mode_live")
                    )
                    FilterChip(
                        selected = chartMode == BandwidthChartMode.USAGE_BARS,
                        onClick = {
                            chartMode = BandwidthChartMode.USAGE_BARS
                            scrubbedIndex = null
                        },
                        label = {
                            Icon(
                                imageVector = Icons.Rounded.BarChart,
                                contentDescription = "Per-device cumulative usage bars",
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.testTag("chart_mode_bars")
                    )
                }
            }

            // Legend / Device Filter Chips
            if (clients.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    item {
                        FilterChip(
                            selected = focusedClient == null,
                            onClick = {
                                onSelectClientIp(null)
                                scrubbedIndex = null
                            },
                            label = {
                                Text(
                                    text = "All (${clients.size})",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            modifier = Modifier.testTag("chart_filter_all")
                        )
                    }
                    items(clients, key = { it.ipAddress }) { client ->
                        val swatch = deviceSeriesColor(client.colorIndex)
                        FilterChip(
                            selected = focusedClient?.ipAddress == client.ipAddress,
                            onClick = {
                                onSelectClientIp(
                                    if (focusedClient?.ipAddress == client.ipAddress) null else client.ipAddress
                                )
                                scrubbedIndex = null
                            },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(swatch)
                                )
                            },
                            label = {
                                Text(
                                    text = "${client.ipAddress} • ${formatRate(client.currentTotalBps)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFontFamily
                                )
                            },
                            modifier = Modifier.testTag("chart_filter_${client.ipAddress}")
                        )
                    }
                }
            }

            // Main Visualization Surface
            when (chartMode) {
                BandwidthChartMode.LIVE_SERIES -> {
                    LiveMultiDeviceAreaChart(
                        clients = clients,
                        focusedClient = focusedClient,
                        scrubbedIndex = scrubbedIndex,
                        onScrubIndex = { scrubbedIndex = it }
                    )
                }
                BandwidthChartMode.USAGE_BARS -> {
                    CumulativeUsageBarsChart(
                        clients = clients,
                        focusedClientIp = focusedClient?.ipAddress
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveMultiDeviceAreaChart(
    clients: List<ConnectedClient>,
    focusedClient: ConnectedClient?,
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

    val maxSamples = remember(visibleClients) {
        visibleClients.maxOfOrNull { it.bandwidthHistory.size } ?: 0
    }

    val peakRate = remember(visibleClients, focusedClient) {
        val rawPeak = if (focusedClient != null) {
            focusedClient.bandwidthHistory.maxOfOrNull { maxOf(it.downBytesPerSec, it.upBytesPerSec) } ?: 0L
        } else {
            visibleClients.maxOfOrNull { c ->
                c.bandwidthHistory.maxOfOrNull { it.downBytesPerSec + it.upBytesPerSec } ?: 0L
            } ?: 0L
        }
        rawPeak.coerceAtLeast(1024L)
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
        // Interactive Scrubbing Tooltip Readout
        if (clampedScrub != null && maxSamples >= 2) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val sampleTs = visibleClients.firstNotNullOfOrNull { c ->
                        c.bandwidthHistory.getOrNull(clampedScrub)?.timestampMillis
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (sampleTs != null) "SAMPLE ${formatTimestamp(sampleTs)}" else "INSPECTING",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Tap again to live-track",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (focusedClient != null) {
                        val s = focusedClient.bandwidthHistory.getOrNull(clampedScrub)
                        if (s != null) {
                            Text(
                                text = "${focusedClient.ipAddress}   ↓ ${formatRate(s.downBytesPerSec)}   ↑ ${formatRate(s.upBytesPerSec)}",
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        visibleClients.forEach { c ->
                            val s = c.bandwidthHistory.getOrNull(clampedScrub)
                            if (s != null) {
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
                                        text = "${c.ipAddress}: ${formatRate(s.downBytesPerSec + s.upBytesPerSec)} (↓${formatRate(s.downBytesPerSec)} / ↑${formatRate(s.upBytesPerSec)})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Y-Axis Peak Label Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "PEAK ${formatRate(peakRate)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (focusedClient != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegendSwatch(color = primaryColor, text = "RX Down")
                    LegendSwatch(color = secondaryColor, text = "TX Up")
                }
            } else {
                Text(
                    text = "MID ${formatRate(peakRate / 2L)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Interactive Native Compose Canvas Graph
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(172.dp)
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
                                onDragEnd = { },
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

                    // Horizontal precision gridlines (0%, 50%, 100%)
                    for (step in 0..2) {
                        val y = padTop + (usableH * step / 2f)
                        drawLine(
                            color = gridColor.copy(alpha = if (step == 2) 0.7f else 0.4f),
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = if (step < 2) dashEffect else null
                        )
                    }

                    // Vertical time guide lines
                    for (step in 1..3) {
                        val x = w * step / 4f
                        drawLine(
                            color = gridColor.copy(alpha = 0.25f),
                            start = Offset(x, padTop),
                            end = Offset(x, h - padBottom),
                            strokeWidth = 1.dp.toPx()
                        )
                    }

                    if (maxSamples < 2 || visibleClients.isEmpty()) {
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
                        // Right-align shorter client histories to the latest timestamp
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

                        // Glowing live tip or scrubbed point marker
                        if (!markerX.isNaN()) {
                            val markerPt = Offset(markerX, markerY)
                            drawCircle(
                                color = strokeColor.copy(alpha = 0.28f),
                                radius = glowRadius,
                                center = markerPt
                            )
                            drawCircle(
                                color = strokeColor,
                                radius = tipRadius,
                                center = markerPt
                            )
                        }
                    }

                    if (focusedClient != null) {
                        val hist = focusedClient.bandwidthHistory
                        val count = hist.size
                        drawSmoothSeries(count, secondaryColor, fillAlpha = 0.16f) { hist[it].upBytesPerSec }
                        drawSmoothSeries(count, primaryColor, fillAlpha = 0.28f) { hist[it].downBytesPerSec }
                    } else {
                        visibleClients.forEach { client ->
                            val hist = client.bandwidthHistory
                            val seriesColor = deviceSeriesColor(client.colorIndex)
                            drawSmoothSeries(hist.size, seriesColor, fillAlpha = 0.18f) {
                                val s = hist[it]
                                s.downBytesPerSec + s.upBytesPerSec
                            }
                        }
                    }

                    // Scrubbing vertical crosshair line
                    if (clampedScrub != null) {
                        val cx = clampedScrub * stepX
                        drawLine(
                            color = crosshairColor.copy(alpha = 0.8f),
                            start = Offset(cx, padTop),
                            end = Offset(cx, baselineY),
                            strokeWidth = 1.2.dp.toPx(),
                            pathEffect = dashEffect
                        )
                    }
                }

                if (clients.isEmpty()) {
                    Text(
                        text = "Awaiting live client traffic…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
        }

        // X-Axis Time Labels
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "-45s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "-22s",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "NOW",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CumulativeUsageBarsChart(
    clients: List<ConnectedClient>,
    focusedClientIp: String?
) {
    val sorted = remember(clients, focusedClientIp) {
        val base = if (focusedClientIp != null) {
            clients.filter { it.ipAddress == focusedClientIp }
        } else {
            clients
        }
        base.sortedByDescending { it.totalBytes }.take(8)
    }

    if (sorted.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No device data recorded yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    val maxBytes = sorted.maxOf { it.totalBytes }.coerceAtLeast(1L).toFloat()
    val rxColor = MaterialTheme.colorScheme.primary
    val txColor = MaterialTheme.colorScheme.secondary
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LegendSwatch(color = rxColor, text = "Downloaded (RX)")
            LegendSwatch(color = txColor, text = "Uploaded (TX)")
        }

        sorted.forEach { client ->
            val rxFraction = (client.totalBytesDown.toFloat() / maxBytes).coerceIn(0f, 1f)
            val txFraction = (client.totalBytesUp.toFloat() / maxBytes).coerceIn(0f, 1f)
            val swatch = deviceSeriesColor(client.colorIndex)

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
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
                            text = client.ipAddress,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "${formatBytes(client.totalBytes)}  (↓${formatBytes(client.totalBytesDown)} / ↑${formatBytes(client.totalBytesUp)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                ) {
                    val radius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                    drawRoundRect(
                        color = trackColor,
                        size = size,
                        cornerRadius = radius
                    )
                    val rxW = size.width * rxFraction
                    val txW = (size.width * txFraction).coerceAtMost(size.width - rxW)
                    if (rxW > 0f) {
                        drawRoundRect(
                            color = rxColor,
                            size = Size(rxW, size.height),
                            cornerRadius = radius
                        )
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
private fun LegendSwatch(color: Color, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
