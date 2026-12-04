package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.ProxyInfo
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.data.GatewayPreferencesRepository
import com.example.model.AppRole
import com.example.model.ClientPortSelection
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelReloadMode
import com.example.model.ClientTunnelState
import com.example.model.ClientTunnelStatus
import com.example.model.ClientVpnDataSettings
import com.example.model.ClientVpnLaunchOrigin
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayStatus
import com.example.model.HostDiscoverySource
import com.example.model.ThroughputSample
import com.example.network.BufferSizeClass
import com.example.network.GatewayTelemetryStore
import com.example.network.HostBeaconBroadcaster
import com.example.network.PowerModeCoordinator
import com.example.network.ProxyConcurrencyPools
import com.example.network.ProxySecurityGuard
import com.example.network.RelayBufferPool
import com.example.network.RelayHostDiscovery
import com.example.network.SocketRelayEngine
import com.example.network.TunPacketRelay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * High-performance Client Mode Android [VpnService] for connected Android devices (phones & tablets).
 *
 * IMPORTANT: Never started on the Host phone! Only activated on secondary Android devices switched
 * into **Client Mode** so they require ZERO manual proxy configuration:
 * - Applies Android 10+ `setHttpProxy` via a local protected loopback forwarder for HTTP/HTTPS traffic
 * - Intercepts UDP `:53` DNS queries via the local TUN and forwards them over a `protect()`ed socket
 *   to the Host phone's encrypted DoH relay (`hostIp:dnsPort`) with in-memory TTL caching
 * - Forwards raw non-proxy TCP streams via `protect()`ed SOCKS5 (`hostIp:socksPort`) with custom MTU/MSS
 * - Provides full VPN data handling: Per-App Split Tunneling (Exclude / Include-Only), Strict IPv6 Leak
 *   Protection (`::/0` TUN blackhole), Bypass Local LAN toggle, Metered Data-Saver hint, Session Data Cap
 *   auto-disconnect, Wi-Fi Low-Latency + WakeLock keepalive, live throughput sparkline telemetry,
 *   and Host RTT watchdog with automatic exponential-backoff reconnect.
 */
class ClientProxyVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.example.relaygate.CLIENT_VPN_CONNECT"
        const val ACTION_HOT_RELOAD = "com.example.relaygate.CLIENT_VPN_HOT_RELOAD"
        const val ACTION_DISCONNECT = "com.example.relaygate.CLIENT_VPN_DISCONNECT"
        const val ACTION_FLUSH_DNS_CACHE = "com.example.relaygate.CLIENT_VPN_FLUSH_DNS"
        const val ACTION_RESET_STATS = "com.example.relaygate.CLIENT_VPN_RESET_STATS"
        const val ACTION_STOP_BACKGROUND_WATCH = "com.example.relaygate.CLIENT_VPN_STOP_BG_WATCH"

        const val EXTRA_HOST_IP = "extra_host_ip"
        const val EXTRA_HTTP_PORT = "extra_http_port"
        const val EXTRA_SOCKS_PORT = "extra_socks_port"
        const val EXTRA_DNS_PORT = "extra_dns_port"
        const val EXTRA_VPN_ACTIVE = "extra_vpn_active"
        const val EXTRA_DOH_PROVIDER = "extra_doh_provider"
        const val EXTRA_USE_HTTP = "extra_use_http"
        const val EXTRA_USE_SOCKS = "extra_use_socks"
        const val EXTRA_USE_DNS = "extra_use_dns"

        const val EXTRA_MTU = "extra_mtu"
        const val EXTRA_BYPASS_LAN = "extra_bypass_lan"
        const val EXTRA_BLOCK_IPV6 = "extra_block_ipv6"
        const val EXTRA_AUTO_RECONNECT = "extra_auto_reconnect"
        const val EXTRA_QUIC_FAILOVER = "extra_quic_failover"
        const val EXTRA_METERED_SAVER = "extra_metered_saver"
        const val EXTRA_DATA_LIMIT_MB = "extra_data_limit_mb"
        const val EXTRA_SPLIT_MODE = "extra_split_mode"
        const val EXTRA_SPLIT_PACKAGES = "extra_split_packages"
        const val EXTRA_APP_INITIATED = "extra_app_initiated"

        private const val CLIENT_CHANNEL_ID = "relaygate_client_vpn_channel"
        private const val CLIENT_NOTIFICATION_ID = 4109
        private const val TUN_CLIENT_IP = "10.215.173.1"
        private const val TUN_VIRTUAL_DNS_IP = "10.215.173.2"
        private const val TUN_CLIENT_IPV6 = "fd00:10:215:173::1"
        private const val MAX_THROUGHPUT_HISTORY = 36
        internal const val HEARTBEAT_INTERVAL_SEC = 6
        internal const val IDLE_HEARTBEAT_INTERVAL_SEC = 15
        internal const val IDLE_SCREEN_OFF_HEARTBEAT_INTERVAL_SEC = 45L
        internal const val ACTIVE_TRAFFIC_RTT_REFRESH_SEC = 24
        internal const val IDLE_LOCK_RELEASE_MS = 25_000L
        internal const val TICKER_ACTIVE_MS = 1_000L
        internal const val TICKER_IDLE_INTERACTIVE_MS = 4_000L
        internal const val TICKER_IDLE_SCREEN_OFF_MS = 12_000L
        internal const val HOST_REFUSED_CONFIRM_DELAY_MS = 1_200L
        internal const val HOST_UNREACHABLE_CONFIRM_DELAY_MS = 2_500L
        internal const val CONSECUTIVE_REFUSED_BEFORE_DISCONNECT = 2
        internal const val CONSECUTIVE_UNREACHABLE_BEFORE_DISCONNECT = 3
        internal const val BG_DISCOVERY_FAST_MS = 4_000L
        internal const val BG_DISCOVERY_STEADY_MS = 8_000L
        internal const val BG_DISCOVERY_SCREEN_OFF_MS = 20_000L
        internal const val BG_DISCOVERY_NO_LAN_MS = 30_000L
        private const val CONSECUTIVE_FAILS_BEFORE_RECONNECT = 3
        private const val MAX_RECONNECT_ATTEMPTS = 24
        private const val WAKE_LOCK_TIMEOUT_MS = 10 * 60 * 1000L

        enum class HostProbeOutcome {
            REACHABLE,
            CONNECTION_REFUSED,
            UNREACHABLE
        }

        internal fun classifyTcpConnectFailure(err: Throwable): HostProbeOutcome {
            if (err is ConnectException) {
                val msg = err.message.orEmpty()
                if (msg.contains("refused", ignoreCase = true) ||
                    msg.contains("ECONNREFUSED", ignoreCase = true)
                ) {
                    return HostProbeOutcome.CONNECTION_REFUSED
                }
            }
            return HostProbeOutcome.UNREACHABLE
        }

        internal fun shouldDisconnectOnHostLoss(
            outcome: HostProbeOutcome,
            consecutiveRefused: Int,
            consecutiveUnreachable: Int
        ): Boolean = when (outcome) {
            HostProbeOutcome.REACHABLE -> false
            HostProbeOutcome.CONNECTION_REFUSED -> consecutiveRefused >= CONSECUTIVE_REFUSED_BEFORE_DISCONNECT
            HostProbeOutcome.UNREACHABLE -> consecutiveUnreachable >= CONSECUTIVE_UNREACHABLE_BEFORE_DISCONNECT
        }

        internal fun computeBackgroundDiscoveryIntervalMs(
            attempt: Int,
            hasWifiOrLan: Boolean,
            isScreenInteractive: Boolean
        ): Long = when {
            !hasWifiOrLan -> BG_DISCOVERY_NO_LAN_MS
            !isScreenInteractive -> BG_DISCOVERY_SCREEN_OFF_MS
            attempt <= 10 -> BG_DISCOVERY_FAST_MS
            else -> BG_DISCOVERY_STEADY_MS
        }

        internal fun shouldHoldRadioLocks(
            activeStreams: Int,
            millisSinceLastTraffic: Long
        ): Boolean = activeStreams > 0 || millisSinceLastTraffic < IDLE_LOCK_RELEASE_MS

        internal fun computeTickerDelayMs(
            isIdleSample: Boolean,
            millisSinceLastTraffic: Long,
            isScreenInteractive: Boolean
        ): Long = when {
            !isIdleSample || millisSinceLastTraffic < 10_000L -> TICKER_ACTIVE_MS
            isScreenInteractive -> TICKER_IDLE_INTERACTIVE_MS
            else -> TICKER_IDLE_SCREEN_OFF_MS
        }

        /**
         * Determines whether the Client VPN watchdog should open a synthetic TCP probe to the Host.
         * - Always probes on `tickCount == 1` to populate initial Host RTT.
         * - Probes every 6s when previous probes failed so auto-reconnect stays fast.
         * - Skips redundant probes while live tunnel traffic is actively flowing (refreshing RTT
         *   every 24s), relaxes idle probing to 15s when screen is on, and 45s when screen is off
         *   to cut radio/baseband battery drain dramatically.
         */
        internal fun shouldProbeHostHeartbeat(
            tickCount: Int,
            secondsSinceLastTraffic: Long,
            secondsSinceLastProbe: Long,
            consecutiveHostFails: Int,
            isScreenInteractive: Boolean = true
        ): Boolean {
            if (tickCount == 1) return true
            if (tickCount <= 0) return false
            if (consecutiveHostFails > 0) {
                return secondsSinceLastProbe >= HEARTBEAT_INTERVAL_SEC
            }
            val trafficRecentlyActive = secondsSinceLastTraffic < HEARTBEAT_INTERVAL_SEC
            return when {
                trafficRecentlyActive -> secondsSinceLastProbe >= ACTIVE_TRAFFIC_RTT_REFRESH_SEC
                isScreenInteractive -> secondsSinceLastProbe >= IDLE_HEARTBEAT_INTERVAL_SEC
                else -> secondsSinceLastProbe >= IDLE_SCREEN_OFF_HEARTBEAT_INTERVAL_SEC
            }
        }

        /**
         * Computes battery-friendly retry delay for Always-On Standby & Auto-Reconnect loops.
         * When no Wi-Fi or local LAN interface is active, waits 30s (woken immediately by
         * [ConnectivityManager.NetworkCallback] as soon as Wi-Fi connects).
         */
        internal fun computeAlwaysOnBackoffMs(attempt: Int, hasWifiOrLan: Boolean): Long {
            if (!hasWifiOrLan) return 30_000L
            return when {
                attempt <= 2 -> 2_000L
                attempt <= 5 -> 3_500L
                attempt <= 10 -> 7_500L
                attempt <= 20 -> 15_000L
                else -> 25_000L
            }
        }

        @Volatile
        private var activeServiceInstance: ClientProxyVpnService? = null

        @Volatile
        private var lastDisconnectWasManual: Boolean = false

        fun wasDisconnectedManually(): Boolean = lastDisconnectWasManual

        fun clearManualDisconnectFlag() {
            lastDisconnectWasManual = false
        }

        fun protectControlSocket(socket: Socket): Boolean =
            activeServiceInstance?.protect(socket) ?: true

        fun protectControlDatagram(socket: DatagramSocket): Boolean =
            activeServiceInstance?.protect(socket) ?: true

        internal fun classifyLaunchOrigin(
            action: String?,
            appInitiated: Boolean
        ): ClientVpnLaunchOrigin = when {
            action == ACTION_DISCONNECT && appInitiated -> ClientVpnLaunchOrigin.APP_DISCONNECT
            action == ACTION_FLUSH_DNS_CACHE && appInitiated -> ClientVpnLaunchOrigin.APP_FLUSH_DNS
            action == ACTION_RESET_STATS && appInitiated -> ClientVpnLaunchOrigin.APP_RESET_STATS
            action == ACTION_HOT_RELOAD && appInitiated -> ClientVpnLaunchOrigin.APP_HOT_RELOAD
            action == ACTION_CONNECT && appInitiated -> ClientVpnLaunchOrigin.APP_CONNECT
            else -> ClientVpnLaunchOrigin.SYSTEM_ALWAYS_ON
        }

        fun notifyHostsRefreshed(hosts: List<DiscoveredRelayHost>) {
            val svc = activeServiceInstance ?: return
            if ((_state.value.isWaitingForHost || _state.value.autoConnectWatchActive) && hosts.isNotEmpty()) {
                svc.alwaysOnWakeChannel.trySend(Unit)
                svc.backgroundWatchWakeChannel.trySend(Unit)
            }
        }

        private val _state = MutableStateFlow(ClientTunnelState())
        val state: StateFlow<ClientTunnelState> = _state.asStateFlow()

        fun updateDiscoveredHosts(
            hosts: List<DiscoveredRelayHost>,
            isScanning: Boolean = false,
            statusDetail: String? = null
        ) {
            val prev = _state.value
            val keepLiveStatus = prev.status == ClientTunnelStatus.CONNECTED ||
                prev.status == ClientTunnelStatus.CONNECTING ||
                prev.status == ClientTunnelStatus.RECONNECTING

            val nextSelected = prev.selectedHost?.let { sel ->
                hosts.firstOrNull { it.key == sel.key }
                    ?: when {
                        keepLiveStatus -> sel
                        hosts.isEmpty() -> sel
                        sel.source == HostDiscoverySource.MANUAL -> sel
                        else -> hosts.firstOrNull()
                    }
            } ?: hosts.firstOrNull()
            val nextActive = prev.activeHost?.let { active ->
                hosts.firstOrNull { it.key == active.key } ?: active
            }

            val nextStatus = if (keepLiveStatus) {
                prev.status
            } else if (isScanning) {
                ClientTunnelStatus.DISCOVERING
            } else {
                ClientTunnelStatus.DISCONNECTED
            }

            val nextDetail = statusDetail ?: when {
                prev.isConnected || prev.isReconnecting || prev.isWaitingForHost || prev.autoConnectWatchActive ->
                    prev.statusDetail
                isScanning -> "Scanning Wi-Fi Direct & hotspot gateway for RelayGate Host…"
                hosts.isNotEmpty() -> "Found ${hosts.size} RelayGate Host${if (hosts.size == 1) "" else "s"} ready to connect."
                else -> "Join the Host phone's Wi-Fi Direct or Hotspot, then tap the refresh button to scan."
            }

            if (prev.isScanning == isScanning &&
                prev.status == nextStatus &&
                prev.discoveredHosts == hosts &&
                prev.selectedHost == nextSelected &&
                prev.activeHost == nextActive &&
                prev.statusDetail == nextDetail
            ) {
                return
            }

            _state.value = prev.copy(
                isScanning = isScanning,
                status = nextStatus,
                discoveredHosts = hosts,
                selectedHost = nextSelected,
                activeHost = nextActive,
                statusDetail = nextDetail
            )
        }

        fun selectHost(host: DiscoveredRelayHost) {
            val prev = _state.value
            val merged = if (prev.discoveredHosts.any { it.key == host.key }) {
                prev.discoveredHosts.map { if (it.key == host.key) host else it }
            } else {
                listOf(host) + prev.discoveredHosts
            }
            _state.value = prev.copy(
                discoveredHosts = merged,
                selectedHost = host,
                errorMessage = null
            )
        }

        fun setError(message: String) {
            _state.value = _state.value.copy(
                status = ClientTunnelStatus.ERROR,
                isScanning = false,
                errorMessage = message
            )
        }

        fun startTunnel(
            context: Context,
            host: DiscoveredRelayHost,
            ports: ClientPortSelection = ClientPortSelection(),
            settings: ClientVpnDataSettings = ClientVpnDataSettings()
        ) {
            val intent = buildTunnelIntent(context, ACTION_CONNECT, host, ports, settings)
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { err ->
                setError("Unable to start Client Mode VPN: ${err.message ?: "restricted"}")
            }
        }

        fun hotReloadTunnel(
            context: Context,
            host: DiscoveredRelayHost,
            ports: ClientPortSelection = ClientPortSelection(),
            settings: ClientVpnDataSettings = ClientVpnDataSettings()
        ) {
            val curStatus = _state.value.status
            if (curStatus != ClientTunnelStatus.CONNECTED && curStatus != ClientTunnelStatus.RECONNECTING) {
                return
            }
            val intent = buildTunnelIntent(context, ACTION_HOT_RELOAD, host, ports, settings)
            runCatching { context.startService(intent) }
        }

        private fun buildTunnelIntent(
            context: Context,
            actionName: String,
            host: DiscoveredRelayHost,
            ports: ClientPortSelection,
            settings: ClientVpnDataSettings
        ): Intent {
            val safePorts = ports.normalizedOrDefault()
            return Intent(context, ClientProxyVpnService::class.java).apply {
                action = actionName
                putExtra(EXTRA_APP_INITIATED, true)
                putExtra(EXTRA_HOST_IP, host.hostIp)
                putExtra(EXTRA_HTTP_PORT, host.httpPort)
                putExtra(EXTRA_SOCKS_PORT, host.socksPort)
                putExtra(EXTRA_DNS_PORT, host.dnsPort)
                putExtra(EXTRA_VPN_ACTIVE, host.vpnActive)
                putExtra(EXTRA_DOH_PROVIDER, host.dohProviderName)
                putExtra(EXTRA_USE_HTTP, safePorts.useHttp)
                putExtra(EXTRA_USE_SOCKS, safePorts.useSocks)
                putExtra(EXTRA_USE_DNS, safePorts.useDns)
                putExtra(EXTRA_MTU, settings.normalizedMtu)
                putExtra(EXTRA_BYPASS_LAN, settings.bypassLan)
                putExtra(EXTRA_BLOCK_IPV6, settings.blockIpv6Leaks)
                putExtra(EXTRA_AUTO_RECONNECT, settings.autoReconnect)
                putExtra(EXTRA_QUIC_FAILOVER, settings.quicFastFailover)
                putExtra(EXTRA_METERED_SAVER, settings.meteredDataSaver)
                putExtra(EXTRA_DATA_LIMIT_MB, settings.sessionDataLimitMb)
                putExtra(EXTRA_SPLIT_MODE, settings.splitTunnelMode.id)
                putStringArrayListExtra(EXTRA_SPLIT_PACKAGES, ArrayList(settings.splitTunnelPackages))
            }
        }

        fun stopTunnel(context: Context) {
            lastDisconnectWasManual = true
            val intent = Intent(context, ClientProxyVpnService::class.java).apply {
                action = ACTION_DISCONNECT
                putExtra(EXTRA_APP_INITIATED, true)
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                runCatching { context.stopService(Intent(context, ClientProxyVpnService::class.java)) }
            }
        }

        fun stopBackgroundWatch(context: Context, markManual: Boolean = false) {
            if (markManual) {
                lastDisconnectWasManual = true
            }
            if (!_state.value.autoConnectWatchActive) return
            val intent = Intent(context, ClientProxyVpnService::class.java).apply {
                action = ACTION_STOP_BACKGROUND_WATCH
                putExtra(EXTRA_APP_INITIATED, true)
            }
            runCatching { context.startService(intent) }
        }

        fun flushDnsCache(context: Context) {
            if (!_state.value.isConnected) return
            val intent = Intent(context, ClientProxyVpnService::class.java).apply {
                action = ACTION_FLUSH_DNS_CACHE
                putExtra(EXTRA_APP_INITIATED, true)
            }
            runCatching { context.startService(intent) }
        }

        fun resetSessionStats(context: Context) {
            if (!_state.value.isConnected) {
                _state.value = _state.value.copy(
                    tunnelBytesUp = 0L,
                    tunnelBytesDown = 0L,
                    currentUpBps = 0L,
                    currentDownBps = 0L,
                    peakUpBps = 0L,
                    peakDownBps = 0L,
                    throughputHistory = emptyList(),
                    dnsQueriesForwarded = 0L,
                    dnsCacheHits = 0L,
                    tcpStreamsForwarded = 0L,
                    ipv6PacketsBlocked = 0L,
                    quicPacketsRejected = 0L,
                    dataLimitReached = false
                )
                return
            }
            val intent = Intent(context, ClientProxyVpnService::class.java).apply {
                action = ACTION_RESET_STATS
                putExtra(EXTRA_APP_INITIATED, true)
            }
            runCatching { context.startService(intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tunnelLock = Any()
    private val tunnelGeneration = AtomicLong(0L)
    private var tunInterface: ParcelFileDescriptor? = null
    private var packetRelay: TunPacketRelay? = null
    private var localLoopbackProxyServer: ServerSocket? = null
    private var localProxyAcceptJob: Job? = null
    private val activeForwardJobs = ConcurrentHashMap.newKeySet<Job>()
    private val activeForwardSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val activeLoopbackStreams = AtomicInteger(0)
    private var relayJob: Job? = null
    private var standbyDrainJob: Job? = null
    private var tickerJob: Job? = null
    private var reconnectJob: Job? = null
    private var alwaysOnAcquireJob: Job? = null
    private var backgroundWatchJob: Job? = null
    private var hostGoodbyeJob: Job? = null
    private var goodbyeListenerSocket: DatagramSocket? = null
    private var bgBeaconListenerSocket: DatagramSocket? = null
    private val alwaysOnWakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val backgroundWatchWakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val tickerWakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val urgentHostCheckRequested = AtomicBoolean(false)
    private val urgentHostGoodbyeReceived = AtomicBoolean(false)
    private val lastTransportErrorWakeMs = AtomicLong(0L)
    private var wifiNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var isForegroundActive = false

    private val connectivityManager: ConnectivityManager? by lazy {
        getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }
    private val notificationManager: NotificationManager? by lazy {
        getSystemService(NotificationManager::class.java)
    }
    private val powerManager: PowerManager? by lazy {
        getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    private val wifiManager: WifiManager? by lazy {
        applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }

    private val radioLockSync = Any()
    @Volatile private var radioLocksHeld: Boolean = false
    @Volatile private var lastTrafficActivityMs: Long = 0L
    private val trafficSeenSinceTick = AtomicBoolean(false)
    private val pendingRadioLockAcquire = AtomicBoolean(false)
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastWakeLockRefreshMs: Long = 0L

    private val bytesUp = AtomicLong(0L)
    private val bytesDown = AtomicLong(0L)
    private val dnsForwarded = AtomicLong(0L)
    private val dnsCacheHits = AtomicLong(0L)
    private val tcpStreams = AtomicLong(0L)
    private val ipv6Blocked = AtomicLong(0L)
    private val quicRejected = AtomicLong(0L)

    @Volatile private var connectedAtMillis: Long = 0L
    @Volatile private var prevSampleBytesUp: Long = 0L
    @Volatile private var prevSampleBytesDown: Long = 0L
    @Volatile private var peakUpBps: Long = 0L
    @Volatile private var peakDownBps: Long = 0L
    @Volatile private var latestHostRttMs: Long? = null
    @Volatile private var appliedHost: DiscoveredRelayHost? = null
    @Volatile private var appliedPorts: ClientPortSelection? = null
    @Volatile private var appliedSettings: ClientVpnDataSettings? = null
    @Volatile private var liveSettings: ClientVpnDataSettings = ClientVpnDataSettings()
    @Volatile private var systemAlwaysOnSticky: Boolean = false
    private val throughputWindow = ArrayDeque<ThroughputSample>(MAX_THROUGHPUT_HISTORY + 1)

    override fun onCreate() {
        super.onCreate()
        activeServiceInstance = this
        PowerModeCoordinator.init(applicationContext)
        serviceScope.launch {
            PowerModeCoordinator.wakeEvents.collect { reason ->
                if (reason == "screen_on" || reason == "user_present" || reason.startsWith("network")) {
                    tickerWakeChannel.trySend(Unit)
                    alwaysOnWakeChannel.trySend(Unit)
                    backgroundWatchWakeChannel.trySend(Unit)
                }
            }
        }
        createNotificationChannel()
    }

    @Suppress("DEPRECATION")
    private fun hasLocalLanOrWifiNetwork(): Boolean {
        val cm = connectivityManager ?: return true
        return runCatching {
            cm.allNetworks.any { net ->
                val caps = cm.getNetworkCapabilities(net) ?: return@any false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            }
        }.getOrDefault(true)
    }

    private fun readSystemAlwaysOnFlags(systemServiceIntent: Boolean = false): Pair<Boolean, Boolean> {
        val (alwaysOnApi, lockdownApi) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { isAlwaysOn to isLockdownEnabled }.getOrDefault(false to false)
        } else {
            false to false
        }
        val effectiveAlwaysOn = alwaysOnApi || systemServiceIntent || systemAlwaysOnSticky || lockdownApi
        return effectiveAlwaysOn to lockdownApi
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_BACKGROUND_WATCH &&
            intent.getBooleanExtra(EXTRA_APP_INITIATED, false)
        ) {
            if (tunInterface == null) {
                cancelBackgroundWatchLocked()
                unregisterWifiWakeupCallback()
                _state.value = _state.value.copy(
                    autoConnectWatchActive = false,
                    isWaitingForHost = false,
                    statusDetail = "Background host scan stopped. Tap Connect or Refresh whenever ready."
                )
                if (isForegroundActive) {
                    runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
                    isForegroundActive = false
                    lastNotifiedText = null
                }
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val origin = classifyLaunchOrigin(
            action = intent?.action,
            appInitiated = intent?.getBooleanExtra(EXTRA_APP_INITIATED, false) ?: false
        )
        when (origin) {
            ClientVpnLaunchOrigin.APP_DISCONNECT -> {
                val (alwaysOn, lockdown) = readSystemAlwaysOnFlags()
                if (alwaysOn) {
                    _state.value = _state.value.copy(
                        isAlwaysOn = true,
                        isLockdownEnabled = lockdown,
                        lockdownRulesEnforced = lockdown,
                        statusDetail = "Always-On VPN is controlled by Android Settings."
                    )
                    return START_STICKY
                }
                lastDisconnectWasManual = true
                systemAlwaysOnSticky = false
                alwaysOnAcquireJob?.cancel()
                alwaysOnAcquireJob = null
                reconnectJob?.cancel()
                reconnectJob = null
                cancelBackgroundWatchLocked()
                tearDownTunnel()
                stopSelf()
                return START_NOT_STICKY
            }
            ClientVpnLaunchOrigin.APP_FLUSH_DNS -> {
                packetRelay?.flushDnsCache()
                _state.value = _state.value.copy(dnsCacheEntries = 0)
                return START_STICKY
            }
            ClientVpnLaunchOrigin.APP_RESET_STATS -> {
                resetCountersLocked()
                _state.value = _state.value.copy(
                    tunnelBytesUp = 0L,
                    tunnelBytesDown = 0L,
                    currentUpBps = 0L,
                    currentDownBps = 0L,
                    peakUpBps = 0L,
                    peakDownBps = 0L,
                    throughputHistory = emptyList(),
                    dnsQueriesForwarded = 0L,
                    dnsCacheHits = 0L,
                    tcpStreamsForwarded = 0L,
                    ipv6PacketsBlocked = 0L,
                    quicPacketsRejected = 0L,
                    dataLimitReached = false
                )
                return START_STICKY
            }
            ClientVpnLaunchOrigin.APP_CONNECT, ClientVpnLaunchOrigin.APP_HOT_RELOAD -> {
                val nonNullIntent = intent ?: return START_STICKY
                val isHotReload = origin == ClientVpnLaunchOrigin.APP_HOT_RELOAD
                if (isHotReload && tunInterface == null) {
                    return if (isForegroundActive) START_STICKY else {
                        stopSelf()
                        START_NOT_STICKY
                    }
                }
                if (!isHotReload) {
                    lastDisconnectWasManual = false
                    alwaysOnAcquireJob?.cancel()
                    alwaysOnAcquireJob = null
                    reconnectJob?.cancel()
                    reconnectJob = null
                    cancelBackgroundWatchLocked()
                    // Satisfy Android O+ startForegroundService() contract immediately before any early-return checks
                    if (!isForegroundActive && !startForegroundNotification("Starting Client Mode VPN…")) {
                        setError("Android blocked foreground VPN start. Keep RelayGate open and tap Connect.")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                }

                val hostIp = nonNullIntent.getStringExtra(EXTRA_HOST_IP)?.trim().orEmpty()
                val httpPort = nonNullIntent.getIntExtra(EXTRA_HTTP_PORT, 8080)
                val socksPort = nonNullIntent.getIntExtra(EXTRA_SOCKS_PORT, 1080)
                val dnsPort = nonNullIntent.getIntExtra(EXTRA_DNS_PORT, 5353)
                val vpnActive = nonNullIntent.getBooleanExtra(EXTRA_VPN_ACTIVE, false)
                val dohProvider = nonNullIntent.getStringExtra(EXTRA_DOH_PROVIDER).orEmpty().ifBlank { "DoH" }
                val ports = ClientPortSelection(
                    useHttp = nonNullIntent.getBooleanExtra(EXTRA_USE_HTTP, true),
                    useSocks = nonNullIntent.getBooleanExtra(EXTRA_USE_SOCKS, true),
                    useDns = nonNullIntent.getBooleanExtra(EXTRA_USE_DNS, true)
                )
                val rawSettings = ClientVpnDataSettings(
                    mtu = nonNullIntent.getIntExtra(EXTRA_MTU, ClientVpnDataSettings.DEFAULT_MTU),
                    bypassLan = nonNullIntent.getBooleanExtra(EXTRA_BYPASS_LAN, true),
                    blockIpv6Leaks = nonNullIntent.getBooleanExtra(EXTRA_BLOCK_IPV6, true),
                    autoReconnect = nonNullIntent.getBooleanExtra(EXTRA_AUTO_RECONNECT, true),
                    quicFastFailover = nonNullIntent.getBooleanExtra(EXTRA_QUIC_FAILOVER, true),
                    meteredDataSaver = nonNullIntent.getBooleanExtra(EXTRA_METERED_SAVER, false),
                    sessionDataLimitMb = nonNullIntent.getIntExtra(EXTRA_DATA_LIMIT_MB, 0),
                    splitTunnelMode = ClientSplitTunnelMode.fromId(nonNullIntent.getStringExtra(EXTRA_SPLIT_MODE)),
                    splitTunnelPackages = nonNullIntent.getStringArrayListExtra(EXTRA_SPLIT_PACKAGES)?.toSet().orEmpty()
                )
                val (alwaysOn, lockdown) = readSystemAlwaysOnFlags()
                val effectiveSettings = rawSettings.resolveEffectiveForSystem(alwaysOn, lockdown)

                if (!ports.isValid) {
                    if (isHotReload) return START_STICKY
                    tearDownTunnel(preserveSelectedHost = true, keepForeground = false)
                    setError("Select at least 1 port (HTTP, SOCKS5, or DoH) before connecting.")
                    stopSelf()
                    return START_NOT_STICKY
                }

                val portsValid = (!ports.useHttp || ProxySecurityGuard.isValidUnprivilegedPort(httpPort)) &&
                    (!ports.useSocks || ProxySecurityGuard.isValidUnprivilegedPort(socksPort)) &&
                    (!ports.useDns || ProxySecurityGuard.isValidUnprivilegedPort(dnsPort))

                if (!ProxySecurityGuard.isPrivateLanIpv4(hostIp) || !portsValid) {
                    if (isHotReload) return START_STICKY
                    tearDownTunnel(preserveSelectedHost = true, keepForeground = false)
                    setError("Invalid RelayGate Host address ($hostIp). Must be a private LAN IP with valid ports (1024–65535).")
                    stopSelf()
                    return START_NOT_STICKY
                }

                if (ports.useHttp && !ports.useSocks && !ports.useDns && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    if (isHotReload) return START_STICKY
                    tearDownTunnel(preserveSelectedHost = true, keepForeground = false)
                    setError("HTTP-only 1-Port mode requires Android 10+ (API 29). Select SOCKS5 or DoH on Android 9 and earlier.")
                    stopSelf()
                    return START_NOT_STICKY
                }

                val targetHost = DiscoveredRelayHost(
                    hostIp = hostIp,
                    httpPort = httpPort,
                    socksPort = socksPort,
                    dnsPort = dnsPort,
                    vpnActive = vpnActive,
                    dohProviderName = dohProvider,
                    source = HostDiscoverySource.GATEWAY_PROBE
                )

                if (isHotReload) {
                    when (ClientVpnDataSettings.classifyReload(
                        prevHost = appliedHost,
                        newHost = targetHost,
                        prevPorts = appliedPorts,
                        newPorts = ports,
                        prevSettings = appliedSettings,
                        newSettings = effectiveSettings
                    )) {
                        ClientTunnelReloadMode.NONE -> return START_STICKY
                        ClientTunnelReloadMode.IN_PLACE -> {
                            synchronized(tunnelLock) {
                                appliedHost = targetHost
                                appliedPorts = ports
                                appliedSettings = effectiveSettings
                                liveSettings = effectiveSettings
                                packetRelay?.setQuicFastFailover(effectiveSettings.quicFastFailover)
                            }
                            _state.value = _state.value.copy(
                                isAlwaysOn = alwaysOn,
                                isLockdownEnabled = lockdown,
                                lockdownRulesEnforced = lockdown,
                                sessionDataLimitMb = effectiveSettings.sessionDataLimitMb,
                                statusDetail = "Hot-reloaded settings (zero dropped sockets) -> ${ports.endpointSummary(targetHost)}"
                            )
                            return START_STICKY
                        }
                        ClientTunnelReloadMode.TUN_REBIND -> {
                            establishTunnel(targetHost, ports, rawSettings, isReconnect = true)
                            return START_STICKY
                        }
                    }
                } else {
                    establishTunnel(targetHost, ports, rawSettings, isReconnect = false)
                    return START_STICKY
                }
            }
            ClientVpnLaunchOrigin.SYSTEM_ALWAYS_ON -> {
                val isServiceInterface = intent?.action == SERVICE_INTERFACE
                if (isServiceInterface) {
                    systemAlwaysOnSticky = true
                }
                val (alwaysOn, lockdown) = readSystemAlwaysOnFlags(systemServiceIntent = isServiceInterface)
                if (!isForegroundActive && !startForegroundNotification(
                        if (lockdown) "Always-On Lockdown active — locating Host…" else "Always-On VPN active — locating Host…"
                    )
                ) {
                    setError("Android blocked Always-On foreground VPN start.")
                    stopSelf()
                    return START_NOT_STICKY
                }
                startAlwaysOnBootstrap(alwaysOn, lockdown)
                return START_STICKY
            }
        }
    }

    private fun startAlwaysOnBootstrap(alwaysOn: Boolean, lockdown: Boolean) {
        if (alwaysOnAcquireJob?.isActive == true) return
        reconnectJob?.cancel()
        reconnectJob = null

        alwaysOnAcquireJob = serviceScope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
            registerWifiWakeupCallback()
            val repo = GatewayPreferencesRepository.getInstance(applicationContext)

            // If user hasn't consented VPN permission yet, report and exit cleanly
            if (runCatching { prepare(applicationContext) != null }.getOrDefault(false)) {
                tearDownTunnel(preserveSelectedHost = true, keepForeground = false)
                setError("VPN permission is required before Always-On VPN can start. Open RelayGate and tap Connect once.")
                stopSelf()
                return@launch
            }

            var attempt = 0
            while (isActive) {
                attempt++
                val cfg = repo.configFlow.first()
                val ports = cfg.clientPortSelection
                val rawSettings = cfg.clientDataSettings
                val (liveAlwaysOn, liveLockdown) = readSystemAlwaysOnFlags(systemServiceIntent = alwaysOn)
                val hasLan = hasLocalLanOrWifiNetwork()

                // Skip UDP/TCP Host discovery when no Wi-Fi/LAN interface is attached;
                // ConnectivityManager.NetworkCallback wakes this loop immediately on association.
                val candidateHost = if (hasLan) findReachableHostForAlwaysOn(cfg, ports) else null
                if (candidateHost != null && !candidateHost.hasBlockingIssueFor(ports)) {
                    establishTunnel(candidateHost, ports, rawSettings, isReconnect = attempt > 1)
                    return@launch
                }

                // Immediately hold a Standby Lockdown-safe TUN on attempt 1 so Android's Always-On
                // manager registers an active interface without error notifications or traffic leaks.
                if (tunInterface == null) {
                    val standbyOk = establishStandbyAlwaysOnTunnel(
                        ports = ports,
                        rawSettings = rawSettings,
                        alwaysOn = liveAlwaysOn,
                        lockdown = liveLockdown
                    )
                    if (!standbyOk) {
                        tearDownTunnel(preserveSelectedHost = true, keepForeground = false)
                        setError("Unable to establish Always-On VPN interface. Grant VPN permission in RelayGate.")
                        stopSelf()
                        return@launch
                    }
                } else {
                    val nextDetail = when {
                        !hasLan && liveLockdown -> "Lockdown active — waiting for Wi-Fi connection…"
                        !hasLan -> "Always-On standby — waiting for Wi-Fi connection…"
                        liveLockdown -> "Always-On Lockdown active — waiting for RelayGate Host on Wi-Fi (attempt $attempt)…"
                        else -> "Always-On VPN standby — searching for RelayGate Host on Wi-Fi (attempt $attempt)…"
                    }
                    val prev = _state.value
                    if (prev.status != ClientTunnelStatus.RECONNECTING ||
                        prev.isAlwaysOn != liveAlwaysOn ||
                        prev.isLockdownEnabled != liveLockdown ||
                        !prev.isWaitingForHost ||
                        prev.reconnectAttempts != attempt ||
                        prev.statusDetail != nextDetail
                    ) {
                        _state.value = prev.copy(
                            status = ClientTunnelStatus.RECONNECTING,
                            isAlwaysOn = liveAlwaysOn,
                            isLockdownEnabled = liveLockdown,
                            lockdownRulesEnforced = liveLockdown,
                            isWaitingForHost = true,
                            reconnectAttempts = attempt,
                            statusDetail = nextDetail
                        )
                    }
                }

                val waitMs = computeAlwaysOnBackoffMs(attempt, hasLan)
                withTimeoutOrNull(waitMs) { alwaysOnWakeChannel.receive() }
            }
        }
    }

    private suspend fun findReachableHostForAlwaysOn(
        cfg: com.example.model.GatewayConfig,
        ports: ClientPortSelection
    ): DiscoveredRelayHost? {
        val savedIp = cfg.lastClientHostIp.trim()
        if (ProxySecurityGuard.isPrivateLanIpv4(savedIp)) {
            val direct = RelayHostDiscovery.verifyHostStatus(
                hostIp = savedIp,
                httpPort = cfg.lastClientHttpPort,
                fallbackSocksPort = cfg.lastClientSocksPort,
                fallbackDnsPort = cfg.lastClientDnsPort,
                source = HostDiscoverySource.MANUAL,
                allowLoopback = false,
                connectTimeoutMs = 450,
                soTimeoutMs = 650,
                protectSocket = { protect(it) }
            )
            if (direct != null && !direct.hasBlockingIssueFor(ports)) {
                updateDiscoveredHosts(listOf(direct), isScanning = false)
                return direct
            }
        }

        val discovered = RelayHostDiscovery.discoverHosts(
            context = applicationContext,
            lastSavedHostIp = savedIp,
            defaultHttpPort = cfg.lastClientHttpPort,
            defaultSocksPort = cfg.lastClientSocksPort,
            defaultDnsPort = cfg.lastClientDnsPort,
            protectSocket = { protect(it) },
            protectDatagram = { protect(it) }
        )
        if (discovered.isNotEmpty()) {
            updateDiscoveredHosts(discovered, isScanning = false)
        }
        return discovered.firstOrNull { !it.hasBlockingIssueFor(ports) } ?: discovered.firstOrNull()
    }

    private fun establishStandbyAlwaysOnTunnel(
        ports: ClientPortSelection,
        rawSettings: ClientVpnDataSettings,
        alwaysOn: Boolean,
        lockdown: Boolean
    ): Boolean = synchronized(tunnelLock) {
        tunnelGeneration.incrementAndGet()
        tearDownTunnelLocked(
            preserveSelectedHost = true,
            keepForeground = true,
            updateStateToDisconnected = false
        )

        val effectiveSettings = rawSettings.resolveEffectiveForSystem(alwaysOn, lockdown)
        val safeMtu = effectiveSettings.normalizedMtu
        val tunFd = runCatching {
            val builder = Builder()
                .setSession(if (lockdown) "RelayGate Lockdown Standby" else "RelayGate Always-On Standby")
                .setMtu(safeMtu)
                .addAddress(TUN_CLIENT_IP, 32)
                .addDnsServer(TUN_VIRTUAL_DNS_IP)
                .addRoute(TUN_VIRTUAL_DNS_IP, 32)

            val routes = if (lockdown || !effectiveSettings.bypassLan) {
                TunPacketRelay.buildIpv4RoutesExcludingIp("127.0.0.1")
            } else {
                TunPacketRelay.buildPublicIpv4RoutesExcludingPrivateLan()
            }
            for ((prefix, mask) in routes) {
                builder.addRoute(prefix, mask)
            }

            if (lockdown || effectiveSettings.blockIpv6Leaks) {
                runCatching {
                    builder.addAddress(TUN_CLIENT_IPV6, 128)
                    builder.addRoute("::", 0)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(effectiveSettings.meteredDataSaver)
            }
            runCatching { builder.addDisallowedApplication(packageName) }
            builder.establish()
        }.getOrNull() ?: return@synchronized false

        tunInterface = tunFd
        standbyDrainJob = serviceScope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
            val drainBuf = ByteArray(maxOf(safeMtu, 4096))
            runCatching {
                FileInputStream(tunFd.fileDescriptor).use { input ->
                    while (isActive) {
                        val read = input.read(drainBuf)
                        if (read <= 0) break
                    }
                }
            }
        }

        val detail = if (lockdown) {
            "Always-On Lockdown active — waiting for RelayGate Host on Wi-Fi…"
        } else {
            "Always-On VPN standby — searching for RelayGate Host on Wi-Fi…"
        }
        _state.value = _state.value.copy(
            status = ClientTunnelStatus.RECONNECTING,
            activeHost = null,
            activePorts = ports,
            activeMtu = safeMtu,
            isAlwaysOn = alwaysOn,
            isLockdownEnabled = lockdown,
            lockdownRulesEnforced = lockdown,
            isWaitingForHost = true,
            bypassLanActive = effectiveSettings.bypassLan,
            ipv6ProtectionActive = lockdown || effectiveSettings.blockIpv6Leaks,
            appliedSplitTunnelMode = effectiveSettings.effectiveSplitTunnelMode(packageName),
            appliedSplitTunnelCount = 0,
            currentUpBps = 0L,
            currentDownBps = 0L,
            activeTcpSessions = 0,
            errorMessage = null,
            statusDetail = detail
        )
        updateNotification(
            if (lockdown) "Lockdown Standby • Waiting for Host" else "Always-On Standby • Waiting for Host"
        )
        requestTileRefresh()
        true
    }

    private fun registerWifiWakeupCallback() {
        if (wifiNetworkCallback != null) return
        val cm = connectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                alwaysOnWakeChannel.trySend(Unit)
                backgroundWatchWakeChannel.trySend(Unit)
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
                alwaysOnWakeChannel.trySend(Unit)
                backgroundWatchWakeChannel.trySend(Unit)
            }

            override fun onLost(network: Network) {
                alwaysOnWakeChannel.trySend(Unit)
                backgroundWatchWakeChannel.trySend(Unit)
                tickerWakeChannel.trySend(Unit)
            }
        }
        runCatching {
            cm.registerNetworkCallback(req, cb)
            wifiNetworkCallback = cb
        }
    }

    private fun unregisterWifiWakeupCallback() {
        val cb = wifiNetworkCallback ?: return
        wifiNetworkCallback = null
        val cm = connectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private fun establishTunnel(
        host: DiscoveredRelayHost,
        ports: ClientPortSelection,
        rawSettings: ClientVpnDataSettings,
        isReconnect: Boolean
    ): Unit = synchronized(tunnelLock) {
        cancelBackgroundWatchLocked()
        lastDisconnectWasManual = false
        val (alwaysOn, lockdown) = readSystemAlwaysOnFlags()
        val settings = rawSettings.resolveEffectiveForSystem(alwaysOn, lockdown)
        val currentGen = tunnelGeneration.incrementAndGet()
        tearDownTunnelLocked(
            preserveSelectedHost = true,
            keepForeground = true,
            updateStateToDisconnected = false
        )

        val endpointSummary = ports.endpointSummary(host)
        val safeMtu = settings.normalizedMtu
        _state.value = _state.value.copy(
            status = if (isReconnect) ClientTunnelStatus.RECONNECTING else ClientTunnelStatus.CONNECTING,
            selectedHost = host,
            activePorts = ports,
            activeMtu = safeMtu,
            isAlwaysOn = alwaysOn,
            isLockdownEnabled = lockdown,
            lockdownRulesEnforced = lockdown,
            isWaitingForHost = false,
            autoConnectWatchActive = false,
            dataLimitReached = false,
            errorMessage = null,
            statusDetail = if (isReconnect) {
                "Re-establishing ${ports.shortLabel} to $endpointSummary…"
            } else {
                "Connecting ${ports.shortLabel} to $endpointSummary…"
            }
        )

        if (isForegroundActive) {
            updateNotification("Connecting ${ports.countBadge} -> ${host.hostIp}…")
        } else if (!startForegroundNotification("Connecting ${ports.countBadge} -> ${host.hostIp}…")) {
            setError("Android blocked foreground VPN start. Keep RelayGate open and tap Connect.")
            stopSelf()
            return
        }

        // Only bind the local loopback HTTP proxy forwarder when HTTP port is selected (API 29+)
        val loopbackServer = if (ports.useHttp && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                java.nio.channels.ServerSocketChannel.open().apply {
                    socket().apply {
                        reuseAddress = false
                        receiveBufferSize = SocketRelayEngine.currentSocketBufferBytes()
                        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 256)
                    }
                }.socket()
            }.getOrNull()
        } else {
            null
        }
        localLoopbackProxyServer = loopbackServer
        val localLoopbackPort = loopbackServer?.localPort ?: -1

        var appliedSplitMode = ClientSplitTunnelMode.OFF
        var appliedSplitCount = 0
        val ipv6LeakGuardActive = lockdown || (settings.blockIpv6Leaks && (ports.useSocks || ports.useDns))

        val tunFd = runCatching {
            val builder = Builder()
                .setSession("RelayGate Client (${ports.countBadge})")
                .setMtu(safeMtu)
                .addAddress(TUN_CLIENT_IP, 32)

            if (ports.useDns) {
                builder.addDnsServer(TUN_VIRTUAL_DNS_IP)
                builder.addRoute(TUN_VIRTUAL_DNS_IP, 32)
            }

            if (ports.useSocks || lockdown) {
                val routes = if (settings.bypassLan && !lockdown) {
                    TunPacketRelay.buildPublicIpv4RoutesExcludingPrivateLan()
                } else {
                    TunPacketRelay.buildIpv4RoutesExcludingIp(host.hostIp)
                }
                for ((prefix, mask) in routes) {
                    builder.addRoute(prefix, mask)
                }
            } else if (!ports.useDns) {
                // HTTP-only 1-Port mode: attach a non-conflicting single virtual IP route so Android
                // establishes the VPN interface and applies system-wide setHttpProxy() without capturing
                // raw TCP or native Wi-Fi DNS packets.
                builder.addRoute(TUN_VIRTUAL_DNS_IP, 32)
            }

            // Strict IPv6 Leak Protection: capture IPv6 ::/0 into TUN and cleanly drop in TunPacketRelay
            // so apps cannot leak outside the IPv4 SOCKS5/HTTP tunnel over dual-stack Wi-Fi networks.
            if (ipv6LeakGuardActive) {
                runCatching {
                    builder.addAddress(TUN_CLIENT_IPV6, 128)
                    builder.addRoute("::", 0)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(settings.meteredDataSaver)
                if (ports.useHttp) {
                    if (localLoopbackPort in 1..65535) {
                        builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", localLoopbackPort))
                    } else {
                        builder.setHttpProxy(ProxyInfo.buildDirectProxy(host.hostIp, host.httpPort))
                    }
                }
            }

            // Per-App Split Tunneling (under Lockdown, All Apps are routed so Android doesn't block excluded apps)
            val sanitizedApps = settings.sanitizedPackages(packageName)
            val requestedMode = settings.effectiveSplitTunnelMode(packageName)
            if (!lockdown && requestedMode == ClientSplitTunnelMode.INCLUDE_ONLY && sanitizedApps.isNotEmpty()) {
                var addedCount = 0
                for (pkg in sanitizedApps) {
                    if (runCatching { builder.addAllowedApplication(pkg); true }.getOrDefault(false)) {
                        addedCount++
                    }
                }
                if (addedCount > 0) {
                    appliedSplitMode = ClientSplitTunnelMode.INCLUDE_ONLY
                    appliedSplitCount = addedCount
                } else {
                    // Fallback to excluding self if none of the selected apps are currently installed
                    runCatching { builder.addDisallowedApplication(packageName) }
                }
            } else {
                // Always exclude RelayGate itself so our protected & discovery sockets stay outside TUN
                runCatching { builder.addDisallowedApplication(packageName) }
                if (!lockdown && requestedMode == ClientSplitTunnelMode.EXCLUDE && sanitizedApps.isNotEmpty()) {
                    var excludedCount = 0
                    for (pkg in sanitizedApps) {
                        if (runCatching { builder.addDisallowedApplication(pkg); true }.getOrDefault(false)) {
                            excludedCount++
                        }
                    }
                    if (excludedCount > 0) {
                        appliedSplitMode = ClientSplitTunnelMode.EXCLUDE
                        appliedSplitCount = excludedCount
                    }
                }
            }

            builder.establish()
        }.getOrNull()

        if (tunFd == null) {
            tearDownTunnel(preserveSelectedHost = true, keepForeground = false)
            setError("VPN permission required or revoked. Tap Connect again to approve.")
            stopSelf()
            return
        }

        tunInterface = tunFd
        lastTrafficActivityMs = System.currentTimeMillis()
        acquireRadioLocks()
        if (!isReconnect) {
            resetCountersLocked()
            connectedAtMillis = System.currentTimeMillis()
        }

        if (loopbackServer != null) {
            startLocalLoopbackProxyForwarder(loopbackServer, host)
        }

        if (ports.useSocks || ports.useDns || ipv6LeakGuardActive) {
            val relay = TunPacketRelay(
                hostIp = host.hostIp,
                hostSocksPort = host.socksPort,
                hostDnsPort = host.dnsPort,
                protectDatagram = { udp -> protect(udp) },
                protectSocket = { sock -> protect(sock) },
                onBytesTransferred = { up, down ->
                    if (up > 0L) bytesUp.addAndGet(up)
                    if (down > 0L) bytesDown.addAndGet(down)
                    if (up > 0L || down > 0L) markTrafficActivity()
                },
                onDnsForwarded = {
                    dnsForwarded.incrementAndGet()
                    markTrafficActivity()
                },
                onTcpStreamOpened = {
                    tcpStreams.incrementAndGet()
                    markTrafficActivity()
                },
                socksEnabled = ports.useSocks,
                dnsEnabled = ports.useDns,
                mtu = safeMtu,
                quicFastFailover = settings.quicFastFailover,
                onDnsCacheHit = { dnsCacheHits.incrementAndGet() },
                onIpv6Blocked = { ipv6Blocked.incrementAndGet() },
                onQuicRejected = { quicRejected.incrementAndGet() },
                onHostConnectError = { notifyHostTransportError() }
            )
            packetRelay = relay

            val fd = tunFd.fileDescriptor
            val tunIn = FileInputStream(fd)
            val tunOut = FileOutputStream(fd)

            relayJob = serviceScope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
                relay.runLoop(serviceScope, tunIn, tunOut)
            }
        }

        val activeChannelsDetail = buildList {
            if (ports.useHttp) add("HTTP :${host.httpPort}")
            if (ports.useSocks) add("SOCKS5 :${host.socksPort}")
            if (ports.useDns) add("DoH :${host.dnsPort}")
        }.joinToString(" + ")

        val modeLabel = buildString {
            append("${ports.countBadge} • $activeChannelsDetail -> ${host.hostIp}")
            append(" • MTU $safeMtu")
            if (ipv6LeakGuardActive) append(" • IPv6 Guard")
            if (lockdown) append(" • Lockdown")
        }

        appliedHost = host
        appliedPorts = ports
        appliedSettings = settings
        liveSettings = settings

        _state.value = _state.value.copy(
            status = ClientTunnelStatus.CONNECTED,
            activeHost = host,
            selectedHost = host,
            activePorts = ports,
            tunnelBytesUp = bytesUp.get(),
            tunnelBytesDown = bytesDown.get(),
            dnsQueriesForwarded = dnsForwarded.get(),
            dnsCacheHits = dnsCacheHits.get(),
            dnsCacheEntries = packetRelay?.dnsCacheSize() ?: 0,
            tcpStreamsForwarded = tcpStreams.get(),
            activeTcpSessions = currentActiveStreamCount(),
            ipv6PacketsBlocked = ipv6Blocked.get(),
            quicPacketsRejected = quicRejected.get(),
            hostLatencyMs = latestHostRttMs,
            reconnectAttempts = 0,
            activeMtu = safeMtu,
            bypassLanActive = settings.bypassLan,
            ipv6ProtectionActive = ipv6LeakGuardActive,
            meteredDataSaverActive = settings.meteredDataSaver,
            sessionDataLimitMb = settings.sessionDataLimitMb,
            dataLimitReached = false,
            appliedSplitTunnelMode = appliedSplitMode,
            appliedSplitTunnelCount = appliedSplitCount,
            isAlwaysOn = alwaysOn,
            isLockdownEnabled = lockdown,
            lockdownRulesEnforced = lockdown,
            isWaitingForHost = false,
            autoConnectWatchActive = false,
            uptimeSeconds = ((System.currentTimeMillis() - connectedAtMillis) / 1000L).coerceAtLeast(0L),
            statusDetail = modeLabel,
            errorMessage = null
        )
        PowerModeCoordinator.reportWorkload(
            clientConnected = true,
            activeStreams = currentActiveStreamCount(),
            wakeReason = "client_connected"
        )
        requestTileRefresh()
        updateNotification("${ports.countBadge} -> $endpointSummary")

        registerWifiWakeupCallback()
        startHostGoodbyeListener(currentGen, host.hostIp)
        startTelemetryAndWatchdogTicker(currentGen, host, ports, endpointSummary)
    }

    private fun startTelemetryAndWatchdogTicker(
        expectedGeneration: Long,
        host: DiscoveredRelayHost,
        ports: ClientPortSelection,
        endpointSummary: String
    ) {
        tickerJob?.cancel()
        urgentHostCheckRequested.set(false)
        urgentHostGoodbyeReceived.set(false)
        tickerJob = serviceScope.launch(Dispatchers.Default) {
            var tickCount = 1
            var consecutiveHostFails = 0
            var consecutiveRefused = 0
            var consecutiveUnreachable = 0
            var lastProbeOutcome = HostProbeOutcome.REACHABLE
            val startNowMs = System.currentTimeMillis()
            var prevSampleTimeMs = startNowMs - 1_000L
            var lastProbeMs = startNowMs
            var lastNotifUpdateMs = 0L
            var cachedHistorySnapshot = emptyList<ThroughputSample>()
            var lastIdleEmitted = false
            var lastNotifiedZeroSpeed = false
            var lastNotifiedTotalBytes = -1L
            while (isActive && tunnelGeneration.get() == expectedGeneration && tunInterface != null) {
                val activeSettings = liveSettings
                val nowMs = System.currentTimeMillis()
                val elapsedMs = (nowMs - prevSampleTimeMs).coerceAtLeast(1L)
                prevSampleTimeMs = nowMs

                val curUp = bytesUp.get()
                val curDown = bytesDown.get()
                val deltaUp = (curUp - prevSampleBytesUp).coerceAtLeast(0L)
                val deltaDown = (curDown - prevSampleBytesDown).coerceAtLeast(0L)
                prevSampleBytesUp = curUp
                prevSampleBytesDown = curDown

                val upBps = (deltaUp * 1000L) / elapsedMs
                val downBps = (deltaDown * 1000L) / elapsedMs
                if (trafficSeenSinceTick.getAndSet(false) || deltaUp > 0L || deltaDown > 0L) {
                    lastTrafficActivityMs = nowMs
                }

                if (upBps > peakUpBps) peakUpBps = upBps
                if (downBps > peakDownBps) peakDownBps = downBps

                val activeStreams = currentActiveStreamCount()
                PowerModeCoordinator.reportWorkload(clientConnected = true, activeStreams = activeStreams)
                val isIdleSample = deltaUp == 0L && deltaDown == 0L && activeStreams == 0
                val interactive = isScreenInteractive()
                val msSinceTraffic = (nowMs - lastTrafficActivityMs).coerceAtLeast(0L)

                val uptimeSec = ((nowMs - connectedAtMillis) / 1000L).coerceAtLeast(0L)
                val totalSessionBytes = curUp + curDown

                // 1. Session Data Cap Guard — auto-disconnect cleanly when limit is reached
                if (activeSettings.isDataLimitExceeded(totalSessionBytes)) {
                    synchronized(tunnelLock) {
                        if (tunnelGeneration.get() != expectedGeneration) return@launch
                        tunnelGeneration.incrementAndGet()
                        tearDownTunnelLocked(
                            preserveSelectedHost = true,
                            keepForeground = false,
                            updateStateToDisconnected = false
                        )
                        _state.value = _state.value.copy(
                            status = ClientTunnelStatus.DISCONNECTED,
                            activeHost = null,
                            tunnelBytesUp = curUp,
                            tunnelBytesDown = curDown,
                            currentUpBps = 0L,
                            currentDownBps = 0L,
                            activeTcpSessions = 0,
                            dataLimitReached = true,
                            autoConnectWatchActive = false,
                            statusDetail = "Session data cap (${formatLimitMb(activeSettings.sessionDataLimitMb)}) reached — tunnel auto-disconnected to protect Host data.",
                            errorMessage = null
                        )
                    }
                    requestTileRefresh()
                    stopSelf()
                    return@launch
                }

                // Append sparkline sample; skip cloning full deque while completely idle
                val shouldPublishUi = !isIdleSample || !lastIdleEmitted || (interactive && tickCount % 3 == 0)
                val historyToEmit = synchronized(throughputWindow) {
                    throughputWindow.addLast(
                        ThroughputSample(
                            timestampMillis = nowMs,
                            upBytesPerSec = upBps,
                            downBytesPerSec = downBps
                        )
                    )
                    while (throughputWindow.size > MAX_THROUGHPUT_HISTORY) {
                        throughputWindow.removeFirst()
                    }
                    if (shouldPublishUi) {
                        cachedHistorySnapshot = throughputWindow.toList()
                    }
                    cachedHistorySnapshot
                }
                lastIdleEmitted = isIdleSample

                if (shouldPublishUi) {
                    _state.value = _state.value.copy(
                        tunnelBytesUp = curUp,
                        tunnelBytesDown = curDown,
                        currentUpBps = upBps,
                        currentDownBps = downBps,
                        peakUpBps = peakUpBps,
                        peakDownBps = peakDownBps,
                        throughputHistory = historyToEmit,
                        dnsQueriesForwarded = dnsForwarded.get(),
                        dnsCacheHits = dnsCacheHits.get(),
                        dnsCacheEntries = if (ports.useDns) (packetRelay?.dnsCacheSize() ?: 0) else 0,
                        tcpStreamsForwarded = tcpStreams.get(),
                        activeTcpSessions = activeStreams,
                        ipv6PacketsBlocked = ipv6Blocked.get(),
                        quicPacketsRejected = quicRejected.get(),
                        hostLatencyMs = latestHostRttMs,
                        uptimeSeconds = uptimeSec
                    )
                }

                // 2. Demand-driven Radio Lock lifecycle: hold WakeLock + Low-Latency WifiLock only while
                //    active streams exist or within 25s of traffic; release when idle so SoC/Wi-Fi PSM sleeps
                //    while ForegroundService + TUN FD stay alive and never get shut down.
                if (shouldHoldRadioLocks(activeStreams, msSinceTraffic)) {
                    if (!radioLocksHeld || (nowMs - lastWakeLockRefreshMs) >= WAKE_LOCK_TIMEOUT_MS / 2L) {
                        acquireRadioLocks()
                    }
                } else if (radioLocksHeld && !trafficSeenSinceTick.get()) {
                    releaseRadioLocks()
                }

                // 3. Live notification speed readout every >=3s; skip formatting when idle & unchanged
                if (nowMs - lastNotifUpdateMs >= 3_000L) {
                    val zeroSpeed = upBps == 0L && downBps == 0L
                    if (!(zeroSpeed && lastNotifiedZeroSpeed && lastNotifiedTotalBytes == totalSessionBytes)) {
                        lastNotifUpdateMs = nowMs
                        lastNotifiedZeroSpeed = zeroSpeed
                        lastNotifiedTotalBytes = totalSessionBytes
                        val speedLine = "↓ ${formatRateCompact(downBps)} • ↑ ${formatRateCompact(upBps)} • ${formatBytesCompact(totalSessionBytes)}"
                        updateNotification("$speedLine ($endpointSummary)")
                    }
                }

                // 4. Immediate Wi-Fi/LAN loss check so Client doesn't blackhole traffic if Hotspot/Wi-Fi drops
                if (!hasLocalLanOrWifiNetwork()) {
                    handleHostGatewayLost(
                        expectedGeneration = expectedGeneration,
                        host = host,
                        ports = ports,
                        settings = activeSettings,
                        outcome = HostProbeOutcome.UNREACHABLE,
                        networkLost = true
                    )
                    return@launch
                }

                // 5. Traffic-aware, goodbye-aware & screen-aware Host RTT Heartbeat Watchdog
                val goodbyeTriggered = urgentHostGoodbyeReceived.getAndSet(false)
                val transportErrorTriggered = urgentHostCheckRequested.getAndSet(false)
                val msSinceLastProbe = (nowMs - lastProbeMs).coerceAtLeast(0L)
                val confirmDue = when {
                    consecutiveRefused > 0 -> msSinceLastProbe >= HOST_REFUSED_CONFIRM_DELAY_MS
                    consecutiveUnreachable > 0 -> msSinceLastProbe >= HOST_UNREACHABLE_CONFIRM_DELAY_MS
                    else -> false
                }
                val shouldProbe = goodbyeTriggered ||
                    confirmDue ||
                    (transportErrorTriggered && msSinceLastProbe >= 800L) ||
                    shouldProbeHostHeartbeat(
                        tickCount = tickCount,
                        secondsSinceLastTraffic = msSinceTraffic / 1000L,
                        secondsSinceLastProbe = msSinceLastProbe / 1000L,
                        consecutiveHostFails = consecutiveHostFails,
                        isScreenInteractive = interactive
                    )

                if (shouldProbe) {
                    lastProbeMs = nowMs
                    val probePort = ports.primaryPortFor(host)
                    val (outcome, rtt) = probeHostReachabilityWithOutcome(host.hostIp, probePort)
                    lastProbeOutcome = outcome
                    if (outcome == HostProbeOutcome.REACHABLE && rtt != null) {
                        latestHostRttMs = rtt
                        consecutiveHostFails = 0
                        consecutiveRefused = 0
                        consecutiveUnreachable = 0
                    } else {
                        consecutiveHostFails++
                        if (outcome == HostProbeOutcome.CONNECTION_REFUSED) {
                            consecutiveRefused++
                        } else {
                            consecutiveUnreachable++
                        }
                        val hostOffConfirmed = goodbyeTriggered ||
                            shouldDisconnectOnHostLoss(outcome, consecutiveRefused, consecutiveUnreachable) ||
                            consecutiveHostFails >= CONSECUTIVE_UNREACHABLE_BEFORE_DISCONNECT
                        if (hostOffConfirmed) {
                            handleHostGatewayLost(
                                expectedGeneration = expectedGeneration,
                                host = host,
                                ports = ports,
                                settings = activeSettings,
                                outcome = outcome,
                                networkLost = false
                            )
                            return@launch
                        }
                    }
                }

                var sleepMs = computeTickerDelayMs(
                    isIdleSample = isIdleSample,
                    millisSinceLastTraffic = msSinceTraffic,
                    isScreenInteractive = interactive
                )
                if (consecutiveHostFails > 0) {
                    sleepMs = minOf(
                        sleepMs,
                        if (lastProbeOutcome == HostProbeOutcome.CONNECTION_REFUSED) {
                            HOST_REFUSED_CONFIRM_DELAY_MS
                        } else {
                            HOST_UNREACHABLE_CONFIRM_DELAY_MS
                        }
                    )
                }
                tickCount++
                withTimeoutOrNull(sleepMs) { tickerWakeChannel.receive() }
            }
        }
    }

    private suspend fun handleHostGatewayLost(
        expectedGeneration: Long,
        host: DiscoveredRelayHost,
        ports: ClientPortSelection,
        settings: ClientVpnDataSettings,
        outcome: HostProbeOutcome,
        networkLost: Boolean
    ) {
        val (alwaysOn, lockdown) = readSystemAlwaysOnFlags()
        if (alwaysOn || lockdown) {
            launchAutoReconnectLoop(expectedGeneration, host, ports, settings)
        } else {
            disconnectAfterHostTurnedOff(expectedGeneration, host, ports, settings, outcome, networkLost)
        }
    }

    private fun disconnectAfterHostTurnedOff(
        expectedGeneration: Long,
        host: DiscoveredRelayHost,
        ports: ClientPortSelection,
        settings: ClientVpnDataSettings,
        outcome: HostProbeOutcome,
        networkLost: Boolean
    ) {
        val keepWatching = settings.autoReconnect
        synchronized(tunnelLock) {
            if (tunnelGeneration.get() != expectedGeneration) return
            tunnelGeneration.incrementAndGet()
            tearDownTunnelLocked(
                preserveSelectedHost = false,
                keepForeground = keepWatching,
                updateStateToDisconnected = false
            )
        }
        lastDisconnectWasManual = false
        latestHostRttMs = null

        val reasonText = when {
            networkLost -> "Wi-Fi / Hotspot connection lost"
            outcome == HostProbeOutcome.CONNECTION_REFUSED -> "Host Gateway (${host.hostIp}) turned off"
            else -> "Host Gateway (${host.hostIp}) went offline"
        }
        val remainingHosts = _state.value.discoveredHosts.filterNot { it.hostIp == host.hostIp }
        val detail = if (keepWatching) {
            "$reasonText — tunnel disconnected. Refreshing in background for Hosts…"
        } else {
            "$reasonText — tunnel disconnected."
        }

        _state.value = _state.value.copy(
            status = ClientTunnelStatus.DISCONNECTED,
            isScanning = false,
            activeHost = null,
            discoveredHosts = remainingHosts,
            selectedHost = remainingHosts.firstOrNull(),
            currentUpBps = 0L,
            currentDownBps = 0L,
            activeTcpSessions = 0,
            hostLatencyMs = null,
            reconnectAttempts = 0,
            isWaitingForHost = false,
            autoConnectWatchActive = keepWatching,
            uptimeSeconds = 0L,
            statusDetail = detail,
            errorMessage = null
        )
        requestTileRefresh()
        com.example.network.GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Client Auto-Disconnect",
            detail = detail
        )

        if (keepWatching) {
            updateNotification("Disconnected • Refreshing for Hosts…")
            launchBackgroundHostWatchLoop(host, ports)
        } else {
            unregisterWifiWakeupCallback()
            stopSelf()
        }
    }

    private fun launchBackgroundHostWatchLoop(
        lastHost: DiscoveredRelayHost,
        initialPorts: ClientPortSelection
    ) {
        backgroundWatchJob?.cancel()
        registerWifiWakeupCallback()
        backgroundWatchJob = serviceScope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
            val beaconWakeJob = launch(ProxyConcurrencyPools.acceptorDispatcher) {
                val sock = runCatching {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        bind(InetSocketAddress("0.0.0.0", HostBeaconBroadcaster.BEACON_PORT))
                    }
                }.getOrNull() ?: return@launch
                bgBeaconListenerSocket = sock
                try {
                    val buf = ByteArray(512)
                    val pkt = DatagramPacket(buf, buf.size)
                    while (isActive && !sock.isClosed) {
                        try {
                            pkt.setLength(buf.size)
                            sock.receive(pkt)
                            val payload = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                            val senderIp = pkt.address?.hostAddress
                            if (RelayHostDiscovery.parseBeaconPacket(payload, senderIpFallback = senderIp) != null) {
                                backgroundWatchWakeChannel.trySend(Unit)
                            }
                        } catch (_: Exception) {
                            if (sock.isClosed) break
                        }
                    }
                } finally {
                    bgBeaconListenerSocket = null
                    runCatching { sock.close() }
                }
            }

            try {
                val repo = GatewayPreferencesRepository.getInstance(applicationContext)
                var attempt = 0
                while (isActive && tunInterface == null) {
                    attempt++
                    val cfg = runCatching { repo.configFlow.first() }.getOrDefault(com.example.model.GatewayConfig())
                    val localGatewayRunning = GatewayTelemetryStore.telemetry.value.status.let {
                        it == GatewayStatus.RUNNING || it == GatewayStatus.STARTING
                    }
                    if (cfg.appRole != AppRole.CLIENT ||
                        !cfg.clientAutoReconnect ||
                        lastDisconnectWasManual ||
                        localGatewayRunning
                    ) {
                        _state.value = _state.value.copy(
                            autoConnectWatchActive = false,
                            statusDetail = "Disconnected. Tap Connect whenever connected to the Host's Wi-Fi."
                        )
                        if (isForegroundActive) {
                            runCatching { ServiceCompat.stopForeground(this@ClientProxyVpnService, ServiceCompat.STOP_FOREGROUND_REMOVE) }
                            isForegroundActive = false
                            lastNotifiedText = null
                        }
                        unregisterWifiWakeupCallback()
                        stopSelf()
                        return@launch
                    }

                    val livePorts = if (attempt == 1) initialPorts else cfg.clientPortSelection
                    val hasLan = hasLocalLanOrWifiNetwork()
                    if (hasLan) {
                        val savedHintIp = cfg.lastClientHostIp.ifBlank { lastHost.hostIp }
                        val discovered = runCatching {
                            RelayHostDiscovery.discoverHosts(
                                context = applicationContext,
                                lastSavedHostIp = savedHintIp,
                                defaultHttpPort = cfg.lastClientHttpPort,
                                defaultSocksPort = cfg.lastClientSocksPort,
                                defaultDnsPort = cfg.lastClientDnsPort,
                                protectSocket = { protect(it) },
                                protectDatagram = { protect(it) }
                            )
                        }.getOrDefault(emptyList())

                        val compatible = discovered.firstOrNull { !it.hasBlockingIssueFor(livePorts) }
                        if (compatible != null && runCatching { prepare(applicationContext) == null }.getOrDefault(false)) {
                            beaconWakeJob.cancel()
                            runCatching { bgBeaconListenerSocket?.close() }
                            bgBeaconListenerSocket = null

                            runCatching {
                                repo.updateConfig { latest ->
                                    latest.copy(
                                        lastClientHostIp = compatible.hostIp,
                                        lastClientHttpPort = compatible.httpPort,
                                        lastClientSocksPort = compatible.socksPort,
                                        lastClientDnsPort = compatible.dnsPort
                                    )
                                }
                            }
                            updateDiscoveredHosts(
                                hosts = discovered,
                                isScanning = false,
                                statusDetail = "Found RelayGate Host ${compatible.hostIp} — auto-connecting…"
                            )
                            GatewayTelemetryStore.recordPolicyAuditEvent(
                                target = "Client Auto-Connect",
                                detail = "Auto-connected to discovered Host ${compatible.hostIp} (${livePorts.shortLabel})"
                            )
                            establishTunnel(compatible, livePorts, cfg.clientDataSettings, isReconnect = true)
                            return@launch
                        } else {
                            val watchDetail = when {
                                discovered.isNotEmpty() ->
                                    "Found ${discovered.size} Host(s), waiting for compatible ${livePorts.shortLabel}…"
                                else ->
                                    "Disconnected • Scanning Wi-Fi in background for RelayGate Hosts…"
                            }
                            updateDiscoveredHosts(
                                hosts = discovered,
                                isScanning = false,
                                statusDetail = watchDetail
                            )
                        }
                    } else {
                        updateDiscoveredHosts(
                            hosts = emptyList(),
                            isScanning = false,
                            statusDetail = "Disconnected • Waiting for Wi-Fi connection to scan for Hosts…"
                        )
                        updateNotification("Disconnected • Waiting for Wi-Fi")
                    }

                    val screenInteractive = isScreenInteractive()
                    if (!screenInteractive && !hasLan) {
                        // Zero periodic wakeups while screen is off without Wi-Fi/LAN;
                        // NetworkCallback / UDP beacon / SCREEN_ON wake immediately.
                        backgroundWatchWakeChannel.receive()
                    } else {
                        val waitMs = computeBackgroundDiscoveryIntervalMs(
                            attempt = attempt,
                            hasWifiOrLan = hasLan,
                            isScreenInteractive = screenInteractive
                        )
                        withTimeoutOrNull(waitMs) { backgroundWatchWakeChannel.receive() }
                    }
                }
            } finally {
                beaconWakeJob.cancel()
                runCatching { bgBeaconListenerSocket?.close() }
                bgBeaconListenerSocket = null
            }
        }
    }

    private fun startHostGoodbyeListener(expectedGeneration: Long, hostIp: String) {
        hostGoodbyeJob?.cancel()
        runCatching { goodbyeListenerSocket?.close() }
        goodbyeListenerSocket = null

        hostGoodbyeJob = serviceScope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
            val sock = runCatching {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress("0.0.0.0", HostBeaconBroadcaster.BEACON_PORT))
                }
            }.getOrNull() ?: return@launch
            goodbyeListenerSocket = sock
            try {
                val buf = ByteArray(512)
                val pkt = DatagramPacket(buf, buf.size)
                while (isActive && !sock.isClosed && tunnelGeneration.get() == expectedGeneration) {
                    try {
                        pkt.setLength(buf.size)
                        sock.receive(pkt)
                        val senderIp = pkt.address?.hostAddress
                        val payload = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val stoppedIp = RelayHostDiscovery.parseGoodbyeHostIp(payload, senderIpFallback = senderIp)
                        if (stoppedIp == hostIp && tunnelGeneration.get() == expectedGeneration) {
                            urgentHostGoodbyeReceived.set(true)
                            tickerWakeChannel.trySend(Unit)
                        }
                    } catch (_: Exception) {
                        if (sock.isClosed) break
                    }
                }
            } finally {
                goodbyeListenerSocket = null
                runCatching { sock.close() }
            }
        }
    }

    private fun notifyHostTransportError() {
        if (tunInterface == null) return
        val now = System.currentTimeMillis()
        val prev = lastTransportErrorWakeMs.get()
        if (now - prev >= 1_000L && lastTransportErrorWakeMs.compareAndSet(prev, now)) {
            urgentHostCheckRequested.set(true)
            tickerWakeChannel.trySend(Unit)
        }
    }

    private fun launchAutoReconnectLoop(
        expectedGeneration: Long,
        host: DiscoveredRelayHost,
        ports: ClientPortSelection,
        settings: ClientVpnDataSettings
    ) {
        reconnectJob?.cancel()
        reconnectJob = serviceScope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
            val (alwaysOn, lockdown) = readSystemAlwaysOnFlags()
            synchronized(tunnelLock) {
                if (tunnelGeneration.get() != expectedGeneration) return@launch
                tunnelGeneration.incrementAndGet()
                tearDownTunnelLocked(
                    preserveSelectedHost = true,
                    keepForeground = true,
                    updateStateToDisconnected = false
                )
            }
            if (alwaysOn || lockdown) {
                registerWifiWakeupCallback()
                establishStandbyAlwaysOnTunnel(
                    ports = ports,
                    rawSettings = settings,
                    alwaysOn = alwaysOn,
                    lockdown = lockdown
                )
            }
            val probePort = ports.primaryPortFor(host)

            var attempt = 0
            while (isActive) {
                attempt++
                if (!alwaysOn && attempt > MAX_RECONNECT_ATTEMPTS) {
                    break
                }
                val (curAlwaysOn, curLockdown) = readSystemAlwaysOnFlags()
                val hasLan = hasLocalLanOrWifiNetwork()
                _state.value = _state.value.copy(
                    status = ClientTunnelStatus.RECONNECTING,
                    activeHost = null,
                    isAlwaysOn = curAlwaysOn,
                    isLockdownEnabled = curLockdown,
                    lockdownRulesEnforced = curLockdown,
                    isWaitingForHost = curAlwaysOn || curLockdown,
                    autoConnectWatchActive = false,
                    currentUpBps = 0L,
                    currentDownBps = 0L,
                    activeTcpSessions = 0,
                    hostLatencyMs = null,
                    reconnectAttempts = attempt,
                    statusDetail = when {
                        !hasLan && curLockdown -> "Lockdown active — waiting for Wi-Fi connection…"
                        !hasLan && curAlwaysOn -> "Always-On standby — waiting for Wi-Fi connection…"
                        curLockdown -> "Host ${host.hostIp} unreachable — Lockdown active, reconnecting (attempt $attempt)…"
                        curAlwaysOn -> "Host ${host.hostIp} unreachable — Always-On reconnecting (attempt $attempt)…"
                        else -> "Host ${host.hostIp} unreachable — auto-reconnecting (attempt $attempt/$MAX_RECONNECT_ATTEMPTS)…"
                    }
                )
                updateNotification(
                    when {
                        !hasLan && curAlwaysOn -> "Standby • Waiting for Wi-Fi"
                        curAlwaysOn -> "Reconnecting to ${host.hostIp} ($attempt)…"
                        else -> "Reconnecting to ${host.hostIp} ($attempt/$MAX_RECONNECT_ATTEMPTS)…"
                    }
                )

                val backoffMs = computeAlwaysOnBackoffMs(attempt, hasLan)
                withTimeoutOrNull(backoffMs) { alwaysOnWakeChannel.receive() }
                if (!isActive) return@launch

                if (!hasLan && !hasLocalLanOrWifiNetwork()) {
                    continue
                }

                val rtt = probeHostReachabilityMs(host.hostIp, probePort)
                if (rtt != null) {
                    if (!isActive) return@launch
                    latestHostRttMs = rtt
                    establishTunnel(host, ports, settings, isReconnect = true)
                    return@launch
                }

                // Refresh LAN/Hotspot Host discovery in case Host IP changed or another Host came online
                val discovered = RelayHostDiscovery.discoverHosts(
                    context = applicationContext,
                    lastSavedHostIp = host.hostIp,
                    defaultHttpPort = host.httpPort,
                    defaultSocksPort = host.socksPort,
                    defaultDnsPort = host.dnsPort,
                    protectSocket = { protect(it) },
                    protectDatagram = { protect(it) }
                )
                val fallbackHost = discovered.firstOrNull { !it.hasBlockingIssueFor(ports) }
                if (fallbackHost != null) {
                    if (!isActive) return@launch
                    updateDiscoveredHosts(discovered, isScanning = false)
                    establishTunnel(fallbackHost, ports, settings, isReconnect = true)
                    return@launch
                }
            }

            tearDownTunnel(preserveSelectedHost = true, keepForeground = false)
            setError("Host ${host.hostIp} stayed unreachable after $MAX_RECONNECT_ATTEMPTS reconnect attempts. Check Wi-Fi connection and tap Connect.")
            stopSelf()
        }
    }

    private suspend fun probeHostReachabilityMs(
        hostIp: String,
        port: Int
    ): Long? {
        val (outcome, rtt) = probeHostReachabilityWithOutcome(hostIp, port)
        return if (outcome == HostProbeOutcome.REACHABLE) rtt else null
    }

    private suspend fun probeHostReachabilityWithOutcome(
        hostIp: String,
        port: Int
    ): Pair<HostProbeOutcome, Long?> = withContext(ProxyConcurrencyPools.controlPlaneDispatcher) {
        val startNanos = System.nanoTime()
        try {
            // Lightweight protected TCP probe on the Host's active HTTP, SOCKS5, or DoH TCP listener
            Socket().use { s ->
                protect(s)
                s.connect(InetSocketAddress(InetAddress.getByName(hostIp), port), 1_800)
            }
            val rtt = ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(1L)
            HostProbeOutcome.REACHABLE to rtt
        } catch (err: Throwable) {
            classifyTcpConnectFailure(err) to null
        }
    }

    private fun currentActiveStreamCount(): Int =
        (packetRelay?.activeSessionCount() ?: 0) + activeLoopbackStreams.get().coerceAtLeast(0)

    private fun resetCountersLocked() {
        bytesUp.set(0L)
        bytesDown.set(0L)
        prevSampleBytesUp = 0L
        prevSampleBytesDown = 0L
        peakUpBps = 0L
        peakDownBps = 0L
        dnsForwarded.set(0L)
        dnsCacheHits.set(0L)
        tcpStreams.set(0L)
        ipv6Blocked.set(0L)
        quicRejected.set(0L)
        synchronized(throughputWindow) {
            throughputWindow.clear()
        }
    }

    private fun isScreenInteractive(): Boolean =
        runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)

    private fun markTrafficActivity() {
        if (radioLocksHeld) {
            if (!trafficSeenSinceTick.get()) {
                trafficSeenSinceTick.compareAndSet(false, true)
            }
            return
        }
        if (tunInterface != null) {
            lastTrafficActivityMs = System.currentTimeMillis()
            trafficSeenSinceTick.compareAndSet(false, true)
            if (pendingRadioLockAcquire.compareAndSet(false, true)) {
                PowerModeCoordinator.reportWorkload(clientConnected = true, trafficPulse = true)
                serviceScope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                    try {
                        acquireRadioLocks()
                        tickerWakeChannel.trySend(Unit)
                    } finally {
                        pendingRadioLockAcquire.set(false)
                    }
                }
            }
        }
    }

    private fun acquireRadioLocks() {
        synchronized(radioLockSync) {
            if (tunInterface == null) return
            runCatching {
                val wm = wifiManager
                if (wm != null) {
                    val wl = wifiLock ?: wm.createWifiLock(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        } else {
                            @Suppress("DEPRECATION")
                            WifiManager.WIFI_MODE_FULL_HIGH_PERF
                        },
                        "RelayGate:ClientLowLatency"
                    ).apply {
                        setReferenceCounted(false)
                        wifiLock = this
                    }
                    if (!wl.isHeld) {
                        wl.acquire()
                    }
                }
            }
            refreshWakeLockLocked()
            radioLocksHeld = true
        }
    }

    private fun refreshWakeLockLocked() {
        runCatching {
            val pm = powerManager ?: return
            val wl = wakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "RelayGate:ClientTunnelKeepalive"
            ).apply {
                setReferenceCounted(false)
                wakeLock = this
            }
            wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            lastWakeLockRefreshMs = System.currentTimeMillis()
        }
    }

    private fun releaseRadioLocks() {
        synchronized(radioLockSync) {
            radioLocksHeld = false
            runCatching {
                wifiLock?.let { if (it.isHeld) it.release() }
            }
            runCatching {
                wakeLock?.let { if (it.isHeld) it.release() }
            }
        }
    }

    private fun openProtectedUpstreamSocket(): Socket {
        var channel: java.nio.channels.SocketChannel? = null
        val nioSock = runCatching {
            java.nio.channels.SocketChannel.open().also { ch ->
                channel = ch
                protect(ch.socket())
            }.socket()
        }.onFailure {
            runCatching { channel?.close() }
        }.getOrNull()
        if (nioSock != null) return nioSock
        return Socket().also { protect(it) }
    }

    private fun startLocalLoopbackProxyForwarder(server: ServerSocket, host: DiscoveredRelayHost) {
        localProxyAcceptJob?.cancel()
        localProxyAcceptJob = serviceScope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
            val hostAddr = runCatching { InetAddress.getByName(host.hostIp) }.getOrNull()
                ?: return@launch
            val hostEndpoint = InetSocketAddress(hostAddr, host.httpPort)
            val serverChannel = server.channel
            while (isActive && !server.isClosed) {
                try {
                    val localClient = if (serverChannel != null) {
                        serverChannel.accept()?.socket() ?: continue
                    } else {
                        server.accept()
                    }
                    activeForwardSockets.add(localClient)
                    val forwardJob = serviceScope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                        try {
                            forwardLoopbackProxyClient(localClient, hostEndpoint)
                        } finally {
                            activeForwardSockets.remove(localClient)
                            runCatching { localClient.close() }
                        }
                    }
                    activeForwardJobs.add(forwardJob)
                    forwardJob.invokeOnCompletion { activeForwardJobs.remove(forwardJob) }
                } catch (_: Exception) {
                    if (server.isClosed) break
                }
            }
        }
    }

    private suspend fun forwardLoopbackProxyClient(localClient: Socket, hostEndpoint: InetSocketAddress) {
        val upstream = openProtectedUpstreamSocket()
        activeForwardSockets.add(upstream)
        activeLoopbackStreams.incrementAndGet()
        markTrafficActivity()
        try {
            SocketRelayEngine.tuneSocket(localClient, idleTimeoutMs = 120_000)
            SocketRelayEngine.tuneSocket(upstream, idleTimeoutMs = 120_000)
            upstream.connect(hostEndpoint, 5_000)
            tcpStreams.incrementAndGet()

            val localCh = localClient.channel
            val upstreamCh = upstream.channel
            if (localCh != null && upstreamCh != null) {
                com.example.network.NioSocketReactor.shared.spliceSuspended(
                    clientChannel = localCh,
                    remoteChannel = upstreamCh,
                    clientIp = "127.0.0.1",
                    recordTelemetry = false,
                    onTrafficBytes = { up, down ->
                        if (up > 0L) bytesUp.addAndGet(up)
                        if (down > 0L) bytesDown.addAndGet(down)
                        if (up > 0L || down > 0L) markTrafficActivity()
                    }
                )
            } else {
                coroutineScope {
                    val down = launch(ProxyConcurrencyPools.relayDataDispatcher) {
                        val cleanEof = pipeBytesAdaptive(upstream.getInputStream(), localClient.getOutputStream(), isUpload = false)
                        if (cleanEof) {
                            runCatching { localClient.shutdownOutput() }
                        } else {
                            // Fail-fast close unblocks the uplink coroutine if upstream reset/timed out
                            runCatching { localClient.close() }
                            runCatching { upstream.close() }
                        }
                    }
                    val cleanUpEof = pipeBytesAdaptive(localClient.getInputStream(), upstream.getOutputStream(), isUpload = true)
                    if (cleanUpEof) {
                        runCatching { upstream.shutdownOutput() }
                    } else {
                        runCatching { upstream.close() }
                        runCatching { localClient.close() }
                    }
                    down.join()
                }
            }
        } catch (err: Exception) {
            // Client closed or Host unreachable
            if (err is ConnectException || err is NoRouteToHostException || err is SocketTimeoutException) {
                notifyHostTransportError()
            }
        } finally {
            activeLoopbackStreams.decrementAndGet()
            activeForwardSockets.remove(upstream)
            runCatching { upstream.close() }
        }
    }

    /**
     * Streams bytes using adaptive pooled buffers (16 KB -> 64 KB bulk promotion after 64 KB).
     * Returns `true` on clean EOF or `false` on I/O error/timeout so peers can tear down immediately.
     */
    private fun pipeBytesAdaptive(input: InputStream, output: OutputStream, isUpload: Boolean): Boolean {
        var lease = RelayBufferPool.borrowRelayBuffer()
        var totalTransferred = 0L
        return try {
            while (true) {
                if (totalTransferred >= 64 * 1024L && lease.sizeClass == BufferSizeClass.RELAY_16KB) {
                    lease.close()
                    lease = RelayBufferPool.borrowBulkBuffer()
                }
                val buf = lease.array
                val n = input.read(buf)
                if (n <= 0) break
                output.write(buf, 0, n)
                totalTransferred += n.toLong()
                if (isUpload) bytesUp.addAndGet(n.toLong()) else bytesDown.addAndGet(n.toLong())
                markTrafficActivity()
            }
            runCatching { output.flush() }
            true
        } catch (_: Exception) {
            false
        } finally {
            lease.close()
        }
    }

    private fun tearDownTunnel(
        preserveSelectedHost: Boolean = true,
        keepForeground: Boolean = false,
        updateStateToDisconnected: Boolean = true
    ) {
        synchronized(tunnelLock) {
            tunnelGeneration.incrementAndGet()
            tearDownTunnelLocked(
                preserveSelectedHost = preserveSelectedHost,
                keepForeground = keepForeground,
                updateStateToDisconnected = updateStateToDisconnected
            )
        }
    }

    private fun cancelBackgroundWatchLocked() {
        backgroundWatchJob?.cancel()
        backgroundWatchJob = null
        runCatching { bgBeaconListenerSocket?.close() }
        bgBeaconListenerSocket = null
    }

    private fun tearDownTunnelLocked(
        preserveSelectedHost: Boolean = true,
        keepForeground: Boolean = false,
        updateStateToDisconnected: Boolean = true
    ) {
        tickerJob?.cancel()
        tickerJob = null
        hostGoodbyeJob?.cancel()
        hostGoodbyeJob = null
        runCatching { goodbyeListenerSocket?.close() }
        goodbyeListenerSocket = null
        localProxyAcceptJob?.cancel()
        localProxyAcceptJob = null
        activeForwardJobs.forEach { it.cancel() }
        activeForwardJobs.clear()
        runCatching { localLoopbackProxyServer?.close() }
        localLoopbackProxyServer = null
        activeForwardSockets.forEach { sock -> runCatching { sock.close() } }
        activeForwardSockets.clear()
        activeLoopbackStreams.set(0)
        relayJob?.cancel()
        relayJob = null
        standbyDrainJob?.cancel()
        standbyDrainJob = null
        packetRelay?.stopAllSessions()
        packetRelay = null
        runCatching { tunInterface?.close() }
        tunInterface = null
        appliedHost = null
        appliedPorts = null
        appliedSettings = null
        trafficSeenSinceTick.set(false)
        releaseRadioLocks()
        PowerModeCoordinator.reportWorkload(clientConnected = false, activeStreams = 0)

        if (updateStateToDisconnected) {
            unregisterWifiWakeupCallback()
            val prev = _state.value
            _state.value = prev.copy(
                status = ClientTunnelStatus.DISCONNECTED,
                activeHost = null,
                selectedHost = if (preserveSelectedHost) prev.selectedHost else null,
                currentUpBps = 0L,
                currentDownBps = 0L,
                activeTcpSessions = 0,
                hostLatencyMs = null,
                reconnectAttempts = 0,
                isWaitingForHost = false,
                autoConnectWatchActive = false,
                uptimeSeconds = 0L,
                statusDetail = "Disconnected. Tap Connect whenever connected to the Host's Wi-Fi."
            )
            requestTileRefresh()
        }

        if (isForegroundActive && !keepForeground) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            isForegroundActive = false
            lastNotifiedText = null
        }
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                applicationContext,
                ComponentName(applicationContext, RelayGateTileService::class.java)
            )
        }
    }

    override fun onRevoke() {
        systemAlwaysOnSticky = false
        alwaysOnAcquireJob?.cancel()
        alwaysOnAcquireJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        cancelBackgroundWatchLocked()
        unregisterWifiWakeupCallback()
        tearDownTunnel()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        activeServiceInstance = null
        alwaysOnAcquireJob?.cancel()
        alwaysOnAcquireJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        cancelBackgroundWatchLocked()
        unregisterWifiWakeupCallback()
        tearDownTunnel()
        serviceScope.cancel()
        super.onDestroy()
    }

    @Volatile
    private var lastNotifiedText: String? = null

    private val cachedOpenPendingIntent: PendingIntent by lazy {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private val cachedStopPendingIntent: PendingIntent by lazy {
        val stopIntent = Intent(this, ClientProxyVpnService::class.java).apply {
            action = ACTION_DISCONNECT
            putExtra(EXTRA_APP_INITIATED, true)
        }
        PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CLIENT_CHANNEL_ID,
                getString(R.string.notif_client_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_client_channel_desc)
                setShowBadge(false)
            }
            val nm = notificationManager ?: return
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundNotification(contentText: String): Boolean {
        val notification = buildNotification(contentText)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        return runCatching {
            ServiceCompat.startForeground(this, CLIENT_NOTIFICATION_ID, notification, fgsType)
            isForegroundActive = true
            lastNotifiedText = contentText
            true
        }.getOrDefault(false)
    }

    private fun updateNotification(contentText: String) {
        if (contentText == lastNotifiedText) return
        lastNotifiedText = contentText
        runCatching {
            notificationManager?.notify(CLIENT_NOTIFICATION_ID, buildNotification(contentText))
        }
    }

    private fun buildNotification(contentText: String): Notification {
        return NotificationCompat.Builder(this, CLIENT_CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_client_title_running))
            .setContentText(contentText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(cachedOpenPendingIntent)
            .addAction(0, getString(R.string.notif_action_stop), cachedStopPendingIntent)
            .build()
    }

    private fun formatRateCompact(bps: Long): String {
        if (bps < 1024L) return "$bps B/s"
        val kb = bps / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB/s", kb)
        return String.format(Locale.US, "%.2f MB/s", kb / 1024.0)
    }

    private fun formatBytesCompact(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun formatLimitMb(mb: Int): String =
        if (mb >= 1024 && mb % 1024 == 0) "${mb / 1024} GB" else "$mb MB"
}
