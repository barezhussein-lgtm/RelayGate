package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.GatewayConfig
import com.example.model.UpstreamVpnProbeState
import com.example.network.UpstreamVpnProxyDialer
import com.example.network.WifiDirectHotspotManager
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

/**
 * Settings card allowing the user to configure their external phone VPN app's custom local
 * SOCKS5 and/or HTTP ports (e.g. V2Ray, Clash, Sing-box, Orbot) with automatic SOCKS5-first ->
 * HTTP CONNECT fallback, live port testing, and one-tap Reset to Defaults.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpstreamVpnProxyConfigCard(
    config: GatewayConfig,
    probeState: UpstreamVpnProbeState,
    onSaveUpstreamVpn: (enabled: Boolean, host: String, socksPort: Int?, httpPort: Int?) -> Unit,
    onResetUpstreamVpn: () -> Unit,
    onTestUpstreamVpn: (host: String, socksPort: Int?, httpPort: Int?) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var enabledDraft by rememberSaveable { mutableStateOf(config.upstreamVpnProxyEnabled) }
    var hostText by rememberSaveable { mutableStateOf(config.upstreamVpnHost) }
    var socksPortText by rememberSaveable { mutableStateOf(config.upstreamVpnSocksPort?.toString().orEmpty()) }
    var httpPortText by rememberSaveable { mutableStateOf(config.upstreamVpnHttpPort?.toString().orEmpty()) }

    LaunchedEffect(
        config.upstreamVpnProxyEnabled,
        config.upstreamVpnHost,
        config.upstreamVpnSocksPort,
        config.upstreamVpnHttpPort
    ) {
        enabledDraft = config.upstreamVpnProxyEnabled
        hostText = config.upstreamVpnHost
        socksPortText = config.upstreamVpnSocksPort?.toString().orEmpty()
        httpPortText = config.upstreamVpnHttpPort?.toString().orEmpty()
    }

    val parsedSocks = socksPortText.trim().toIntOrNull()
    val parsedHttp = httpPortText.trim().toIntOrNull()
    val socksInvalid = socksPortText.isNotBlank() && (parsedSocks == null || parsedSocks !in 1024..65535)
    val httpInvalid = httpPortText.isNotBlank() && (parsedHttp == null || parsedHttp !in 1024..65535)
    val collisionError = remember(hostText, parsedSocks, parsedHttp, config) {
        UpstreamVpnProxyDialer.findPortCollision(
            upstreamHost = hostText,
            upstreamSocksPort = parsedSocks?.takeIf { it in 1024..65535 },
            upstreamHttpPort = parsedHttp?.takeIf { it in 1024..65535 },
            config = config
        )
    }

    val isModifiedFromDefault = config.upstreamVpnProxyEnabled ||
        config.upstreamVpnHost != GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST ||
        config.upstreamVpnSocksPort != null ||
        config.upstreamVpnHttpPort != null

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("upstream_vpn_proxy_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (config.hasUpstreamVpnProxyConfigured) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Hub,
                    contentDescription = "Upstream VPN Proxy Chaining",
                    tint = if (config.hasUpstreamVpnProxyConfigured) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Chain via VPN Local Ports",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        ProtocolPill(
                            label = if (config.hasUpstreamVpnProxyConfigured) "CHAINING ACTIVE" else "DIRECT VPN",
                            containerColor = if (config.hasUpstreamVpnProxyConfigured) {
                                MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (config.hasUpstreamVpnProxyConfigured) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = "Auto-chains outbound hotspot traffic to your VPN app's SOCKS5 port first, falling back to its HTTP port.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = enabledDraft,
                    onCheckedChange = { checked ->
                        enabledDraft = checked
                        if (!checked && config.upstreamVpnProxyEnabled) {
                            onSaveUpstreamVpn(
                                false,
                                hostText.trim().ifEmpty { GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST },
                                parsedSocks?.takeIf { it in 1024..65535 },
                                parsedHttp?.takeIf { it in 1024..65535 }
                            )
                        }
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("upstream_vpn_proxy_switch"),
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.secondary,
                        checkedThumbColor = MaterialTheme.colorScheme.onSecondary
                    )
                )
            }

            // Quick presets for popular Android VPN apps
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CompactChoiceChip(
                    label = "V2Ray (10808 / 10809)",
                    selected = socksPortText == "10808" && httpPortText == "10809",
                    onClick = {
                        hostText = "127.0.0.1"
                        socksPortText = "10808"
                        httpPortText = "10809"
                        enabledDraft = true
                    },
                    modifier = Modifier.testTag("upstream_preset_v2ray")
                )
                CompactChoiceChip(
                    label = "Clash (7890)",
                    selected = socksPortText == "7890" && httpPortText == "7890",
                    onClick = {
                        hostText = "127.0.0.1"
                        socksPortText = "7890"
                        httpPortText = "7890"
                        enabledDraft = true
                    },
                    modifier = Modifier.testTag("upstream_preset_clash")
                )
                CompactChoiceChip(
                    label = "Orbot (9050 / 8118)",
                    selected = socksPortText == "9050" && httpPortText == "8118",
                    onClick = {
                        hostText = "127.0.0.1"
                        socksPortText = "9050"
                        httpPortText = "8118"
                        enabledDraft = true
                    },
                    modifier = Modifier.testTag("upstream_preset_orbot")
                )
            }

            OutlinedTextField(
                value = hostText,
                onValueChange = { hostText = it.trim().take(64) },
                label = { Text("VPN Local Proxy Host") },
                placeholder = { Text("127.0.0.1") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("upstream_vpn_host_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = socksPortText,
                    onValueChange = { socksPortText = it.filter(Char::isDigit).take(5) },
                    label = { Text("VPN SOCKS5 (Primary)") },
                    placeholder = { Text("e.g. 10808") },
                    singleLine = true,
                    isError = socksInvalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("upstream_vpn_socks_port_input")
                )
                OutlinedTextField(
                    value = httpPortText,
                    onValueChange = { httpPortText = it.filter(Char::isDigit).take(5) },
                    label = { Text("VPN HTTP (Fallback)") },
                    placeholder = { Text("e.g. 10809") },
                    singleLine = true,
                    isError = httpInvalid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("upstream_vpn_http_port_input")
                )
            }

            if (socksInvalid || httpInvalid) {
                Text(
                    text = "Custom VPN ports must be between 1024 and 65535 (or leave one blank).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            } else if (collisionError != null) {
                Text(
                    text = collisionError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            // Live Test Probe Feedback
            AnimatedVisibility(
                visible = probeState.isTesting || probeState.hasTested,
                enter = fadeIn() + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut() + shrinkVertically()
            ) {
                val anyReachable = probeState.socksReachable == true || probeState.httpReachable == true
                val statusColor = when {
                    probeState.isTesting -> MaterialTheme.colorScheme.secondary
                    anyReachable -> MaterialTheme.colorScheme.primary
                    else -> RelayTheme.semanticColors.warning
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = statusColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("upstream_vpn_probe_result")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (probeState.isTesting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = statusColor
                            )
                        } else {
                            Icon(
                                imageVector = if (anyReachable) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = probeState.summary,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (socksInvalid || httpInvalid) {
                            onShowMessage("Fix invalid VPN port numbers (1024–65535) first.")
                        } else {
                            onTestUpstreamVpn(
                                hostText.trim().ifEmpty { GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST },
                                parsedSocks,
                                parsedHttp
                            )
                        }
                    },
                    enabled = !probeState.isTesting && (parsedSocks != null || parsedHttp != null),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("test_upstream_vpn_ports_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Test Ports", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = {
                        enabledDraft = false
                        hostText = GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST
                        socksPortText = ""
                        httpPortText = ""
                        onResetUpstreamVpn()
                    },
                    enabled = isModifiedFromDefault || enabledDraft || socksPortText.isNotBlank() || httpPortText.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("reset_upstream_vpn_ports_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Reset Defaults", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            Button(
                onClick = {
                    when {
                        socksInvalid || httpInvalid ->
                            onShowMessage("Custom VPN ports must be between 1024 and 65535.")
                        enabledDraft && parsedSocks == null && parsedHttp == null ->
                            onShowMessage("Enter at least a VPN SOCKS5 or HTTP port to enable chaining.")
                        enabledDraft && collisionError != null ->
                            onShowMessage(collisionError)
                        else -> onSaveUpstreamVpn(
                            enabledDraft,
                            hostText.trim().ifEmpty { GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST },
                            parsedSocks,
                            parsedHttp
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("save_upstream_vpn_ports_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(
                    if (enabledDraft) "Apply Upstream VPN Ports" else "Save Upstream Settings"
                )
            }
        }
    }
}

/**
 * Reusable Wi-Fi Direct network name (SSID suffix) and custom WPA2 password editor.
 * Embedded both inline inside the Wi-Fi Direct Hotspot Card and inside Settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WifiDirectCredentialsEditorContent(
    configuredSsidSuffix: String,
    configuredPassphrase: String,
    isApCurrentlyActive: Boolean,
    onSaveCredentials: (ssidSuffix: String, customPassphrase: String, restartIfActive: Boolean) -> Unit,
    onResetCredentials: (restartIfActive: Boolean) -> Unit,
    onShowMessage: (String) -> Unit,
    tagPrefix: String = "wifi_direct_editor",
    modifier: Modifier = Modifier
) {
    var ssidSuffixText by rememberSaveable(tagPrefix) { mutableStateOf(configuredSsidSuffix) }
    var passphraseText by rememberSaveable(tagPrefix) { mutableStateOf(configuredPassphrase) }
    var showPassword by remember { mutableStateOf(false) }

    LaunchedEffect(configuredSsidSuffix, configuredPassphrase) {
        ssidSuffixText = configuredSsidSuffix
        passphraseText = configuredPassphrase
    }

    val liveSsidPreview = WifiDirectHotspotManager.buildSafeSsid(ssidSuffixText)
    val passphraseError = WifiDirectHotspotManager.validatePassphrase(passphraseText)
    val hasChanges = WifiDirectHotspotManager.sanitizeSsidSuffix(ssidSuffixText) != configuredSsidSuffix ||
        passphraseText.trim() != configuredPassphrase.trim()
    val isCustomized = configuredSsidSuffix != GatewayConfig.DEFAULT_WIFI_DIRECT_SSID_SUFFIX ||
        configuredPassphrase.isNotBlank()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Live Android Wi-Fi Direct SSID Preview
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
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "BROADCAST SSID PREVIEW",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = liveSsidPreview,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("${tagPrefix}_ssid_preview")
                    )
                }
                ProtocolPill(
                    label = if (passphraseText.isBlank()) "AUTO PASS" else "CUSTOM PASS",
                    containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                    contentColor = MaterialTheme.colorScheme.secondary
                )
            }
        }

        OutlinedTextField(
            value = ssidSuffixText,
            onValueChange = { raw ->
                ssidSuffixText = raw.replace(Regex("[^a-zA-Z0-9_-]"), "").take(14)
            },
            label = { Text("Hotspot Name (after DIRECT-RG-)") },
            placeholder = { Text(GatewayConfig.DEFAULT_WIFI_DIRECT_SSID_SUFFIX) },
            prefix = {
                Text(
                    text = "DIRECT-RG-",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
            supportingText = {
                Text("Letters, numbers, _ or - (max 14 chars). Android requires the DIRECT-RG- prefix.")
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${tagPrefix}_ssid_input")
        )

        OutlinedTextField(
            value = passphraseText,
            onValueChange = { raw -> passphraseText = raw.take(63) },
            label = { Text("Custom WPA2 Password (optional)") },
            placeholder = { Text("Leave blank to auto-generate") },
            singleLine = true,
            isError = passphraseError != null,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
            supportingText = {
                Text(
                    text = passphraseError
                        ?: if (passphraseText.isBlank()) {
                            "Blank = secure 12-char password auto-generated on start."
                        } else {
                            "Custom WPA2 password (${passphraseText.trim().length}/63 chars)."
                        },
                    color = if (passphraseError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { showPassword = !showPassword },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("${tagPrefix}_toggle_password_vis")
                    ) {
                        Icon(
                            imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = "Toggle password visibility",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            passphraseText = WifiDirectHotspotManager.generateSecurePassphrase(12)
                            showPassword = true
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("${tagPrefix}_generate_password")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoFixHigh,
                            contentDescription = "Generate strong random password",
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${tagPrefix}_password_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    ssidSuffixText = GatewayConfig.DEFAULT_WIFI_DIRECT_SSID_SUFFIX
                    passphraseText = ""
                    onResetCredentials(isApCurrentlyActive)
                },
                enabled = isCustomized || hasChanges,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("${tagPrefix}_reset_button"),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.RestartAlt,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("Reset Defaults", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            Button(
                onClick = {
                    if (passphraseError != null) {
                        onShowMessage(passphraseError)
                    } else {
                        onSaveCredentials(ssidSuffixText, passphraseText, isApCurrentlyActive)
                    }
                },
                enabled = passphraseError == null,
                modifier = Modifier
                    .weight(1.2f)
                    .heightIn(min = 48.dp)
                    .testTag("${tagPrefix}_save_button"),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = if (isApCurrentlyActive) "Save & Restart AP" else "Save Credentials",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Settings screen card for managing the Wi-Fi Direct Hotspot SSID name and WPA2 password.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WifiDirectIdentityConfigCard(
    config: GatewayConfig,
    isApCurrentlyActive: Boolean,
    onSaveCredentials: (ssidSuffix: String, customPassphrase: String, restartIfActive: Boolean) -> Unit,
    onResetCredentials: (restartIfActive: Boolean) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_wifi_direct_identity_card"),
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WifiTethering,
                    contentDescription = "Wi-Fi Direct Name and Password",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Wi-Fi Direct Name & Password",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        ProtocolPill(
                            label = if (config.hasCustomWifiDirectCredentials) "CUSTOM" else "DEFAULT",
                            containerColor = if (config.hasCustomWifiDirectCredentials) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (config.hasCustomWifiDirectCredentials) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Text(
                        text = "Applies on Android 10+ whenever the built-in Wi-Fi Direct Hotspot starts or restarts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            WifiDirectCredentialsEditorContent(
                configuredSsidSuffix = config.wifiDirectSsidSuffix,
                configuredPassphrase = config.wifiDirectPassphrase,
                isApCurrentlyActive = isApCurrentlyActive,
                onSaveCredentials = onSaveCredentials,
                onResetCredentials = onResetCredentials,
                onShowMessage = onShowMessage,
                tagPrefix = "settings_wifi_direct"
            )
        }
    }
}
