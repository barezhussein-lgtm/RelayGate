package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.SpeedTestPhase
import com.example.model.SpeedTestState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme
import kotlin.math.ln

@Composable
fun SpeedTestDialog(
    state: SpeedTestState,
    gatewayRunning: Boolean,
    onSelectRoute: (viaGatewayProxy: Boolean) -> Unit,
    onStartTest: () -> Unit,
    onCancelTest: () -> Unit,
    onDismiss: () -> Unit
) {
    val activeAccent = when (state.phase) {
        SpeedTestPhase.DOWNLOAD -> MaterialTheme.colorScheme.primary
        SpeedTestPhase.UPLOAD -> MaterialTheme.colorScheme.secondary
        SpeedTestPhase.PING -> RelayTheme.semanticColors.warning
        SpeedTestPhase.ERROR -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }

    // Logarithmic gauge mapping (0 -> 0, 10 Mbps -> 0.45, 50 Mbps -> 0.72, 200+ Mbps -> 1.0)
    val rawGaugeFrac = if (state.currentLiveMbps <= 0.0) {
        0f
    } else {
        (ln(1.0 + state.currentLiveMbps) / ln(250.0)).toFloat().coerceIn(0.03f, 1f)
    }
    val animatedGauge by animateFloatAsState(
        targetValue = rawGaugeFrac,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "speedGaugeSweep"
    )

    AlertDialog(
        onDismissRequest = {
            if (!state.isRunning) onDismiss()
        },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Speed,
                    contentDescription = null,
                    tint = activeAccent
                )
                Column {
                    Text(
                        text = "Gateway Speed Test",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = state.routeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Route Selector (Via Gateway Proxy vs Direct Uplink)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactChoiceChip(
                        label = "Via Proxy",
                        selected = state.viaGatewayProxy,
                        enabled = gatewayRunning && !state.isRunning,
                        onClick = { onSelectRoute(true) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("speedtest_route_proxy")
                    )
                    CompactChoiceChip(
                        label = "Direct Uplink",
                        selected = !state.viaGatewayProxy,
                        enabled = !state.isRunning,
                        onClick = { onSelectRoute(false) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("speedtest_route_direct")
                    )
                }

                if (!gatewayRunning) {
                    Text(
                        text = "No HTTP/HTTPS or SOCKS5 proxy bridge is active — running baseline Direct Uplink test. Start a proxy bridge to test end-to-end relay throughput.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Radial Speedometer Gauge
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("speedtest_gauge_card"),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, activeAccent.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(164.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val strokePx = 14.dp.toPx()
                                val inset = strokePx / 2f + 4.dp.toPx()
                                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                                val topLeft = Offset(inset, inset)

                                // Background arc (240 degrees)
                                drawArc(
                                    color = trackColor,
                                    startAngle = 150f,
                                    sweepAngle = 240f,
                                    useCenter = false,
                                    topLeft = topLeft,
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                )

                                // Active speed sweep
                                if (animatedGauge > 0f) {
                                    drawArc(
                                        color = activeAccent,
                                        startAngle = 150f,
                                        sweepAngle = 240f * animatedGauge,
                                        useCenter = false,
                                        topLeft = topLeft,
                                        size = arcSize,
                                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                    )
                                }
                            }

                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                ProtocolPill(
                                    label = state.phase.label,
                                    containerColor = activeAccent.copy(alpha = 0.18f),
                                    contentColor = activeAccent
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = formatMbps(state.currentLiveMbps),
                                    style = MaterialTheme.typography.headlineMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Mbps",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (state.isRunning) {
                            LinearProgressIndicator(
                                progress = { state.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = activeAccent,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            )
                        }

                        // Real-time Download & Upload Streaming Waveform
                        if (state.downloadSamplesMbps.isNotEmpty() || state.uploadSamplesMbps.isNotEmpty()) {
                            SpeedWaveformCanvas(
                                downloadSamples = state.downloadSamplesMbps,
                                uploadSamples = state.uploadSamplesMbps,
                                downloadColor = MaterialTheme.colorScheme.primary,
                                uploadColor = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(68.dp)
                            )
                        }
                    }
                }

                // 4-Metric Results Grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SpeedMetricTile(
                        label = "DOWNLOAD",
                        value = if (state.downloadMbps > 0.0) "${formatMbps(state.downloadMbps)} Mbps" else "--",
                        sub = if (state.bytesDownloaded > 0L) formatBytes(state.bytesDownloaded) else "RX Stream",
                        accent = MaterialTheme.colorScheme.primary,
                        icon = Icons.Rounded.ArrowDownward,
                        modifier = Modifier.weight(1f)
                    )
                    SpeedMetricTile(
                        label = "UPLOAD",
                        value = if (state.uploadMbps > 0.0) "${formatMbps(state.uploadMbps)} Mbps" else "--",
                        sub = if (state.bytesUploaded > 0L) formatBytes(state.bytesUploaded) else "TX Stream",
                        accent = MaterialTheme.colorScheme.secondary,
                        icon = Icons.Rounded.ArrowUpward,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SpeedMetricTile(
                        label = "PING",
                        value = state.pingMs?.let { "%.0f ms".format(it) } ?: "--",
                        sub = "4x HTTPS RTT",
                        accent = RelayTheme.semanticColors.warning,
                        icon = null,
                        modifier = Modifier.weight(1f)
                    )
                    SpeedMetricTile(
                        label = "JITTER",
                        value = state.jitterMs?.let { "%.1f ms".format(it) } ?: "--",
                        sub = "Latency variance",
                        accent = MaterialTheme.colorScheme.tertiary,
                        icon = null,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (!state.errorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = state.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (state.isRunning) {
                Button(
                    onClick = onCancelTest,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("speedtest_stop_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp)
                ) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Stop")
                }
            } else {
                Button(
                    onClick = onStartTest,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("speedtest_start_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state.phase == SpeedTestPhase.COMPLETED) "Run Again" else "Start Test")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("speedtest_close_button")
            ) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun SpeedMetricTile(
    label: String,
    value: String,
    sub: String,
    accent: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SpeedWaveformCanvas(
    downloadSamples: List<Double>,
    uploadSamples: List<Double>,
    downloadColor: Color,
    uploadColor: Color,
    modifier: Modifier = Modifier
) {
    val maxVal = remember(downloadSamples, uploadSamples) {
        var peak = 1.0
        for (i in downloadSamples.indices) {
            if (downloadSamples[i] > peak) peak = downloadSamples[i]
        }
        for (i in uploadSamples.indices) {
            if (uploadSamples[i] > peak) peak = uploadSamples[i]
        }
        peak
    }
    val density = LocalDensity.current
    val linePath = remember { Path() }
    val fillPath = remember { Path() }
    val lineStroke = remember(density) {
        Stroke(width = with(density) { 2.2.dp.toPx() }, cap = StrokeCap.Round)
    }
    val downloadFillBrush = remember(downloadColor) {
        Brush.verticalGradient(
            colors = listOf(downloadColor.copy(alpha = 0.25f), downloadColor.copy(alpha = 0.0f))
        )
    }
    val uploadFillBrush = remember(uploadColor) {
        Brush.verticalGradient(
            colors = listOf(uploadColor.copy(alpha = 0.25f), uploadColor.copy(alpha = 0.0f))
        )
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        fun drawSeries(samples: List<Double>, color: Color, fillBrush: Brush) {
            if (samples.size < 2) return
            linePath.reset()
            fillPath.reset()
            val stepX = w / (samples.size - 1).coerceAtLeast(1)

            for (idx in samples.indices) {
                val mbps = samples[idx]
                val x = idx * stepX
                val y = h - ((mbps / maxVal).toFloat().coerceIn(0f, 1f) * (h - 8f)) - 4f
                if (idx == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, h)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            fillPath.lineTo(w, h)
            fillPath.close()

            drawPath(path = fillPath, brush = fillBrush)
            drawPath(path = linePath, color = color, style = lineStroke)
        }

        drawSeries(downloadSamples, downloadColor, downloadFillBrush)
        drawSeries(uploadSamples, uploadColor, uploadFillBrush)
    }
}

private fun formatMbps(mbps: Double): String = when {
    mbps >= 100.0 -> "%.0f".format(mbps)
    mbps >= 10.0 -> "%.1f".format(mbps)
    else -> "%.2f".format(mbps)
}
