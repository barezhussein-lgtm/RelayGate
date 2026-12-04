package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.model.AppRole
import com.example.model.ClientTunnelStatus
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayStatus
import com.example.network.GatewayTelemetryStore
import com.example.network.WifiDirectHotspotManager
import com.example.service.TrustedHotspotHandshakeService
import com.example.ui.screens.ClientModeDashboard
import com.example.ui.screens.ClientsScreen
import com.example.ui.screens.ConfigScreen
import com.example.ui.screens.DnsTrafficScreen
import com.example.ui.screens.DohProvidersScreen
import com.example.ui.screens.GatewayScreen
import com.example.ui.screens.GuideScreen
import com.example.ui.screens.SettingsCategory
import kotlinx.coroutines.launch

const val ROUTE_GATEWAY = "gateway"
const val ROUTE_CLIENTS = "clients"
const val ROUTE_DNS = "dns_traffic"
const val ROUTE_CONFIG = "config"
const val ROUTE_GUIDE = "guide"
const val ROUTE_DOH_PROVIDERS = "doh_providers"

@Composable
fun RelayGateApp(
    viewModel: GatewayViewModel,
    windowSizeClass: WindowSizeClass
) {
    val config by viewModel.configState.collectAsStateWithLifecycle()
    val isOnline by viewModel.isGatewayRunningState.collectAsStateWithLifecycle()
    var showMemoryHealthDialog by remember { mutableStateOf(false) }
    var showAutoConnectSheet by remember { mutableStateOf(false) }
    var showWifiDirectQrDialog by remember { mutableStateOf(false) }
    var showAppearanceSheet by remember { mutableStateOf(false) }
    var pendingClientConnectHost by remember { mutableStateOf<DiscoveredRelayHost?>(null) }
    var pendingSettingsCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_GATEWAY
    val isClientMode = config.appRole == AppRole.CLIENT

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val showSnackbar: (String) -> Unit = remember(coroutineScope, snackbarHostState) {
        { msg ->
            coroutineScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(msg)
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            showSnackbar("Notification permission denied; foreground status may be hidden.")
        }
        viewModel.toggleGateway()
    }

    val wifiDirectPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.startWifiDirectHotspot()
            showSnackbar("Starting built-in Wi-Fi Direct Hotspot (192.168.49.1)…")
        } else {
            showSnackbar("Permission denied. Grant Nearby Wi-Fi Devices to start Wi-Fi Direct Hotspot.")
        }
    }

    val clientVpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val host = pendingClientConnectHost
        pendingClientConnectHost = null
        if (result.resultCode == Activity.RESULT_OK && host != null) {
            val selectedPorts = viewModel.configState.value.clientPortSelection
            viewModel.connectClientTunnel(host)
            showSnackbar("Connecting ${selectedPorts.shortLabel} to ${selectedPorts.endpointSummary(host)}…")
        } else {
            showSnackbar("VPN permission cancelled. Approve the dialog to route traffic automatically.")
        }
    }

    val trustedHotspotWifiPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        if (granted) {
            viewModel.triggerTrustedHotspotScanNow(showSnackbar)
        } else {
            showSnackbar("Location permission is needed on Android to read nearby Wi-Fi SSIDs.")
        }
    }

    val trustedHotspotVpnConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.triggerTrustedHotspotScanNow(showSnackbar)
            showSnackbar("VPN handshake approved — ready for automatic hotspot handshakes.")
        } else {
            showSnackbar("VPN approval cancelled. Approve VPN to let auto-handshake start the tunnel.")
        }
    }

    val onToggleWifiDirectWithPermission: (Boolean) -> Unit = remember(viewModel, context, showSnackbar, wifiDirectPermissionLauncher) {
        { enable ->
            if (enable) {
                if (WifiDirectHotspotManager.hasRequiredPermission(context)) {
                    viewModel.startWifiDirectHotspot()
                    showSnackbar("Starting built-in Wi-Fi Direct Hotspot (192.168.49.1)…")
                } else {
                    wifiDirectPermissionLauncher.launch(WifiDirectHotspotManager.requiredPermission())
                }
            } else {
                viewModel.stopWifiDirectHotspot()
                showSnackbar("Wi-Fi Direct Hotspot stopped")
            }
        }
    }

    val onOpenVpnSettings: () -> Unit = remember(context, showSnackbar) {
        {
            val opened = runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_VPN_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
                true
            }.getOrDefault(false)
            if (!opened) {
                showSnackbar("Open Android Settings -> Network & Internet -> VPN")
            }
        }
    }

    val onClientToggleConnect: (DiscoveredRelayHost?) -> Unit = remember(viewModel, context, showSnackbar, clientVpnPermissionLauncher, onOpenVpnSettings) {
        { targetHost ->
            val selectedPorts = viewModel.configState.value.clientPortSelection
            val clientState = viewModel.clientTunnelState.value
            val isActiveOrWaiting = clientState.isConnected ||
                clientState.isReconnecting ||
                clientState.isWaitingForHost ||
                clientState.status == ClientTunnelStatus.CONNECTING
            if (isActiveOrWaiting && clientState.isAlwaysOn) {
                showSnackbar("Always-On VPN is controlled by Android Settings — disable Always-On there to disconnect.")
                onOpenVpnSettings()
            } else if (isActiveOrWaiting) {
                viewModel.disconnectClientTunnel()
                showSnackbar("Client Mode tunnel disconnected")
            } else if (targetHost == null) {
                viewModel.scanForRelayHosts()
                showSnackbar("Scanning Wi-Fi Direct & hotspot gateway for RelayGate Host…")
            } else if (targetHost.hasBlockingIssueFor(selectedPorts)) {
                showSnackbar(
                    targetHost.compatibilityWarningFor(selectedPorts)
                        ?: "Host configuration is incompatible with ${selectedPorts.shortLabel}."
                )
            } else {
                val prepareIntent = runCatching { VpnService.prepare(context) }.getOrNull()
                if (prepareIntent != null) {
                    pendingClientConnectHost = targetHost
                    clientVpnPermissionLauncher.launch(prepareIntent)
                } else {
                    viewModel.connectClientTunnel(targetHost)
                    showSnackbar("Connecting ${selectedPorts.shortLabel} to ${selectedPorts.endpointSummary(targetHost)}…")
                }
            }
        }
    }

    val onToggleGatewayWithPermission: () -> Unit = remember(viewModel, context, notificationPermissionLauncher) {
        {
            val currentStatus = GatewayTelemetryStore.telemetry.value.status
            val currentlyStopped = currentStatus == GatewayStatus.STOPPED ||
                currentStatus == GatewayStatus.ERROR
            if (currentlyStopped && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    viewModel.toggleGateway()
                }
            } else {
                viewModel.toggleGateway()
            }
        }
    }

    val onCopyEndpoint: (String, String) -> Unit = remember(context, showSnackbar) {
        { label, value ->
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
            showSnackbar("Copied $label: $value")
        }
    }

    val onOpenHotspotSettings: () -> Unit = remember(context, showSnackbar) {
        {
            val opened = runCatching {
                val tetherIntent = Intent(Intent.ACTION_MAIN).apply {
                    setClassName("com.android.settings", "com.android.settings.TetherSettings")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(tetherIntent)
                true
            }.getOrElse {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_WIRELESS_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    true
                }.getOrDefault(false)
            }
            if (!opened) {
                showSnackbar("Open Android Settings -> Network & Internet -> Hotspot")
            }
        }
    }

    val onOpenBatterySettings: () -> Unit = remember(context, showSnackbar) {
        {
            val opened = runCatching {
                val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(appDetailsIntent)
                true
            }.getOrElse {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    true
                }.getOrDefault(false)
            }
            if (opened) {
                showSnackbar("Tap Battery -> Unrestricted so RelayGate stays active with screen off")
            } else {
                showSnackbar("Open Settings -> Apps -> RelayGate -> Battery -> Unrestricted")
            }
        }
    }

    val onShareConfig: () -> Unit = remember(viewModel, context) {
        {
            val lanIp = viewModel.displayLanIpState.value
            val cfg = viewModel.configState.value
            val shareBody = buildString {
                appendLine("RelayGate VPN Hotspot Proxy")
                appendLine("LAN Host: $lanIp")
                if (cfg.httpEnabled) {
                    appendLine("HTTPS/HTTP Proxy: $lanIp:${cfg.httpPort}")
                    appendLine("Auto-Config PAC: http://$lanIp:${cfg.httpPort}/proxy.pac")
                }
                if (cfg.socksEnabled) {
                    appendLine("SOCKS5 Proxy: socks5h://$lanIp:${cfg.socksPort}")
                }
                if (cfg.dnsEnabled) {
                    appendLine("Private DNS (DoH): $lanIp:${cfg.dnsPort} (${cfg.effectiveDohDisplayName()})")
                }
                if (cfg.proxyDnsViaDoh) {
                    appendLine("Force DoH: Enabled (Encrypted before routing)")
                }
            }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "RelayGate Hotspot Proxy Config")
                putExtra(Intent.EXTRA_TEXT, shareBody)
            }
            context.startActivity(Intent.createChooser(sendIntent, "Share RelayGate Config"))
        }
    }

    val navigateTo: (String) -> Unit = remember(navController) {
        { route ->
            navController.navigate(route) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    val openDohProviders: () -> Unit = remember(navController) {
        {
            navController.navigate(ROUTE_DOH_PROVIDERS) {
                launchSingleTop = true
            }
        }
    }

    val openSettingsCategory: (SettingsCategory) -> Unit = remember(navController, navigateTo) {
        { category ->
            pendingSettingsCategory = category
            navigateTo(ROUTE_CONFIG)
        }
    }

    // Enforce Client Mode role scoping: redirect Host-only routes back to Tunnel dashboard
    LaunchedEffect(isClientMode, currentRoute) {
        if (isClientMode && (currentRoute == ROUTE_CLIENTS || currentRoute == ROUTE_DNS)) {
            navController.navigate(ROUTE_GATEWAY) {
                popUpTo(navController.graph.findStartDestination().id) {
                    inclusive = false
                }
                launchSingleTop = true
            }
        }
    }

    val onSelectRole: (AppRole) -> Unit = remember(viewModel, showSnackbar) {
        { role ->
            viewModel.setAppRole(role)
            showSnackbar(
                if (role == AppRole.CLIENT) {
                    "Client Mode: scanning for RelayGate Host phone…"
                } else {
                    "Host Gateway Mode active"
                }
            )
        }
    }
    val onClientScanHosts: () -> Unit = remember(viewModel, showSnackbar) {
        {
            viewModel.scanForRelayHosts()
            showSnackbar("Scanning Wi-Fi Direct & hotspot gateway…")
        }
    }
    val onClientSelectHost: (DiscoveredRelayHost) -> Unit = remember(viewModel, showSnackbar) {
        { host ->
            viewModel.selectDiscoveredHost(host)
            val summary = viewModel.configState.value.clientPortSelection.endpointSummary(host)
            showSnackbar("Selected RelayGate Host $summary")
        }
    }
    val onClientVerifyManualHost: (String, Int, Int, Int) -> Unit = remember(viewModel, showSnackbar) {
        { ip, http, socks, dns ->
            viewModel.verifyManualRelayHost(ip, http, socks, dns, showSnackbar)
        }
    }
    val onClientStopBackgroundWatch: () -> Unit = remember(viewModel, showSnackbar) {
        { viewModel.stopClientBackgroundWatch(showSnackbar) }
    }
    val onClientUpdatePorts: (Boolean, Boolean, Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { useHttp, useSocks, useDns ->
            viewModel.setClientPortSelection(
                useHttp = useHttp,
                useSocks = useSocks,
                useDns = useDns,
                onResult = showSnackbar
            )
        }
    }
    val onClientSelectMtu: (Int) -> Unit = remember(viewModel, showSnackbar) {
        { mtu -> viewModel.setClientMtu(mtu, showSnackbar) }
    }
    val onClientSelectDataLimitMb: (Int) -> Unit = remember(viewModel, showSnackbar) {
        { mb -> viewModel.setClientSessionDataLimitMb(mb, showSnackbar) }
    }
    val onClientToggleBlockIpv6: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setClientBlockIpv6Leaks(enabled, showSnackbar) }
    }
    val onClientToggleBypassLan: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setClientBypassLan(enabled, showSnackbar) }
    }
    val onClientToggleAutoReconnect: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setClientAutoReconnect(enabled, showSnackbar) }
    }
    val onClientToggleQuicFailover: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setClientQuicFastFailover(enabled, showSnackbar) }
    }
    val onClientToggleMeteredDataSaver: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setClientMeteredDataSaver(enabled, showSnackbar) }
    }
    val onClientSelectSplitMode: (com.example.model.ClientSplitTunnelMode) -> Unit = remember(viewModel, showSnackbar) {
        { mode -> viewModel.setClientSplitTunnelMode(mode, showSnackbar) }
    }
    val onClientClearSplitApps: () -> Unit = remember(viewModel, showSnackbar) {
        { viewModel.clearClientSplitTunnelPackages(showSnackbar) }
    }
    val onClientFlushDnsCache: () -> Unit = remember(viewModel, showSnackbar) {
        { viewModel.flushClientDnsCache(showSnackbar) }
    }
    val onClientResetStats: () -> Unit = remember(viewModel, showSnackbar) {
        { viewModel.resetClientSessionStats(showSnackbar) }
    }
    val onToggleAutoTuning: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setAutoTuningEnabled(enabled, showSnackbar) }
    }
    val onSelectAutoTuningGoal: (com.example.model.AutoTuningGoal) -> Unit = remember(viewModel, showSnackbar) {
        { goal -> viewModel.setAutoTuningGoal(goal, showSnackbar) }
    }
    val onToggleAutoTunePermissions: (Boolean?, Boolean?, Boolean?, Boolean?) -> Unit = remember(viewModel, showSnackbar) {
        { proxyQos, clientVpn, dohProvider, safetyDiscovery ->
            viewModel.setAutoTunePermissions(
                proxyQos = proxyQos,
                clientVpn = clientVpn,
                dohProvider = dohProvider,
                safetyDiscovery = safetyDiscovery,
                onResult = showSnackbar
            )
        }
    }
    val onGrantAllAutoTunePermissions: () -> Unit = remember(viewModel, showSnackbar) {
        { viewModel.grantAllAutoTunePermissions(showSnackbar) }
    }
    val onRunAutoTuningNow: () -> Unit = remember(viewModel, showSnackbar) {
        { viewModel.runAutoTuningNow(showSnackbar) }
    }
    val onSaveWifiDirectCredentials: (String, String, Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { suffix, passphrase, restartIfActive ->
            viewModel.setWifiDirectCredentials(
                ssidSuffix = suffix,
                customPassphrase = passphrase,
                restartIfActive = restartIfActive,
                onResult = showSnackbar
            )
        }
    }
    val onResetWifiDirectCredentials: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { restartIfActive ->
            viewModel.resetWifiDirectCredentialsToDefaults(
                restartIfActive = restartIfActive,
                onResult = showSnackbar
            )
        }
    }
    val onToggleHttp: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setHttpEnabled(enabled, showSnackbar) }
    }
    val onToggleSocks: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setSocksEnabled(enabled, showSnackbar) }
    }
    val onToggleDns: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setDnsEnabled(enabled, showSnackbar) }
    }
    val onRecheckVpn: () -> Unit = remember(viewModel, showSnackbar) {
        { viewModel.recheckVpnNow(showSnackbar) }
    }
    val onOpenOneTapDiagnostics: () -> Unit = remember(viewModel) {
        {
            showAutoConnectSheet = true
            viewModel.runOneTapZeroConfigDiagnostics()
        }
    }
    val onOpenMemoryHealth: () -> Unit = remember(viewModel) {
        {
            viewModel.refreshMemoryHealth()
            showMemoryHealthDialog = true
        }
    }
    val onToggleQosWithSnackbar: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled ->
            viewModel.setQosEnabled(enabled)
            showSnackbar(
                if (enabled) "Fair QoS active: Max Burst + Reserved Floor"
                else "Fair QoS paused (Raw Passthrough)"
            )
        }
    }
    val onToggleZeroConfig: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setZeroConfigEnabled(enabled, showSnackbar) }
    }
    val onOpenAutoConnectSheet: () -> Unit = remember(viewModel) {
        {
            viewModel.triggerImmediateHealthCheck()
            showAutoConnectSheet = true
        }
    }
    val onRefreshNetwork: () -> Unit = remember(viewModel, showSnackbar) {
        {
            viewModel.refreshNetworkState()
            showSnackbar("Network interfaces refreshed")
        }
    }
    val onShowWifiDirectQr: () -> Unit = remember { { showWifiDirectQrDialog = true } }
    val onToggleDeviceAccess: (String, String?) -> Unit = remember(viewModel, showSnackbar) {
        { ip, mac ->
            viewModel.toggleDeviceAccessRule(
                clientIp = ip,
                resolvedMac = mac,
                onResult = showSnackbar
            )
        }
    }

    val onGrantTrustedHotspotWifiPermission: () -> Unit = remember(trustedHotspotWifiPermissionLauncher) {
        {
            trustedHotspotWifiPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }
    val onApproveTrustedHotspotVpnConsent: () -> Unit = remember(context, viewModel, trustedHotspotVpnConsentLauncher, showSnackbar) {
        {
            val prepareIntent = runCatching { VpnService.prepare(context) }.getOrNull()
            if (prepareIntent != null) {
                trustedHotspotVpnConsentLauncher.launch(prepareIntent)
            } else {
                viewModel.triggerTrustedHotspotScanNow(showSnackbar)
            }
        }
    }
    val onToggleTrustedHotspotAutoHandshake: (Boolean) -> Unit = remember(viewModel, context, showSnackbar, onGrantTrustedHotspotWifiPermission) {
        { enabled ->
            viewModel.setTrustedHotspotAutoHandshakeEnabled(enabled, showSnackbar)
            if (enabled && !TrustedHotspotHandshakeService.hasWifiScanPermission(context)) {
                onGrantTrustedHotspotWifiPermission()
            }
        }
    }
    val onToggleTrustRelayGateDirectHotspots: (Boolean) -> Unit = remember(viewModel, showSnackbar) {
        { enabled -> viewModel.setTrustRelayGateDirectHotspots(enabled, showSnackbar) }
    }
    val onAddTrustedHotspot: (String, String?) -> Unit = remember(viewModel, showSnackbar) {
        { ssid, bssid -> viewModel.addTrustedHotspot(rawSsid = ssid, rawBssid = bssid, onResult = showSnackbar) }
    }
    val onRemoveTrustedHotspot: (com.example.model.TrustedHotspotRule) -> Unit = remember(viewModel, showSnackbar) {
        { rule -> viewModel.removeTrustedHotspot(rule, showSnackbar) }
    }
    val onScanTrustedHotspotsNow: () -> Unit = remember(viewModel, showSnackbar) {
        { viewModel.triggerTrustedHotspotScanNow(showSnackbar) }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val adaptiveSpec = remember(windowSizeClass, maxWidth, maxHeight) {
            AdaptiveLayoutSpec.from(
                windowSizeClass = windowSizeClass,
                availableWidth = maxWidth,
                availableHeight = maxHeight
            )
        }

        val navHostContent: @Composable () -> Unit = {
            NavHost(
                navController = navController,
                startDestination = ROUTE_GATEWAY,
                modifier = Modifier.fillMaxSize(),
                enterTransition = { fadeIn(animationSpec = tween(110)) },
                exitTransition = { fadeOut(animationSpec = tween(80)) },
                popEnterTransition = { fadeIn(animationSpec = tween(110)) },
                popExitTransition = { fadeOut(animationSpec = tween(80)) }
            ) {
                composable(ROUTE_GATEWAY) {
                    val powerPosture by viewModel.powerPostureState.collectAsStateWithLifecycle()
                    val dataPlaneEfficiency by viewModel.dataPlaneEfficiencyState.collectAsStateWithLifecycle()
                    if (isClientMode) {
                        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
                        val autoTuningState by viewModel.autoTuningState.collectAsStateWithLifecycle()
                        val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
                        val trustedHotspotState by viewModel.trustedHotspotState.collectAsStateWithLifecycle()
                        ClientModeDashboard(
                            clientState = clientTunnelState,
                            config = config,
                            clientPortSelection = config.clientPortSelection,
                            clientDataSettings = config.clientDataSettings,
                            hostRunning = isOnline,
                            lastSavedHostIp = config.lastClientHostIp,
                            lastSavedHttpPort = config.lastClientHttpPort,
                            lastSavedSocksPort = config.lastClientSocksPort,
                            lastSavedDnsPort = config.lastClientDnsPort,
                            onSelectRole = onSelectRole,
                            onScanHosts = onClientScanHosts,
                            onSelectHost = onClientSelectHost,
                            onToggleConnect = onClientToggleConnect,
                            onStopBackgroundWatch = onClientStopBackgroundWatch,
                            onVerifyManualHost = onClientVerifyManualHost,
                            onUpdateClientPorts = onClientUpdatePorts,
                            onFlushClientDnsCache = onClientFlushDnsCache,
                            onResetClientStats = onClientResetStats,
                            trustedHotspotState = trustedHotspotState,
                            onOpenSettingsCategory = openSettingsCategory,
                            powerPosture = powerPosture,
                            dataPlaneEfficiency = dataPlaneEfficiency,
                            adaptiveSpec = adaptiveSpec
                        )
                    } else {
                        val staticUiState by viewModel.gatewayStaticUiState.collectAsStateWithLifecycle()
                        val memoryHealth by viewModel.memoryHealth.collectAsStateWithLifecycle()
                        val hotspotTopology by viewModel.hotspotTopology.collectAsStateWithLifecycle()
                        val proxyHealthState by viewModel.proxyHealthState.collectAsStateWithLifecycle()
                        val wifiDirectState by viewModel.wifiDirectState.collectAsStateWithLifecycle()
                        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
                        val autoTuningState by viewModel.autoTuningState.collectAsStateWithLifecycle()
                        val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
                        val isIgnoringBatteryOptimizations by viewModel.isIgnoringBatteryOptimizations.collectAsStateWithLifecycle()
                        GatewayScreen(
                            uiState = staticUiState,
                            memoryHealth = memoryHealth,
                            hotspotTopology = hotspotTopology,
                            proxyHealthState = proxyHealthState,
                            wifiDirectState = wifiDirectState,
                            clientTunnelState = clientTunnelState,
                            autoTuningState = autoTuningState,
                            installedApps = installedApps,
                            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                            liveMetricsFlow = viewModel.gatewayLiveMetricsState,
                            powerPosture = powerPosture,
                            dataPlaneEfficiency = dataPlaneEfficiency,
                            adaptiveSpec = adaptiveSpec,
                            onSelectRole = onSelectRole,
                            onToggleWifiDirect = onToggleWifiDirectWithPermission,
                            onShowWifiDirectQr = onShowWifiDirectQr,
                            onSaveWifiDirectCredentials = onSaveWifiDirectCredentials,
                            onResetWifiDirectCredentials = onResetWifiDirectCredentials,
                            onShowMessage = showSnackbar,
                            onClientScanHosts = onClientScanHosts,
                            onClientSelectHost = onClientSelectHost,
                            onClientToggleConnect = onClientToggleConnect,
                            onClientVerifyManualHost = onClientVerifyManualHost,
                            onClientUpdatePorts = onClientUpdatePorts,
                            onClientSelectMtu = onClientSelectMtu,
                            onClientSelectDataLimitMb = onClientSelectDataLimitMb,
                            onClientToggleBlockIpv6 = onClientToggleBlockIpv6,
                            onClientToggleBypassLan = onClientToggleBypassLan,
                            onClientToggleAutoReconnect = onClientToggleAutoReconnect,
                            onClientToggleQuicFailover = onClientToggleQuicFailover,
                            onClientToggleMeteredDataSaver = onClientToggleMeteredDataSaver,
                            onClientSelectSplitMode = onClientSelectSplitMode,
                            onClientToggleSplitApp = viewModel::toggleClientSplitTunnelPackage,
                            onClientClearSplitApps = onClientClearSplitApps,
                            onClientLoadInstalledApps = viewModel::loadInstalledLaunchableApps,
                            onClientFlushDnsCache = onClientFlushDnsCache,
                            onClientResetStats = onClientResetStats,
                            onToggleAutoTuning = onToggleAutoTuning,
                            onSelectAutoTuningGoal = onSelectAutoTuningGoal,
                            onToggleAutoTunePermissions = onToggleAutoTunePermissions,
                            onGrantAllAutoTunePermissions = onGrantAllAutoTunePermissions,
                            onRunAutoTuningNow = onRunAutoTuningNow,
                            onSelectThemeMode = viewModel::setThemeMode,
                            onToggleMaterialYou = viewModel::setMaterialYouEnabled,
                            onToggleAmoledDarkWhenSystem = viewModel::setAmoledDarkWhenSystem,
                            onSelectRefreshRateMode = viewModel::setRefreshRateMode,
                            onToggleGateway = onToggleGatewayWithPermission,
                            onToggleHttp = onToggleHttp,
                            onToggleSocks = onToggleSocks,
                            onToggleDns = onToggleDns,
                            onCopy = onCopyEndpoint,
                            onOpenHotspotSettings = onOpenHotspotSettings,
                            onOpenVpnSettings = onOpenVpnSettings,
                            onRecheckVpn = onRecheckVpn,
                            onOpenBatterySettings = onOpenBatterySettings,
                            onOpenOneTapDiagnostics = onOpenOneTapDiagnostics,
                            onOpenSpeedTest = viewModel::openSpeedTest,
                            onOpenMemoryHealth = onOpenMemoryHealth,
                            onToggleQos = onToggleQosWithSnackbar,
                            onToggleZeroConfig = onToggleZeroConfig,
                            onOpenAutoConnectSheet = onOpenAutoConnectSheet,
                            onOpenDohProviders = openDohProviders,
                            onOpenSettingsCategory = openSettingsCategory,
                            onShareConfig = onShareConfig,
                            onRefreshNetwork = onRefreshNetwork
                        )
                    }
                }
                composable(ROUTE_CLIENTS) {
                    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                    val networkScannerState by viewModel.networkScannerState.collectAsStateWithLifecycle()
                    ClientsScreen(
                        uiState = uiState,
                        scannerState = networkScannerState,
                        adaptiveSpec = adaptiveSpec,
                        onCopy = onCopyEndpoint,
                        onSetAccessMode = viewModel::setAccessControlMode,
                        onAddAccessRule = viewModel::addAccessRule,
                        onRemoveAccessRule = viewModel::removeAccessRule,
                        onToggleDeviceAccess = onToggleDeviceAccess,
                        onBindDeviceMac = viewModel::bindDeviceMac,
                        onToggleQos = viewModel::setQosEnabled,
                        onSetClientPriority = viewModel::setClientPriority,
                        onToggleAutoScan = viewModel::setAutoNetworkScanEnabled,
                        onScanNetworkNow = viewModel::scanLocalNetworkNow,
                        onRunDiagnostics = onOpenOneTapDiagnostics,
                        onShowMessage = showSnackbar
                    )
                }
                composable(ROUTE_DNS) {
                    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                    val auditUiState by viewModel.auditUiState.collectAsStateWithLifecycle()
                    DnsTrafficScreen(
                        uiState = uiState,
                        auditUiState = auditUiState,
                        adaptiveSpec = adaptiveSpec,
                        onSelectDohProvider = viewModel::setDohProvider,
                        onSaveCustomDohUrl = viewModel::setCustomDohUrl,
                        onOpenDohProviders = openDohProviders,
                        onShowMessage = showSnackbar,
                        onToggleDnsServer = { enabled ->
                            viewModel.setDnsEnabled(enabled, showSnackbar)
                        },
                        onToggleAuditLogging = { enabled ->
                            viewModel.setAuditLoggingEnabled(enabled, showSnackbar)
                        },
                        onBenchmarkDoh = {
                            viewModel.benchmarkDohProviders(autoSelectFastest = true)
                            showSnackbar("Benchmarking all DoH providers over active tunnel…")
                        },
                        onToggleForceDoh = { enabled ->
                            viewModel.setProxyDnsViaDoh(enabled)
                            showSnackbar(
                                if (enabled) "Force DoH enabled for all connected clients"
                                else "Strict Force DoH disabled"
                            )
                        },
                        onToggleAdShield = { enabled ->
                            viewModel.setAdTrackerShield(enabled)
                            showSnackbar(
                                if (enabled) "Ad & Tracker Privacy Shield active"
                                else "Ad & Tracker Privacy Shield paused"
                            )
                        },
                        onRunDohLookup = viewModel::performDohLookup,
                        onFlushDnsCache = {
                            viewModel.flushDnsCache()
                            showSnackbar("DNS cache flushed")
                        },
                        onClearLogs = {
                            viewModel.clearLogs()
                            showSnackbar("Live session logs cleared (Audit Vault preserved)")
                        },
                        onSelectAuditRange = viewModel::setAuditTrendRange,
                        onVerifyAuditChain = {
                            viewModel.verifyAuditIntegrity()
                            showSnackbar("Verifying SHA-256 chain & AES-256-GCM tags…")
                        },
                        onExportAuditCsv = {
                            viewModel.exportAuditCsv { csv ->
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/csv"
                                    putExtra(Intent.EXTRA_SUBJECT, "RelayGate Local Security Audit Report")
                                    putExtra(Intent.EXTRA_TEXT, csv)
                                }
                                context.startActivity(
                                    Intent.createChooser(shareIntent, "Export RelayGate Audit Report")
                                )
                            }
                        },
                        onPurgeAuditVault = {
                            viewModel.purgeAuditVault {
                                showSnackbar("Local audit vault purged")
                            }
                        }
                    )
                }
                composable(ROUTE_CONFIG) {
                    val interfaces by viewModel.interfacesState.collectAsStateWithLifecycle()
                    val displayLanIp by viewModel.displayLanIpState.collectAsStateWithLifecycle()
                    val autoTuningState by viewModel.autoTuningState.collectAsStateWithLifecycle()
                    val upstreamVpnProbeState by viewModel.upstreamVpnProbeState.collectAsStateWithLifecycle()
                    val serviceReachabilityState by viewModel.serviceReachabilityState.collectAsStateWithLifecycle()
                    val wifiDirectState by viewModel.wifiDirectState.collectAsStateWithLifecycle()
                    val trustedHotspotState by viewModel.trustedHotspotState.collectAsStateWithLifecycle()
                    val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
                    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
                    val isIgnoringBatteryOptimizations by viewModel.isIgnoringBatteryOptimizations.collectAsStateWithLifecycle()
                    ConfigScreen(
                        config = config,
                        interfaces = interfaces,
                        displayLanIp = displayLanIp,
                        autoTuningState = autoTuningState,
                        upstreamVpnProbeState = upstreamVpnProbeState,
                        serviceReachabilityState = serviceReachabilityState,
                        isWifiDirectActive = wifiDirectState.isActive,
                        clientTunnelState = clientTunnelState,
                        installedApps = installedApps,
                        isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                        initialCategory = pendingSettingsCategory,
                        onConsumeInitialCategory = { pendingSettingsCategory = null },
                        adaptiveSpec = adaptiveSpec,
                        onSelectBindAddress = { ip ->
                            viewModel.setBindAddress(ip)
                            showSnackbar("Bind interface set to $ip")
                        },
                        onRefreshInterfaces = {
                            viewModel.refreshNetworkState()
                            showSnackbar("Interfaces refreshed")
                        },
                        onSavePorts = { hp, sp, dp ->
                            viewModel.setPorts(hp, sp, dp, onResult = showSnackbar)
                        },
                        onResetPorts = {
                            viewModel.resetPortsToDefaults(onResult = showSnackbar)
                        },
                        onSaveUpstreamVpn = { enabled, host, socksPort, httpPort ->
                            viewModel.setUpstreamVpnProxyConfig(
                                enabled = enabled,
                                host = host,
                                socksPort = socksPort,
                                httpPort = httpPort,
                                onResult = showSnackbar
                            )
                        },
                        onResetUpstreamVpn = {
                            viewModel.resetUpstreamVpnProxyToDefaults(onResult = showSnackbar)
                        },
                        onTestUpstreamVpn = viewModel::testUpstreamVpnPorts,
                        onSaveWifiDirectCredentials = { suffix, passphrase, restartIfActive ->
                            viewModel.setWifiDirectCredentials(
                                ssidSuffix = suffix,
                                customPassphrase = passphrase,
                                restartIfActive = restartIfActive,
                                onResult = showSnackbar
                            )
                        },
                        onResetWifiDirectCredentials = { restartIfActive ->
                            viewModel.resetWifiDirectCredentialsToDefaults(
                                restartIfActive = restartIfActive,
                                onResult = showSnackbar
                            )
                        },
                        onToggleForceDoh = viewModel::setProxyDnsViaDoh,
                        onToggleBindOutboundToVpn = viewModel::setBindOutboundToVpn,
                        onToggleKillSwitch = viewModel::setRequireVpnKillSwitch,
                        onToggleAdShield = viewModel::setAdTrackerShield,
                        onAddBlockedDomain = viewModel::addCustomBlockedDomain,
                        onRemoveBlockedDomain = viewModel::removeCustomBlockedDomain,
                        onAddDomainRule = viewModel::addDomainRoutingRule,
                        onRemoveDomainRule = viewModel::removeDomainRoutingRule,
                        onToggleDomainRuleAction = viewModel::toggleDomainRoutingRuleAction,
                        onCheckSpeedtestServices = viewModel::runSpeedtestServiceReachabilityCheck,
                        onToggleSpeedtestPreset = { preset ->
                            viewModel.toggleSpeedtestBypassPreset(preset, showSnackbar)
                        },
                        onSetAccessMode = viewModel::setAccessControlMode,
                        onAddAccessRule = viewModel::addAccessRule,
                        onRemoveAccessRule = viewModel::removeAccessRule,
                        onSaveAuth = { enabled, user, pass ->
                            viewModel.setAuthSettings(enabled, user, pass, showSnackbar)
                        },
                        onSaveCustomDohUrl = viewModel::setCustomDohUrl,
                        onOpenDohProviders = openDohProviders,
                        onSelectThemeMode = viewModel::setThemeMode,
                        onToggleMaterialYou = viewModel::setMaterialYouEnabled,
                        onToggleAmoledDarkWhenSystem = viewModel::setAmoledDarkWhenSystem,
                        onSelectRefreshRateMode = viewModel::setRefreshRateMode,
                        onToggleQos = viewModel::setQosEnabled,
                        onSelectThroughputProfile = viewModel::setThroughputProfile,
                        onToggleZeroConfig = { enabled ->
                            viewModel.setZeroConfigEnabled(enabled, showSnackbar)
                        },
                        onToggleWpadMdns = viewModel::setWpadMdnsEnabled,
                        onToggleLocalProxyHealthMonitor = { enabled ->
                            viewModel.setLocalProxyHealthMonitorEnabled(enabled, showSnackbar)
                        },
                        onToggleDns = { enabled ->
                            viewModel.setDnsEnabled(enabled, showSnackbar)
                        },
                        onToggleAuditLogging = { enabled ->
                            viewModel.setAuditLoggingEnabled(enabled, showSnackbar)
                        },
                        onToggleAutoNetworkScan = viewModel::setAutoNetworkScanEnabled,
                        onDisableAllOptionalModules = {
                            viewModel.disableAllOptionalModules(showSnackbar)
                        },
                        onToggleAutoTuning = { enabled ->
                            viewModel.setAutoTuningEnabled(enabled, showSnackbar)
                        },
                        onSelectAutoTuningGoal = { goal ->
                            viewModel.setAutoTuningGoal(goal, showSnackbar)
                        },
                        onToggleAutoTunePermissions = { proxyQos, clientVpn, dohProvider, safetyDiscovery ->
                            viewModel.setAutoTunePermissions(
                                proxyQos = proxyQos,
                                clientVpn = clientVpn,
                                dohProvider = dohProvider,
                                safetyDiscovery = safetyDiscovery,
                                onResult = showSnackbar
                            )
                        },
                        onGrantAllAutoTunePermissions = {
                            viewModel.grantAllAutoTunePermissions(showSnackbar)
                        },
                        onRunAutoTuningNow = {
                            viewModel.runAutoTuningNow(showSnackbar)
                        },
                        onToggleLoopbackIsolation = { enabled ->
                            viewModel.setLoopbackIsolationEnabled(enabled, showSnackbar)
                        },
                        onSetDohBackupFailover = { enabled, backupProvider ->
                            viewModel.setDohBackupFailover(
                                enabled = enabled,
                                backupProvider = backupProvider,
                                onResult = showSnackbar
                            )
                        },
                        onSetIdleStandbyMinutes = { minutes ->
                            viewModel.setIdleStandbyMinutes(
                                minutes = minutes,
                                onResult = showSnackbar
                            )
                        },
                        trustedHotspotState = trustedHotspotState,
                        onToggleTrustedHotspotAutoHandshake = onToggleTrustedHotspotAutoHandshake,
                        onToggleTrustRelayGateDirectHotspots = onToggleTrustRelayGateDirectHotspots,
                        onAddTrustedHotspot = onAddTrustedHotspot,
                        onRemoveTrustedHotspot = onRemoveTrustedHotspot,
                        onScanTrustedHotspotsNow = onScanTrustedHotspotsNow,
                        onGrantTrustedHotspotWifiPermission = onGrantTrustedHotspotWifiPermission,
                        onApproveTrustedHotspotVpnConsent = onApproveTrustedHotspotVpnConsent,
                        onUpdateClientPorts = onClientUpdatePorts,
                        onSelectClientMtu = onClientSelectMtu,
                        onSelectClientDataLimitMb = onClientSelectDataLimitMb,
                        onToggleClientBlockIpv6 = onClientToggleBlockIpv6,
                        onToggleClientBypassLan = onClientToggleBypassLan,
                        onToggleClientAutoReconnect = onClientToggleAutoReconnect,
                        onToggleClientQuicFailover = onClientToggleQuicFailover,
                        onToggleClientMeteredDataSaver = onClientToggleMeteredDataSaver,
                        onSelectClientSplitMode = onClientSelectSplitMode,
                        onToggleClientSplitApp = viewModel::toggleClientSplitTunnelPackage,
                        onClearClientSplitApps = onClientClearSplitApps,
                        onLoadInstalledApps = viewModel::loadInstalledLaunchableApps,
                        onOpenAndroidVpnSettings = onOpenVpnSettings,
                        onOpenBatterySettings = onOpenBatterySettings,
                        onShowMessage = showSnackbar
                    )
                }
                composable(ROUTE_GUIDE) {
                    GuideScreen(
                        isClientMode = isClientMode,
                        onJumpToGateway = { navigateTo(ROUTE_GATEWAY) },
                        onJumpToMonitor = { navigateTo(ROUTE_CLIENTS) },
                        onJumpToConfig = { navigateTo(ROUTE_CONFIG) },
                        adaptiveSpec = adaptiveSpec
                    )
                }
                composable(
                    route = ROUTE_DOH_PROVIDERS,
                    enterTransition = {
                        slideInHorizontally(
                            initialOffsetX = { it / 6 },
                            animationSpec = tween(160)
                        ) + fadeIn(tween(150))
                    },
                    exitTransition = { fadeOut(tween(100)) },
                    popEnterTransition = { fadeIn(tween(130)) },
                    popExitTransition = {
                        slideOutHorizontally(
                            targetOffsetX = { it / 6 },
                            animationSpec = tween(140)
                        ) + fadeOut(tween(130))
                    }
                ) {
                    val dohDiagnostics by viewModel.dohDiagnosticState.collectAsStateWithLifecycle()
                    val dnsStats by viewModel.dnsStatsSummaryState.collectAsStateWithLifecycle()
                    DohProvidersScreen(
                        config = config,
                        diagnostics = dohDiagnostics,
                        dnsStats = dnsStats,
                        onNavigateBack = {
                            if (!navController.popBackStack()) {
                                navigateTo(ROUTE_GATEWAY)
                            }
                        },
                        onSelectBuiltInProvider = { provider ->
                            viewModel.setDohProvider(provider)
                            showSnackbar("Active DoH switched to ${provider.displayName}")
                        },
                        onSelectCustomProvider = { id ->
                            viewModel.selectCustomDohProvider(id, showSnackbar)
                        },
                        onAddCustomProvider = { name, url, bootIps, note, activate ->
                            viewModel.addCustomDohProvider(
                                name = name,
                                url = url,
                                bootstrapIpsRaw = bootIps,
                                note = note,
                                activateImmediately = activate,
                                onResult = showSnackbar
                            )
                        },
                        onRemoveCustomProvider = { id ->
                            viewModel.removeCustomDohProvider(id, showSnackbar)
                        },
                        onBenchmarkAll = {
                            viewModel.benchmarkDohProviders(autoSelectFastest = true)
                            showSnackbar("Benchmarking all DoH providers over active tunnel…")
                        },
                        onTestEndpoint = { url, name, bootIps ->
                            viewModel.testDohEndpointUrl(url, name, bootIps)
                        },
                        onClearEndpointTest = viewModel::clearEndpointTestResult,
                        onToggleForceDoh = { enabled ->
                            viewModel.setProxyDnsViaDoh(enabled)
                            showSnackbar(
                                if (enabled) "Strict Force DoH enabled"
                                else "Strict Force DoH disabled"
                            )
                        },
                        onToggleAdShield = { enabled ->
                            viewModel.setAdTrackerShield(enabled)
                            showSnackbar(
                                if (enabled) "Ad & Tracker Privacy Shield active"
                                else "Ad & Tracker Privacy Shield paused"
                            )
                        },
                        onFlushDnsCache = {
                            viewModel.flushDnsCache()
                            showSnackbar("DNS cache flushed")
                        },
                        adaptiveSpec = adaptiveSpec
                    )
                }
            }
        }

        val showTopBar = currentRoute != ROUTE_DOH_PROVIDERS &&
            adaptiveSpec.navigationType != AdaptiveNavigationType.PERMANENT_DRAWER
        val showBottomBar = currentRoute != ROUTE_DOH_PROVIDERS &&
            adaptiveSpec.navigationType == AdaptiveNavigationType.BOTTOM_BAR

        val scaffoldContentInsets = when {
            !showTopBar -> WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)
            showBottomBar -> WindowInsets(0, 0, 0, 0)
            else -> WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
        }

        val mainScaffold: @Composable () -> Unit = {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = scaffoldContentInsets,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    if (showTopBar) {
                        RelayGateTopBar(
                            viewModel = viewModel,
                            adaptiveSpec = adaptiveSpec,
                            isClientMode = isClientMode,
                            isOnline = isOnline,
                            onOpenAppearance = { showAppearanceSheet = true }
                        )
                    }
                },
                bottomBar = {
                    if (showBottomBar) {
                        RelayGateBottomBar(
                            viewModel = viewModel,
                            currentRoute = currentRoute,
                            isClientMode = isClientMode,
                            onNavigate = navigateTo
                        )
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (currentRoute != ROUTE_DOH_PROVIDERS &&
                        adaptiveSpec.navigationType == AdaptiveNavigationType.NAVIGATION_RAIL
                    ) {
                        RelayGateNavigationRail(
                            viewModel = viewModel,
                            currentRoute = currentRoute,
                            isClientMode = isClientMode,
                            onNavigate = navigateTo
                        )
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        navHostContent()
                    }
                }
            }
        }

        if (currentRoute != ROUTE_DOH_PROVIDERS &&
            adaptiveSpec.navigationType == AdaptiveNavigationType.PERMANENT_DRAWER
        ) {
            PermanentNavigationDrawer(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("adaptive_permanent_drawer"),
                drawerContent = {
                    RelayGatePermanentDrawerSheet(
                        viewModel = viewModel,
                        currentRoute = currentRoute,
                        isClientMode = isClientMode,
                        isOnline = isOnline,
                        onNavigate = navigateTo
                    )
                }
            ) {
                mainScaffold()
            }
        } else {
            mainScaffold()
        }
    }

    RelayGateDialogsHost(
        viewModel = viewModel,
        context = context,
        config = config,
        showMemoryHealthDialog = showMemoryHealthDialog,
        onDismissMemoryHealth = { showMemoryHealthDialog = false },
        showAutoConnectSheet = showAutoConnectSheet,
        onDismissAutoConnect = { showAutoConnectSheet = false },
        showWifiDirectQrDialog = showWifiDirectQrDialog,
        onDismissWifiDirectQr = { showWifiDirectQrDialog = false },
        showAppearanceSheet = showAppearanceSheet,
        onDismissAppearance = { showAppearanceSheet = false },
        onToggleGatewayWithPermission = onToggleGatewayWithPermission,
        onToggleWifiDirectWithPermission = onToggleWifiDirectWithPermission,
        onOpenHotspotSettings = onOpenHotspotSettings,
        onOpenVpnSettings = onOpenVpnSettings,
        onCopyEndpoint = onCopyEndpoint,
        showSnackbar = showSnackbar
    )
}
