package com.example.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.GatewayPreferencesRepository
import com.example.model.AppRole
import com.example.model.ClientTunnelStatus
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.model.ObservedWifiNetwork
import com.example.model.TrustedHotspotRule
import com.example.model.TrustedHotspotScannerState
import com.example.model.TrustedHotspotServiceStatus
import com.example.network.GatewayTelemetryStore
import com.example.network.PowerModeCoordinator
import com.example.network.RelayHostDiscovery
import com.example.network.TrustedHotspotMatcher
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground Android [Service] that continuously monitors nearby Wi-Fi networks and active Wi-Fi
 * connections, and automatically initiates the RelayGate Client proxy handshake (`RelayHostDiscovery`
 * + [ClientProxyVpnService.startTunnel]) whenever a known trusted hotspot is identified.
 */
class TrustedHotspotHandshakeService : Service() {

    companion object {
        const val ACTION_START_SCANNER = "com.example.relaygate.ACTION_START_TRUSTED_HOTSPOT_SCANNER"
        const val ACTION_SCAN_NOW = "com.example.relaygate.ACTION_TRUSTED_HOTSPOT_SCAN_NOW"
        const val ACTION_STOP_SCANNER = "com.example.relaygate.ACTION_STOP_TRUSTED_HOTSPOT_SCANNER"
        const val EXTRA_TRIGGER_REASON = "extra_trigger_reason"

        private const val CHANNEL_ID = "relaygate_trusted_hotspot_channel"
        private const val NOTIFICATION_ID = 4117
        private const val EVENT_COALESCE_WINDOW_MS = 250L
        private const val OS_SCAN_COOLDOWN_MS = 8_000L

        private val _state = MutableStateFlow(TrustedHotspotScannerState())
        val state: StateFlow<TrustedHotspotScannerState> = _state.asStateFlow()

        fun hasWifiScanPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun startService(context: Context, reason: String = "settings_toggle") {
            val intent = Intent(context, TrustedHotspotHandshakeService::class.java).apply {
                action = ACTION_START_SCANNER
                putExtra(EXTRA_TRIGGER_REASON, reason)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun triggerScanNow(context: Context, reason: String = "manual_scan") {
            val intent = Intent(context, TrustedHotspotHandshakeService::class.java).apply {
                action = ACTION_SCAN_NOW
                putExtra(EXTRA_TRIGGER_REASON, reason)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stopService(context: Context) {
            val intent = Intent(context, TrustedHotspotHandshakeService::class.java).apply {
                action = ACTION_STOP_SCANNER
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                runCatching {
                    context.stopService(Intent(context, TrustedHotspotHandshakeService::class.java))
                }
            }
        }

        internal fun resetStateForTest() {
            _state.value = TrustedHotspotScannerState()
        }
    }

    private data class ScanTrigger(
        val reason: String,
        val immediate: Boolean,
        val forceOsScan: Boolean,
        val bypassCooldown: Boolean
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val triggerChannel = Channel<ScanTrigger>(capacity = Channel.CONFLATED)
    private val scanCounter = AtomicLong(0L)
    private val handshakeInProgress = AtomicBoolean(false)

    private var connectivityManager: ConnectivityManager? = null
    private var wifiManager: WifiManager? = null
    private var powerManager: PowerManager? = null
    private var notificationManager: NotificationManager? = null
    private lateinit var preferencesRepository: GatewayPreferencesRepository

    @Volatile
    private var latestConfig: GatewayConfig = GatewayConfig()

    @Volatile
    private var currentWifiSsid: String? = null

    @Volatile
    private var currentWifiBssid: String? = null

    @Volatile
    private var lastOsScanRequestedMs: Long = 0L

    @Volatile
    private var lastHandshakeAttemptMs: Long = 0L

    @Volatile
    private var lastHandshakeHostIp: String? = null

    @Volatile
    private var lastSuggestedSsids: Set<String> = emptySet()

    @Volatile
    private var lastNotificationSummary: String = ""

    @Volatile
    private var foregroundStarted = false

    @Volatile
    private var startedForegroundWithLocation = false

    private var workerJob: Job? = null
    private var periodicJob: Job? = null
    private var configObserverJob: Job? = null
    private var statusObserverJob: Job? = null
    private var networkCallbackRegistered = false
    private var scanResultsCallbackRegistered = false
    private var wifiReceiverRegistered = false
    private var scanResultsCallbackRef: Any? = null

    private val wifiNetworkCallback: ConnectivityManager.NetworkCallback =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                override fun onAvailable(network: Network) {
                    enqueueScan("wifi_available", immediate = false, forceOsScan = false, bypassCooldown = true)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val info = caps.transportInfo as? WifiInfo
                    if (info != null) {
                        val nextSsid = TrustedHotspotMatcher.normalizeSsid(info.ssid)
                        val nextBssid = TrustedHotspotMatcher.normalizeBssid(info.bssid)
                        if (nextSsid != null) currentWifiSsid = nextSsid
                        if (nextBssid != null) currentWifiBssid = nextBssid
                    }
                    enqueueScan("wifi_caps_changed", immediate = false, forceOsScan = false, bypassCooldown = true)
                }

                override fun onLost(network: Network) {
                    currentWifiSsid = null
                    currentWifiBssid = null
                    enqueueScan("wifi_lost", immediate = false, forceOsScan = true, bypassCooldown = false)
                }
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    enqueueScan("wifi_available", immediate = false, forceOsScan = false, bypassCooldown = true)
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    enqueueScan("wifi_caps_changed", immediate = false, forceOsScan = false, bypassCooldown = true)
                }

                override fun onLost(network: Network) {
                    currentWifiSsid = null
                    currentWifiBssid = null
                    enqueueScan("wifi_lost", immediate = false, forceOsScan = true, bypassCooldown = false)
                }
            }
        }

    private val wifiBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> {
                    enqueueScan("os_scan_results", immediate = false, forceOsScan = false, bypassCooldown = false)
                }
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    enqueueScan("wifi_state_changed", immediate = false, forceOsScan = true, bypassCooldown = true)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        PowerModeCoordinator.init(applicationContext)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        notificationManager = getSystemService(NotificationManager::class.java)
        preferencesRepository = GatewayPreferencesRepository.getInstance(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val reason = intent?.getStringExtra(EXTRA_TRIGGER_REASON) ?: "service_command"
        when (intent?.action) {
            ACTION_STOP_SCANNER -> {
                stopScannerInternal()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_SCAN_NOW -> {
                ensureForegroundStarted(_state.value.statusMessage)
                ensureScannerRunning()
                enqueueScan(
                    reason = reason,
                    immediate = true,
                    forceOsScan = true,
                    bypassCooldown = true
                )
                return START_STICKY
            }

            null -> {
                // OS restarted START_STICKY service after kill; honor saved toggle state.
                ensureForegroundStarted("Restoring trusted hotspot monitor…")
                serviceScope.launch {
                    val cfg = runCatching { preferencesRepository.configFlow.first() }.getOrDefault(GatewayConfig())
                    withContext(Dispatchers.Main.immediate) {
                        if (cfg.trustedHotspotAutoHandshakeEnabled) {
                            latestConfig = cfg
                            ensureScannerRunning()
                            enqueueScan("sticky_restart", immediate = true, forceOsScan = true, bypassCooldown = true)
                        } else {
                            stopScannerInternal()
                            stopSelf()
                        }
                    }
                }
                return START_STICKY
            }

            else -> {
                ensureForegroundStarted(_state.value.statusMessage)
                ensureScannerRunning()
                enqueueScan(
                    reason = reason,
                    immediate = true,
                    forceOsScan = true,
                    bypassCooldown = true
                )
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureForegroundStarted(summary: String) {
        val hasLoc = hasWifiScanPermission(applicationContext)
        if (foregroundStarted && startedForegroundWithLocation == hasLoc) {
            updateNotificationIfNeeded(summary)
            return
        }
        val notification = buildNotification(summary)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (hasLoc) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            foregroundStarted = true
            startedForegroundWithLocation = hasLoc
            lastNotificationSummary = summary
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_trusted_hotspot_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_trusted_hotspot_channel_desc)
                setShowBadge(false)
            }
            notificationManager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(summary: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, TrustedHotspotHandshakeService::class.java).apply {
                action = ACTION_STOP_SCANNER
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val scanNowIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, TrustedHotspotHandshakeService::class.java).apply {
                action = ACTION_SCAN_NOW
                putExtra(EXTRA_TRIGGER_REASON, "notification_scan")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notif_trusted_hotspot_title))
            .setContentText(summary.ifBlank { "Monitoring nearby Wi-Fi networks…" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary.ifBlank { "Monitoring nearby Wi-Fi networks…" }))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.action_scan_network), scanNowIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopIntent)
            .build()
    }

    private fun updateNotificationIfNeeded(summary: String) {
        if (!foregroundStarted || summary == lastNotificationSummary) return
        lastNotificationSummary = summary
        notificationManager?.notify(NOTIFICATION_ID, buildNotification(summary))
    }

    private fun ensureScannerRunning() {
        startWorkerIfNeeded()
        registerWifiCallbacksIfNeeded()
        startConfigAndStateObserversIfNeeded()
        startPeriodicScanLoopIfNeeded()
    }

    private fun enqueueScan(
        reason: String,
        immediate: Boolean,
        forceOsScan: Boolean,
        bypassCooldown: Boolean
    ) {
        triggerChannel.trySend(
            ScanTrigger(
                reason = reason,
                immediate = immediate,
                forceOsScan = forceOsScan,
                bypassCooldown = bypassCooldown
            )
        )
    }

    private fun startWorkerIfNeeded() {
        if (workerJob?.isActive == true) return
        workerJob = serviceScope.launch {
            for (trigger in triggerChannel) {
                if (!trigger.immediate) {
                    delay(EVENT_COALESCE_WINDOW_MS)
                }
                var merged = trigger
                while (true) {
                    val newer = triggerChannel.tryReceive().getOrNull() ?: break
                    merged = ScanTrigger(
                        reason = newer.reason,
                        immediate = merged.immediate || newer.immediate,
                        forceOsScan = merged.forceOsScan || newer.forceOsScan,
                        bypassCooldown = merged.bypassCooldown || newer.bypassCooldown
                    )
                }
                evaluateAndHandshake(merged)
            }
        }
    }

    private fun startPeriodicScanLoopIfNeeded() {
        if (periodicJob?.isActive == true) return
        periodicJob = serviceScope.launch {
            while (isActive) {
                val interactive = PowerModeCoordinator.state.value.screenInteractive &&
                    runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)
                if (!interactive) {
                    // Screen is off: suspend periodic startScan() timers completely; OS NetworkCallback,
                    // ScanResultsCallback, WIFI_STATE_CHANGED_ACTION, and SCREEN_ON wake immediately.
                    val wakeReason = PowerModeCoordinator.awaitAnyWakeup()
                    enqueueScan(
                        reason = "power_wakeup_$wakeReason",
                        immediate = false,
                        forceOsScan = true,
                        bypassCooldown = false
                    )
                    continue
                }
                val intervalMs = TrustedHotspotMatcher.computeScanIntervalMs(
                    isScreenInteractive = true,
                    isTunnelConnected = ClientProxyVpnService.state.value.isConnected,
                    isWifiEnabled = runCatching { wifiManager?.isWifiEnabled ?: true }.getOrDefault(true)
                )
                delay(intervalMs)
                if (!PowerModeCoordinator.state.value.screenInteractive) continue
                enqueueScan(
                    reason = "periodic_wifi_scan",
                    immediate = false,
                    forceOsScan = true,
                    bypassCooldown = false
                )
            }
        }
    }

