package com.example.service

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Binder
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.example.data.GatewayPreferencesRepository
import com.example.model.AutoDetectEngineStatus
import com.example.model.AutoDetectScanResult
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.model.WifiHotspotApState
import com.example.network.AutoDetectInterfaceScanner
import com.example.network.GatewayTelemetryStore
import com.example.network.PowerModeCoordinator
import com.example.network.WifiDirectHotspotManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * High-performance Android Kotlin [Service] for the Zero-Config Hotspot Auto-Detect Engine.
 *
 * Performance architecture:
 * - Zero Main-Thread blocking in `onCreate` / `onStartCommand` / `onBind`.
 * - Lock-free in-memory [ConcurrentHashMap] network cache maintained directly by
 *   [ConnectivityManager.NetworkCallback], eliminating repeated `allNetworks` Binder IPC storms.
 * - Single-worker conflated [Channel] scan pipeline that collapses rapid OS callback bursts
 *   within [EVENT_COALESCE_WINDOW_MS] into one scan, while serving manual triggers immediately.
 * - Reuses fresh OS interface snapshots on config-only updates (0 netlink syscalls) and suppresses
 *   redundant [StateFlow] emissions during unchanged periodic safety sweeps.
 */
class AutoDetectEngineService : Service() {

    companion object {
        const val ACTION_START_ENGINE = "com.example.relaygate.ACTION_START_AUTO_DETECT_ENGINE"
        const val ACTION_SCAN_NOW = "com.example.relaygate.ACTION_AUTO_DETECT_SCAN_NOW"
        const val ACTION_STOP_ENGINE = "com.example.relaygate.ACTION_STOP_AUTO_DETECT_ENGINE"
        const val EXTRA_TRIGGER_REASON = "extra_trigger_reason"

        // System broadcast actions for Android Hotspot & Tethering state changes
        const val ACTION_WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
        const val EXTRA_WIFI_AP_STATE = "wifi_state"
        const val ACTION_TETHER_STATE_CHANGED = "android.net.conn.TETHER_STATE_CHANGED"
        const val EXTRA_ACTIVE_TETHER = "tetherArray"
        const val EXTRA_ACTIVE_LOCAL_ONLY = "android.net.extra.ACTIVE_LOCAL_ONLY"

        private const val PERIODIC_SWEEP_ACTIVE_MS = 120_000L
        private const val PERIODIC_SWEEP_IDLE_MS = 300_000L
        private const val EVENT_COALESCE_WINDOW_MS = 120L
        private const val OS_SNAPSHOT_REUSE_TTL_MS = 2_000L

        private val _scanResult = MutableStateFlow(AutoDetectScanResult())
        val scanResult: StateFlow<AutoDetectScanResult> = _scanResult.asStateFlow()

        fun startEngine(context: Context) {
            val intent = Intent(context, AutoDetectEngineService::class.java).apply {
                action = ACTION_START_ENGINE
                putExtra(EXTRA_TRIGGER_REASON, "service_start")
            }
            runCatching { context.startService(intent) }
        }

        fun triggerScanNow(context: Context, reason: String = "manual_trigger") {
            val intent = Intent(context, AutoDetectEngineService::class.java).apply {
                action = ACTION_SCAN_NOW
                putExtra(EXTRA_TRIGGER_REASON, reason)
            }
            runCatching { context.startService(intent) }
        }

        fun stopEngine(context: Context) {
            val intent = Intent(context, AutoDetectEngineService::class.java).apply {
                action = ACTION_STOP_ENGINE
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                runCatching { context.stopService(Intent(context, AutoDetectEngineService::class.java)) }
            }
        }

        internal fun resetStateForTest() {
            _scanResult.value = AutoDetectScanResult()
        }
    }

    private data class ScanRequest(
        val reason: String,
        val immediate: Boolean,
        val refreshOsInterfaces: Boolean,
        val forceEmitIfUnchanged: Boolean
    )

