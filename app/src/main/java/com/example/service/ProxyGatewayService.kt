package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.data.GatewayPreferencesRepository
import com.example.data.audit.AuditLogRepository
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.network.DohDnsServer
import com.example.network.DohResolver
import com.example.network.FairQosScheduler
import com.example.network.GatewayTelemetryStore
import com.example.network.HostBeaconBroadcaster
import com.example.network.HttpHttpsProxyServer
import com.example.network.MemoryHealthMonitor
import com.example.network.NetworkMonitor
import com.example.network.PowerModeCoordinator
import com.example.network.ProxyConcurrencyPools
import com.example.network.RelayBackpressureController
import com.example.network.SocketRelayEngine
import com.example.network.Socks5ProxyServer
import com.example.network.WifiDirectHotspotManager
import com.example.network.WpadDiscoveryBroadcaster
import com.example.network.ZeroConfigAutoDetectEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

class ProxyGatewayService : Service() {

    companion object {
        const val ACTION_START = "com.example.relaygate.ACTION_START"
        const val ACTION_STOP = "com.example.relaygate.ACTION_STOP"
        const val ACTION_RELOAD = "com.example.relaygate.ACTION_RELOAD"
        const val ACTION_FLUSH_DNS_CACHE = "com.example.relaygate.ACTION_FLUSH_DNS_CACHE"
        const val ACTION_SYNC_ZERO_CONFIG = "com.example.relaygate.ACTION_SYNC_ZERO_CONFIG"

        private const val CHANNEL_ID = "relaygate_gateway_channel"
        private const val NOTIFICATION_ID = 4108
        private const val WAKELOCK_LEASE_MS = 60L * 60L * 1000L // 60 min rolling lease
        private const val WAKELOCK_RENEW_INTERVAL_MS = 25L * 60L * 1000L // renew every 25 min
        internal const val IDLE_LOCK_RELEASE_MS = 25_000L
        internal const val TICKER_ACTIVE_MS = 1_000L
        internal const val TICKER_IDLE_INTERACTIVE_MS = 4_000L
        internal const val TICKER_IDLE_SCREEN_OFF_MS = 12_000L

        internal fun shouldHoldRadioLocks(
            activeConnections: Int,
            millisSinceLastTraffic: Long
        ): Boolean = activeConnections > 0 || millisSinceLastTraffic < IDLE_LOCK_RELEASE_MS

        internal fun computeTickerDelayMs(
            isIdle: Boolean,
            millisSinceLastTraffic: Long,
            isScreenInteractive: Boolean
        ): Long = when {
            !isIdle || millisSinceLastTraffic < 10_000L -> TICKER_ACTIVE_MS
            isScreenInteractive -> TICKER_IDLE_INTERACTIVE_MS
            else -> TICKER_IDLE_SCREEN_OFF_MS
        }

        fun startService(context: Context) {
            val intent = Intent(context, ProxyGatewayService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { err ->
                GatewayTelemetryStore.setStatus(
                    status = GatewayStatus.ERROR,
                    errorMessage = "Unable to start foreground service: ${err.message ?: "restricted in background"}",
                    httpRunning = false,
                    socksRunning = false,
                    dnsRunning = false
                )
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, ProxyGatewayService::class.java).apply {
                action = ACTION_STOP
            }
            // Prefer delivering ACTION_STOP cleanly; fall back to stopService() if background startService is restricted
            runCatching {
                context.startService(intent)
            }.onFailure {
                runCatching { context.stopService(Intent(context, ProxyGatewayService::class.java)) }
            }
        }

        fun reloadConfig(context: Context) {
            if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                val intent = Intent(context, ProxyGatewayService::class.java).apply {
                    action = ACTION_RELOAD
                }
                runCatching { context.startService(intent) }
            }
        }

        fun flushDnsCache(context: Context) {
            if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                val intent = Intent(context, ProxyGatewayService::class.java).apply {
                    action = ACTION_FLUSH_DNS_CACHE
                }
                runCatching { context.startService(intent) }
            }
        }

