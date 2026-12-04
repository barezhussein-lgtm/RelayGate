package com.example.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import com.example.data.GatewayPreferencesRepository
import com.example.model.GatewayStatus
import com.example.network.GatewayTelemetryStore
import com.example.network.LocalNetworkScanner
import com.example.network.NetworkMonitor
import com.example.network.PowerModeCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

/**
 * Dedicated Android background Service that automatically scans the local Wi-Fi / Hotspot network
 * on a periodic schedule and whenever network interfaces change, populating the device list with
 * newly discovered LAN nodes, device types, and estimated signal strengths.
 */
class NetworkDiscoveryService : Service() {

    companion object {
        const val ACTION_START_SCANNER = "com.example.relaygate.ACTION_START_NETWORK_SCANNER"
        const val ACTION_SCAN_NOW = "com.example.relaygate.ACTION_SCAN_NETWORK_NOW"
        const val ACTION_STOP_SCANNER = "com.example.relaygate.ACTION_STOP_NETWORK_SCANNER"

        private const val AUTO_SCAN_ACTIVE_INTERVAL_MS = 120_000L
        private const val AUTO_SCAN_IDLE_INTERVAL_MS = 300_000L
        private const val NETWORK_CHANGE_DEBOUNCE_MS = 4_000L

        fun startScanning(context: Context) {
            val intent = Intent(context, NetworkDiscoveryService::class.java).apply {
                action = ACTION_START_SCANNER
            }
            runCatching {
                context.startService(intent)
            }
        }

        fun triggerScanNow(context: Context) {
            val intent = Intent(context, NetworkDiscoveryService::class.java).apply {
                action = ACTION_SCAN_NOW
            }
            runCatching {
                context.startService(intent)
            }
        }

        fun stopScanning(context: Context) {
            val intent = Intent(context, NetworkDiscoveryService::class.java).apply {
                action = ACTION_STOP_SCANNER
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                runCatching {
                    context.stopService(Intent(context, NetworkDiscoveryService::class.java))
                }
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var preferencesRepository: GatewayPreferencesRepository
    private lateinit var networkMonitor: NetworkMonitor
    private var powerManager: PowerManager? = null

    private var periodicScanJob: Job? = null
    private var manualScanJob: Job? = null
    private var debouncedScanJob: Job? = null
    private var configObserverJob: Job? = null
    private var networkObserverJob: Job? = null
    private var monitoringRetained = false
    private val lastNetworkTriggerMs = AtomicLong(0L)

    override fun onCreate() {
        super.onCreate()
        PowerModeCoordinator.init(applicationContext)
        preferencesRepository = GatewayPreferencesRepository.getInstance(applicationContext)
        networkMonitor = NetworkMonitor.getInstance(applicationContext)
        powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SCANNER -> {
                stopDiscoveryInternal()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SCAN_NOW -> {
                ensureDiscoveryActive()
                triggerImmediateScan()
                return START_STICKY
            }
            null -> {
                serviceScope.launch {
                    val enabled = runCatching {
                        preferencesRepository.configFlow.first().autoNetworkScanEnabled
                    }.getOrDefault(false)
                    withContext(Dispatchers.Main.immediate) {
                        if (enabled) {
                            ensureDiscoveryActive()
                        } else {
                            stopDiscoveryInternal()
                            stopSelf()
                        }
                    }
                }
                return START_STICKY
            }
            else -> {
                // ACTION_START_SCANNER
                ensureDiscoveryActive()
                return START_STICKY
            }
        }
    }

    private fun ensureDiscoveryActive() {
        LocalNetworkScanner.setServiceRunning(true, "LAN auto-discovery active")
        observeSharedNetworkMonitor()
        observeAutoScanPreference()

        if (periodicScanJob?.isActive != true) {
            periodicScanJob = serviceScope.launch {
                var firstCycle = true
                while (isActive) {
                    val screenOn = PowerModeCoordinator.state.value.screenInteractive &&
                        runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)
                    val telemetry = GatewayTelemetryStore.telemetry.value
                    val hasWork = telemetry.activeConnections > 0 || telemetry.status == GatewayStatus.RUNNING
                    if (firstCycle || screenOn || hasWork) {
                        LocalNetworkScanner.runScanCycle(applicationContext)
                    }
                    firstCycle = false
                    if (!screenOn && !hasWork) {
                        PowerModeCoordinator.awaitAnyWakeup()
                        continue
                    }
                    val activeLan = LocalNetworkScanner.state.value.scannedSubnet != null ||
                        telemetry.status == GatewayStatus.RUNNING
                    delay(if (activeLan) AUTO_SCAN_ACTIVE_INTERVAL_MS else AUTO_SCAN_IDLE_INTERVAL_MS)
                }
            }
        }
    }

    private fun triggerImmediateScan() {
        manualScanJob?.cancel()
        manualScanJob = serviceScope.launch {
            LocalNetworkScanner.runScanCycle(applicationContext)
        }
    }

    private fun scheduleDebouncedScan() {
        val now = System.currentTimeMillis()
        val prev = lastNetworkTriggerMs.get()
        if (now - prev >= NETWORK_CHANGE_DEBOUNCE_MS && lastNetworkTriggerMs.compareAndSet(prev, now)) {
            debouncedScanJob?.cancel()
            debouncedScanJob = serviceScope.launch {
                delay(1_200L)
                val screenOn = runCatching { powerManager?.isInteractive ?: true }.getOrDefault(true)
                val telemetry = GatewayTelemetryStore.telemetry.value
                if (screenOn || telemetry.activeConnections > 0 || telemetry.status == GatewayStatus.RUNNING) {
                    LocalNetworkScanner.runScanCycle(applicationContext)
                }
            }
        }
    }

    private fun observeAutoScanPreference() {
        if (configObserverJob?.isActive == true) return
        configObserverJob = serviceScope.launch {
            preferencesRepository.configFlow.collect { cfg ->
                if (!cfg.autoNetworkScanEnabled) {
                    stopDiscoveryInternal()
                    stopSelf()
                }
            }
        }
    }

    private fun observeSharedNetworkMonitor() {
        if (!monitoringRetained) {
            networkMonitor.retainMonitoring()
            monitoringRetained = true
        }
        if (networkObserverJob?.isActive == true) return
        networkObserverJob = serviceScope.launch {
            networkMonitor.interfaces
                .drop(1)
                .collect { scheduleDebouncedScan() }
        }
    }

    private fun stopDiscoveryInternal() {
        periodicScanJob?.cancel()
        periodicScanJob = null
        manualScanJob?.cancel()
        manualScanJob = null
        debouncedScanJob?.cancel()
        debouncedScanJob = null
        configObserverJob?.cancel()
        configObserverJob = null
        networkObserverJob?.cancel()
        networkObserverJob = null
        if (monitoringRetained) {
            networkMonitor.releaseMonitoring()
            monitoringRetained = false
        }
        LocalNetworkScanner.stopMdnsDiscovery()
        LocalNetworkScanner.setServiceRunning(false, "Auto-scan paused")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopDiscoveryInternal()
        serviceScope.cancel()
        super.onDestroy()
    }
}
