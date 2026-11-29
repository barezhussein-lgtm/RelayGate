package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DiagnosticFixAction
import com.example.model.DiagnosticOverallVerdict
import com.example.model.DiagnosticStageResult
import com.example.model.DiagnosticStageStatus
import com.example.model.HotspotTopologySnapshot
import com.example.model.VpnProtectionState
import com.example.model.ZeroConfigDiagnosticSuiteState
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.AmberWarningContainer
import com.example.ui.theme.JetBrainsMonoFontFamily

/**
 * High-visibility Fail-Open VPN disconnect alert banner ("Warn & Keep Sharing").
 * Appears automatically whenever RelayGate Gateway is active and the phone's external VPN drops
 * while Kill Switch is OFF, letting hotspot clients keep working while warning the host user.
 */
@Composable
fun VpnFailOpenWarningBanner(
    topology: HotspotTopologySnapshot,
    onRecheckVpn: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visible = topology.vpnProtectionState == VpnProtectionState.FALLBACK_UNPROTECTED
    AnimatedVisibility(visible = visible, modifier = modifier) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("vpn_fail_open_warning_banner"),
            shape = MaterialTheme.shapes.medium,
            color = AmberWarningContainer.copy(alpha = 0.65f),
            border = BorderStroke(1.25.dp, AmberWarning.copy(alpha = 0.8f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = stringResource(R.string.cd_vpn_warning_banner),
                        tint = AmberWarning,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(22.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.vpn_fail_open_warning_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Hotspot traffic is continuing over your normal ${topology.upstreamTransport} connection. Reconnect your phone VPN to restore encrypted VPN sharing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = onRecheckVpn,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("vpn_warning_recheck_button"),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_recheck_vpn),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenVpnSettings,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("vpn_warning_settings_button"),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.65f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VpnKey,
                            contentDescription = null,
                            tint = AmberWarning,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.action_open_vpn_settings),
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

/**
 * Unified One-Tap 6-Stage Non-Root Zero-Config VPN Hotspot Diagnostics panel.
 * Displays live stage results, measured latencies, overall verdict pill, and inline one-tap Fix actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OneTapDiagnosticsPanel(
    state: ZeroConfigDiagnosticSuiteState,
    onRunDiagnostics: () -> Unit,
    onApplyFix: (DiagnosticFixAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val verdictColor by animateColorAsState(
        targetValue = when (state.overallVerdict) {
            DiagnosticOverallVerdict.READY -> MaterialTheme.colorScheme.primary
            DiagnosticOverallVerdict.WARNING_UNPROTECTED -> AmberWarning
            DiagnosticOverallVerdict.ACTION_REQUIRED -> MaterialTheme.colorScheme.error
            DiagnosticOverallVerdict.RUNNING -> MaterialTheme.colorScheme.secondary
            DiagnosticOverallVerdict.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "diagVerdictColor"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("one_tap_diagnostics_panel"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = when (state.overallVerdict) {
                DiagnosticOverallVerdict.READY -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                DiagnosticOverallVerdict.WARNING_UNPROTECTED -> AmberWarning.copy(alpha = 0.55f)
                DiagnosticOverallVerdict.ACTION_REQUIRED -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = null,
                        tint = verdictColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.zero_config_diag_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                ProtocolPill(
                    label = state.overallVerdict.badge,
                    containerColor = verdictColor.copy(alpha = 0.16f),
                    contentColor = verdictColor
                )
            }

            Button(
                onClick = onRunDiagnostics,
                enabled = !state.isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("run_one_tap_zero_config_diag_button"),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                if (state.isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (state.isRunning) {
                        stringResource(R.string.action_running_diagnostics)
                    } else {
                        stringResource(R.string.action_run_one_tap_diagnostics)
                    },
                    maxLines = 1
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.stages.forEachIndexed { index, stage ->
                    DiagnosticStageRow(
                        stage = stage,
                        onApplyFix = onApplyFix
                    )
                    if (index < state.stages.lastIndex) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticStageRow(
    stage: DiagnosticStageResult,
    onApplyFix: (DiagnosticFixAction) -> Unit
) {
    val statusColor = when (stage.status) {
        DiagnosticStageStatus.PASS -> MaterialTheme.colorScheme.primary
        DiagnosticStageStatus.WARN -> AmberWarning
        DiagnosticStageStatus.FAIL -> MaterialTheme.colorScheme.error
        DiagnosticStageStatus.RUNNING -> MaterialTheme.colorScheme.secondary
        DiagnosticStageStatus.PENDING -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diag_stage_${stage.stageId.name.lowercase()}"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = statusColor.copy(alpha = 0.14f),
                modifier = Modifier.size(28.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    when (stage.status) {
                        DiagnosticStageStatus.RUNNING -> CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = statusColor
                        )
                        DiagnosticStageStatus.PASS -> Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Passed",
                            tint = statusColor,
                            modifier = Modifier.size(16.dp)
                        )
                        DiagnosticStageStatus.WARN -> Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = "Warning",
                            tint = statusColor,
                            modifier = Modifier.size(16.dp)
                        )
                        DiagnosticStageStatus.FAIL -> Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Action needed",
                            tint = statusColor,
                            modifier = Modifier.size(16.dp)
                        )
                        DiagnosticStageStatus.PENDING -> Icon(
                            imageVector = Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = "Pending",
                            tint = statusColor,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${stage.stageId.stepNumber}. ${stage.title}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    stage.latencyMs?.let { ms ->
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "${ms}ms",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = statusColor
                        )
                    }
                }
                Text(
                    text = stage.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        stage.fixAction?.let { action ->
            if (stage.status == DiagnosticStageStatus.FAIL || stage.status == DiagnosticStageStatus.WARN) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 38.dp),
                    horizontalArrangement = Arrangement.Start
                ) {
                    FilledTonalButton(
                        onClick = { onApplyFix(action) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("diag_fix_${action.name.lowercase()}"),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Build,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = action.buttonLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}
