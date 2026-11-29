package com.example.ui.components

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.audit.AuditCategory
import com.example.data.audit.AuditIntegrityResult
import com.example.data.audit.AuditLogRecord
import com.example.data.audit.AuditVaultSummary
import com.example.model.TrafficStatus
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

@Composable
fun AuditVaultHeaderCard(
    summary: AuditVaultSummary,
    integrityResult: AuditIntegrityResult?,
    isVerifying: Boolean,
    auditLoggingEnabled: Boolean = false,
    onToggleAuditLogging: (Boolean) -> Unit = {},
    onVerifyChain: () -> Unit,
    onExportCsv: () -> Unit,
    onRequestPurge: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("audit_vault_header_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                integrityResult != null && !integrityResult.isValid ->
                    MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                integrityResult != null && integrityResult.isValid ->
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Security Posture Header + Manual Logging Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (auditLoggingEnabled) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.EnhancedEncryption,
                            contentDescription = "Encrypted local audit vault",
                            tint = if (auditLoggingEnabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = stringResource(R.string.section_audit_vault),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (auditLoggingEnabled) {
                            "ON • AES-256-GCM SQLite + SHA-256 chain"
                        } else {
                            "OFF (Lean Mode) • Zero disk writes until enabled"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (auditLoggingEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Switch(
                    checked = auditLoggingEnabled,
                    onCheckedChange = onToggleAuditLogging,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("audit_logging_switch")
                )
            }

            // 4-column Audit KPI Summary
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AuditKpiStat(
                        label = "EVENTS",
                        value = summary.totalEvents.toString(),
                        highlight = false,
                        modifier = Modifier.weight(1f)
                    )
                    AuditKpiStat(
                        label = "CONNS",
                        value = summary.connectionEvents.toString(),
                        highlight = false,
                        modifier = Modifier.weight(1f)
                    )
                    AuditKpiStat(
                        label = "BLOCKED",
                        value = summary.blockedEvents.toString(),
                        highlight = summary.blockedEvents > 0,
                        warning = true,
                        modifier = Modifier.weight(1f)
                    )
                    AuditKpiStat(
                        label = "VOLUME",
                        value = formatBytes(summary.totalVolumeBytes),
                        highlight = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Integrity Verification Banner (when checked)
            integrityResult?.let { result ->
                val ok = result.isValid
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("audit_integrity_banner"),
                    shape = RoundedCornerShape(10.dp),
                    color = if (ok) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                    }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (ok) Icons.Rounded.VerifiedUser else Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (ok) {
                                "Chain Verified • ${result.verifiedCount} records intact at ${formatTimestamp(result.checkedAtMillis)}"
                            } else {
                                "Integrity mismatch detected at record #${result.brokenEventId}"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (ok) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                    }
                }
            }

            // Actions Row: Verify Chain | Export CSV | Purge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onVerifyChain,
                    enabled = !isVerifying,
                    modifier = Modifier
                        .weight(1.25f)
                        .heightIn(min = 48.dp)
                        .testTag("audit_verify_chain_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    if (isVerifying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Verifying…", textAlign = TextAlign.Center)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = stringResource(R.string.cd_verify_audit_chain),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text("Verify Chain", textAlign = TextAlign.Center, maxLines = 2)
                    }
                }

                OutlinedButton(
                    onClick = onExportCsv,
                    enabled = summary.totalEvents > 0,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("audit_export_csv_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.IosShare,
                        contentDescription = stringResource(R.string.cd_export_audit),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Export", textAlign = TextAlign.Center, maxLines = 2)
                }

                OutlinedButton(
                    onClick = onRequestPurge,
                    enabled = summary.totalEvents > 0 || summary.totalVolumeBytes > 0L,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("audit_purge_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteForever,
                        contentDescription = stringResource(R.string.cd_purge_audit),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AuditKpiStat(
    label: String,
    value: String,
    highlight: Boolean,
    warning: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold
            ),
            color = when {
                highlight && warning -> RelayTheme.semanticColors.warning
                highlight -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            },
            textAlign = TextAlign.Center
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AuditEventRow(
    record: AuditLogRecord,
    modifier: Modifier = Modifier
) {
    val (categoryBg, categoryFg) = when (record.category) {
        AuditCategory.CONNECTION ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        AuditCategory.BLOCKED ->
            RelayTheme.semanticColors.warningContainer to RelayTheme.semanticColors.onWarningContainer
        AuditCategory.DNS ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        AuditCategory.POLICY ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
    }

    val isError = record.status == TrafficStatus.ERROR || !record.decryptionOk

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("audit_event_row_${record.id}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                record.category == AuditCategory.BLOCKED -> RelayTheme.semanticColors.warning.copy(alpha = 0.45f)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ProtocolPill(
                    label = record.category.label.uppercase(),
                    containerColor = categoryBg,
                    contentColor = categoryFg
                )
                if (record.category != AuditCategory.POLICY) {
                    ProtocolPill(
                        label = record.protocol.badge,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                }
                ProtocolPill(
                    label = "#${record.entryHashShort}",
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = buildString {
                        append(formatTimestamp(record.timestampMillis))
                        record.latencyMs?.let { append(" • ${it}ms") }
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }

            Text(
                text = record.target,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = buildString {
                    append(record.clientIp)
                    if (!record.clientMac.isNullOrBlank()) {
                        append(" [")
                        append(record.clientMac)
                        append(']')
                    }
                    append("  ->  ")
                    append(record.detail)
                    if (record.bytesTransferred > 0L) {
                        append(" (")
                        append(formatBytes(record.bytesTransferred))
                        append(')')
                    }
                },
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun PurgeAuditConfirmDialog(
    eventCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.DeleteForever,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = {
            Text(text = "Purge Local Audit Vault?")
        },
        text = {
            Text(
                text = "This permanently erases all $eventCount encrypted audit events and historical data volume trend buckets stored on this device. This action cannot be undone."
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("confirm_purge_audit_button")
            ) {
                Text("Purge Vault")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_purge_audit_button")
            ) {
                Text("Cancel")
            }
        }
    )
}
