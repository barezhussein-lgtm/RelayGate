package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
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
import com.example.model.ConnectedClient
import com.example.model.DiagnosticFixAction
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.model.HotspotTopologySnapshot
import com.example.model.LocalProxyHealthState
import com.example.model.ProxyHealthStatus
import com.example.model.VpnProtectionState
import com.example.model.VpnStatusInfo
import com.example.model.WifiDirectHotspotState
import com.example.model.ZeroConfigDiagnosticSuiteState
import com.example.network.ProxySecurityGuard
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

/**
 * Non-Root Zero-Config Hotspot Auto-Detect status strip rendered on the Gateway screen.
 * Surfaces live hotspot source, VPN protection state (including Fail-Open drop warning),
 * a quick 1-tap Diagnostics trigger, and full setup drawer access.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZeroConfigStatusStrip(
    enabled: Boolean,
    gatewayRunning: Boolean,
    topology: HotspotTopologySnapshot = HotspotTopologySnapshot(),
    onToggleZeroConfig: (Boolean) -> Unit,
    onQuickDiagnose: () -> Unit = {},
    onOpenSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isFallbackWarning = enabled && gatewayRunning &&
        topology.vpnProtectionState == VpnProtectionState.FALLBACK_UNPROTECTED
    val isProtectedLive = enabled && gatewayRunning &&
        topology.vpnProtectionState == VpnProtectionState.PROTECTED

    val accent by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
            isFallbackWarning -> RelayTheme.semanticColors.warning
            isProtectedLive -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.secondary
        },
        label = "zeroConfigAccent"
    )

    val container by animateColorAsState(
        targetValue = when {
            !enabled -> MaterialTheme.colorScheme.surfaceContainer
            isFallbackWarning -> RelayTheme.semanticColors.warningContainer.copy(alpha = 0.55f)
            isProtectedLive -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
            else -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.36f)
        },
        label = "zeroConfigContainer"
    )

    val badgeLabel = when {
        !enabled -> "OFF"
        !gatewayRunning -> "QUEUED"
        isFallbackWarning -> "NORMAL NET"
        isProtectedLive -> "VPN LIVE"
        else -> "AUTO-DETECT"
    }

    val statusLine = when {
        !enabled -> "Manual mode (OFF) — turn on here or in Config -> Zero-Net Config."
        !gatewayRunning -> "Auto-Detect ready (${topology.activeHotspotSource.label}) — start Gateway to go live."
        isFallbackWarning -> "VPN dropped — continuing over normal ${topology.upstreamTransport} connection."
        isProtectedLive && topology.hasActiveHotspotAp ->
            "Sharing VPN (${topology.vpnInterfaceName ?: "tun0"}) via ${topology.activeHotspotSource.label} (${topology.resolvedGatewayIp})"
        isProtectedLive ->
            "VPN active (${topology.vpnInterfaceName ?: "tun0"}) — start Wi-Fi Direct or System Hotspot to share."
        else -> "Auto-Detect active (${topology.activeHotspotSource.label}) • ${topology.resolvedGatewayIp}"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onOpenSheet)
            .testTag("zero_config_status_strip"),
        shape = MaterialTheme.shapes.medium,
        color = container,
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled) accent.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                            imageVector = if (isFallbackWarning) Icons.Rounded.WarningAmber else Icons.Rounded.AutoAwesome,
                            contentDescription = stringResource(R.string.cd_zero_config_hotspot),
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
                            text = stringResource(R.string.zero_config_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        ProtocolPill(
                            label = badgeLabel,
                            containerColor = accent.copy(alpha = 0.18f),
                            contentColor = accent
                        )
                    }
                    Text(
                        text = statusLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Switch(
                    checked = enabled,
                    onCheckedChange = onToggleZeroConfig,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("gateway_zero_config_switch"),
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
            }

            AnimatedVisibility(visible = enabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val apLabel = if (topology.hasActiveHotspotAp) {
                            "${topology.activeHotspotSource.label} • ${topology.hotspotInterfaceName ?: topology.resolvedGatewayIp}"
                        } else {
                            "NO HOTSPOT AP"
                        }
                        ProtocolPill(
                            label = apLabel,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (topology.hasActiveHotspotAp) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        if (topology.udpBeaconActive || topology.wpadMdnsActive) {
                            ProtocolPill(
                                label = "BEACON + WPAD",
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onQuickDiagnose)
                                .testTag("strip_quick_diagnose_button"),
                            shape = RoundedCornerShape(8.dp),
                            color = accent.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NetworkCheck,
                                    contentDescription = stringResource(R.string.action_run_one_tap_diagnostics),
                                    tint = accent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = stringResource(R.string.action_quick_diagnose),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Setup",
                                style = MaterialTheme.typography.labelMedium,
                                color = accent
                            )
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = "Open Auto-Connect status sheet",
                                tint = accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Streamlined Non-Root Auto-Connect, Auto-Detect & One-Tap Diagnostics ModalBottomSheet.
 * Removes root/iptables clutter and focuses entirely on real non-root Android VPN hotspot sharing:
 * - Fail-Open VPN drop warning banner
 * - Live 4-stage Auto-Detect topology pipeline + periodic local proxy health monitor
 * - Unified 6-stage One-Tap Diagnostics panel with inline Fix actions
 * - Non-root VPN sharing controls (VPN socket pinning, WPAD/mDNS discovery, Kill Switch opt-in)
 * - Dual QR + 4-platform zero-typing guest onboarding
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AutoConnectStatusSheet(
    config: GatewayConfig,
    gatewayStatus: GatewayStatus,
    lanIp: String,
    vpnStatus: VpnStatusInfo,
    topology: HotspotTopologySnapshot = HotspotTopologySnapshot(),
    diagnosticSuite: ZeroConfigDiagnosticSuiteState = ZeroConfigDiagnosticSuiteState(),
    proxyHealthState: LocalProxyHealthState = LocalProxyHealthState(),
    wifiDirectState: WifiDirectHotspotState = WifiDirectHotspotState(),
    lastClientSeen: ConnectedClient? = null,
    onToggleZeroConfig: (Boolean) -> Unit,
    onToggleBindOutboundToVpn: (Boolean) -> Unit = {},
    onToggleWpadMdns: (Boolean) -> Unit,
    onToggleLocalProxyHealthMonitor: (Boolean) -> Unit = {},
    onToggleLoopbackIsolation: (Boolean) -> Unit = {},
    onToggleKillSwitch: (Boolean) -> Unit = {},
    onRunOneTapDiagnostics: () -> Unit = {},
    onApplyDiagnosticFix: (DiagnosticFixAction) -> Unit = {},
    onRecheckVpn: () -> Unit = {},
    onOpenVpnSettings: () -> Unit = {},
    onCopy: (label: String, value: String) -> Unit,
    onShareSetupLink: (url: String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedDeviceTab by remember { mutableStateOf(0) } // 0=Android, 1=iOS/Mac, 2=PC/Laptop, 3=TV/Console
    var showWifiJoinQr by remember(wifiDirectState.isActive) { mutableStateOf(wifiDirectState.isActive) }

    val gatewayRunning = gatewayStatus == GatewayStatus.RUNNING
    val effectiveIp = topology.resolvedGatewayIp.ifBlank { lanIp }
    val setupPortalUrl = "http://$effectiveIp:${config.httpPort}/setup"
    val pacUrl = "http://$effectiveIp:${config.httpPort}/proxy.pac"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 18.dp, vertical = 4.dp)
                .testTag("auto_connect_status_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Sheet Header + Master Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.WifiTethering,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.zero_config_sheet_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Non-Root Auto-Detect • VPN-Pinned Proxy & Discovery",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = config.zeroConfigEnabled,
                    onCheckedChange = onToggleZeroConfig,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("sheet_zero_config_switch"),
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary
                    )
                )
            }

            // Fail-Open VPN Warning Banner (appears automatically if phone VPN disconnects)
            VpnFailOpenWarningBanner(
                topology = topology,
                onRecheckVpn = onRecheckVpn,
                onOpenVpnSettings = onOpenVpnSettings
            )

            // 1. Live Non-Root Auto-Detect Pipeline + Automatic Proxy Health Monitor
            Surface(
                modifier = Modifier.fillMaxWidth(),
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
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "LIVE NON-ROOT AUTO-DETECT",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        val modePillColor = when (topology.vpnProtectionState) {
                            VpnProtectionState.PROTECTED -> MaterialTheme.colorScheme.primary
                            VpnProtectionState.FALLBACK_UNPROTECTED -> RelayTheme.semanticColors.warning
                            VpnProtectionState.KILL_SWITCH_BLOCKING -> MaterialTheme.colorScheme.error
                            VpnProtectionState.IDLE_NO_VPN -> MaterialTheme.colorScheme.secondary
                        }
                        ProtocolPill(
                            label = topology.vpnProtectionState.badge,
                            containerColor = modePillColor.copy(alpha = 0.16f),
                            contentColor = modePillColor
                        )
                    }

                    val isChaining = config.hasUpstreamVpnProxyConfigured
                    val isVpnProtected = vpnStatus.isVpnActive || isChaining
                    PipelineStepRow(
                        step = "1",
                        title = if (isChaining && !vpnStatus.isVpnActive) "Upstream VPN Proxy" else "External Phone VPN",
                        detail = when {
                            vpnStatus.isVpnActive && isChaining ->
                                "${vpnStatus.vpnInterfaceName ?: "tun0"} + Chaining (${config.upstreamVpnHost})"
                            vpnStatus.isVpnActive ->
                                "${vpnStatus.vpnInterfaceName ?: "tun0"} • ${if (config.bindOutboundToVpn) "Outbound sockets pinned" else "Default OS route"}"
                            isChaining ->
                                "Chaining via ${config.upstreamVpnHost} (${listOfNotNull(
                                    config.upstreamVpnSocksPort?.let { "SOCKS5 :$it" },
                                    config.upstreamVpnHttpPort?.let { "HTTP :$it" }
                                ).joinToString(" / ")})"
                            else ->
                                "No VPN (${vpnStatus.upstreamTransport}) • ${if (config.requireVpnKillSwitch) "Kill Switch blocking" else "Fail-Open active"}"
                        },
                        isHealthy = (vpnStatus.isVpnActive && config.bindOutboundToVpn) || isChaining,
                        isWarning = !isVpnProtected && !config.requireVpnKillSwitch
                    )
                    PipelineStepRow(
                        step = "2",
                        title = "Hotspot / Wi-Fi Direct AP",
                        detail = if (topology.hasActiveHotspotAp) {
                            "${topology.activeHotspotSource.label} (${topology.hotspotInterfaceName ?: "ap0"} -> $effectiveIp)"
                        } else {
                            "Waiting for Wi-Fi Direct AP or Android Hotspot (LAN: $effectiveIp)"
                        },
                        isHealthy = topology.hasActiveHotspotAp
                    )
                    PipelineStepRow(
                        step = "3",
                        title = "Local Proxy & Loopback Isolation",
                        detail = if (gatewayRunning && config.httpEnabled) {
                            val isoLabel = if (config.loopbackIsolationEnabled) "Loopback Isolation ON" else "Loopback Isolation OFF"
                            "HTTP :${config.httpPort} • SOCKS5 :${config.socksPort} • DoH :${config.dnsPort} • $isoLabel"
                        } else {
                            "Start RelayGate Gateway to bind local proxy bridges"
                        },
                        isHealthy = gatewayRunning && (
                            !config.localProxyHealthMonitorEnabled || proxyHealthState.status == ProxyHealthStatus.HEALTHY
                        )
                    )
                    PipelineStepRow(
                        step = "4",
                        title = "LAN Auto-Discovery Stack",
                        detail = buildString {
                            append(if (topology.pacEndpointActive) "PAC/QR Live" else "PAC Standby")
                            append(" • ")
                            append(if (topology.udpBeaconActive) "UDP Beacon Live" else "Beacon Off")
                            append(" • ")
                            append(if (topology.wpadMdnsActive) "mDNS Live" else "mDNS Off")
                        },
                        isHealthy = gatewayRunning && topology.pacEndpointActive && (topology.udpBeaconActive || topology.wpadMdnsActive)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    LocalProxyHealthMonitorCard(
                        state = proxyHealthState
                    )
                }
            }

            // 2. Unified 6-Stage One-Tap Diagnostics Panel with Inline Fix Actions
            OneTapDiagnosticsPanel(
                state = diagnosticSuite,
                onRunDiagnostics = onRunOneTapDiagnostics,
                onApplyFix = onApplyDiagnosticFix
            )

            // 3. Streamlined Non-Root VPN Sharing Controls (No root/iptables clutter)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "NON-ROOT VPN SHARING CONTROLS",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    CaptureToggleRow(
                        title = "Pin Outbound Traffic to Active VPN",
                        subtitle = "Binds proxy & DoH sockets directly to your phone's active VPN interface",
                        checked = config.bindOutboundToVpn,
                        testTag = "sheet_toggle_vpn_pin",
                        onCheckedChange = onToggleBindOutboundToVpn
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CaptureToggleRow(
                        title = "WPAD & mDNS LAN Auto-Discovery",
                        subtitle = "Broadcasts _wpad._tcp and answers local wpad DNS queries automatically (Manual opt-in)",
                        checked = config.wpadMdnsEnabled,
                        testTag = "toggle_wpad_mdns",
                        onCheckedChange = onToggleWpadMdns
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CaptureToggleRow(
                        title = "Local Proxy Health Monitor",
                        subtitle = "Periodically pings 127.0.0.1:${config.httpPort} every 5s while Gateway is running (Manual opt-in)",
                        checked = config.localProxyHealthMonitorEnabled,
                        testTag = "sheet_toggle_local_proxy_monitor",
                        onCheckedChange = onToggleLocalProxyHealthMonitor
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CaptureToggleRow(
                        title = "Loopback & Self-Proxy Isolation",
                        subtitle = "Blocks recursive self-proxy loops to RelayGate ports and hides loopback probes from clients",
                        checked = config.loopbackIsolationEnabled,
                        testTag = "sheet_toggle_loopback_isolation",
                        onCheckedChange = onToggleLoopbackIsolation
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    CaptureToggleRow(
                        title = "Block Hotspot If VPN Drops (Kill Switch)",
                        subtitle = if (config.requireVpnKillSwitch) {
                            "Strict mode: blocks hotspot traffic until phone VPN or Upstream VPN Chaining is active"
                        } else {
                            "OFF (Recommended): warns you on VPN drop while keeping normal connection alive"
                        },
                        checked = config.requireVpnKillSwitch,
                        testTag = "sheet_toggle_kill_switch",
                        onCheckedChange = onToggleKillSwitch
                    )
                }
            }

            // 4. Guest Auto-Config & Dual QR Onboarding
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f))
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
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.QrCode2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "ZERO-TYPING GUEST ONBOARDING",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (topology.wpadMdnsActive) {
                            ProtocolPill(
                                label = "mDNS LIVE",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Text(
                        text = "Pick your guest device below. Android devices connect with 1 tap in Client Mode (auto-discovered via UDP beacon); iOS, laptops, TVs, and consoles use the verified gateway below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (config.authEnabled) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = RelayTheme.semanticColors.warningContainer.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, RelayTheme.semanticColors.warning.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = "Proxy Authentication is ON — 1-Tap Client Mode & zero-typing guest onboarding require Proxy Auth OFF in Config.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp)
                            )
                        }
                    }

                    // Live Client Reachability Verification Pill
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (lastClientSeen != null) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = BorderStroke(
                            1.dp,
                            if (lastClientSeen != null) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.outlineVariant
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            StatusPulseDot(isActive = lastClientSeen != null)
                            Text(
                                text = if (lastClientSeen != null) {
                                    "Client Verified: ${lastClientSeen.ipAddress} (${lastClientSeen.hostname ?: lastClientSeen.deviceType.label})"
                                } else {
                                    "Waiting for first client hit on $effectiveIp:${config.httpPort}…"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily
                                ),
                                color = if (lastClientSeen != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    // 4-Tab Device Setup Guide
                    val deviceTabs = listOf("Android", "iOS / Mac", "PC / Laptop", "TV / Console")
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        deviceTabs.forEachIndexed { idx, label ->
                            val selected = selectedDeviceTab == idx
                            Surface(
                                modifier = Modifier
                                    .heightIn(min = 44.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selectedDeviceTab = idx }
                                    .testTag("device_guide_tab_$idx"),
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) MaterialTheme.colorScheme.secondary
                                    else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.secondary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            when (selectedDeviceTab) {
                                0 -> {
                                    Text(
                                        text = "Android Phone / Tablet (Zero Proxy Typing)",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "1. Join this phone's Wi-Fi Direct Hotspot (scan Join Wi-Fi QR) or System Hotspot.\n2. Open RelayGate on the other Android device -> switch top pill to Client Mode.\n3. Tap Connect — host is auto-discovered and all traffic routes through your VPN.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                1 -> {
                                    Text(
                                        text = "iPhone / iPad / Mac (1-Scan Profile)",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "1. Join Wi-Fi Direct Hotspot, then scan Setup Portal QR -> tap Download .mobileconfig.\n2. Or Wi-Fi -> (i) -> Configure Proxy -> Automatic -> paste PAC URL below.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                2 -> {
                                    Text(
                                        text = "Windows / Linux Laptop",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "1. Connect to Wi-Fi Direct Hotspot (${wifiDirectState.ssid ?: "or System Hotspot"}).\n2. Settings -> Network Proxy -> Automatic Setup -> paste PAC URL (or Manual Proxy $effectiveIp port ${config.httpPort}).",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                else -> {
                                    Text(
                                        text = "Smart TV / PS5 / Xbox / Nintendo Switch",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "1. Connect TV/Console to Wi-Fi Direct Hotspot (or System Hotspot).\n2. In Wi-Fi Advanced / Proxy Settings -> Manual Proxy:\n   Server: $effectiveIp    Port: ${config.httpPort}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    // Dual QR Toggle when Wi-Fi Direct AP is live
                    if (wifiDirectState.isActive) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showWifiJoinQr = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("qr_mode_wifi_join"),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (showWifiJoinQr) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Text(
                                    text = "1. Join Wi-Fi QR",
                                    color = if (showWifiJoinQr) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = { showWifiJoinQr = false },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("qr_mode_setup_portal"),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (!showWifiJoinQr) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Text(
                                    text = "2. Proxy Setup QR",
                                    color = if (!showWifiJoinQr) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    val activeQrContent = if (showWifiJoinQr && wifiDirectState.isActive) {
                        ProxySecurityGuard.buildWifiJoinQrPayload(
                            wifiDirectState.ssid.orEmpty(),
                            wifiDirectState.passphrase.orEmpty()
                        )
                    } else {
                        setupPortalUrl
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        QrCodeCanvas(
                            content = activeQrContent,
                            contentDescriptionText = if (showWifiJoinQr && wifiDirectState.isActive) {
                                stringResource(R.string.cd_wifi_join_qr_code)
                            } else {
                                stringResource(R.string.cd_setup_qr_code)
                            },
                            size = 136.dp,
                            modifier = Modifier.testTag("setup_portal_qr_code")
                        )

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (showWifiJoinQr && wifiDirectState.isActive) {
                                    "Scan to join Wi-Fi"
                                } else {
                                    "Scan on guest phone"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (showWifiJoinQr && wifiDirectState.isActive) {
                                    "Connects camera straight to ${wifiDirectState.ssid} (IP ${wifiDirectState.groupOwnerIp})."
                                } else {
                                    "Opens RelayGate's local setup page with 1-tap PAC copy and Apple .mobileconfig profile."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(
                                onClick = { onShareSetupLink(setupPortalUrl) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("share_setup_portal_button"),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Share Portal Link", maxLines = 1)
                            }
                        }
                    }

                    CopyableEndpointBar(
                        label = "VERIFIED PROXY HOST : PORT",
                        value = "$effectiveIp:${config.httpPort}",
                        onCopy = { onCopy("Proxy Host:Port", "$effectiveIp:${config.httpPort}") },
                        testTag = "copy_sheet_host_port"
                    )
                    CopyableEndpointBar(
                        label = "SETUP PORTAL URL",
                        value = setupPortalUrl,
                        onCopy = { onCopy("Setup Portal URL", setupPortalUrl) },
                        testTag = "copy_setup_portal_url"
                    )
                    CopyableEndpointBar(
                        label = "WPAD / PAC AUTO-CONFIG URL",
                        value = pacUrl,
                        onCopy = { onCopy("PAC Auto-Config URL", pacUrl) },
                        testTag = "copy_sheet_pac_url"
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun PipelineStepRow(
    step: String,
    title: String,
    detail: String,
    isHealthy: Boolean,
    isWarning: Boolean = false
) {
    val badgeBg = when {
        isHealthy -> MaterialTheme.colorScheme.primaryContainer
        isWarning -> RelayTheme.semanticColors.warningContainer.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val badgeFg = when {
        isHealthy -> MaterialTheme.colorScheme.primary
        isWarning -> RelayTheme.semanticColors.onWarningContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = badgeBg,
            modifier = Modifier.size(26.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = step,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = badgeFg
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = when {
                isHealthy -> Icons.Rounded.CheckCircle
                isWarning -> Icons.Rounded.WarningAmber
                else -> Icons.Rounded.Lan
            },
            contentDescription = null,
            tint = badgeFg,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun CaptureToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag(testTag),
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary
            )
        )
    }
}
