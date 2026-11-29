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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.model.BackpressureLevel
import com.example.model.MemoryHealthState
import com.example.model.MemoryHealthTier
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.AmberWarningContainer
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun MemoryHealthBadge(
    health: MemoryHealthState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent by animateColorAsState(
        targetValue = when (health.tier) {
            MemoryHealthTier.OPTIMAL -> MaterialTheme.colorScheme.primary
            MemoryHealthTier.MODERATE -> AmberWarning
            MemoryHealthTier.PRESSURE -> MaterialTheme.colorScheme.error
        },
        label = "memHealthAccent"
    )
    val container by animateColorAsState(
        targetValue = when (health.tier) {
            MemoryHealthTier.OPTIMAL -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            MemoryHealthTier.MODERATE -> AmberWarningContainer.copy(alpha = 0.65f)
            MemoryHealthTier.PRESSURE -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
        },
        label = "memHealthContainer"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("memory_health_badge"),
        shape = MaterialTheme.shapes.medium,
        color = container,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Memory,
                contentDescription = stringResource(R.string.cd_memory_health),
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "RAM ${health.heapUsagePercent}% • ${health.tier.label}",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${health.usedHeapMb}/${health.maxHeapMb} MB • Buf ${health.inFlightBufferKb}/${health.backpressureBudgetKb} KB",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val badgeLabel = if (health.backpressureLevel != BackpressureLevel.NORMAL) {
                health.backpressureLevel.label
            } else {
                "INSPECT"
            }
            ProtocolPill(
                label = badgeLabel,
                containerColor = accent.copy(alpha = 0.16f),
                contentColor = accent
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryHealthDialog(
    health: MemoryHealthState,
    selectedBudgetMb: Int,
    onSelectBudgetMb: (Int) -> Unit,
    onTrimNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = when (health.tier) {
        MemoryHealthTier.OPTIMAL -> MaterialTheme.colorScheme.primary
        MemoryHealthTier.MODERATE -> AmberWarning
        MemoryHealthTier.PRESSURE -> MaterialTheme.colorScheme.error
    }
    val bpAccent = when (health.backpressureLevel) {
        BackpressureLevel.NORMAL -> MaterialTheme.colorScheme.primary
        BackpressureLevel.SOFT_THROTTLE -> AmberWarning
        BackpressureLevel.HARD_PAUSE -> MaterialTheme.colorScheme.error
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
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
                        Icon(
                            imageVector = Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = accent
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "RAM & Engine Health",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "High-throughput tiered pool & client-isolated backpressure",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("close_memory_health_dialog")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close memory health dialog"
                        )
                    }
                }

                // Heap utilization progress bar
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "JVM HEAP USAGE",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${health.usedHeapMb} MB / ${health.maxHeapMb} MB (${health.heapUsagePercent}%)",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = accent
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (health.heapUsagePercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = accent,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            strokeCap = StrokeCap.Round
                        )
                    }
                }

                // Bounded Relay Backpressure Gauge & Threshold Selector
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Speed,
                                    contentDescription = null,
                                    tint = bpAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "RELAY BACKPRESSURE",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            ProtocolPill(
                                label = health.backpressureLevel.label,
                                containerColor = bpAccent.copy(alpha = 0.18f),
                                contentColor = bpAccent
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (health.backpressureUtilizationPercent / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = bpAccent,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            strokeCap = StrokeCap.Round
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "In-flight ${health.inFlightBufferKb} / ${health.backpressureBudgetKb} KB",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${health.backpressureThrottleEvents} throttles",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(2, 6, 12, 16).forEach { mb ->
                                CompactChoiceChip(
                                    label = "${mb}MB",
                                    selected = selectedBudgetMb == mb,
                                    onClick = { onSelectBudgetMb(mb) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("backpressure_budget_${mb}mb")
                                )
                            }
                        }
                    }
                }

                // Detailed engine resource grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HealthMetricTile(
                        label = "OBJECT POOL",
                        value = "${health.bufferHitRatePercent}% reuse",
                        sub = "64K:${health.bulkBuffersAvailable} • 16K:${health.pooledBuffersAvailable} • 8K:${health.headerBuffersAvailable}",
                        modifier = Modifier.weight(1f)
                    )
                    HealthMetricTile(
                        label = "ACTIVE SOCKETS",
                        value = "${health.activeSockets} / ${health.maxSockets}",
                        sub = "${health.trackedClients} tracked clients",
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HealthMetricTile(
                        label = "AUDIT QUEUE",
                        value = "${health.auditQueuePending} / ${health.auditQueueCap}",
                        sub = "Batched single-writer",
                        modifier = Modifier.weight(1f)
                    )
                    HealthMetricTile(
                        label = "DNS CACHE",
                        value = "${health.dnsCacheEntries} entries",
                        sub = "Parallel DoH + IP cache",
                        modifier = Modifier.weight(1f)
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Text(
                    text = "Shared tiered Object Pools reuse 64 KB bulk, 16 KB relay, 8 KB header, and 4 KB packet buffers while client-isolated backpressure throttles heavy downloaders first so other devices stay fast.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = onTrimNow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("trim_memory_now_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CleaningServices,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Optimize & Trim RAM Now")
                }
            }
        }
    }
}

@Composable
private fun HealthMetricTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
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
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
