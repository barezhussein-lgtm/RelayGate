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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.model.AccessControlMode
import com.example.model.AccessListType
import com.example.model.AppRole
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayStatus
import com.example.network.AccessControlEngine
import com.example.network.GatewayTelemetryStore
import com.example.network.WifiDirectHotspotManager
import com.example.ui.components.AppearanceQuickSheet
import com.example.ui.components.AutoConnectStatusSheet
import com.example.ui.components.MemoryHealthDialog
import com.example.ui.components.ProtocolPill
import com.example.ui.components.SpeedTestDialog
import com.example.ui.components.WifiDirectJoinQrDialog
import com.example.ui.components.formatRate
import com.example.ui.screens.ClientModeDashboard
import com.example.ui.screens.ClientsScreen
import com.example.ui.screens.ConfigScreen
import com.example.ui.screens.DnsTrafficScreen
import com.example.ui.screens.DohProvidersScreen
import com.example.ui.screens.GatewayScreen
import com.example.ui.screens.GuideScreen
import kotlinx.coroutines.launch

const val ROUTE_GATEWAY = "gateway"
const val ROUTE_CLIENTS = "clients"
const val ROUTE_DNS = "dns_traffic"
const val ROUTE_CONFIG = "config"
const val ROUTE_GUIDE = "guide"
const val ROUTE_DOH_PROVIDERS = "doh_providers"

