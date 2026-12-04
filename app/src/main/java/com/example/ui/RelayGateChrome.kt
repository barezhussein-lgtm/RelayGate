package com.example.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VpnLock
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.network.GatewayTelemetryStore
import com.example.ui.components.AppearanceQuickSheet
import com.example.ui.components.AutoConnectStatusSheet
import com.example.ui.components.MemoryHealthDialog
import com.example.ui.components.ProtocolPill
import com.example.ui.components.SpeedTestDialog
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.WifiDirectJoinQrDialog
import com.example.ui.components.formatRate
import com.example.ui.theme.RelayTheme
import com.example.ui.theme.tabularMono

internal data class NavDestinationItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

internal val hostNavDestinations = listOf(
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
        labelRes = R.string.nav_settings,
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

internal val clientNavDestinations = listOf(
    NavDestinationItem(
        route = ROUTE_GATEWAY,
        labelRes = R.string.nav_tunnel,
        selectedIcon = Icons.Rounded.VpnLock,
        unselectedIcon = Icons.Outlined.VpnLock,
        testTag = "nav_tunnel"
    ),
    NavDestinationItem(
        route = ROUTE_CONFIG,
        labelRes = R.string.nav_settings,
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

internal fun navDestinationsForRole(isClientMode: Boolean): List<NavDestinationItem> =
    if (isClientMode) clientNavDestinations else hostNavDestinations

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RelayGateTopBar(
    viewModel: GatewayViewModel,
    adaptiveSpec: AdaptiveLayoutSpec,
    isClientMode: Boolean,
    isOnline: Boolean,
    onOpenAppearance: () -> Unit
) {
    val topBarInsets = WindowInsets.statusBars.union(
        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
    )

    if (adaptiveSpec.useCompactTopBar) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(topBarInsets)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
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
                        BrandMarkTile(isClientMode = isClientMode, compact = true)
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
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        CompactTopBarLanLabel(
                            viewModel = viewModel,
                            isClientMode = isClientMode
                        )
                        IconButton(
                            onClick = onOpenAppearance,
                            modifier = Modifier.testTag("topbar_appearance_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Palette,
                                contentDescription = stringResource(R.string.cd_open_appearance),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                )
            }
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth()) {
            CenterAlignedTopAppBar(
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                windowInsets = topBarInsets,
                navigationIcon = {
                    Box(modifier = Modifier.padding(start = 12.dp)) {
                        BrandMarkTile(isClientMode = isClientMode, compact = false)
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
                        onClick = onOpenAppearance,
                        modifier = Modifier.testTag("topbar_appearance_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = stringResource(R.string.cd_open_appearance),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )
        }
    }
}

@Composable
private fun BrandMarkTile(
    isClientMode: Boolean,
    compact: Boolean
) {
    val sizeDp = if (compact) 28.dp else 36.dp
    val iconSizeDp = if (compact) 16.dp else 19.dp
    Surface(
        shape = RoundedCornerShape(if (compact) 8.dp else 11.dp),
        color = if (isClientMode) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f)
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f)
        },
        border = BorderStroke(
            0.75.dp,
            if (isClientMode) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
            }
        ),
        modifier = Modifier.size(sizeDp)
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
                modifier = Modifier.size(iconSizeDp)
            )
        }
    }
}

