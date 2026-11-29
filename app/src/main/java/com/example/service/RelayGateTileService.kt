package com.example.service

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.MainActivity
import com.example.data.GatewayPreferencesRepository
import com.example.model.AppRole
import com.example.model.ClientTunnelStatus
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.model.HostDiscoverySource
import com.example.network.GatewayTelemetryStore
import com.example.network.ProxySecurityGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Role-aware Android Quick Settings Tile allowing one-tap start/stop of either:
 * - **Host Mode**: RelayGate Proxy & Private DoH Gateway ([ProxyGatewayService])
 * - **Client Mode**: RelayGate Client Mode VPN Tunnel ([ClientProxyVpnService]) when VPN
 *   consent and last host IP are already prepared, or opening RelayGate safely when setup is needed.
 */
class RelayGateTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cachedConfig: GatewayConfig = GatewayConfig()

    override fun onStartListening() {
        super.onStartListening()
        syncTileState(cachedConfig)
        tileScope.launch {
            val loaded = runCatching {
                GatewayPreferencesRepository.getInstance(applicationContext).configFlow.first()
            }.getOrNull() ?: return@launch
            cachedConfig = loaded
            withContext(Dispatchers.Main.immediate) {
                syncTileState(loaded)
            }
        }
    }

    override fun onClick() {
        super.onClick()
        tileScope.launch {
            val cfg = runCatching {
                GatewayPreferencesRepository.getInstance(applicationContext).configFlow.first()
            }.getOrElse { cachedConfig }
            cachedConfig = cfg

            if (cfg.appRole == AppRole.CLIENT) {
                handleClientTileClick(cfg)
            } else {
                handleHostTileClick(cfg)
            }
        }
    }

    private suspend fun handleHostTileClick(cfg: GatewayConfig) {
        val current = GatewayTelemetryStore.telemetry.value.status
        val isStopping = current == GatewayStatus.RUNNING || current == GatewayStatus.STARTING
        runCatching {
            if (isStopping) {
                ProxyGatewayService.stopService(applicationContext)
            } else {
                ProxyGatewayService.startService(applicationContext)
            }
        }
        withContext(Dispatchers.Main.immediate) {
            syncTileState(cfg, overrideActive = !isStopping)
        }
    }

    private suspend fun handleClientTileClick(cfg: GatewayConfig) {
        val clientState = ClientProxyVpnService.state.value
        val isStopping = clientState.status == ClientTunnelStatus.CONNECTED ||
            clientState.status == ClientTunnelStatus.CONNECTING ||
            clientState.status == ClientTunnelStatus.RECONNECTING
        if (isStopping) {
            ClientProxyVpnService.stopTunnel(applicationContext)
            withContext(Dispatchers.Main.immediate) {
                syncTileState(cfg, overrideActive = false)
            }
            return
        }

        val consentGranted = runCatching { VpnService.prepare(applicationContext) == null }.getOrDefault(false)
        val savedIp = cfg.lastClientHostIp.trim()
        val hasValidSavedHost = ProxySecurityGuard.isPrivateLanIpv4(savedIp)
        if (consentGranted && hasValidSavedHost) {
            val host = clientState.selectedHost?.takeIf { it.hostIp == savedIp } ?: DiscoveredRelayHost(
                hostIp = savedIp,
                httpPort = cfg.lastClientHttpPort,
                socksPort = cfg.lastClientSocksPort,
                dnsPort = cfg.lastClientDnsPort,
                source = HostDiscoverySource.MANUAL
            )
            ClientProxyVpnService.startTunnel(
                context = applicationContext,
                host = host,
                ports = cfg.clientPortSelection,
                settings = cfg.clientDataSettings
            )
            withContext(Dispatchers.Main.immediate) {
                syncTileState(cfg, overrideActive = true)
            }
        } else {
            withContext(Dispatchers.Main.immediate) {
                openRelayGateApp()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun openRelayGateApp() {
        val launchIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    applicationContext,
                    20,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pending)
            } else {
                startActivityAndCollapse(launchIntent)
            }
        }
    }

    private fun syncTileState(cfg: GatewayConfig, overrideActive: Boolean? = null) {
        val tile = qsTile ?: return
        tile.label = "RelayGate"

        if (cfg.appRole == AppRole.CLIENT) {
            val clientState = ClientProxyVpnService.state.value
            val active = overrideActive ?: (
                clientState.status == ClientTunnelStatus.CONNECTED ||
                    clientState.status == ClientTunnelStatus.CONNECTING ||
                    clientState.status == ClientTunnelStatus.RECONNECTING
                )
            tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = when {
                    active && clientState.status == ClientTunnelStatus.RECONNECTING -> "Client • Reconnecting…"
                    active -> "Client • ${formatCompactRate(clientState.currentUpBps + clientState.currentDownBps)}"
                    ProxySecurityGuard.isPrivateLanIpv4(cfg.lastClientHostIp) ->
                        "Client • Ready (${cfg.lastClientHostIp})"
                    else -> "Client • Setup Needed"
                }
            }
        } else {
            val telemetry = GatewayTelemetryStore.telemetry.value
            val active = overrideActive ?: (
                telemetry.status == GatewayStatus.RUNNING ||
                    telemetry.status == GatewayStatus.STARTING
                )
            val activeClients = telemetry.clients.count { it.activeConnections > 0 }
            tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = if (active) {
                    val totalRate = formatCompactRate(telemetry.currentUpBps + telemetry.currentDownBps)
                    if (activeClients > 0) "Host • $activeClients active • $totalRate" else "Host • Live"
                } else {
                    "Host • Standby"
                }
            }
        }
        tile.updateTile()
    }

    private fun formatCompactRate(bps: Long): String {
        if (bps <= 0L) return "Live"
        if (bps < 1024L) return "$bps B/s"
        val kb = bps / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.0f KB/s", kb)
        return String.format(Locale.US, "%.1f MB/s", kb / 1024.0)
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }
}