        fun syncZeroConfig(context: Context) {
            if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                val intent = Intent(context, ProxyGatewayService::class.java).apply {
                    action = ACTION_SYNC_ZERO_CONFIG
                }
                runCatching { context.startService(intent) }
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lifecycleMutex = Mutex()

    private lateinit var preferencesRepository: GatewayPreferencesRepository
    private lateinit var networkMonitor: NetworkMonitor
    private lateinit var dohResolver: DohResolver

    @Volatile
    private var activeConfig: GatewayConfig = GatewayConfig()

    @Volatile
    private var isForegroundActive: Boolean = false

    @Volatile
    private var lastNotifiedSummary: String = ""

    @Volatile
    private var lastWakeLockRenewMs: Long = 0L

    @Volatile
    private var lastTrafficActivityMs: Long = System.currentTimeMillis()

    @Volatile
    private var radioLocksHeld: Boolean = false

    private val trafficSeenSinceTick = AtomicBoolean(false)
    private val radioLockAcquireRequested = AtomicBoolean(false)
    private val lockSync = Any()
    private val tickerWakeChannel = Channel<Unit>(capacity = Channel.CONFLATED)

    private val powerManager: PowerManager? by lazy {
        getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    private val wifiManager: WifiManager? by lazy {
        applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }
    private val notificationManager: NotificationManager? by lazy {
        getSystemService(NotificationManager::class.java)
    }

    private lateinit var httpServer: HttpHttpsProxyServer
    private lateinit var socksServer: Socks5ProxyServer
    private lateinit var dnsServer: DohDnsServer
    private lateinit var wpadBroadcaster: WpadDiscoveryBroadcaster
    private lateinit var hostBeaconBroadcaster: HostBeaconBroadcaster

    private var telemetryJob: Job? = null
    private var configObserverJob: Job? = null
    private var networkObserverJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        PowerModeCoordinator.init(applicationContext)
        serviceScope.launch {
            PowerModeCoordinator.wakeEvents.collect {
                tickerWakeChannel.trySend(Unit)
            }
        }
        preferencesRepository = GatewayPreferencesRepository.getInstance(applicationContext)
        val auditRepoProvider: () -> AuditLogRepository = {
            AuditLogRepository.getInstance(applicationContext)
        }
        GatewayTelemetryStore.attachAuditRepositoryProvider(auditRepoProvider)
        GatewayTelemetryStore.attachTrafficActivityListener { onTrafficActivityPulse() }
        networkMonitor = NetworkMonitor.getInstance(applicationContext).apply { retainMonitoring() }
        dohResolver = DohResolver(
            socketFactory = networkMonitor.createVpnAwareSocketFactory(
                bindToVpnProvider = { activeConfig.bindOutboundToVpn },
                upstreamConfigProvider = { activeConfig }
            ),
            upstreamConfigProvider = { activeConfig }
        )
        MemoryHealthMonitor.attachHooks(
            auditRepositoryProvider = auditRepoProvider,
            onTrimDns = { aggressive -> dohResolver.trimCache(aggressive) },
            onTrimProxyPools = { aggressive ->
                if (::httpServer.isInitialized) httpServer.trimUpstreamPool(aggressive) else 0
            }
        )
        runCatching { application.registerComponentCallbacks(MemoryHealthMonitor) }

        val vpnGuard: () -> Boolean = {
            !activeConfig.requireVpnKillSwitch ||
                networkMonitor.isVpnCurrentlyActive() ||
                activeConfig.hasUpstreamVpnProxyConfigured
        }
        val lanIpProvider: () -> String = {
            resolveEffectiveLanIp(activeConfig)
        }
        val outboundSocketFactory: () -> java.net.Socket = {
            networkMonitor.createBoundOutboundSocket(activeConfig.bindOutboundToVpn)
        }
        val bypassSocketFactory: () -> Pair<java.net.Socket, Boolean> = {
            networkMonitor.createBypassNonVpnSocket()
        }
        val bypassDnsResolver: (String) -> List<java.net.InetAddress> = { host ->
            networkMonitor.resolveHostAddressesOnNonVpn(host)
        }
        val isVpnActiveProvider: () -> Boolean = {
            networkMonitor.isVpnCurrentlyActive() || activeConfig.hasUpstreamVpnProxyConfigured
        }
        val bridgeRunningProvider: () -> Triple<Boolean, Boolean, Boolean> = {
            Triple(
                ::httpServer.isInitialized && httpServer.isRunning,
                ::socksServer.isInitialized && socksServer.isRunning,
                ::dnsServer.isInitialized && dnsServer.isRunning
            )
        }

        httpServer = HttpHttpsProxyServer(
            dohResolver = dohResolver,
            configProvider = { activeConfig },
            preferredLanIpProvider = lanIpProvider,
            isVpnAllowed = vpnGuard,
            outboundSocketFactory = outboundSocketFactory,
            isVpnActiveProvider = isVpnActiveProvider,
            bypassSocketFactory = bypassSocketFactory,
            bypassDnsResolver = bypassDnsResolver,
            bridgeRunningProvider = bridgeRunningProvider
        )
        socksServer = Socks5ProxyServer(
            dohResolver = dohResolver,
            configProvider = { activeConfig },
            isVpnAllowed = vpnGuard,
            preferredLanIpProvider = lanIpProvider,
            outboundSocketFactory = outboundSocketFactory,
            bypassSocketFactory = bypassSocketFactory,
            bypassDnsResolver = bypassDnsResolver
        )
        dnsServer = DohDnsServer(
            dohResolver = dohResolver,
            configProvider = { activeConfig },
            isVpnAllowed = vpnGuard,
            preferredLanIpProvider = lanIpProvider
        )
        wpadBroadcaster = WpadDiscoveryBroadcaster(applicationContext)
        hostBeaconBroadcaster = HostBeaconBroadcaster(
            configProvider = { activeConfig },
            preferredLanIpProvider = lanIpProvider,
            isVpnActiveProvider = isVpnActiveProvider,
            bridgeRunningProvider = bridgeRunningProvider,
            isScreenInteractiveProvider = { isScreenInteractive() }
        )
        GatewayTelemetryStore.attachHttpPoolStatsProvider {
            if (::httpServer.isInitialized) httpServer.upstreamPoolStats() else null
        }

        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        when (action) {
            ACTION_STOP -> {
                serviceScope.launch {
                    lifecycleMutex.withLock {
                        runCatching { preferencesRepository.setGatewayDesiredRunning(false) }
                        stopAllServersInternal()
                    }
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_FLUSH_DNS_CACHE -> {
                dohResolver.clearCache()
                if (!isForegroundActive) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
            ACTION_SYNC_ZERO_CONFIG -> {
                if (!isForegroundActive) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    lifecycleMutex.withLock {
                        networkMonitor.refresh()
                        val cfg = preferencesRepository.configFlow.first()
                        activeConfig = cfg
                        syncZeroConfigInternal(cfg)
                    }
                }
                return START_STICKY
            }
            ACTION_RELOAD -> {
                if (!isForegroundActive) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    lifecycleMutex.withLock {
                        val cfg = preferencesRepository.configFlow.first()
                        startWithConfigInternal(cfg, preserveUptime = true)
                    }
                }
                return START_STICKY
            }
            null -> {
                // System restarted the START_STICKY service after an OOM/background process kill.
                if (!startForegroundNotification("Restoring RelayGate proxy bridges…")) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    val shouldRun = runCatching {
                        preferencesRepository.isGatewayDesiredRunning()
                    }.getOrDefault(false)
                    if (!shouldRun) {
                        lifecycleMutex.withLock { stopAllServersInternal() }
                        stopSelf()
                        return@launch
                    }
                    lifecycleMutex.withLock {
                        val cfg = preferencesRepository.configFlow.first()
                        startWithConfigInternal(cfg, preserveUptime = false)
                        observeLiveConfigChanges()
                        observeLiveNetworkChanges()
                    }
                }
                return START_STICKY
            }
            else -> {
                // ACTION_START
                if (!startForegroundNotification("Starting proxy bridges…")) {
                    GatewayTelemetryStore.setStatus(
                        status = GatewayStatus.ERROR,
                        errorMessage = "Android blocked foreground start in background. Open RelayGate to start.",
                        httpRunning = false,
                        socksRunning = false,
                        dnsRunning = false
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }
                serviceScope.launch {
                    lifecycleMutex.withLock {
                        // Never allow Client Mode VPN and Host Gateway to conflict (e.g. via Quick Settings tile)
                        if (ClientProxyVpnService.state.value.isConnected) {
                            ClientProxyVpnService.stopTunnel(applicationContext)
                        }
                        runCatching { preferencesRepository.setGatewayDesiredRunning(true) }
                        val cfg = preferencesRepository.configFlow.first()
                        val alreadyRunningHealthy =
                            GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING &&
                                areEnabledServersHealthy(cfg) &&
                                !requiresSocketRebind(activeConfig, cfg)

                        if (alreadyRunningHealthy) {
                            activeConfig = cfg
                            acquireKeepAliveLocks(forceRenew = true)
                            updateRunningNotification(cfg, force = true)
                            if (telemetryJob?.isActive != true) startTelemetryTicker()
                            if (configObserverJob?.isActive != true) observeLiveConfigChanges()
                            if (networkObserverJob?.isActive != true) observeLiveNetworkChanges()
                        } else {
                            startWithConfigInternal(cfg, preserveUptime = false)
                            observeLiveConfigChanges()
                            observeLiveNetworkChanges()
                        }
                    }
                }
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep the foreground proxy gateway alive when the user swipes RelayGate away from Recents.
        if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
            acquireKeepAliveLocks(forceRenew = true)
            updateRunningNotification(activeConfig, force = true)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Defensive Android 14/15+ FGS timeout handler: flush state and stop cleanly instead of crashing.
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "OS Foreground Timeout",
            detail = "System requested foreground service stop (type=$fgsType); shutting down cleanly"
        )
        stopAllServersSyncForTeardown()
        stopSelf(startId)
    }

    private fun observeLiveConfigChanges() {
        configObserverJob?.cancel()
        configObserverJob = serviceScope.launch {
            preferencesRepository.configFlow.collect { updated ->
                val prev = activeConfig
                activeConfig = updated
                GatewayTelemetryStore.loopbackIsolationEnabled = updated.loopbackIsolationEnabled
                GatewayTelemetryStore.auditLoggingEnabled = updated.auditLoggingEnabled
                dohResolver.updateCustomBootstrapIps(updated.customDohProviders)
                val newDohUrl = updated.effectiveDohUrl()
                dohResolver.upstreamUrl = newDohUrl
                RelayBackpressureController.configureBudgetMb(updated.backpressureBudgetMb)
                SocketRelayEngine.configureProfile(updated.throughputProfile)
                FairQosScheduler.configure(
                    enabled = updated.qosEnabled,
                    profile = updated.throughputProfile,
                    priorities = updated.clientPriorities
                )
                if (prev.qosEnabled && !updated.qosEnabled) {
                    FairQosScheduler.pruneIdleClients(force = true)
                }
                if (::httpServer.isInitialized) {
                    if (prev.httpUpstreamPoolMaxTotal != updated.httpUpstreamPoolMaxTotal ||
                        prev.httpUpstreamPoolIdleTtlSec != updated.httpUpstreamPoolIdleTtlSec
                    ) {
                        httpServer.configureUpstreamPool(
                            maxTotal = updated.httpUpstreamPoolMaxTotal,
                            idleTtlSec = updated.httpUpstreamPoolIdleTtlSec
                        )
                    }
                    if (prev.bindOutboundToVpn != updated.bindOutboundToVpn ||
                        prev.upstreamVpnProxyEnabled != updated.upstreamVpnProxyEnabled ||
                        prev.upstreamVpnHost != updated.upstreamVpnHost ||
                        prev.upstreamVpnSocksPort != updated.upstreamVpnSocksPort ||
                        prev.upstreamVpnHttpPort != updated.upstreamVpnHttpPort
                    ) {
                        httpServer.invalidateUpstreamPoolOnNetworkChange()
                    }
                }

                val needsRestart = requiresSocketRebind(prev, updated)
                val needsZeroConfigSync = requiresZeroConfigResync(prev, updated)
                val isRunning = GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING
                if (isRunning && (updated.dnsEnabled || updated.proxyDnsViaDoh) &&
                    prev.effectiveDohUrl() != newDohUrl
                ) {
                    dohResolver.warmUpAsync()
                }
                if (needsRestart && isRunning) {
                    lifecycleMutex.withLock {
                        if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                            startWithConfigInternal(updated, preserveUptime = true)
                        }
                    }
                } else if (needsZeroConfigSync && isRunning) {
                    lifecycleMutex.withLock {
                        if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                            syncZeroConfigInternal(updated)
                            updateRunningNotification(updated, force = false)
                        }
                    }
                } else if (isRunning) {
                    updateRunningNotification(updated, force = false)
                }
            }
        }
    }

    private fun observeLiveNetworkChanges() {
        networkObserverJob?.cancel()
        networkObserverJob = serviceScope.launch {
            var lastVpnActive: Boolean? = null
            var lastVpnIfName: String? = null
            var lastStateTriple: Triple<com.example.model.VpnStatusInfo, List<com.example.model.NetworkInterfaceInfo>, com.example.model.WifiDirectHotspotState>? = null
            var lastGatewayRunning: Boolean? = null
            combine(
                networkMonitor.vpnStatus,
                networkMonitor.interfaces,
                WifiDirectHotspotManager.state
            ) { vpn, ifaces, wd -> Triple(vpn, ifaces, wd) }.collect { state ->
                val (vpn, ifaces, wd) = state
                val isRunning = GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING
                if (state == lastStateTriple && isRunning == lastGatewayRunning) {
                    return@collect
                }
                lastStateTriple = state
                lastGatewayRunning = isRunning
                if (isRunning && ::httpServer.isInitialized && lastVpnActive != null &&
                    (lastVpnActive != vpn.isVpnActive || lastVpnIfName != vpn.vpnInterfaceName)
                ) {
                    httpServer.invalidateUpstreamPoolOnNetworkChange()
                }
                lastVpnActive = vpn.isVpnActive
                lastVpnIfName = vpn.vpnInterfaceName
                val cfg = activeConfig
                val lanIp = resolveEffectiveLanIp(cfg, wd)
                ZeroConfigAutoDetectEngine.updateDiscoveryHealth(
                    wpadMdnsActive = wpadBroadcaster.isAdvertising,
                    udpBeaconActive = hostBeaconBroadcaster.isRunning,
                    pacEndpointActive = cfg.zeroConfigEnabled && httpServer.isRunning
                )
                ZeroConfigAutoDetectEngine.updateSnapshot(
                    gatewayRunning = isRunning,
                    config = cfg,
                    vpnStatus = vpn,
                    interfaces = ifaces,
                    wifiDirectState = wd,
                    resolvedLanIp = lanIp,
                    recordAuditTransitions = true
                )
                if (isRunning) {
                    updateRunningNotification(cfg, force = false)
                }
                tickerWakeChannel.trySend(Unit)
            }
        }
    }

    private fun requiresSocketRebind(prev: GatewayConfig, updated: GatewayConfig): Boolean {
        return prev.httpEnabled != updated.httpEnabled ||
            prev.httpPort != updated.httpPort ||
            prev.socksEnabled != updated.socksEnabled ||
            prev.socksPort != updated.socksPort ||
            prev.dnsEnabled != updated.dnsEnabled ||
            prev.dnsPort != updated.dnsPort ||
            prev.bindAddress != updated.bindAddress
    }

    private fun requiresZeroConfigResync(prev: GatewayConfig, updated: GatewayConfig): Boolean {
        return prev.zeroConfigEnabled != updated.zeroConfigEnabled ||
            prev.wpadMdnsEnabled != updated.wpadMdnsEnabled
    }

    private fun areEnabledServersHealthy(config: GatewayConfig): Boolean {
        val httpOk = !config.httpEnabled || httpServer.isHealthy()
        val socksOk = !config.socksEnabled || socksServer.isHealthy()
        val dnsOk = !config.dnsEnabled || dnsServer.isHealthy()
        return httpOk && socksOk && dnsOk
    }

    private suspend fun startWithConfigInternal(config: GatewayConfig, preserveUptime: Boolean) {
        activeConfig = config
        GatewayTelemetryStore.loopbackIsolationEnabled = config.loopbackIsolationEnabled
        GatewayTelemetryStore.auditLoggingEnabled = config.auditLoggingEnabled
        dohResolver.updateCustomBootstrapIps(config.customDohProviders)
        dohResolver.upstreamUrl = config.effectiveDohUrl()
        RelayBackpressureController.configureBudgetMb(config.backpressureBudgetMb)
        SocketRelayEngine.configureProfile(config.throughputProfile)
        FairQosScheduler.configure(
            enabled = config.qosEnabled,
            profile = config.throughputProfile,
            priorities = config.clientPriorities
        )
        httpServer.configureUpstreamPool(
            maxTotal = config.httpUpstreamPoolMaxTotal,
            idleTtlSec = config.httpUpstreamPoolIdleTtlSec
        )
        GatewayTelemetryStore.setStatus(
            status = GatewayStatus.STARTING,
            preserveUptime = preserveUptime
        )

        if (!config.httpEnabled && !config.socksEnabled && !config.dnsEnabled) {
            runCatching { preferencesRepository.setGatewayDesiredRunning(false) }
            GatewayTelemetryStore.setStatus(
                status = GatewayStatus.ERROR,
                errorMessage = "Enable at least one protocol (HTTPS, SOCKS5, or Private DNS).",
                httpRunning = false,
                socksRunning = false,
                dnsRunning = false
            )
            stopSelf()
            return
        }

        try {
            lastTrafficActivityMs = System.currentTimeMillis()
            stopServersOnly()
            acquireKeepAliveLocks(forceRenew = true)

            if (config.httpEnabled) {
                httpServer.start(serviceScope, config.bindAddress, config.httpPort)
            }
            if (config.socksEnabled) {
                socksServer.start(serviceScope, config.bindAddress, config.socksPort)
            }
            if (config.dnsEnabled) {
                dnsServer.start(serviceScope, config.bindAddress, config.dnsPort)
            }

            GatewayTelemetryStore.setStatus(
                status = GatewayStatus.RUNNING,
                errorMessage = null,
                httpRunning = httpServer.isRunning,
                socksRunning = socksServer.isRunning,
                dnsRunning = dnsServer.isRunning
            )
            PowerModeCoordinator.reportWorkload(
                gatewayRunning = true,
                activeStreams = 0,
                wakeReason = "gateway_started"
            )

            // Sync non-root Zero-Config WPAD/mDNS discovery & beacons
            syncZeroConfigInternal(config)
            ZeroConfigAutoDetectEngine.updateSnapshot(
                gatewayRunning = true,
                config = config,
                vpnStatus = networkMonitor.vpnStatus.value,
                interfaces = networkMonitor.interfaces.value,
                wifiDirectState = WifiDirectHotspotManager.state.value,
                resolvedLanIp = resolveEffectiveLanIp(config),
                recordAuditTransitions = false
            )

            // Pre-warm HTTP/2 TLS connection to DoH provider only when DoH is actually enabled
            if (config.dnsEnabled || config.proxyDnsViaDoh) {
                dohResolver.warmUpAsync()
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = if (preserveUptime) "Gateway Reloaded" else "Gateway Started",
                detail = "Bind ${config.bindAddress} | HTTP:${config.httpPort} SOCKS:${config.socksPort} DoH:${config.dnsPort} | ZeroConfig:${if (config.zeroConfigEnabled) "ON" else "OFF"} | Policy:${config.accessControlMode.label}"
            )
            requestTileRefresh()
            updateRunningNotification(config, force = true)
            startTelemetryTicker()
        } catch (e: Exception) {
            stopServersOnly()
            releaseKeepAliveLocks()
            GatewayTelemetryStore.setStatus(
                status = GatewayStatus.ERROR,
                errorMessage = e.message ?: "Failed to bind proxy sockets. Check port conflicts.",
                httpRunning = false,
                socksRunning = false,
                dnsRunning = false
            )
            requestTileRefresh()
            stopSelf()
        }
    }

    private fun startTelemetryTicker() {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            var lastMemorySampleMs = System.currentTimeMillis()
            var lastWatchdogMs = System.currentTimeMillis()
            while (isActive) {
                val interactive = isScreenInteractive()
                val sawRecentTraffic = trafficSeenSinceTick.getAndSet(false)
                GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true)
                val now = System.currentTimeMillis()
                val snap = GatewayTelemetryStore.telemetry.value
                val isIdle = snap.activeConnections == 0 && snap.currentUpBps == 0L && snap.currentDownBps == 0L
                PowerModeCoordinator.reportWorkload(
                    gatewayRunning = true,
                    activeStreams = snap.activeConnections
                )
                if (!isIdle || sawRecentTraffic) {
                    lastTrafficActivityMs = now
                }
                val msSinceTraffic = (now - lastTrafficActivityMs).coerceAtLeast(0L)

                // Release WakeLock + Low-Latency WifiLock when idle >= 25s so CPU & Wi-Fi PSM rest;
                // ForegroundService + open ServerSockets keep listening and wake locks on first packet.
                if (shouldHoldRadioLocks(snap.activeConnections, msSinceTraffic) || trafficSeenSinceTick.get()) {
                    if (!radioLocksHeld || (now - lastWakeLockRenewMs) >= WAKELOCK_RENEW_INTERVAL_MS) {
                        acquireKeepAliveLocks(forceRenew = !radioLocksHeld || (now - lastWakeLockRenewMs) >= WAKELOCK_RENEW_INTERVAL_MS)
                    }
                } else if (radioLocksHeld) {
                    releaseKeepAliveLocks()
                }

                val memIntervalMs = if (isIdle && !interactive) 30_000L else 10_000L
                if (now - lastMemorySampleMs >= memIntervalMs) {
                    lastMemorySampleMs = now
                    MemoryHealthMonitor.sampleNow()
                }

                val watchdogIntervalMs = if (isIdle && !interactive) 30_000L else 15_000L
                if (now - lastWatchdogMs >= watchdogIntervalMs) {
                    lastWatchdogMs = now
                    runBackgroundWatchdog(now)
                }

                // True event-driven screen-off standby: once idle >= 25s (radio locks released) and
                // screen is off, suspend on tickerWakeChannel instead of polling every 12s forever.
                if (!interactive && isIdle && !radioLocksHeld && !trafficSeenSinceTick.get()) {
                    val idleMinutes = activeConfig.idleStandbyMinutes
                    if (idleMinutes > 0) {
                        val remainingStandbyMs = (idleMinutes.toLong() * 60_000L - msSinceTraffic).coerceAtLeast(1_000L)
                        withTimeoutOrNull(remainingStandbyMs) { tickerWakeChannel.receive() }
                    } else {
                        tickerWakeChannel.receive()
                    }
                } else {
                    val sleepMs = computeTickerDelayMs(
                        isIdle = isIdle,
                        millisSinceLastTraffic = msSinceTraffic,
                        isScreenInteractive = interactive
                    )
                    withTimeoutOrNull(sleepMs) { tickerWakeChannel.receive() }
                }
            }
        }
    }

    private suspend fun runBackgroundWatchdog(now: Long = System.currentTimeMillis()) {
        val telemetry = GatewayTelemetryStore.telemetry.value
        if (telemetry.status != GatewayStatus.RUNNING) return

        val cfg = activeConfig

        // 0. Opt-in Idle Gateway Auto-Standby (off when idleStandbyMinutes == 0)
        val idleMinutes = cfg.idleStandbyMinutes
        if (idleMinutes > 0 &&
            telemetry.activeConnections == 0 &&
            (now - lastTrafficActivityMs) >= idleMinutes.toLong() * 60_000L
        ) {
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Idle Auto-Standby",
                detail = "Shut down gateway after $idleMinutes min of zero traffic"
            )
            runCatching { preferencesRepository.setGatewayDesiredRunning(false) }
            lifecycleMutex.withLock {
                stopAllServersInternal()
            }
            stopSelf()
            return
        }

        // 1. Renew WakeLock/WifiLock only when demand-driven active/recent traffic expects locks held
        val msSinceTraffic = (now - lastTrafficActivityMs).coerceAtLeast(0L)
        if (shouldHoldRadioLocks(telemetry.activeConnections, msSinceTraffic)) {
            if (now - lastWakeLockRenewMs >= WAKELOCK_RENEW_INTERVAL_MS || wakeLock?.isHeld != true || wifiLock?.isHeld != true) {
                acquireKeepAliveLocks(forceRenew = true)
            }
        }

        // 2. Refresh notification only if the active hotspot/LAN IP changed in the background
        updateRunningNotification(cfg, force = false)

        // 3. Self-heal any enabled listener socket that closed due to an OS interface flap
        if (!areEnabledServersHealthy(cfg)) {
            lifecycleMutex.withLock {
                if (GatewayTelemetryStore.telemetry.value.status != GatewayStatus.RUNNING) return@withLock
                var healed = false
                if (cfg.httpEnabled && !httpServer.isHealthy()) {
                    runCatching {
                        httpServer.start(serviceScope, cfg.bindAddress, cfg.httpPort)
                        healed = true
                    }
                }
                if (cfg.socksEnabled && !socksServer.isHealthy()) {
                    runCatching {
                        socksServer.start(serviceScope, cfg.bindAddress, cfg.socksPort)
                        healed = true
                    }
                }
                if (cfg.dnsEnabled && !dnsServer.isHealthy()) {
                    runCatching {
                        dnsServer.start(serviceScope, cfg.bindAddress, cfg.dnsPort)
                        healed = true
                    }
                }
                GatewayTelemetryStore.setStatus(
                    status = GatewayStatus.RUNNING,
                    errorMessage = null,
                    httpRunning = httpServer.isHealthy(),
                    socksRunning = socksServer.isHealthy(),
                    dnsRunning = dnsServer.isHealthy()
                )
                if (healed) {
                    GatewayTelemetryStore.recordPolicyAuditEvent(
                        target = "Watchdog Auto-Recovery",
                        detail = "Rebound proxy listener sockets cleanly after background network change"
                    )
                }
            }
        }
    }

    private fun syncZeroConfigInternal(config: GatewayConfig) {
        if (config.zeroConfigEnabled) {
            if (!hostBeaconBroadcaster.isRunning) {
                hostBeaconBroadcaster.start(serviceScope)
            }
            AutoDetectEngineService.startEngine(applicationContext)
        } else {
            hostBeaconBroadcaster.stop()
            AutoDetectEngineService.stopEngine(applicationContext)
        }

        if (config.zeroConfigEnabled && config.httpEnabled && config.wpadMdnsEnabled) {
            wpadBroadcaster.start(config.httpPort) { advertising ->
                ZeroConfigAutoDetectEngine.updateDiscoveryHealth(
                    wpadMdnsActive = advertising,
                    udpBeaconActive = hostBeaconBroadcaster.isRunning,
                    pacEndpointActive = config.zeroConfigEnabled && httpServer.isRunning
                )
            }
        } else {
            wpadBroadcaster.stop()
        }

        ZeroConfigAutoDetectEngine.updateDiscoveryHealth(
            wpadMdnsActive = wpadBroadcaster.isAdvertising,
            udpBeaconActive = hostBeaconBroadcaster.isRunning,
            pacEndpointActive = config.zeroConfigEnabled && httpServer.isRunning
        )
    }

    private fun stopServersOnly() {
        hostBeaconBroadcaster.stop()
        wpadBroadcaster.stop()
        httpServer.stop()
        socksServer.stop()
        dnsServer.stop()
    }

    private fun stopAllServersInternal() {
        stopAllServersSyncForTeardown(sendGoodbye = true)
    }

    private fun stopAllServersSyncForTeardown(sendGoodbye: Boolean = false) {
        telemetryJob?.cancel()
        telemetryJob = null
        configObserverJob?.cancel()
        configObserverJob = null
        networkObserverJob?.cancel()
        networkObserverJob = null
        ZeroConfigAutoDetectEngine.updateDiscoveryHealth(
            wpadMdnsActive = false,
            udpBeaconActive = false,
            pacEndpointActive = false
        )
        if (sendGoodbye) {
            hostBeaconBroadcaster.broadcastGoodbye()
        }
        stopServersOnly()
        trafficSeenSinceTick.set(false)
        releaseKeepAliveLocks()
        GatewayTelemetryStore.flushPendingAuditVolume()
        if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Gateway Stopped",
                detail = "Proxy & Private DNS bridges shut down cleanly"
            )
        }
        GatewayTelemetryStore.setStatus(
            status = GatewayStatus.STOPPED,
            errorMessage = null,
            httpRunning = false,
            socksRunning = false,
            dnsRunning = false
        )
        PowerModeCoordinator.reportWorkload(gatewayRunning = false, activeStreams = 0)
        requestTileRefresh()
        if (isForegroundActive) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            isForegroundActive = false
        }
        lastNotifiedSummary = ""
    }

    private fun requestTileRefresh() {
        runCatching {
            TileService.requestListeningState(
                applicationContext,
                ComponentName(applicationContext, RelayGateTileService::class.java)
            )
        }
    }

    private fun isScreenInteractive(): Boolean =
        runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)

    private fun onTrafficActivityPulse() {
        trafficSeenSinceTick.set(true)
        if (!radioLocksHeld &&
            GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING &&
            radioLockAcquireRequested.compareAndSet(false, true)
        ) {
            PowerModeCoordinator.reportWorkload(gatewayRunning = true, trafficPulse = true)
            serviceScope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                try {
                    if (!radioLocksHeld && GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                        acquireKeepAliveLocks(forceRenew = false)
                        tickerWakeChannel.trySend(Unit)
                    }
                } finally {
                    radioLockAcquireRequested.set(false)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireKeepAliveLocks(forceRenew: Boolean = false) {
        synchronized(lockSync) {
            runCatching {
                val pm = powerManager ?: return@runCatching
                if (wakeLock == null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RelayGate::ProxyGatewayLock").apply {
                        setReferenceCounted(false)
                    }
                }
                if (forceRenew || wakeLock?.isHeld != true) {
                    wakeLock?.acquire(WAKELOCK_LEASE_MS)
                    lastWakeLockRenewMs = System.currentTimeMillis()
                }
            }

            runCatching {
                val wm = wifiManager ?: return@runCatching
                if (wifiLock == null) {
                    val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    wifiLock = wm.createWifiLock(lockMode, "RelayGate::HotspotWifiLock").apply {
                        setReferenceCounted(false)
                    }
                }
                if (wifiLock?.isHeld != true) {
                    wifiLock?.acquire()
                }
            }
            radioLocksHeld = true
        }
    }

    private fun releaseKeepAliveLocks() {
        synchronized(lockSync) {
            radioLocksHeld = false
            runCatching {
                if (wakeLock?.isHeld == true) wakeLock?.release()
            }
            runCatching {
                if (wifiLock?.isHeld == true) wifiLock?.release()
            }
            lastWakeLockRenewMs = 0L
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val nm = getSystemService(NotificationManager::class.java)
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
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            isForegroundActive = true
            lastNotifiedSummary = contentText
            true
        }.getOrDefault(false)
    }

    private fun resolveEffectiveLanIp(
        config: GatewayConfig,
        wifiDirectState: com.example.model.WifiDirectHotspotState = WifiDirectHotspotManager.state.value
    ): String {
        return if (config.bindAddress == "0.0.0.0" && wifiDirectState.isActive) {
            wifiDirectState.groupOwnerIp
        } else {
            networkMonitor.resolvePreferredLanIp(config.bindAddress)
        }
    }

    private fun updateRunningNotification(config: GatewayConfig, force: Boolean = false) {
        val lanIp = resolveEffectiveLanIp(config)
        val vpn = networkMonitor.vpnStatus.value
        val vpnPrefix = when {
            vpn.isVpnActive -> "VPN (${vpn.vpnInterfaceName ?: "tun0"})"
            config.hasUpstreamVpnProxyConfigured -> "VPN Chain (${config.upstreamVpnHost})"
            config.requireVpnKillSwitch -> "Kill Switch (No VPN)"
            else -> "⚠ VPN Dropped (Normal Net)"
        }
        val parts = buildList {
            if (config.zeroConfigEnabled) add("AUTO")
            if (config.httpEnabled) add("HTTPS :${config.httpPort}")
            if (config.socksEnabled) add("SOCKS5 :${config.socksPort}")
            if (config.dnsEnabled) add("DoH :${config.dnsPort}")
        }
        val summary = "$vpnPrefix • $lanIp • ${parts.joinToString(" | ")}"
        if (!force && summary == lastNotifiedSummary) return
        lastNotifiedSummary = summary
        runCatching {
            notificationManager?.notify(NOTIFICATION_ID, buildNotification(summary))
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ProxyGatewayService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_title_running))
            .setContentText(contentText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.notif_action_stop), stopPending)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        GatewayTelemetryStore.attachTrafficActivityListener(null)
        stopAllServersSyncForTeardown()
        GatewayTelemetryStore.attachHttpPoolStatsProvider(null)
        runCatching { application.unregisterComponentCallbacks(MemoryHealthMonitor) }
        MemoryHealthMonitor.detachHooks()
        MemoryHealthMonitor.resetActiveSockets()
        networkMonitor.releaseMonitoring()
        dohResolver.close()
        serviceScope.cancel()
        super.onDestroy()
    }
}
