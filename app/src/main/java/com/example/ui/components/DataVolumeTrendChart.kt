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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.Icon
import androidx.compose.ui.text.style.TextAlign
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.audit.AuditTrendRange
import com.example.data.audit.DataVolumeTrendPoint
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Native Jetpack Compose Canvas visualization for persistent historical Data Volume Trends
 * (RX Download + TX Upload stacked bars + Blocked-request indicators) sourced from Room storage.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DataVolumeTrendCard(
    range: AuditTrendRange,
    points: List<DataVolumeTrendPoint>,
    onSelectRange: (AuditTrendRange) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedIndex by remember(range, points.size) { mutableStateOf<Int?>(null) }

    val totalDown = remember(points) { points.sumOf { it.bytesDown } }
    val totalUp = remember(points) { points.sumOf { it.bytesUp } }
    val totalBlocked = remember(points) { points.sumOf { it.blockedAttempts } }
    val totalConnections = remember(points) { points.sumOf { it.connectionAttempts } }

    val downColor = MaterialTheme.colorScheme.primary
    val upColor = MaterialTheme.colorScheme.secondary
    val blockedColor = RelayTheme.semanticColors.warning
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val selectedOutline = MaterialTheme.colorScheme.onSurface

    val activePoint = selectedIndex?.let { idx -> points.getOrNull(idx) }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("audit_volume_trends_card"),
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
            // Header + Range Switcher
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Historical Volume Trends",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "↓ ${formatBytes(totalDown)}  •  ↑ ${formatBytes(totalUp)}  •  $totalConnections conns",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AuditTrendRange.entries.forEach { option ->
                        CompactChoiceChip(
                            label = option.label,
                            selected = range == option,
                            onClick = { onSelectRange(option) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("audit_trend_range_${option.id}")
                        )
                    }
                }
            }

            // Legend
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LegendChip(color = downColor, label = "Download (RX)")
                LegendChip(color = upColor, label = "Upload (TX)")
                LegendChip(color = blockedColor, label = "Blocked ($totalBlocked)")
            }

            if (points.isEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 140.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Timeline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "No persisted volume buckets in this ${range.label} window",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Traffic volume and blocked-attempt trends persist locally to SQLite as devices route through RelayGate.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val maxBucketBytes = remember(points) {
                    points.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1024L) ?: 1024L
                }
                val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }
                val barCornerRadius = remember { CornerRadius(4f, 4f) }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(168.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp, vertical = 14.dp)
                                .pointerInput(points) {
                                    detectTapGestures { offset ->
                                        if (points.isNotEmpty() && size.width > 0) {
                                            val frac = (offset.x / size.width).coerceIn(0f, 1f)
                                            val idx = (frac * (points.size - 1)).roundToInt()
                                                .coerceIn(0, points.lastIndex)
                                            selectedIndex = if (selectedIndex == idx) null else idx
                                        }
                                    }
                                }
                                .pointerInput(points) {
                                    detectHorizontalDragGestures(
                                        onHorizontalDrag = { change, _ ->
                                            if (points.isNotEmpty() && size.width > 0) {
                                                val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                                                selectedIndex = (frac * (points.size - 1)).roundToInt()
                                                    .coerceIn(0, points.lastIndex)
                                            }
                                        }
                                    )
                                }
                        ) {
                            val w = size.width
                            val h = size.height
                            if (w <= 0f || h <= 0f) return@Canvas

                            // Horizontal dashed reference lines
                            for (step in 0..3) {
                                val y = h * (step / 3f)
                                drawLine(
                                    color = gridColor,
                                    start = Offset(0f, y),
                                    end = Offset(w, y),
                                    strokeWidth = 1f,
                                    pathEffect = if (step == 3) null else dashEffect
                                )
                            }

                            val count = points.size
                            val slotWidth = w / count.coerceAtLeast(1)
                            val barWidth = (slotWidth * 0.62f).coerceIn(6f, 36f)
                            val corner = barCornerRadius

                            points.forEachIndexed { idx, pt ->
                                val centerX = slotWidth * idx + slotWidth / 2f
                                val left = centerX - barWidth / 2f

                                val totalFrac = (pt.totalBytes.toFloat() / maxBucketBytes.toFloat())
                                    .coerceIn(0f, 1f)
                                val downFrac = (pt.bytesDown.toFloat() / maxBucketBytes.toFloat())
                                    .coerceIn(0f, 1f)
                                val upFrac = (totalFrac - downFrac).coerceAtLeast(0f)

                                val minVisible = if (pt.totalBytes > 0L || pt.connectionAttempts > 0 || pt.blockedAttempts > 0) 4f else 0f
                                val totalHeight = (totalFrac * (h - 14f)).coerceAtLeast(minVisible)
                                val downHeight = if (pt.totalBytes > 0L) {
                                    (downFrac / totalFrac.coerceAtLeast(0.0001f)) * totalHeight
                                } else {
                                    totalHeight
                                }
                                val upHeight = (totalHeight - downHeight).coerceAtLeast(0f)

                                val isSelected = selectedIndex == idx
                                val alpha = if (selectedIndex == null || isSelected) 1f else 0.42f

                                if (isSelected) {
                                    drawLine(
                                        color = selectedOutline.copy(alpha = 0.35f),
                                        start = Offset(centerX, 0f),
                                        end = Offset(centerX, h),
                                        strokeWidth = 1.5f
                                    )
                                }

                                // Download RX (bottom segment)
                                if (downHeight > 0f) {
                                    drawRoundRect(
                                        color = downColor.copy(alpha = alpha),
                                        topLeft = Offset(left, h - downHeight),
                                        size = Size(barWidth, downHeight),
                                        cornerRadius = corner
                                    )
                                }
                                // Upload TX (stacked top segment)
                                if (upHeight > 0f) {
                                    drawRoundRect(
                                        color = upColor.copy(alpha = alpha),
                                        topLeft = Offset(left, h - downHeight - upHeight),
                                        size = Size(barWidth, upHeight),
                                        cornerRadius = corner
                                    )
                                }
                                // Blocked-attempt warning beacon above bar
                                if (pt.blockedAttempts > 0) {
                                    val dotY = (h - totalHeight - 7f).coerceAtLeast(5f)
                                    drawCircle(
                                        color = blockedColor.copy(alpha = alpha),
                                        radius = if (isSelected) 5.5f else 4f,
                                        center = Offset(centerX, dotY)
                                    )
                                }
                            }
                        }

                        // Peak scale label top-right
                        Text(
                            text = "Peak ${formatBytes(maxBucketBytes)}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                // Interactive Scrub Inspector Strip
                if (activePoint != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = formatBucketLabel(activePoint.bucketStartMillis, range),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "↓${formatBytes(activePoint.bytesDown)}  ↑${formatBytes(activePoint.bytesUp)}  •  ${activePoint.connectionAttempts}c / ${activePoint.blockedAttempts}blk",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Tap or drag across bars to inspect bucket volume, connections & blocked attempts.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun LegendChip(color: Color, label: String) {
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
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private val bucketFormat1H = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("HH:mm", Locale.US)
}
private val bucketFormat24H = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("HH:00", Locale.US)
}
private val bucketFormat7D = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue() = SimpleDateFormat("MMM d HH:mm", Locale.US)
}

private fun formatBucketLabel(millis: Long, range: AuditTrendRange): String {
    val sdf = when (range) {
        AuditTrendRange.ONE_HOUR -> bucketFormat1H.get()
        AuditTrendRange.TWENTY_FOUR_HOURS -> bucketFormat24H.get()
        AuditTrendRange.SEVEN_DAYS -> bucketFormat7D.get()
    } ?: SimpleDateFormat("HH:mm", Locale.US)
    return sdf.format(Date(millis))
}