    private fun startConfigAndStateObserversIfNeeded() {
        if (configObserverJob?.isActive != true) {
            configObserverJob = serviceScope.launch {
                preferencesRepository.configFlow.collect { cfg ->
                    latestConfig = cfg
                    if (!cfg.trustedHotspotAutoHandshakeEnabled) {
                        withContext(Dispatchers.Main.immediate) {
                            stopScannerInternal()
                            stopSelf()
                        }
                        return@collect
                    }
                    enqueueScan(
                        reason = "config_changed",
                        immediate = false,
                        forceOsScan = false,
                        bypassCooldown = true
                    )
                }
            }
        }
        if (statusObserverJob?.isActive != true) {
            statusObserverJob = serviceScope.launch {
                var firstEmission = true
                combine(
                    ClientProxyVpnService.state.map { it.status }.distinctUntilChanged(),
                    GatewayTelemetryStore.telemetry.map { it.status }.distinctUntilChanged()
                ) { clientStatus, hostStatus ->
                    clientStatus to hostStatus
                }.collect {
                    if (firstEmission) {
                        firstEmission = false
                        return@collect
                    }
                    enqueueScan(
                        reason = "tunnel_or_host_state_changed",
                        immediate = false,
                        forceOsScan = false,
                        bypassCooldown = false
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerWifiCallbacksIfNeeded() {
        if (!networkCallbackRegistered) {
            runCatching {
                val request = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
                connectivityManager?.registerNetworkCallback(request, wifiNetworkCallback)
                networkCallbackRegistered = true
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !scanResultsCallbackRegistered) {
            runCatching {
                val callback = object : WifiManager.ScanResultsCallback() {
                    override fun onScanResultsAvailable() {
                        enqueueScan("scan_results_callback", immediate = false, forceOsScan = false, bypassCooldown = false)
                    }
                }
                wifiManager?.registerScanResultsCallback(
                    ContextCompat.getMainExecutor(applicationContext),
                    callback
                )
                scanResultsCallbackRef = callback
                scanResultsCallbackRegistered = true
            }
        }

        if (!wifiReceiverRegistered) {
            runCatching {
                val filter = IntentFilter().apply {
                    addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                    addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
                }
                ContextCompat.registerReceiver(
                    this,
                    wifiBroadcastReceiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED
                )
                wifiReceiverRegistered = true
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun evaluateAndHandshake(trigger: ScanTrigger) {
        val cfg = runCatching {
            val fresh = preferencesRepository.configFlow.first()
            latestConfig = fresh
            fresh
        }.getOrDefault(latestConfig)

        if (!cfg.trustedHotspotAutoHandshakeEnabled) return

        val wm = wifiManager
        val isWifiOn = runCatching { wm?.isWifiEnabled ?: true }.getOrDefault(true)
        val hasScanPerm = hasWifiScanPermission(applicationContext)
        val hasVpnConsent = runCatching { VpnService.prepare(applicationContext) == null }.getOrDefault(false)
        val hostGatewayActive = GatewayTelemetryStore.telemetry.value.status.let {
            it == GatewayStatus.RUNNING || it == GatewayStatus.STARTING
        } || WifiDirectHotspotManager.state.value.isActive

        // Upgrade foreground service type dynamically if user granted Location after starting service
        if (foregroundStarted && startedForegroundWithLocation != hasScanPerm) {
            withContext(Dispatchers.Main.immediate) {
                ensureForegroundStarted(_state.value.statusMessage)
            }
        }

        val now = System.currentTimeMillis()
        if (trigger.forceOsScan && isWifiOn && hasScanPerm && (now - lastOsScanRequestedMs) >= OS_SCAN_COOLDOWN_MS) {
            lastOsScanRequestedMs = now
            @Suppress("DEPRECATION")
            runCatching { wm?.startScan() }
        }

        val (connSsid, connBssid) = resolveCurrentConnectedWifi(wm, hasScanPerm)
        val rawResults: List<ScanResult> = if (hasScanPerm && isWifiOn) {
            runCatching { wm?.scanResults.orEmpty() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val observed = buildObservedNetworks(
            scanResults = rawResults,
            connectedSsid = connSsid,
            connectedBssid = connBssid,
            rules = cfg.trustedHotspots,
            trustDirect = cfg.trustRelayGateDirectHotspots
        )
        val nearbyTrusted = observed.firstOrNull { it.isTrusted }
        val connectedMatchedRule = TrustedHotspotMatcher.findMatchingRule(
            ssid = connSsid,
            bssid = connBssid,
            rules = cfg.trustedHotspots,
            trustRelayGateDirectHotspots = cfg.trustRelayGateDirectHotspots
        )

        syncWifiSuggestionsIfNeeded(
            rules = cfg.trustedHotspots,
            observedNetworks = observed,
            wm = wm
        )

        val clientState = ClientProxyVpnService.state.value
        val activeOrConnecting = clientState.isConnected ||
            clientState.status == ClientTunnelStatus.CONNECTING ||
            clientState.isReconnecting ||
            clientState.autoConnectWatchActive

        val cycleCount = scanCounter.incrementAndGet()

        if (hostGatewayActive) {
            val msg = "Host Gateway is active — automatic Client handshake paused on this phone."
            emitState(
                TrustedHotspotScannerState(
                    status = TrustedHotspotServiceStatus.PAUSED_HOST_ACTIVE,
                    isEnabled = true,
                    hasWifiScanPermission = hasScanPerm,
                    hasVpnConsent = hasVpnConsent,
                    isWifiEnabled = isWifiOn,
                    currentConnectedSsid = connSsid,
                    currentConnectedBssid = connBssid,
                    matchedHotspotSsid = connectedMatchedRule?.normalizedSsid ?: nearbyTrusted?.ssid,
                    discoveredHostIp = null,
                    nearbyTrustedCount = observed.count { it.isTrusted },
                    nearbyTotalCount = observed.size,
                    nearbyNetworks = observed,
                    scanCount = cycleCount,
                    lastScanMillis = now,
                    lastHandshakeMillis = _state.value.lastHandshakeMillis,
                    statusMessage = msg
                )
            )
            return
        }

        if (connectedMatchedRule != null && clientState.isConnected) {
            val hostIp = clientState.activeHost?.hostIp ?: lastHandshakeHostIp
            val msg = "Trusted hotspot \"${connectedMatchedRule.normalizedSsid}\" active — tunnel connected (${hostIp ?: "Host"})."
            emitState(
                TrustedHotspotScannerState(
                    status = TrustedHotspotServiceStatus.CONNECTED,
                    isEnabled = true,
                    hasWifiScanPermission = hasScanPerm,
                    hasVpnConsent = hasVpnConsent,
                    isWifiEnabled = isWifiOn,
                    currentConnectedSsid = connSsid,
                    currentConnectedBssid = connBssid,
                    matchedHotspotSsid = connectedMatchedRule.normalizedSsid,
                    discoveredHostIp = hostIp,
                    nearbyTrustedCount = observed.count { it.isTrusted },
                    nearbyTotalCount = observed.size,
                    nearbyNetworks = observed,
                    scanCount = cycleCount,
                    lastScanMillis = now,
                    lastHandshakeMillis = _state.value.lastHandshakeMillis,
                    statusMessage = msg
                )
            )
            return
        }

        val canHandshake = TrustedHotspotMatcher.shouldAttemptHandshake(
            matchedRule = connectedMatchedRule,
            alreadyConnected = clientState.isConnected,
            isConnectingOrReconnecting = activeOrConnecting,
            hostGatewayActive = false,
            lastHandshakeAttemptMs = lastHandshakeAttemptMs,
            nowMs = now,
            bypassCooldown = trigger.bypassCooldown
        )

        if (connectedMatchedRule != null && canHandshake && handshakeInProgress.compareAndSet(false, true)) {
            try {
                performAutomaticHandshake(
                    rule = connectedMatchedRule,
                    cfg = cfg,
                    connSsid = connSsid,
                    connBssid = connBssid,
                    hasScanPerm = hasScanPerm,
                    hasVpnConsent = hasVpnConsent,
                    isWifiOn = isWifiOn,
                    observed = observed,
                    cycleCount = cycleCount
                )
                return
            } finally {
                handshakeInProgress.set(false)
            }
        }

        val nextStatus = when {
            connectedMatchedRule != null && !hasVpnConsent -> TrustedHotspotServiceStatus.NEEDS_VPN_CONSENT
            connectedMatchedRule != null || nearbyTrusted != null -> TrustedHotspotServiceStatus.MATCHED
            else -> TrustedHotspotServiceStatus.SCANNING
        }
        val statusMsg = when {
            !isWifiOn -> "Wi-Fi is turned off — scanning will resume automatically when Wi-Fi turns on."
            !hasScanPerm -> "Connected Wi-Fi monitor active. Grant Location permission in Settings to inspect nearby SSIDs."
            connectedMatchedRule != null && !hasVpnConsent ->
                "Matched \"${connectedMatchedRule.normalizedSsid}\" — tap Approve VPN in Settings to allow auto-handshake."
            connectedMatchedRule != null ->
                if (clientState.autoConnectWatchActive) {
                    "Matched \"${connectedMatchedRule.normalizedSsid}\" — background host discovery & auto-connect active…"
                } else {
                    "Matched \"${connectedMatchedRule.normalizedSsid}\" — retrying RelayGate Host discovery…"
                }
            nearbyTrusted != null ->
                "Detected trusted hotspot \"${nearbyTrusted.ssid}\" nearby — waiting for Wi-Fi connection to start handshake."
            else ->
                "Scanning Wi-Fi (${observed.size} nearby) for trusted hotspots…"
        }

        emitState(
            TrustedHotspotScannerState(
                status = nextStatus,
                isEnabled = true,
                hasWifiScanPermission = hasScanPerm,
                hasVpnConsent = hasVpnConsent,
                isWifiEnabled = isWifiOn,
                currentConnectedSsid = connSsid,
                currentConnectedBssid = connBssid,
                matchedHotspotSsid = connectedMatchedRule?.normalizedSsid ?: nearbyTrusted?.ssid,
                discoveredHostIp = lastHandshakeHostIp,
                nearbyTrustedCount = observed.count { it.isTrusted },
                nearbyTotalCount = observed.size,
                nearbyNetworks = observed,
                scanCount = cycleCount,
                lastScanMillis = now,
                lastHandshakeMillis = _state.value.lastHandshakeMillis,
                statusMessage = statusMsg
            )
        )
    }

    private suspend fun performAutomaticHandshake(
        rule: TrustedHotspotRule,
        cfg: GatewayConfig,
        connSsid: String?,
        connBssid: String?,
        hasScanPerm: Boolean,
        hasVpnConsent: Boolean,
        isWifiOn: Boolean,
        observed: List<ObservedWifiNetwork>,
        cycleCount: Long
    ) {
        val startedAt = System.currentTimeMillis()
        lastHandshakeAttemptMs = startedAt
        emitState(
            TrustedHotspotScannerState(
                status = TrustedHotspotServiceStatus.HANDSHAKING,
                isEnabled = true,
                hasWifiScanPermission = hasScanPerm,
                hasVpnConsent = hasVpnConsent,
                isWifiEnabled = isWifiOn,
                currentConnectedSsid = connSsid,
                currentConnectedBssid = connBssid,
                matchedHotspotSsid = rule.normalizedSsid,
                discoveredHostIp = lastHandshakeHostIp,
                nearbyTrustedCount = observed.count { it.isTrusted },
                nearbyTotalCount = observed.size,
                nearbyNetworks = observed,
                scanCount = cycleCount,
                lastScanMillis = startedAt,
                lastHandshakeMillis = _state.value.lastHandshakeMillis,
                statusMessage = "Trusted hotspot \"${rule.normalizedSsid}\" identified — probing RelayGate Host…"
            )
        )

        val preferredIp = rule.preferredHostIp?.takeIf { it.isNotBlank() } ?: cfg.lastClientHostIp
        val hosts = runCatching {
            RelayHostDiscovery.discoverHosts(
                context = applicationContext,
                lastSavedHostIp = preferredIp,
                defaultHttpPort = cfg.lastClientHttpPort,
                defaultSocksPort = cfg.lastClientSocksPort,
                defaultDnsPort = cfg.lastClientDnsPort,
                protectSocket = ClientProxyVpnService::protectControlSocket,
                protectDatagram = ClientProxyVpnService::protectControlDatagram
            )
        }.getOrDefault(emptyList())

        val ports = cfg.clientPortSelection
        val chosen = hosts.firstOrNull { !it.hasBlockingIssueFor(ports) } ?: hosts.firstOrNull()
        ClientProxyVpnService.updateDiscoveredHosts(hosts = hosts, isScanning = false)

        if (chosen == null) {
            emitState(
                _state.value.copy(
                    status = TrustedHotspotServiceStatus.MATCHED,
                    hasVpnConsent = hasVpnConsent,
                    lastScanMillis = System.currentTimeMillis(),
                    statusMessage = "Connected to \"${rule.normalizedSsid}\" — waiting for RelayGate Host Gateway to respond."
                )
            )
            return
        }

        lastHandshakeHostIp = chosen.hostIp
        ClientProxyVpnService.selectHost(chosen)

        val vpnStillConsented = runCatching { VpnService.prepare(applicationContext) == null }.getOrDefault(false)
        if (!vpnStillConsented) {
            emitState(
                _state.value.copy(
                    status = TrustedHotspotServiceStatus.NEEDS_VPN_CONSENT,
                    hasVpnConsent = false,
                    discoveredHostIp = chosen.hostIp,
                    lastScanMillis = System.currentTimeMillis(),
                    statusMessage = "Found Host ${chosen.hostIp} on \"${rule.normalizedSsid}\" — tap Approve VPN in Settings to auto-connect."
                )
            )
            return
        }

        if (chosen.hasBlockingIssueFor(ports)) {
            emitState(
                _state.value.copy(
                    status = TrustedHotspotServiceStatus.MATCHED,
                    hasVpnConsent = true,
                    discoveredHostIp = chosen.hostIp,
                    lastScanMillis = System.currentTimeMillis(),
                    statusMessage = chosen.compatibilityWarningFor(ports)
                        ?: "Host ${chosen.hostIp} requires compatible Client Mode ports."
                )
            )
            return
        }

        val updatedCfg = runCatching {
            preferencesRepository.updateConfig { latest ->
                latest.copy(
                    appRole = AppRole.CLIENT,
                    lastClientHostIp = chosen.hostIp,
                    lastClientHttpPort = chosen.httpPort,
                    lastClientSocksPort = chosen.socksPort,
                    lastClientDnsPort = chosen.dnsPort
                )
            }
        }.getOrDefault(cfg)

        ClientProxyVpnService.startTunnel(
            context = applicationContext,
            host = chosen,
            ports = updatedCfg.clientPortSelection,
            settings = updatedCfg.clientDataSettings
        )

        val doneMs = System.currentTimeMillis()
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Trusted Hotspot Handshake",
            detail = "Auto-connected Client VPN to ${chosen.hostIp} (${updatedCfg.clientPortSelection.shortLabel}) on SSID ${rule.normalizedSsid}"
        )

        emitState(
            _state.value.copy(
                status = TrustedHotspotServiceStatus.CONNECTED,
                hasVpnConsent = true,
                matchedHotspotSsid = rule.normalizedSsid,
                discoveredHostIp = chosen.hostIp,
                lastScanMillis = doneMs,
                lastHandshakeMillis = doneMs,
                statusMessage = "Auto-handshake complete — Client VPN connecting to ${chosen.hostIp} on \"${rule.normalizedSsid}\"."
            )
        )
    }

    @SuppressLint("MissingPermission")
    private fun resolveCurrentConnectedWifi(
        wm: WifiManager?,
        hasScanPerm: Boolean
    ): Pair<String?, String?> {
        var ssid = currentWifiSsid
        var bssid = currentWifiBssid

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val cm = connectivityManager
                val activeNet = cm?.activeNetwork
                val caps = activeNet?.let { cm.getNetworkCapabilities(it) }
                val wifiCaps = if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                    caps
                } else {
                    @Suppress("DEPRECATION")
                    cm?.allNetworks?.firstNotNullOfOrNull { net ->
                        cm.getNetworkCapabilities(net)?.takeIf {
                            it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                                !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        }
                    }
                }
                val info = wifiCaps?.transportInfo as? WifiInfo
                if (info != null) {
                    ssid = TrustedHotspotMatcher.normalizeSsid(info.ssid) ?: ssid
                    bssid = TrustedHotspotMatcher.normalizeBssid(info.bssid) ?: bssid
                }
            }
        }

        if (ssid == null && hasScanPerm) {
            @Suppress("DEPRECATION")
            runCatching {
                val info = wm?.connectionInfo
                if (info != null) {
                    ssid = TrustedHotspotMatcher.normalizeSsid(info.ssid)
                    bssid = TrustedHotspotMatcher.normalizeBssid(info.bssid)
                }
            }
        }
        return ssid to bssid
    }

    @Suppress("DEPRECATION")
    private fun buildObservedNetworks(
        scanResults: List<ScanResult>,
        connectedSsid: String?,
        connectedBssid: String?,
        rules: List<TrustedHotspotRule>,
        trustDirect: Boolean
    ): List<ObservedWifiNetwork> {
        val byKey = LinkedHashMap<String, ObservedWifiNetwork>()
        if (connectedSsid != null) {
            val isTrusted = TrustedHotspotMatcher.findMatchingRule(
                ssid = connectedSsid,
                bssid = connectedBssid,
                rules = rules,
                trustRelayGateDirectHotspots = trustDirect
            ) != null
            byKey[connectedSsid.lowercase()] = ObservedWifiNetwork(
                ssid = connectedSsid,
                bssid = connectedBssid,
                rssiDbm = -45,
                frequencyMhz = 0,
                isTrusted = isTrusted,
                isCurrentlyConnected = true
            )
        }

        for (sr in scanResults) {
            val rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                sr.wifiSsid?.toString() ?: sr.SSID
            } else {
                sr.SSID
            }
            val ssid = TrustedHotspotMatcher.normalizeSsid(rawSsid) ?: continue
            val bssid = TrustedHotspotMatcher.normalizeBssid(sr.BSSID)
            val key = ssid.lowercase()
            val isTrusted = TrustedHotspotMatcher.findMatchingRule(
                ssid = ssid,
                bssid = bssid,
                rules = rules,
                trustRelayGateDirectHotspots = trustDirect
            ) != null
            val isCurrent = connectedSsid != null && ssid.equals(connectedSsid, ignoreCase = true)
            val existing = byKey[key]
            if (existing == null || sr.level > existing.rssiDbm) {
                byKey[key] = ObservedWifiNetwork(
                    ssid = ssid,
                    bssid = bssid ?: existing?.bssid,
                    rssiDbm = maxOf(sr.level, existing?.rssiDbm ?: Int.MIN_VALUE),
                    frequencyMhz = sr.frequency,
                    isTrusted = isTrusted || (existing?.isTrusted == true),
                    isCurrentlyConnected = isCurrent || (existing?.isCurrentlyConnected == true)
                )
            }
        }

        return byKey.values
            .sortedWith(
                compareByDescending<ObservedWifiNetwork> { it.isCurrentlyConnected }
                    .thenByDescending { it.isTrusted }
                    .thenByDescending { it.rssiDbm }
            )
            .take(25)
    }

    @SuppressLint("MissingPermission")
    private fun syncWifiSuggestionsIfNeeded(
        rules: List<TrustedHotspotRule>,
        observedNetworks: List<ObservedWifiNetwork>,
        wm: WifiManager?
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || wm == null) return
        val ssidsToSuggest = rules
            .filter { rule -> observedNetworks.any { it.ssid.equals(rule.normalizedSsid, ignoreCase = true) } }
            .map { it.normalizedSsid }
            .toSet()
        if (ssidsToSuggest == lastSuggestedSsids) return
        lastSuggestedSsids = ssidsToSuggest
        runCatching {
            val suggestions = ssidsToSuggest.map { ssid ->
                WifiNetworkSuggestion.Builder()
                    .setSsid(ssid)
                    .setPriority(10)
                    .build()
            }
            wm.removeNetworkSuggestions(emptyList())
            if (suggestions.isNotEmpty()) {
                wm.addNetworkSuggestions(suggestions)
            }
        }
    }

    private fun emitState(next: TrustedHotspotScannerState) {
        if (_state.value != next) {
            _state.value = next
        }
        updateNotificationIfNeeded(next.statusMessage)
    }

    private fun stopScannerInternal() {
        periodicJob?.cancel()
        periodicJob = null
        configObserverJob?.cancel()
        configObserverJob = null
        statusObserverJob?.cancel()
        statusObserverJob = null
        workerJob?.cancel()
        workerJob = null

        if (networkCallbackRegistered) {
            runCatching { connectivityManager?.unregisterNetworkCallback(wifiNetworkCallback) }
            networkCallbackRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && scanResultsCallbackRegistered) {
            val cb = scanResultsCallbackRef as? WifiManager.ScanResultsCallback
            if (cb != null) {
                runCatching { wifiManager?.unregisterScanResultsCallback(cb) }
            }
            scanResultsCallbackRef = null
            scanResultsCallbackRegistered = false
        }
        if (wifiReceiverRegistered) {
            runCatching { unregisterReceiver(wifiBroadcastReceiver) }
            wifiReceiverRegistered = false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && lastSuggestedSsids.isNotEmpty()) {
            runCatching { wifiManager?.removeNetworkSuggestions(emptyList()) }
            lastSuggestedSsids = emptySet()
        }

        if (foregroundStarted) {
            runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
            foregroundStarted = false
            startedForegroundWithLocation = false
        }

        _state.value = TrustedHotspotScannerState(
            status = TrustedHotspotServiceStatus.STOPPED,
            isEnabled = false,
            hasWifiScanPermission = hasWifiScanPermission(applicationContext),
            hasVpnConsent = runCatching { VpnService.prepare(applicationContext) == null }.getOrDefault(false),
            isWifiEnabled = runCatching { wifiManager?.isWifiEnabled ?: true }.getOrDefault(true),
            statusMessage = "Auto-Handshake is OFF. Turn on in Settings to scan for trusted hotspots."
        )
    }

    override fun onDestroy() {
        stopScannerInternal()
        triggerChannel.close()
        serviceScope.cancel()
        super.onDestroy()
    }
}