    inner class AutoDetectBinder : Binder() {
        fun getService(): AutoDetectEngineService = this@AutoDetectEngineService
        val scanResult: StateFlow<AutoDetectScanResult> get() = AutoDetectEngineService.scanResult
        fun scanNow(reason: String = "binder_trigger") {
            enqueueScan(
                reason = reason,
                immediate = true,
                refreshOsInterfaces = true,
                forceEmitIfUnchanged = true
            )
        }
    }

    private val binder = AutoDetectBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanChannel = Channel<ScanRequest>(capacity = Channel.CONFLATED)
    private val scanCounter = AtomicLong(0L)
    private val cacheSeededFromCallbacks = AtomicBoolean(false)

    // In-memory network state fed directly by ConnectivityManager.NetworkCallback (zero Binder IPC)
    private val liveNetworkCache = ConcurrentHashMap<Network, AutoDetectInterfaceScanner.CachedNetworkEntry>()

    private lateinit var connectivityManager: ConnectivityManager
    private var powerManager: PowerManager? = null
    private lateinit var preferencesRepository: GatewayPreferencesRepository

    @Volatile
    private var latestConfig: GatewayConfig = GatewayConfig()

    @Volatile
    private var latestWifiApState: WifiHotspotApState = WifiHotspotApState.UNKNOWN

    @Volatile
    private var latestTetheredInterfaces: Set<String> = emptySet()

    @Volatile
    private var lastOsSnapshot: AutoDetectInterfaceScanner.OsInterfaceSnapshot? = null

