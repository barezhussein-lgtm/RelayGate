package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppRole
import com.example.model.GatewayConfig
import com.example.model.WifiDirectHotspotState
import com.example.model.WifiDirectHotspotStatus
import com.example.network.ProxySecurityGuard
import com.example.network.WifiDirectHotspotManager
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

/**
 * Two-option top role switcher allowing the same RelayGate APK to run as either:
 * - **Host Gateway**: Shares this phone's VPN internet via Wi-Fi Direct / System Hotspot (no VpnService).
 * - **Client Mode**: Runs on a connected Android phone/tablet for 1-tap zero-proxy-typing connection.
 */
@Composable
fun AppRoleSwitcherBar(
    selectedRole: AppRole,
    hostRunning: Boolean,
    clientConnected: Boolean,
    onSelectRole: (AppRole) -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = RelayTheme.semanticColors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("app_role_switcher"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (semantic.isAmoled || !semantic.isDark) {
            BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        } else {
            null
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            RolePillItem(
                label = stringResource(R.string.role_host_gateway),
                icon = Icons.Rounded.Router,
                selected = selectedRole == AppRole.HOST,
                activeDot = hostRunning,
                selectedContainer = MaterialTheme.colorScheme.primaryContainer,
                selectedContent = MaterialTheme.colorScheme.onPrimaryContainer,
                activeDotColor = MaterialTheme.colorScheme.primary,
                testTag = "role_switch_host",
                onClick = { onSelectRole(AppRole.HOST) },
                modifier = Modifier.weight(1f)
            )
            RolePillItem(
                label = stringResource(R.string.role_client_mode),
                icon = Icons.Rounded.PhoneAndroid,
                selected = selectedRole == AppRole.CLIENT,
                activeDot = clientConnected,
                selectedContainer = MaterialTheme.colorScheme.secondaryContainer,
                selectedContent = MaterialTheme.colorScheme.onSecondaryContainer,
                activeDotColor = MaterialTheme.colorScheme.secondary,
                testTag = "role_switch_client",
                onClick = { onSelectRole(AppRole.CLIENT) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun RolePillItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    activeDot: Boolean,
    selectedContainer: androidx.compose.ui.graphics.Color,
    selectedContent: androidx.compose.ui.graphics.Color,
    activeDotColor: androidx.compose.ui.graphics.Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(
        targetValue = if (selected) selectedContainer else androidx.compose.ui.graphics.Color.Transparent,
        label = "rolePillBg"
    )
    val fg by animateColorAsState(
        targetValue = if (selected) selectedContent else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "rolePillFg"
    )

    Surface(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(12.dp),
        color = bg
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (activeDot) {
                Spacer(Modifier.width(6.dp))
                StatusPulseDot(
                    isActive = true,
                    activeColor = activeDotColor,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

/**
 * Built-In Non-Root Wi-Fi Direct Hotspot AP card displayed on the Host Gateway screen.
 * Spawns a carrier-safe WPA2 Wi-Fi network at fixed gateway IP `192.168.49.1` while keeping
 * the Host phone's external VPN app active.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WifiDirectHotspotCard(
    state: WifiDirectHotspotState,
    httpPort: Int,
    configuredSsidSuffix: String = GatewayConfig.DEFAULT_WIFI_DIRECT_SSID_SUFFIX,
    configuredPassphrase: String = "",
    onToggleWifiDirect: (Boolean) -> Unit,
    onShowJoinQr: () -> Unit,
    onCopy: (label: String, value: String) -> Unit,
    onSaveCredentials: (ssidSuffix: String, customPassphrase: String, restartIfActive: Boolean) -> Unit = { _, _, _ -> },
    onResetCredentials: (restartIfActive: Boolean) -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showPassphrase by remember { mutableStateOf(false) }
    var editorExpanded by remember { mutableStateOf(false) }
    val configuredFullSsid = remember(configuredSsidSuffix) {
        WifiDirectHotspotManager.buildSafeSsid(configuredSsidSuffix)
    }

    val isChecked = state.status == WifiDirectHotspotStatus.ACTIVE ||
        state.status == WifiDirectHotspotStatus.STARTING

    val accent by animateColorAsState(
        targetValue = when (state.status) {
            WifiDirectHotspotStatus.ACTIVE -> MaterialTheme.colorScheme.primary
            WifiDirectHotspotStatus.STARTING -> MaterialTheme.colorScheme.secondary
            WifiDirectHotspotStatus.ERROR -> RelayTheme.semanticColors.warning
            WifiDirectHotspotStatus.OFF -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "wifiDirectAccent"
    )
    val container by animateColorAsState(
        targetValue = when (state.status) {
            WifiDirectHotspotStatus.ACTIVE -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
            WifiDirectHotspotStatus.ERROR -> RelayTheme.semanticColors.warningContainer.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surfaceContainer
        },
        label = "wifiDirectContainer"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("wifi_direct_hotspot_card"),
        shape = MaterialTheme.shapes.medium,
        color = container,
        border = BorderStroke(
            width = 1.dp,
            color = if (state.status == WifiDirectHotspotStatus.ACTIVE) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
            } else if (state.status == WifiDirectHotspotStatus.ERROR) {
                RelayTheme.semanticColors.warning.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accent.copy(alpha = 0.16f),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.WifiTethering,
                            contentDescription = stringResource(R.string.cd_wifi_direct_toggle),
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.wifi_direct_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        ProtocolPill(
                            label = state.status.label,
                            containerColor = accent.copy(alpha = 0.18f),
                            contentColor = accent
                        )
                    }
                    Text(
                        text = when (state.status) {
                            WifiDirectHotspotStatus.ACTIVE ->
                                "Fixed IP ${state.groupOwnerIp}:$httpPort • ${state.connectedPeerCount} Wi-Fi peers • Keeps VPN active"
                            WifiDirectHotspotStatus.STARTING ->
                                "Creating WPA2 Wi-Fi Direct group (ensure Wi-Fi is ON)…"
                            WifiDirectHotspotStatus.ERROR ->
                                state.errorMessage ?: "Unable to start Wi-Fi Direct Hotspot."
                            WifiDirectHotspotStatus.OFF ->
                                "Non-root Wi-Fi AP (192.168.49.1) — bypasses carrier blocks & system hotspot isolation."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Switch(
                    checked = isChecked,
                    onCheckedChange = onToggleWifiDirect,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("wifi_direct_hotspot_switch"),
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
            }

            AnimatedVisibility(visible = state.isActive) {
                val ssid = state.ssid.orEmpty()
                val passphrase = state.passphrase.orEmpty()
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Network Name (SSID)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Wifi,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "WI-FI NETWORK (SSID)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = ssid,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { onCopy("Wi-Fi Direct SSID", ssid) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("copy_wifi_direct_ssid")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy Wi-Fi Direct SSID",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // WPA2 Passphrase
                    if (passphrase.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "WPA2 PASSPHRASE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = if (showPassphrase) passphrase else "•".repeat(passphrase.length.coerceIn(8, 14)),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { showPassphrase = !showPassphrase },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("toggle_wifi_direct_passphrase")
                                ) {
                                    Icon(
                                        imageVector = if (showPassphrase) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = stringResource(R.string.cd_toggle_passphrase_visibility),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onCopy("Wi-Fi Direct Password", passphrase) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("copy_wifi_direct_passphrase")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "Copy Wi-Fi Direct password",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilledTonalButton(
                            onClick = onShowJoinQr,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("wifi_direct_join_qr_button"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Show Join Wi-Fi QR", maxLines = 1)
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Devices,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "${state.connectedPeerCount} peer${if (state.connectedPeerCount == 1) "" else "s"}",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFontFamily
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            if (state.status == WifiDirectHotspotStatus.ERROR && !state.errorMessage.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = RelayTheme.semanticColors.warning,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Inline Wi-Fi Direct SSID & Password Configuration Trigger + Expandable Editor
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.isActive) "CONFIGURED AP IDENTITY" else "NEXT AP NAME • ${if (configuredPassphrase.isBlank()) "AUTO PASS" else "CUSTOM PASS"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = configuredFullSsid,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { editorExpanded = !editorExpanded },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("wifi_direct_inline_edit_button"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Icon(
                        imageVector = if (editorExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.Edit,
                        contentDescription = stringResource(R.string.cd_edit_wifi_direct_credentials),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (editorExpanded) "Close" else "Edit Name & Pass",
                        maxLines = 1
                    )
                }
            }

            AnimatedVisibility(
                visible = editorExpanded,
                enter = fadeIn() + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    WifiDirectCredentialsEditorContent(
                        configuredSsidSuffix = configuredSsidSuffix,
                        configuredPassphrase = configuredPassphrase,
                        isApCurrentlyActive = state.isActive,
                        onSaveCredentials = { suffix, pass, restart ->
                            onSaveCredentials(suffix, pass, restart)
                            editorExpanded = false
                        },
                        onResetCredentials = { restart ->
                            onResetCredentials(restart)
                            editorExpanded = false
                        },
                        onShowMessage = onShowMessage,
                        tagPrefix = "inline_wifi_direct"
                    )
                }
            }
        }
    }
}

/**
 * Clean modal dialog showing a scannable Android/iOS Wi-Fi Join QR code for RelayGate's Wi-Fi Direct AP.
 */
@Composable
fun WifiDirectJoinQrDialog(
    ssid: String,
    passphrase: String,
    gatewayIp: String,
    httpPort: Int,
    onCopy: (label: String, value: String) -> Unit,
    onDismiss: () -> Unit
) {
    val qrPayload = remember(ssid, passphrase) {
        ProxySecurityGuard.buildWifiJoinQrPayload(ssid, passphrase)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Scan to Join Wi-Fi Direct",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Point any phone camera at this QR code to connect to RelayGate's Wi-Fi Direct Hotspot, then open RelayGate Client Mode (Android) or set proxy $gatewayIp:$httpPort.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                QrCodeCanvas(
                    content = qrPayload,
                    contentDescriptionText = stringResource(R.string.cd_wifi_join_qr_code),
                    size = 196.dp,
                    modifier = Modifier.testTag("wifi_direct_join_qr_canvas")
                )
                CopyableEndpointBar(
                    label = "NETWORK NAME (SSID)",
                    value = ssid,
                    onCopy = { onCopy("Wi-Fi Direct SSID", ssid) },
                    testTag = "qr_dialog_copy_ssid"
                )
                if (passphrase.isNotBlank()) {
                    CopyableEndpointBar(
                        label = "WPA2 PASSWORD",
                        value = passphrase,
                        onCopy = { onCopy("Wi-Fi Direct Password", passphrase) },
                        testTag = "qr_dialog_copy_passphrase"
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("close_wifi_direct_qr_dialog")
            ) {
                Text("Done")
            }
        }
    )
}