@Composable
internal fun RelayGateBottomBar(
    viewModel: GatewayViewModel,
    currentRoute: String,
    isClientMode: Boolean = false,
    onNavigate: (String) -> Unit
) {
    val activeConnections by viewModel.activeConnectionsCountState.collectAsStateWithLifecycle()
    val destinations = remember(isClientMode) { navDestinationsForRole(isClientMode) }
    val selectedAccent = if (isClientMode) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    val selectedContainer = if (isClientMode) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer
    val selectedOnContainer = if (isClientMode) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
    val bottomInsets = WindowInsets.navigationBars.union(
        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
    )
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        )
        NavigationBar(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 0.dp,
            windowInsets = bottomInsets
        ) {
            destinations.forEach { dest ->
                val selected = currentRoute == dest.route
                val showClientsBadge = !isClientMode && dest.route == ROUTE_CLIENTS && activeConnections > 0
                NavigationBarItem(
                    selected = selected,
                    onClick = { onNavigate(dest.route) },
                    icon = {
                        DestinationIconWithBadge(
                            icon = if (selected) dest.selectedIcon else dest.unselectedIcon,
                            contentDescription = stringResource(dest.labelRes),
                            showBadge = showClientsBadge,
                            badgeCount = activeConnections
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
                        selectedIconColor = selectedOnContainer,
                        selectedTextColor = selectedAccent,
                        indicatorColor = selectedContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }
        }
    }
}

@Composable
internal fun RelayGateNavigationRail(
    viewModel: GatewayViewModel,
    currentRoute: String,
    isClientMode: Boolean = false,
    onNavigate: (String) -> Unit
) {
    val activeConnections by viewModel.activeConnectionsCountState.collectAsStateWithLifecycle()
    val destinations = remember(isClientMode) { navDestinationsForRole(isClientMode) }
    val selectedAccent = if (isClientMode) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
    val selectedContainer = if (isClientMode) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer
    val selectedOnContainer = if (isClientMode) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
    val railInsets = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom).union(
        WindowInsets.displayCutout.only(WindowInsetsSides.Start)
    )
    Row(modifier = Modifier.fillMaxHeight()) {
        NavigationRail(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            windowInsets = railInsets,
            modifier = Modifier
                .fillMaxHeight()
                .testTag("adaptive_navigation_rail")
        ) {
            Spacer(Modifier.height(6.dp))
            destinations.forEach { dest ->
                val selected = currentRoute == dest.route
                val showClientsBadge = !isClientMode && dest.route == ROUTE_CLIENTS && activeConnections > 0
                NavigationRailItem(
                    selected = selected,
                    onClick = { onNavigate(dest.route) },
                    icon = {
                        DestinationIconWithBadge(
                            icon = if (selected) dest.selectedIcon else dest.unselectedIcon,
                            contentDescription = stringResource(dest.labelRes),
                            showBadge = showClientsBadge,
                            badgeCount = activeConnections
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
                        selectedIconColor = selectedOnContainer,
                        selectedTextColor = selectedAccent,
                        indicatorColor = selectedContainer
                    )
                )
            }
        }
        VerticalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelayGatePermanentDrawerSheet(
    viewModel: GatewayViewModel,
    currentRoute: String,
    isClientMode: Boolean = false,
    isOnline: Boolean,
    onNavigate: (String) -> Unit
) {
    val activeConnections by viewModel.activeConnectionsCountState.collectAsStateWithLifecycle()
    val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
    val destinations = remember(isClientMode) { navDestinationsForRole(isClientMode) }
    val selectedContainer = if (isClientMode) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer
    val selectedOnContainer = if (isClientMode) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
    val statusActive = if (isClientMode) clientTunnelState.isConnected else isOnline
    val statusLabel = when {
        isClientMode && clientTunnelState.isConnected -> "TUNNEL ON"
        isClientMode -> "CLIENT"
        isOnline -> "ONLINE"
        else -> "STANDBY"
    }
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                BrandMarkTile(isClientMode = isClientMode, compact = true)
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
                ProtocolPill(
                    label = statusLabel,
                    containerColor = if (statusActive) selectedContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (statusActive) selectedOnContainer else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            PermanentDrawerLiveSubtitle(viewModel = viewModel, isClientMode = isClientMode)
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(10.dp))
        destinations.forEach { dest ->
            val selected = currentRoute == dest.route
            val showClientsBadge = !isClientMode && dest.route == ROUTE_CLIENTS && activeConnections > 0
            NavigationDrawerItem(
                selected = selected,
                onClick = { onNavigate(dest.route) },
                icon = {
                    Icon(
                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                        contentDescription = stringResource(dest.labelRes)
                    )
                },
                label = { Text(stringResource(dest.labelRes)) },
                badge = if (showClientsBadge) {
                    {
                        ProtocolPill(
                            label = activeConnections.toString(),
                            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 3.dp)
                    .testTag(dest.testTag),
                colors = NavigationDrawerItemDefaults.colors(
                    selectedContainerColor = selectedContainer,
                    selectedIconColor = selectedOnContainer,
                    selectedTextColor = selectedOnContainer,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    }
}

@Composable
private fun DestinationIconWithBadge(
    icon: ImageVector,
    contentDescription: String,
    showBadge: Boolean,
    badgeCount: Int
) {
    if (!showBadge) {
        Icon(imageVector = icon, contentDescription = contentDescription)
    } else {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Text(
                        text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall.tabularMono(FontWeight.Bold)
                    )
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = contentDescription)
        }
    }
}

@Composable
internal fun TopBarLiveStatusPill(
    viewModel: GatewayViewModel,
    isClientMode: Boolean,
    isOnline: Boolean
) {
    if (isClientMode) {
        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
        if (clientTunnelState.isConnected) {
            val liveSpeed = clientTunnelState.currentDownBps + clientTunnelState.currentUpBps
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                StatusPulseDot(
                    isActive = true,
                    activeColor = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(12.dp)
                )
                ProtocolPill(
                    label = if (liveSpeed > 0L) formatRate(liveSpeed) else "CLIENT VPN",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    } else if (isOnline) {
        val liveGatewaySpeed by viewModel.liveGatewaySpeedBpsState.collectAsStateWithLifecycle()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            StatusPulseDot(
                isActive = true,
                activeColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(12.dp)
            )
            ProtocolPill(
                label = if (liveGatewaySpeed > 0L) formatRate(liveGatewaySpeed) else "ONLINE",
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

@Composable
internal fun CompactTopBarLanLabel(
    viewModel: GatewayViewModel,
    isClientMode: Boolean
) {
    val label = if (isClientMode) {
        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
        clientTunnelState.activeHost?.hostIp ?: "CLIENT"
    } else {
        val displayLanIp by viewModel.displayLanIpState.collectAsStateWithLifecycle()
        displayLanIp
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.tabularMono(FontWeight.SemiBold),
            color = if (isClientMode) {
                MaterialTheme.colorScheme.secondary
            } else {
                MaterialTheme.colorScheme.primary
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
internal fun PermanentDrawerLiveSubtitle(
    viewModel: GatewayViewModel,
    isClientMode: Boolean = false
) {
    if (isClientMode) {
        val clientTunnelState by viewModel.clientTunnelState.collectAsStateWithLifecycle()
        val hostIp = clientTunnelState.activeHost?.hostIp ?: clientTunnelState.selectedHost?.hostIp
        Text(
            text = if (clientTunnelState.isConnected && hostIp != null) {
                "Host $hostIp • Tunnel active"
            } else {
                "Client Mode • Ready to tunnel"
            },
            style = MaterialTheme.typography.labelSmall.tabularMono(FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        val displayLanIp by viewModel.displayLanIpState.collectAsStateWithLifecycle()
        val activeConnections by viewModel.activeConnectionsCountState.collectAsStateWithLifecycle()
        Text(
            text = "LAN $displayLanIp • $activeConnections tunnels",
            style = MaterialTheme.typography.labelSmall.tabularMono(FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun RelayGateDialogsHost(
    viewModel: GatewayViewModel,
    context: Context,
    config: GatewayConfig,
    showMemoryHealthDialog: Boolean,
    onDismissMemoryHealth: () -> Unit,
    showAutoConnectSheet: Boolean,
    onDismissAutoConnect: () -> Unit,
    showWifiDirectQrDialog: Boolean,
    onDismissWifiDirectQr: () -> Unit,
    showAppearanceSheet: Boolean,
    onDismissAppearance: () -> Unit,
    onToggleGatewayWithPermission: () -> Unit,
    onToggleWifiDirectWithPermission: (Boolean) -> Unit,
    onOpenHotspotSettings: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    onCopyEndpoint: (String, String) -> Unit,
    showSnackbar: (String) -> Unit
) {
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
            onDismiss = onDismissMemoryHealth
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
            onDismiss = onDismissAutoConnect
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
                onDismiss = onDismissWifiDirectQr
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
            onDismiss = onDismissAppearance
        )
    }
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
