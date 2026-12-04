package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.example.network.PowerModeCoordinator
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.ThroughputSample
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme
import com.example.ui.theme.tabularMono
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val timeFormatThreadLocal = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}

fun formatRate(bytesPerSec: Long): String {
    if (bytesPerSec < 1024L) return "$bytesPerSec B/s"
    val kb = bytesPerSec / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB/s", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB/s", mb)
}

fun formatTimestamp(millis: Long): String {
    val sdf = timeFormatThreadLocal.get() ?: SimpleDateFormat("HH:mm:ss", Locale.US)
    return sdf.format(Date(millis))
}

fun formatUptime(totalSeconds: Long): String {
    val clamped = totalSeconds.coerceAtLeast(0L)
    val hrs = clamped / 3600L
    val mins = (clamped % 3600L) / 60L
    val secs = clamped % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accentColor.copy(alpha = 0.9f))
        )
        Text(
            text = title.uppercase(Locale.US),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 1.1.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}

@Composable
fun StatusPulseDot(
    isActive: Boolean,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    inactiveColor: Color = MaterialTheme.colorScheme.outline,
    modifier: Modifier = Modifier
) {
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val powerState by PowerModeCoordinator.state.collectAsStateWithLifecycle()
    val animatePulse = isActive &&
        lifecycleState.isAtLeast(Lifecycle.State.STARTED) &&
        powerState.screenInteractive

    Box(
        modifier = modifier.size(16.dp),
        contentAlignment = Alignment.Center
    ) {
        if (animatePulse) {
            ActivePulseHalo(activeColor = activeColor)
        }
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (isActive) activeColor else inactiveColor)
        )
    }
}

@Composable
private fun ActivePulseHalo(activeColor: Color) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.7f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulseScale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulseAlpha"
    )
    Box(
        modifier = Modifier
            .size(16.dp)
            .graphicsLayer {
                scaleX = pulseScale
                scaleY = pulseScale
                alpha = pulseAlpha
            }
            .clip(CircleShape)
            .background(activeColor)
    )
}

@Composable
fun ProtocolPill(
    label: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = containerColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tabularMono(FontWeight.SemiBold),
            color = contentColor,
            letterSpacing = 0.35.sp,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

/**
 * Compact, accessible Material 3 selectable choice chip designed for multi-option rows.
 * Keeps comfortable touch targets (>=48dp) while rendering complete, unclipped text.
 */
@Composable
fun CompactChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null
) {
    val semantic = RelayTheme.semanticColors
    val containerColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
            selected -> MaterialTheme.colorScheme.secondaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(180),
        label = "chipContainer"
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
            selected -> MaterialTheme.colorScheme.onSecondaryContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "chipContent"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            selected -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
            semantic.isAmoled -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            else -> Color.Transparent
        },
        animationSpec = tween(180),
        label = "chipBorder"
    )

    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = if (borderColor == Color.Transparent) null else BorderStroke(if (selected) 1.25.dp else 0.75.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                color = contentColor,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun CopyableEndpointBar(
    label: String,
    value: String,
    onCopy: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    var copiedRecently by remember { mutableStateOf(false) }

    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1300L)
            copiedRecently = false
        }
    }

    val triggerCopy = {
        copiedRecently = true
        onCopy()
    }

    val containerColor by animateColorAsState(
        targetValue = if (copiedRecently) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        animationSpec = tween(180),
        label = "copyBarBg"
    )

    val borderColor by animateColorAsState(
        targetValue = if (copiedRecently) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        },
        animationSpec = tween(180),
        label = "copyBarBorder"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = triggerCopy)
            .testTag(testTag),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(if (copiedRecently) 1.25.dp else 0.75.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = if (copiedRecently) "$label • COPIED" else label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (copiedRecently) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium.tabularMono(FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = triggerCopy,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Icon(
                    imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = if (copiedRecently) {
                        stringResource(R.string.cd_copied)
                    } else {
                        "Copy $label"
                    },
                    tint = if (copiedRecently) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondary
                    },
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun ThroughputSparkline(
    samples: List<ThroughputSample>,
    modifier: Modifier = Modifier
) {
    val downColor = MaterialTheme.colorScheme.primary
    val upColor = MaterialTheme.colorScheme.secondary
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val density = LocalDensity.current
    val downPath = remember { Path() }
    val downFill = remember { Path() }
    val upPath = remember { Path() }
    val upStroke = remember(density) {
        Stroke(width = with(density) { 1.8.dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }
    val downStroke = remember(density) {
        Stroke(width = with(density) { 2.4.dp.toPx() }, cap = StrokeCap.Round, join = StrokeJoin.Round)
    }
    val downFillBrush = remember(downColor, density) {
        Brush.verticalGradient(
            colors = listOf(downColor.copy(alpha = 0.28f), Color.Transparent),
            startY = with(density) { 8.dp.toPx() },
            endY = with(density) { 78.dp.toPx() }
        )
    }
    val maxVal = remember(samples) {
        if (samples.size < 2) 1024f
        else samples.maxOf { maxOf(it.downBytesPerSec, it.upBytesPerSec) }
            .coerceAtLeast(1024L).toFloat()
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(78.dp)
    ) {
        val w = size.width
        val h = size.height
        val padY = 8.dp.toPx()
        val usableH = (h - padY * 2f).coerceAtLeast(1f)
        val gridLineColor = gridColor.copy(alpha = 0.45f)
        val gridStroke = 1.dp.toPx()

        for (i in 0..2) {
            val y = padY + (usableH * i / 2f)
            drawLine(
                color = gridLineColor,
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = gridStroke
            )
        }

        if (samples.size < 2) {
            drawLine(
                color = downColor.copy(alpha = 0.35f),
                start = Offset(0f, h - padY),
                end = Offset(w, h - padY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            return@Canvas
        }

        val stepX = w / (samples.size - 1).coerceAtLeast(1)
        val baselineY = h - padY

        downPath.reset()
        downFill.reset()
        upPath.reset()

        val firstSample = samples[0]
        var prevDownX = 0f
        var prevDownY = baselineY - (firstSample.downBytesPerSec / maxVal) * usableH
        var prevUpX = 0f
        var prevUpY = baselineY - (firstSample.upBytesPerSec / maxVal) * usableH

        downPath.moveTo(prevDownX, prevDownY)
        upPath.moveTo(prevUpX, prevUpY)

        for (i in 1 until samples.size) {
            val s = samples[i]
            val x = i * stepX
            val downY = baselineY - (s.downBytesPerSec / maxVal) * usableH
            val upY = baselineY - (s.upBytesPerSec / maxVal) * usableH
            val midX = (prevDownX + x) * 0.5f

            downPath.cubicTo(midX, prevDownY, midX, downY, x, downY)
            upPath.cubicTo(midX, prevUpY, midX, upY, x, upY)

            prevDownX = x
            prevDownY = downY
            prevUpX = x
            prevUpY = upY
        }

        downFill.addPath(downPath)
        downFill.lineTo(prevDownX, baselineY)
        downFill.lineTo(0f, baselineY)
        downFill.close()

        drawPath(
            path = downFill,
            brush = downFillBrush
        )
        drawPath(
            path = upPath,
            color = upColor.copy(alpha = 0.85f),
            style = upStroke
        )
        drawPath(
            path = downPath,
            color = downColor,
            style = downStroke
        )

        val lastDown = Offset(prevDownX, prevDownY)
        drawCircle(color = downColor.copy(alpha = 0.28f), radius = 6.dp.toPx(), center = lastDown)
        drawCircle(color = downColor, radius = 3.dp.toPx(), center = lastDown)
    }
}