private data class NavDestinationItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val navDestinations = listOf(
    NavDestinationItem(
        route = ROUTE_GATEWAY,
        labelRes = R.string.nav_gateway,
        selectedIcon = Icons.Rounded.Router,
        unselectedIcon = Icons.Outlined.Router,
        testTag = "nav_gateway"
    ),
    NavDestinationItem(
        route = ROUTE_CLIENTS,
        labelRes = R.string.nav_clients,
        selectedIcon = Icons.Rounded.Devices,
        unselectedIcon = Icons.Outlined.Devices,
        testTag = "nav_clients"
    ),
    NavDestinationItem(
        route = ROUTE_DNS,
        labelRes = R.string.nav_dns,
        selectedIcon = Icons.Rounded.Dns,
        unselectedIcon = Icons.Outlined.Dns,
        testTag = "nav_dns"
    ),
    NavDestinationItem(
        route = ROUTE_CONFIG,
        labelRes = R.string.nav_config,
        selectedIcon = Icons.Rounded.Tune,
        unselectedIcon = Icons.Outlined.Tune,
        testTag = "nav_config"
    ),
    NavDestinationItem(
        route = ROUTE_GUIDE,
        labelRes = R.string.nav_guide,
        selectedIcon = Icons.Rounded.MenuBook,
        unselectedIcon = Icons.Outlined.MenuBook,
        testTag = "nav_guide"
    )
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
                clientState.status == com.example.model.ClientTunnelStatus.CONNECTING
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
                // Opens RelayGate's App Info screen where user can set Battery -> Unrestricted (Play-compliant)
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

    // Enforce Client Mode role scoping: keep Client Mode on Client Companion or Feature Guide
    androidx.compose.runtime.LaunchedEffect(isClientMode, currentRoute) {
        if (isClientMode && currentRoute != ROUTE_GATEWAY && currentRoute != ROUTE_GUIDE) {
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
    val onClientSelectHost: (com.example.model.DiscoveredRelayHost) -> Unit = remember(viewModel, showSnackbar) {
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
                    if (isClientMode) {
                        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
                        val autoTuningState by viewModel.autoTuningState.collectAsStateWithLifecycle()
                        val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
                        ClientModeDashboard(
                            clientState = clientTunnelState,
                            config = config,
                            autoTuningState = autoTuningState,
                            clientPortSelection = config.clientPortSelection,
                            clientDataSettings = config.clientDataSettings,
                            installedApps = installedApps,
                            hostRunning = isOnline,
                            lastSavedHostIp = config.lastClientHostIp,
                            lastSavedHttpPort = config.lastClientHttpPort,
                            lastSavedSocksPort = config.lastClientSocksPort,
                            lastSavedDnsPort = config.lastClientDnsPort,
                            themeMode = config.themeMode,
                            materialYouEnabled = config.materialYouEnabled,
                            amoledDarkWhenSystem = config.amoledDarkWhenSystem,
                            refreshRateMode = config.refreshRateMode,
                            onSelectRole = onSelectRole,
                            onScanHosts = onClientScanHosts,
                            onSelectHost = onClientSelectHost,
                            onToggleConnect = onClientToggleConnect,
                            onVerifyManualHost = onClientVerifyManualHost,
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
                            onFlushClientDnsCache = onClientFlushDnsCache,
                            onResetClientStats = onClientResetStats,
                            onOpenAndroidVpnSettings = onOpenVpnSettings,
                            onSelectThemeMode = viewModel::setThemeMode,
                            onToggleMaterialYou = viewModel::setMaterialYouEnabled,
                            onToggleAmoledDarkWhenSystem = viewModel::setAmoledDarkWhenSystem,
                            onSelectRefreshRateMode = viewModel::setRefreshRateMode,
                            onToggleAutoTuning = onToggleAutoTuning,
                            onSelectAutoTuningGoal = onSelectAutoTuningGoal,
                            onToggleAutoTunePermissions = onToggleAutoTunePermissions,
                            onGrantAllAutoTunePermissions = onGrantAllAutoTunePermissions,
                            onRunAutoTuningNow = onRunAutoTuningNow,
                            adaptiveSpec = adaptiveSpec
                        )
                    } else {
                        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                        val memoryHealth by viewModel.memoryHealth.collectAsStateWithLifecycle()
                        val hotspotTopology by viewModel.hotspotTopology.collectAsStateWithLifecycle()
                        val proxyHealthState by viewModel.proxyHealthState.collectAsStateWithLifecycle()
                        val wifiDirectState by viewModel.wifiDirectState.collectAsStateWithLifecycle()
                        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
                        val autoTuningState by viewModel.autoTuningState.collectAsStateWithLifecycle()
                        val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
                        val isIgnoringBatteryOptimizations by viewModel.isIgnoringBatteryOptimizations.collectAsStateWithLifecycle()
                        GatewayScreen(
                            uiState = uiState,
                            memoryHealth = memoryHealth,
                            hotspotTopology = hotspotTopology,
                            proxyHealthState = proxyHealthState,
                            wifiDirectState = wifiDirectState,
                            clientTunnelState = clientTunnelState,
                            autoTuningState = autoTuningState,
                            installedApps = installedApps,
                            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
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
                    // Scoped collection: Audit Vault & live DNS telemetry only recompose Audit & DNS tab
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
                    ConfigScreen(
                        config = config,
                        interfaces = interfaces,
                        displayLanIp = displayLanIp,
                        autoTuningState = autoTuningState,
                        upstreamVpnProbeState = upstreamVpnProbeState,
                        serviceReachabilityState = serviceReachabilityState,
                        isWifiDirectActive = wifiDirectState.isActive,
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

        val mainScaffold: @Composable () -> Unit = {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    if (currentRoute != ROUTE_DOH_PROVIDERS && (isClientMode || adaptiveSpec.navigationType != AdaptiveNavigationType.PERMANENT_DRAWER)) {
                        if (adaptiveSpec.useCompactTopBar) {
                            // Compact landscape header maximizes vertical viewport height
                            Surface(
                                color = MaterialTheme.colorScheme.background,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .windowInsetsPadding(WindowInsets.statusBars)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = adaptiveSpec.horizontalPadding, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.app_name),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        TopBarLiveStatusPill(
                                            viewModel = viewModel,
                                            isClientMode = isClientMode,
                                            isOnline = isOnline
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        CompactTopBarLanLabel(
                                            viewModel = viewModel,
                                            isClientMode = isClientMode
                                        )
                                        IconButton(
                                            onClick = { showAppearanceSheet = true },
                                            modifier = Modifier.testTag("topbar_appearance_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Palette,
                                                contentDescription = stringResource(R.string.cd_open_appearance),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (isClientMode) {
                                            IconButton(
                                                onClick = {
                                                    navigateTo(if (currentRoute == ROUTE_GUIDE) ROUTE_GATEWAY else ROUTE_GUIDE)
                                                },
                                                modifier = Modifier.testTag("client_topbar_guide_button")
                                            ) {
                                                Icon(
                                                    imageVector = if (currentRoute == ROUTE_GUIDE) Icons.Rounded.Close else Icons.Rounded.MenuBook,
                                                    contentDescription = stringResource(
                                                        if (currentRoute == ROUTE_GUIDE) R.string.cd_close_guide else R.string.cd_open_guide
                                                    ),
                                                    tint = MaterialTheme.colorScheme.secondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                CenterAlignedTopAppBar(
                                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                                        containerColor = MaterialTheme.colorScheme.background,
                                        titleContentColor = MaterialTheme.colorScheme.onBackground
                                    ),
                                    windowInsets = WindowInsets.statusBars,
                                    navigationIcon = {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isClientMode) {
                                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                            } else {
                                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                            },
                                            border = BorderStroke(
                                                1.dp,
                                                if (isClientMode) {
                                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
                                                } else {
                                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                                }
                                            ),
                                            modifier = Modifier
                                                .padding(start = 12.dp)
                                                .size(34.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Rounded.VpnKey,
                                                    contentDescription = null,
                                                    tint = if (isClientMode) {
                                                        MaterialTheme.colorScheme.onSecondaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.onPrimaryContainer
                                                    },
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    },
                                    title = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.app_name),
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.Bold
                                            )
                                            TopBarLiveStatusPill(
                                                viewModel = viewModel,
                                                isClientMode = isClientMode,
                                                isOnline = isOnline
                                            )
                                        }
                                    },
                                    actions = {
                                        IconButton(
                                            onClick = { showAppearanceSheet = true },
                                            modifier = Modifier.testTag("topbar_appearance_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Palette,
                                                contentDescription = stringResource(R.string.cd_open_appearance),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (isClientMode) {
                                            IconButton(
                                                onClick = {
                                                    navigateTo(if (currentRoute == ROUTE_GUIDE) ROUTE_GATEWAY else ROUTE_GUIDE)
                                                },
                                                modifier = Modifier.testTag("client_topbar_guide_button")
                                            ) {
                                                Icon(
                                                    imageVector = if (currentRoute == ROUTE_GUIDE) Icons.Rounded.Close else Icons.Rounded.MenuBook,
                                                    contentDescription = stringResource(
                                                        if (currentRoute == ROUTE_GUIDE) R.string.cd_close_guide else R.string.cd_open_guide
                                                    ),
                                                    tint = MaterialTheme.colorScheme.secondary
                                                )
                                            }
                                        }
                                    }
                                )
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                )
                            }
                        }
                    }
                },
                bottomBar = {
                    if (!isClientMode && adaptiveSpec.navigationType == AdaptiveNavigationType.BOTTOM_BAR) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                tonalElevation = 0.dp,
                                windowInsets = WindowInsets.navigationBars
                            ) {
                                navDestinations.forEach { dest ->
                                    val selected = currentRoute == dest.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTo(dest.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = stringResource(dest.labelRes)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(dest.labelRes),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        modifier = Modifier.testTag(dest.testTag),
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (!isClientMode && adaptiveSpec.navigationType == AdaptiveNavigationType.NAVIGATION_RAIL) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxHeight()
                                .windowInsetsPadding(WindowInsets.navigationBars)
                                .testTag("adaptive_navigation_rail")
                        ) {
                            navDestinations.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTo(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(dest.labelRes),
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    modifier = Modifier.testTag(dest.testTag),
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                    )
                                )
                            }
                        }
                        VerticalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        )
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        navHostContent()
                    }
                }
            }
        }

        if (!isClientMode && adaptiveSpec.navigationType == AdaptiveNavigationType.PERMANENT_DRAWER) {
            PermanentNavigationDrawer(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("adaptive_permanent_drawer"),
                drawerContent = {
                    PermanentDrawerSheet(
                        modifier = Modifier
                            .width(248.dp)
                            .fillMaxHeight(),
                        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        windowInsets = WindowInsets.safeDrawing
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.align(Alignment.CenterVertically)
                                )
                                ProtocolPill(
                                    label = if (isOnline) "ONLINE" else "STANDBY",
                                    containerColor = if (isOnline) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                    contentColor = if (isOnline) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            PermanentDrawerLiveSubtitle(viewModel = viewModel)
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        navDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationDrawerItem(
                                selected = selected,
                                onClick = { navigateTo(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier
                                    .padding(horizontal = 12.dp, vertical = 3.dp)
                                    .testTag(dest.testTag),
                                colors = NavigationDrawerItemDefaults.colors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }
            ) {
                mainScaffold()
            }
        } else {
            mainScaffold()
        }
    }

    if (showMemoryHealthDialog) {
        val memoryHealth by viewModel.memoryHealth.collectAsStateWithLifecycle()
        MemoryHealthDialog(
            health = memoryHealth,
            selectedBudgetMb = config.backpressureBudgetMb,
            onSelectBudgetMb = { mb ->
                viewModel.setBackpressureBudgetMb(mb)
                showSnackbar("Relay backpressure buffer ceiling set to $mb MB")
            },
            onTrimNow = {
                val summary = viewModel.trimMemoryNow()
                showSnackbar(summary)
            },
            onDismiss = { showMemoryHealthDialog = false }
        )
    }

    SpeedTestDialogHost(viewModel = viewModel)

    if (showAutoConnectSheet) {
        val uiState by viewModel.uiState.collectAsStateWithLifecycle()
        val hotspotTopology by viewModel.hotspotTopology.collectAsStateWithLifecycle()
        val zeroConfigDiagnostics by viewModel.zeroConfigDiagnostics.collectAsStateWithLifecycle()
        val proxyHealthState by viewModel.proxyHealthState.collectAsStateWithLifecycle()
        val wifiDirectState by viewModel.wifiDirectState.collectAsStateWithLifecycle()
        val lastClientSeen = remember(uiState.telemetry.clients) {
            uiState.telemetry.clients
                .filter { it.protocols.isNotEmpty() || it.totalBytes > 0L }
                .maxByOrNull { it.lastSeenMillis }
        }
        AutoConnectStatusSheet(
            config = config,
            gatewayStatus = uiState.telemetry.status,
            lanIp = uiState.displayLanIp,
            vpnStatus = uiState.vpnStatus,
            topology = hotspotTopology,
            diagnosticSuite = zeroConfigDiagnostics,
            proxyHealthState = proxyHealthState,
            wifiDirectState = wifiDirectState,
            lastClientSeen = lastClientSeen,
            onToggleZeroConfig = { enabled ->
                viewModel.setZeroConfigEnabled(enabled, showSnackbar)
            },
            onToggleBindOutboundToVpn = { enabled ->
                viewModel.setBindOutboundToVpn(enabled)
                showSnackbar(
                    if (enabled) "Outbound proxy sockets pinned to active VPN"
                    else "Outbound sockets use default system routing"
                )
            },
            onToggleWpadMdns = viewModel::setWpadMdnsEnabled,
            onToggleLocalProxyHealthMonitor = { enabled ->
                viewModel.setLocalProxyHealthMonitorEnabled(enabled, showSnackbar)
            },
            onToggleLoopbackIsolation = { enabled ->
                viewModel.setLoopbackIsolationEnabled(enabled, showSnackbar)
            },
            onToggleKillSwitch = { enabled ->
                viewModel.setRequireVpnKillSwitch(enabled)
                showSnackbar(
                    if (enabled) "Kill Switch ON: hotspot blocked if VPN drops"
                    else "Warn-Only Fail-Open ON: warns you while keeping connection alive"
                )
            },
            onRunOneTapDiagnostics = {
                viewModel.runOneTapZeroConfigDiagnostics()
            },
            onApplyDiagnosticFix = { fixAction ->
                viewModel.applyDiagnosticFix(
                    action = fixAction,
                    onStartGateway = {
                        if (GatewayTelemetryStore.telemetry.value.status != GatewayStatus.RUNNING) {
                            onToggleGatewayWithPermission()
                        }
                    },
                    onStartWifiDirect = {
                        onToggleWifiDirectWithPermission(true)
                    },
                    onOpenHotspotSettings = onOpenHotspotSettings,
                    onMessage = showSnackbar
                )
            },
            onRecheckVpn = { viewModel.recheckVpnNow(showSnackbar) },
            onOpenVpnSettings = onOpenVpnSettings,
            onCopy = onCopyEndpoint,
            onShareSetupLink = { url ->
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "RelayGate Auto-Connect Hotspot Setup")
                    putExtra(
                        Intent.EXTRA_TEXT,
                        "Connect to the Wi-Fi hotspot and open this link for 1-tap proxy setup:\n$url"
                    )
                }
                context.startActivity(Intent.createChooser(sendIntent, "Share Setup Portal Link"))
            },
            onDismiss = { showAutoConnectSheet = false }
        )
    }

    if (showWifiDirectQrDialog) {
        val wifiDirectState by viewModel.wifiDirectState.collectAsStateWithLifecycle()
        if (wifiDirectState.isActive) {
            WifiDirectJoinQrDialog(
                ssid = wifiDirectState.ssid.orEmpty(),
                passphrase = wifiDirectState.passphrase.orEmpty(),
                gatewayIp = wifiDirectState.groupOwnerIp,
                httpPort = config.httpPort,
                onCopy = onCopyEndpoint,
                onDismiss = { showWifiDirectQrDialog = false }
            )
        }
    }

    if (showAppearanceSheet) {
        AppearanceQuickSheet(
            themeMode = config.themeMode,
            materialYouEnabled = config.materialYouEnabled,
            amoledDarkWhenSystem = config.amoledDarkWhenSystem,
            refreshRateMode = config.refreshRateMode,
            onSelectThemeMode = viewModel::setThemeMode,
            onToggleMaterialYou = viewModel::setMaterialYouEnabled,
            onToggleAmoledDarkWhenSystem = viewModel::setAmoledDarkWhenSystem,
            onSelectRefreshRateMode = viewModel::setRefreshRateMode,
            onDismiss = { showAppearanceSheet = false }
        )
    }
}

@Composable
private fun TopBarLiveStatusPill(
    viewModel: GatewayViewModel,
    isClientMode: Boolean,
    isOnline: Boolean
) {
    if (isClientMode) {
        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
        if (clientTunnelState.isConnected) {
            val liveSpeed = clientTunnelState.currentDownBps + clientTunnelState.currentUpBps
            ProtocolPill(
                label = if (liveSpeed > 0L) formatRate(liveSpeed) else "CLIENT VPN",
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    } else if (isOnline) {
        val liveGatewaySpeed by viewModel.liveGatewaySpeedBpsState.collectAsStateWithLifecycle()
        ProtocolPill(
            label = if (liveGatewaySpeed > 0L) formatRate(liveGatewaySpeed) else "ONLINE",
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

@Composable
private fun CompactTopBarLanLabel(
    viewModel: GatewayViewModel,
    isClientMode: Boolean
) {
    val label = if (isClientMode) {
        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
        clientTunnelState.activeHost?.hostIp ?: "CLIENT MODE"
    } else {
        val displayLanIp by viewModel.displayLanIpState.collectAsStateWithLifecycle()
        displayLanIp
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = if (isClientMode) {
            MaterialTheme.colorScheme.secondary
        } else {
            MaterialTheme.colorScheme.primary
        }
    )
}

@Composable
private fun PermanentDrawerLiveSubtitle(viewModel: GatewayViewModel) {
    val displayLanIp by viewModel.displayLanIpState.collectAsStateWithLifecycle()
    val activeConnections by viewModel.activeConnectionsCountState.collectAsStateWithLifecycle()
    Text(
        text = "LAN $displayLanIp • $activeConnections tunnels",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SpeedTestDialogHost(viewModel: GatewayViewModel) {
    val speedTestState by viewModel.speedTestState.collectAsStateWithLifecycle()
    if (speedTestState.isVisible) {
        val gatewayProxyActive by viewModel.isGatewayProxyActiveForSpeedTest.collectAsStateWithLifecycle()
        SpeedTestDialog(
            state = speedTestState,
            gatewayRunning = gatewayProxyActive,
            onSelectRoute = viewModel::setSpeedTestRoute,
            onStartTest = { viewModel.startSpeedTest() },
            onCancelTest = viewModel::cancelSpeedTest,
            onDismiss = viewModel::dismissSpeedTest
        )
    }
}
