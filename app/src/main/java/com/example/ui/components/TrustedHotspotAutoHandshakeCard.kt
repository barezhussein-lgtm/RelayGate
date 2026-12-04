package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.GatewayConfig
import com.example.model.TrustedHotspotRule
import com.example.model.TrustedHotspotScannerState
import com.example.model.TrustedHotspotServiceStatus
import com.example.network.TrustedHotspotMatcher
import com.example.ui.theme.RelayTheme
import com.example.ui.theme.tabularNumbers

/**
 * Settings card for controlling the background Wi-Fi Trusted Hotspot scanner
 * and automatic RelayGate Client proxy handshake.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrustedHotspotAutoHandshakeCard(
    config: GatewayConfig,
    scannerState: TrustedHotspotScannerState,
    onToggleAutoHandshake: (Boolean) -> Unit,
    onToggleTrustDirectHotspots: (Boolean) -> Unit,
    onAddTrustedHotspot: (ssid: String, bssid: String?) -> Unit,
    onRemoveTrustedHotspot: (TrustedHotspotRule) -> Unit,
    onScanNow: () -> Unit,
    onGrantWifiPermission: () -> Unit,
    onApproveVpnConsent: () -> Unit,
    tagPrefix: String = "",
    modifier: Modifier = Modifier
) {
    val semantic = RelayTheme.semanticColors
    var ssidInput by rememberSaveable(tagPrefix) { mutableStateOf("") }
    var manageExpanded by rememberSaveable(tagPrefix) {
        mutableStateOf(config.trustedHotspotAutoHandshakeEnabled || config.trustedHotspots.isNotEmpty())
    }

    val isEnabled = config.trustedHotspotAutoHandshakeEnabled
    val currentSsid = TrustedHotspotMatcher.normalizeSsid(scannerState.currentConnectedSsid)
    val currentAlreadyTrusted = currentSsid != null && TrustedHotspotMatcher.findMatchingRule(
        ssid = currentSsid,
        bssid = scannerState.currentConnectedBssid,
        rules = config.trustedHotspots,
        trustRelayGateDirectHotspots = config.trustRelayGateDirectHotspots
    ) != null

    val badgeColors = when (scannerState.status) {
        TrustedHotspotServiceStatus.CONNECTED ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        TrustedHotspotServiceStatus.HANDSHAKING,
        TrustedHotspotServiceStatus.MATCHED ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        TrustedHotspotServiceStatus.NEEDS_VPN_CONSENT,
        TrustedHotspotServiceStatus.PAUSED_HOST_ACTIVE ->
            semantic.warningContainer to semantic.onWarningContainer
        TrustedHotspotServiceStatus.SCANNING ->
            MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        TrustedHotspotServiceStatus.STOPPED ->
            MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }

    RelayCardSurface(
        modifier = modifier.testTag("${tagPrefix}trusted_hotspot_card"),
        accentBorderColor = if (isEnabled) {
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
        } else {
            null
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header row with clear ON/OFF Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(
                    icon = Icons.Rounded.WifiFind,
                    contentDescription = stringResource(R.string.cd_trusted_hotspot_toggle),
                    containerColor = if (isEnabled) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    iconTint = if (isEnabled) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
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
                            text = stringResource(R.string.section_trusted_hotspot_handshake),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        ProtocolPill(
                            label = if (isEnabled) scannerState.status.badge else "OFF",
                            containerColor = badgeColors.first,
                            contentColor = badgeColors.second
                        )
                    }
                    Text(
                        text = stringResource(R.string.trusted_hotspot_toggle_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isEnabled,
                    onCheckedChange = { checked ->
                        onToggleAutoHandshake(checked)
                        if (checked) manageExpanded = true
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${tagPrefix}trusted_hotspot_auto_handshake_switch"),
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.secondary,
                        checkedThumbColor = MaterialTheme.colorScheme.onSecondary
                    )
                )
            }

            // Live status summary well when service is ON
            AnimatedVisibility(
                visible = isEnabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RelayInsetWell(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = scannerState.statusMessage,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (currentSsid != null) {
                                    ProtocolPill(
                                        label = "Wi-Fi: $currentSsid",
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        contentColor = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                if (scannerState.discoveredHostIp != null) {
                                    ProtocolPill(
                                        label = "Host: ${scannerState.discoveredHostIp}",
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                ProtocolPill(
                                    label = "Nearby: ${scannerState.nearbyTotalCount} (${scannerState.nearbyTrustedCount} trusted)",
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                ProtocolPill(
                                    label = "Scans: ${scannerState.scanCount}",
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = onScanNow,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("${tagPrefix}trusted_hotspot_scan_now_button"),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Radar,
                                        contentDescription = stringResource(R.string.cd_trusted_hotspot_scan_now),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_scan_network))
                                }

                                if (!scannerState.hasWifiScanPermission) {
                                    Button(
                                        onClick = onGrantWifiPermission,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("${tagPrefix}trusted_hotspot_grant_wifi_perm_button"),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.secondary,
                                            contentColor = MaterialTheme.colorScheme.onSecondary
                                        )
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.GpsFixed,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.action_grant_wifi_scan_permission))
                                    }
                                }

                                if (!scannerState.hasVpnConsent) {
                                    Button(
                                        onClick = onApproveVpnConsent,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("${tagPrefix}trusted_hotspot_approve_vpn_button"),
                                        shape = RoundedCornerShape(12.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        )
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Security,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.action_approve_vpn_handshake))
                                    }
                                }

                                if (currentSsid != null && !currentAlreadyTrusted) {
                                    OutlinedButton(
                                        onClick = {
                                            onAddTrustedHotspot(currentSsid, scannerState.currentConnectedBssid)
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("${tagPrefix}trusted_hotspot_trust_current_button"),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Wifi,
                                            contentDescription = stringResource(R.string.cd_trusted_hotspot_trust_current),
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Trust \"$currentSsid\"",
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

            // Collapsible Trusted Hotspots list & DIRECT-RG-* rule management
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { manageExpanded = !manageExpanded }
                    .padding(vertical = 4.dp)
                    .testTag("${tagPrefix}trusted_hotspot_expand_rules"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WifiTethering,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Trusted Hotspot Rules (${config.trustedHotspots.size} saved)",
                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Icon(
                    imageVector = if (manageExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (manageExpanded) "Collapse trusted hotspot rules" else "Expand trusted hotspot rules",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(
                visible = manageExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Auto-trust built-in DIRECT-RG-* RelayGate hotspots toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Auto-Trust RelayGate Wi-Fi Direct (DIRECT-RG-*)",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Automatically triggers the handshake on any built-in RelayGate Wi-Fi Direct hotspot.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = config.trustRelayGateDirectHotspots,
                            onCheckedChange = onToggleTrustDirectHotspots,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("${tagPrefix}trusted_hotspot_direct_prefix_switch")
                        )
                    }

                    // Saved SSID chips
                    if (config.trustedHotspots.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            config.trustedHotspots.forEach { rule ->
                                val bssid = rule.normalizedBssid
                                val chipLabel = if (bssid != null) {
                                    "${rule.normalizedSsid} (${bssid.takeLast(5)})"
                                } else {
                                    rule.normalizedSsid
                                }
                                InputChip(
                                    selected = true,
                                    onClick = { onRemoveTrustedHotspot(rule) },
                                    label = { Text(chipLabel) },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.cd_trusted_hotspot_remove_rule),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    modifier = Modifier.testTag("${tagPrefix}trusted_hotspot_rule_${rule.normalizedSsid}"),
                                    colors = InputChipDefaults.inputChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                )
                            }
                        }
                    }

                    // Quick-add from recently observed nearby networks not yet saved
                    val quickCandidates = scannerState.nearbyNetworks
                        .filter { net ->
                            config.trustedHotspots.none { it.normalizedSsid.equals(net.ssid, ignoreCase = true) }
                        }
                        .take(4)
                    if (quickCandidates.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Tap a nearby Wi-Fi network to trust it:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                quickCandidates.forEach { net ->
                                    SuggestionChip(
                                        onClick = { onAddTrustedHotspot(net.ssid, null) },
                                        icon = {
                                            Icon(
                                                imageVector = Icons.Rounded.Add,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("${net.ssid} (${net.rssiDbm} dBm)") }
                                    )
                                }
                            }
                        }
                    }

                    // Manual SSID entry
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = ssidInput,
                            onValueChange = { ssidInput = it },
                            label = { Text("Hotspot SSID name") },
                            placeholder = { Text("e.g. PixelHotspot or Home5G") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (ssidInput.isNotBlank()) {
                                        onAddTrustedHotspot(ssidInput, null)
                                        ssidInput = ""
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("${tagPrefix}trusted_hotspot_ssid_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                        FilledTonalButton(
                            onClick = {
                                onAddTrustedHotspot(ssidInput, null)
                                ssidInput = ""
                            },
                            enabled = ssidInput.isNotBlank(),
                            modifier = Modifier
                                .heightIn(min = 52.dp)
                                .testTag("${tagPrefix}trusted_hotspot_add_button"),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.action_add_trusted_hotspot))
                        }
                    }
                }
            }
        }
    }
}