    private var networkCallbackRegistered = false
    private var tetherReceiverRegistered = false
    private var workerJob: Job? = null
    private var periodicSweepJob: Job? = null
    private var reactiveStateJob: Job? = null
    private var configObserverJob: Job? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            cacheSeededFromCallbacks.set(true)
            liveNetworkCache.putIfAbsent(network, AutoDetectInterfaceScanner.CachedNetworkEntry())
            enqueueScan(
                reason = "network_available",
                immediate = false,
                refreshOsInterfaces = true,
                forceEmitIfUnchanged = false
            )
        }

        override fun onLost(network: Network) {
            liveNetworkCache.remove(network)
            enqueueScan(
                reason = "network_lost",
                immediate = false,
                refreshOsInterfaces = true,
                forceEmitIfUnchanged = false
            )
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            cacheSeededFromCallbacks.set(true)
            liveNetworkCache.compute(network) { _, existing ->
                (existing ?: AutoDetectInterfaceScanner.CachedNetworkEntry()).copy(capabilities = caps)
            }
            enqueueScan(
                reason = "network_capabilities",
                immediate = false,
                refreshOsInterfaces = false,
                forceEmitIfUnchanged = false
            )
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            cacheSeededFromCallbacks.set(true)
            liveNetworkCache.compute(network) { _, existing ->
                (existing ?: AutoDetectInterfaceScanner.CachedNetworkEntry()).copy(linkProperties = linkProperties)
            }
            enqueueScan(
                reason = "link_properties",
                immediate = false,
                refreshOsInterfaces = true,
                forceEmitIfUnchanged = false
            )
        }
    }

    private val tetheringBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                ACTION_WIFI_AP_STATE_CHANGED -> {
                    val rawState = intent.getIntExtra(
                        EXTRA_WIFI_AP_STATE,
                        AutoDetectInterfaceScanner.WIFI_AP_STATE_DISABLED
                    )
                    val parsed = AutoDetectInterfaceScanner.parseWifiApStateCode(rawState)
                    if (parsed != latestWifiApState) {
                        latestWifiApState = parsed
                        enqueueScan(
                            reason = "wifi_ap_state_${parsed.name.lowercase()}",
                            immediate = false,
                            refreshOsInterfaces = true,
                            forceEmitIfUnchanged = false
                        )
                    }
                }

                ACTION_TETHER_STATE_CHANGED -> {
                    val activeTethers = intent.getStringArrayListExtra(EXTRA_ACTIVE_TETHER).orEmpty()
                    val localOnly = intent.getStringArrayListExtra(EXTRA_ACTIVE_LOCAL_ONLY).orEmpty()
                    val updated = (activeTethers + localOnly)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .toSet()
                    if (updated != latestTetheredInterfaces) {
                        latestTetheredInterfaces = updated
                        enqueueScan(
                            reason = "tether_state_changed",
                            immediate = false,
                            refreshOsInterfaces = true,
                            forceEmitIfUnchanged = false
                        )
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        PowerModeCoordinator.init(applicationContext)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        preferencesRepository = GatewayPreferencesRepository.getInstance(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val reason = intent?.getStringExtra(EXTRA_TRIGGER_REASON) ?: "service_command"
        when (intent?.action) {
            ACTION_STOP_ENGINE -> {
                stopEngineInternal()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_SCAN_NOW -> {
                ensureEngineRunning()
                enqueueScan(
                    reason = reason,
                    immediate = true,
                    refreshOsInterfaces = true,
                    forceEmitIfUnchanged = true
                )
                return START_STICKY
            }

            null -> {
                // OS restarted START_STICKY service after kill: only stay alive if Zero-Config is still enabled
                serviceScope.launch {
                    val enabled = runCatching {
                        preferencesRepository.configFlow.first().zeroConfigEnabled
                    }.getOrDefault(false)
                    withContext(Dispatchers.Main.immediate) {
                        if (enabled) {
                            val alreadyActive = _scanResult.value.engineStatus == AutoDetectEngineStatus.ACTIVE
                            ensureEngineRunning()
                            if (!alreadyActive) {
                                enqueueScan(
                                    reason = "sticky_restart",
                                    immediate = true,
                                    refreshOsInterfaces = true,
                                    forceEmitIfUnchanged = true
                                )
                            }
                        } else {
                            stopEngineInternal()
                            stopSelf()
                        }
                    }
                }
                return START_STICKY
            }

            else -> {
                val alreadyActive = _scanResult.value.engineStatus == AutoDetectEngineStatus.ACTIVE
                ensureEngineRunning()
                if (!alreadyActive) {
                    enqueueScan(
                        reason = reason,
                        immediate = true,
                        refreshOsInterfaces = true,
                        forceEmitIfUnchanged = true
                    )
                }
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder {
        val alreadyActive = _scanResult.value.engineStatus == AutoDetectEngineStatus.ACTIVE
        ensureEngineRunning()
        if (!alreadyActive) {
            enqueueScan(
                reason = "service_bind",
                immediate = true,
                refreshOsInterfaces = true,
                forceEmitIfUnchanged = true
            )
        }
        return binder
    }

    fun requestImmediateScan(reason: String = "manual") {
        enqueueScan(
            reason = reason,
            immediate = true,
            refreshOsInterfaces = true,
            forceEmitIfUnchanged = true
        )
    }

    private fun enqueueScan(
        reason: String,
        immediate: Boolean,
        refreshOsInterfaces: Boolean,
        forceEmitIfUnchanged: Boolean
    ) {
        scanChannel.trySend(
            ScanRequest(
                reason = reason,
                immediate = immediate,
                refreshOsInterfaces = refreshOsInterfaces,
                forceEmitIfUnchanged = forceEmitIfUnchanged
            )
        )
    }

    private fun ensureEngineRunning() {
        if (_scanResult.value.engineStatus == AutoDetectEngineStatus.STOPPED) {
            _scanResult.value = _scanResult.value.copy(
                engineStatus = AutoDetectEngineStatus.SCANNING,
                readinessSummary = "Scanning active VPN tunnels & local tethering interfaces…"
            )
        }
        startScanWorkerIfNeeded()
        registerNetworkCallbackIfNeeded()
        registerTetheringReceiverIfNeeded()
        startReactiveObserversIfNeeded()
        startPeriodicSweepIfNeeded()
    }

    private fun startScanWorkerIfNeeded() {
        if (workerJob?.isActive == true) return
        workerJob = serviceScope.launch {
            for (request in scanChannel) {
                if (!request.immediate) {
                    // Collapse rapid burst of OS network/broadcast callbacks into 1 single scan
                    delay(EVENT_COALESCE_WINDOW_MS)
                }
                // Drain any newer coalesced request that arrived during the debounce window
                var effective = request
                while (true) {
                    val newer = scanChannel.tryReceive().getOrNull() ?: break
                    effective = ScanRequest(
                        reason = newer.reason,
                        immediate = effective.immediate || newer.immediate,
                        refreshOsInterfaces = effective.refreshOsInterfaces || newer.refreshOsInterfaces,
                        forceEmitIfUnchanged = effective.forceEmitIfUnchanged || newer.forceEmitIfUnchanged
                    )
                }
                performScanCycle(effective)
            }
        }
    }

    private fun registerNetworkCallbackIfNeeded() {
        if (networkCallbackRegistered) return
        runCatching {
            val request = NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun registerTetheringReceiverIfNeeded() {
        if (tetherReceiverRegistered) return
        runCatching {
            val filter = IntentFilter().apply {
                addAction(ACTION_WIFI_AP_STATE_CHANGED)
                addAction(ACTION_TETHER_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(
                this,
                tetheringBroadcastReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            tetherReceiverRegistered = true
        }
    }

    private fun startReactiveObserversIfNeeded() {
        if (reactiveStateJob?.isActive != true) {
            reactiveStateJob = serviceScope.launch {
                var isFirstEmission = true
                combine(
                    WifiDirectHotspotManager.state,
                    GatewayTelemetryStore.telemetry.map { it.status }.distinctUntilChanged()
                ) { wifiDirectState, gatewayStatus ->
                    wifiDirectState to gatewayStatus
                }.collect { (wifiDirectState, _) ->
                    if (isFirstEmission) {
                        isFirstEmission = false
                        return@collect
                    }
                    enqueueScan(
                        reason = "reactive_state_update",
                        immediate = false,
                        refreshOsInterfaces = wifiDirectState.isActive,
                        forceEmitIfUnchanged = false
                    )
                }
            }
        }
        if (configObserverJob?.isActive != true) {
            configObserverJob = serviceScope.launch {
                var isFirstConfig = true
                preferencesRepository.configFlow.collect { cfg ->
                    val routingChanged = cfg.bindAddress != latestConfig.bindAddress ||
                        cfg.requireVpnKillSwitch != latestConfig.requireVpnKillSwitch ||
                        cfg.httpEnabled != latestConfig.httpEnabled ||
                        cfg.bindOutboundToVpn != latestConfig.bindOutboundToVpn
                    latestConfig = cfg
                    if (isFirstConfig) {
                        isFirstConfig = false
                        return@collect
                    }
                    if (routingChanged && _scanResult.value.engineStatus == AutoDetectEngineStatus.ACTIVE) {
                        enqueueScan(
                            reason = "config_routing_update",
                            immediate = false,
                            refreshOsInterfaces = false,
                            forceEmitIfUnchanged = false
                        )
                    }
                }
            }
        }
    }

    private fun startPeriodicSweepIfNeeded() {
        if (periodicSweepJob?.isActive == true) return
        periodicSweepJob = serviceScope.launch {
            while (isActive) {
                val snap = _scanResult.value
                val isBusy = GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING ||
                    snap.isTetheringActive ||
                    snap.isVpnActive
                val screenOn = PowerModeCoordinator.state.value.screenInteractive &&
                    runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)
                if (!screenOn && !isBusy) {
                    // NetworkCallback and tethering BroadcastReceiver already react immediately;
                    // suspend timer completely until SCREEN_ON or workload activity wakeup.
                    PowerModeCoordinator.awaitAnyWakeup()
                    enqueueScan(
                        reason = "power_wakeup_sweep",
                        immediate = false,
                        refreshOsInterfaces = true,
                        forceEmitIfUnchanged = false
                    )
                    continue
                }
                delay(if (isBusy) PERIODIC_SWEEP_ACTIVE_MS else PERIODIC_SWEEP_IDLE_MS)
                val stillScreenOn = PowerModeCoordinator.state.value.screenInteractive &&
                    runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)
                if (!stillScreenOn && !isBusy) continue
                enqueueScan(
                    reason = "periodic_sweep",
                    immediate = true,
                    refreshOsInterfaces = true,
                    forceEmitIfUnchanged = false
                )
            }
        }
    }

    private fun performScanCycle(request: ScanRequest) {
        runCatching {
            val gatewayRunning = GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING
            val nextCount = scanCounter.incrementAndGet()
            val prev = _scanResult.value

            val now = System.currentTimeMillis()
            val cachedOs = lastOsSnapshot
            val shouldQueryOs = request.refreshOsInterfaces ||
                cachedOs == null ||
                (now - cachedOs.capturedAtMillis) > OS_SNAPSHOT_REUSE_TTL_MS

            val result = if (cacheSeededFromCallbacks.get() && liveNetworkCache.isNotEmpty()) {
                val (scanned, updatedOs) = AutoDetectInterfaceScanner.scanFromCache(
                    cachedNetworks = liveNetworkCache.values,
                    cachedOsSnapshot = cachedOs,
                    refreshOsInterfaces = shouldQueryOs,
                    wifiDirectState = WifiDirectHotspotManager.state.value,
                    wifiApState = latestWifiApState,
                    broadcastTetheredInterfaces = latestTetheredInterfaces,
                    gatewayRunning = gatewayRunning,
                    config = latestConfig,
                    scanCount = nextCount,
                    triggerReason = request.reason,
                    recordAuditTransitions = false
                )
                lastOsSnapshot = updatedOs
                scanned
            } else {
                // Seed cache once on cold boot (or environments where NetworkCallback has not emitted yet)
                val scanned = AutoDetectInterfaceScanner.scanSystem(
                    connectivityManager = connectivityManager,
                    wifiDirectState = WifiDirectHotspotManager.state.value,
                    wifiApState = latestWifiApState,
                    broadcastTetheredInterfaces = latestTetheredInterfaces,
                    gatewayRunning = gatewayRunning,
                    config = latestConfig,
                    scanCount = nextCount,
                    triggerReason = request.reason,
                    recordAuditTransitions = false
                )
                scanned
            }

            if (request.forceEmitIfUnchanged || !AutoDetectInterfaceScanner.hasSameTopologySemantics(prev, result)) {
                _scanResult.value = result
            }
        }.onFailure { err ->
            _scanResult.value = _scanResult.value.copy(
                engineStatus = AutoDetectEngineStatus.ERROR,
                readinessSummary = "Auto-Detect scan error: ${err.message ?: "unavailable"}",
                lastTriggerReason = request.reason
            )
        }
    }

    private fun stopEngineInternal() {
        periodicSweepJob?.cancel()
        periodicSweepJob = null
        reactiveStateJob?.cancel()
        reactiveStateJob = null
        configObserverJob?.cancel()
        configObserverJob = null
        workerJob?.cancel()
        workerJob = null
        liveNetworkCache.clear()
        lastOsSnapshot = null
        cacheSeededFromCallbacks.set(false)

        if (networkCallbackRegistered) {
            runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
            networkCallbackRegistered = false
        }
        if (tetherReceiverRegistered) {
            runCatching { unregisterReceiver(tetheringBroadcastReceiver) }
            tetherReceiverRegistered = false
        }
        _scanResult.value = _scanResult.value.copy(
            engineStatus = AutoDetectEngineStatus.STOPPED,
            readinessSummary = "Auto-Detect Engine stopped"
        )
    }

    override fun onDestroy() {
        stopEngineInternal()
        scanChannel.close()
        serviceScope.cancel()
        super.onDestroy()
    }
}
