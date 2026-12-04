package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.GatewayPreferencesRepository
import com.example.data.audit.AuditIntegrityResult
import com.example.data.audit.AuditLogRecord
import com.example.data.audit.AuditLogRepository
import com.example.data.audit.AuditTrendRange
import com.example.data.audit.AuditVaultSummary
import com.example.data.audit.DataVolumeTrendPoint
import com.example.model.AppRole
import com.example.model.AppThemeConfig
import com.example.model.AutoDetectScanResult
import com.example.model.AutoTuneDecisionEntry
import com.example.model.AutoTuningBaselineSnapshot
import com.example.model.AutoTuningGoal
import com.example.model.AutoTuningStatusState
import com.example.model.ClientPortSelection
import com.example.model.ClientPriority
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.ClientTunnelStatus
import com.example.model.ClientVpnDataSettings
import com.example.model.DiagnosticFixAction
import com.example.model.DiscoveredRelayHost
import com.example.model.CustomDohBenchmarkItem
import com.example.model.CustomDohProviderEntry
import com.example.model.DohBenchmarkItem
import com.example.model.DohLookupResult
import com.example.model.DohProvider
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.model.GatewayTelemetry
import com.example.model.HostDiscoverySource
import com.example.model.HotspotTopologySnapshot
import com.example.model.InstalledAppEntry
import com.example.model.LocalProxyHealthState
import com.example.model.MemoryHealthState
import com.example.model.MemoryHealthTier
import com.example.model.NetworkInterfaceInfo
import com.example.model.NetworkScannerState
import com.example.model.ProxyHealthStatus
import com.example.model.ProxyPingSample
import com.example.model.RefreshRateMode
import com.example.model.ServiceReachabilityState
import com.example.model.SpeedTestPhase
import com.example.model.SpeedTestState
import com.example.model.SpeedtestBypassPreset
import com.example.model.ThemeMode
import com.example.model.ThroughputProfile
import com.example.model.TrustedHotspotRule
import com.example.model.TrustedHotspotScannerState
import com.example.model.UpstreamVpnProbeState
import com.example.model.VpnStatusInfo
import com.example.model.WifiDirectHotspotState
import com.example.model.ZeroConfigDiagnosticSuiteState
import com.example.network.AutoTuningEngine
import com.example.network.AutoTuningInputs
import com.example.network.DataPlaneEfficiencyState
import com.example.network.DirectBufferPool
import com.example.network.DnsPacketParser
import com.example.network.DohResolver
import com.example.network.DomainRoutingEngine
import com.example.network.FairQosScheduler
import com.example.network.GatewayTelemetryStore
import com.example.network.LocalNetworkScanner
import com.example.network.LocalProxyHealthMonitor
import com.example.network.MemoryHealthMonitor
import com.example.network.NetworkMonitor
import com.example.network.NioSocketReactor
import com.example.network.PowerModeCoordinator
import com.example.network.PowerPostureState
import com.example.network.ProxyConcurrencyPools
import com.example.network.ProxySecurityGuard
import com.example.network.RelayBackpressureController
import com.example.network.RelayHostDiscovery
import com.example.network.ServiceReachabilityProbe
import com.example.network.SocketRelayEngine
import com.example.network.SpeedTestEngine
import com.example.network.TrustedHotspotMatcher
import com.example.network.UpstreamVpnProxyDialer
import com.example.network.WifiDirectHotspotManager
import com.example.network.ZeroConfigAutoDetectEngine
import com.example.network.ZeroConfigDiagnosticsRunner
import com.example.service.AutoDetectEngineService
import com.example.service.ClientProxyVpnService
import com.example.service.NetworkDiscoveryService
import com.example.service.ProxyGatewayService
import com.example.service.TrustedHotspotHandshakeService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Immutable
data class AuditUiState(
    val selectedRange: AuditTrendRange = AuditTrendRange.ONE_HOUR,
    val summary: AuditVaultSummary = AuditVaultSummary(),
    val events: List<AuditLogRecord> = emptyList(),
    val volumeTrends: List<DataVolumeTrendPoint> = emptyList(),
    val integrityResult: AuditIntegrityResult? = null,
    val isVerifying: Boolean = false
)

@Immutable
data class DohDiagnosticState(
    val lookupLoading: Boolean = false,
    val lastLookupResult: DohLookupResult? = null,
    val benchmarkLoading: Boolean = false,
    val benchmarkResults: Map<DohProvider, DohBenchmarkItem> = emptyMap(),
    val customBenchmarkResults: Map<String, CustomDohBenchmarkItem> = emptyMap(),
    val fastestProvider: DohProvider? = null,
    val endpointTesting: Boolean = false,
    val endpointTestResult: DohLookupResult? = null
)

@Immutable
data class DnsStatsSummary(
    val dnsCacheEntries: Int = 0,
    val avgDnsLatencyMs: Long = 0L
)

@Immutable
data class GatewayUiState(
    val config: GatewayConfig = GatewayConfig(),
    val telemetry: GatewayTelemetry = GatewayTelemetry(),
    val vpnStatus: VpnStatusInfo = VpnStatusInfo(),
    val interfaces: List<NetworkInterfaceInfo> = emptyList(),
    val displayLanIp: String = "192.168.43.1",
    val lookupLoading: Boolean = false,
    val lastLookupResult: DohLookupResult? = null,
    val benchmarkLoading: Boolean = false,
    val benchmarkResults: Map<DohProvider, DohBenchmarkItem> = emptyMap(),
    val customBenchmarkResults: Map<String, CustomDohBenchmarkItem> = emptyMap(),
    val fastestProvider: DohProvider? = null,
    val endpointTesting: Boolean = false,
    val endpointTestResult: DohLookupResult? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class GatewayViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = GatewayPreferencesRepository.getInstance(application.applicationContext)
    private val auditRepoLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AuditLogRepository.getInstance(application.applicationContext)
    }
    private val auditRepo: AuditLogRepository
        get() = auditRepoLazy.value

    init {
        GatewayTelemetryStore.attachAuditRepositoryProvider { auditRepoLazy.value }
    }
    private val networkMonitor = NetworkMonitor.getInstance(application.applicationContext).apply {
        retainMonitoring()
    }
    @Volatile
    private var latestConfigSnapshot: GatewayConfig = GatewayConfig()
    @Volatile
    private var diagnosticDohCreated = false
    private val diagnosticDohResolver: DohResolver by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        diagnosticDohCreated = true
        DohResolver(
            socketFactory = networkMonitor.createVpnAwareSocketFactory(
                bindToVpnProvider = { latestConfigSnapshot.bindOutboundToVpn },
                upstreamConfigProvider = { latestConfigSnapshot }
            ),
            upstreamConfigProvider = { latestConfigSnapshot }
        ).apply {
            val snapshot = latestConfigSnapshot
            updateCustomBootstrapIps(snapshot.customDohProviders)
            upstreamUrl = snapshot.effectiveDohUrl()
        }
    }

    private val _lookupLoading = MutableStateFlow(false)
    private val _lastLookupResult = MutableStateFlow<DohLookupResult?>(null)
    private val _benchmarkLoading = MutableStateFlow(false)
    private val _benchmarkResults = MutableStateFlow<Map<DohProvider, DohBenchmarkItem>>(emptyMap())
    private val _customBenchmarkResults = MutableStateFlow<Map<String, CustomDohBenchmarkItem>>(emptyMap())
    private val _fastestProvider = MutableStateFlow<DohProvider?>(null)
    private val _endpointTesting = MutableStateFlow(false)
    private val _endpointTestResult = MutableStateFlow<DohLookupResult?>(null)

    private val _auditRange = MutableStateFlow(AuditTrendRange.ONE_HOUR)
    private val _auditIntegrity = MutableStateFlow<AuditIntegrityResult?>(null)
    private val _auditVerifying = MutableStateFlow(false)

    private val _speedTestState = MutableStateFlow(SpeedTestState())
    val speedTestState: StateFlow<SpeedTestState> = _speedTestState.asStateFlow()
    private var speedTestJob: Job? = null

    private val _isIgnoringBatteryOptimizations = MutableStateFlow(checkBatteryOptimizationExempt())
    val isIgnoringBatteryOptimizations: StateFlow<Boolean> = _isIgnoringBatteryOptimizations.asStateFlow()

    val memoryHealth: StateFlow<MemoryHealthState> = MemoryHealthMonitor.state
    val networkScannerState: StateFlow<NetworkScannerState> = LocalNetworkScanner.state
    val wifiDirectState: StateFlow<WifiDirectHotspotState> = WifiDirectHotspotManager.state
    val clientTunnelState: StateFlow<ClientTunnelState> = ClientProxyVpnService.state
    val hotspotTopology: StateFlow<HotspotTopologySnapshot> = ZeroConfigAutoDetectEngine.state
    val autoDetectScanResult: StateFlow<AutoDetectScanResult> = AutoDetectEngineService.scanResult
    val trustedHotspotState: StateFlow<TrustedHotspotScannerState> = TrustedHotspotHandshakeService.state

    private val _installedApps = MutableStateFlow<List<InstalledAppEntry>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppEntry>> = _installedApps.asStateFlow()
    private var installedAppsLastLoadedMs: Long = 0L
    private var installedAppsJob: Job? = null

    private val _zeroConfigDiagnostics = MutableStateFlow(ZeroConfigDiagnosticSuiteState())
    val zeroConfigDiagnostics: StateFlow<ZeroConfigDiagnosticSuiteState> = _zeroConfigDiagnostics.asStateFlow()
    private var zeroConfigDiagJob: Job? = null

    private val _upstreamVpnProbeState = MutableStateFlow(UpstreamVpnProbeState())
    val upstreamVpnProbeState: StateFlow<UpstreamVpnProbeState> = _upstreamVpnProbeState.asStateFlow()
    private var upstreamProbeJob: Job? = null

    private val _serviceReachabilityState = MutableStateFlow(ServiceReachabilityState())
    val serviceReachabilityState: StateFlow<ServiceReachabilityState> = _serviceReachabilityState.asStateFlow()
    private var serviceReachabilityJob: Job? = null
    private var hostScanJob: Job? = null
    private val clientDiscoveryWakeup = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var lastAutoConnectAttemptMs: Long = 0L
    private var lastAutoConnectCandidateKey: String? = null

    private val _proxyHealthState = MutableStateFlow(LocalProxyHealthState())
    val proxyHealthState: StateFlow<LocalProxyHealthState> = _proxyHealthState.asStateFlow()
    private val healthCheckWakeup = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val _autoTuningState = MutableStateFlow(AutoTuningStatusState())
    val autoTuningState: StateFlow<AutoTuningStatusState> = _autoTuningState.asStateFlow()
    private var autoTuningJob: Job? = null
    private val autoTuningWakeChannel = Channel<Unit>(capacity = Channel.CONFLATED)
    private val autoTuningMutex = Mutex()
    private var lastAutoTuneMutationMs: Long = 0L
    private var lastAutoTuneDohBenchMs: Long = 0L
    private var lastAutoTuneDohSwitchMs: Long = 0L
    private var lastAutoTuneMtuStepDownMs: Long = 0L
    private var cachedAutoTuneDohLatencies: Map<DohProvider, Long> = emptyMap()
    private var cachedBaselineRaw: String? = null
    private var cachedBaselineObj: AutoTuningBaselineSnapshot? = null
    private var ewmaClientLatencyMs: Double? = null
    private var consecutiveHighRttSamples: Int = 0

    private fun resolveCachedBaseline(raw: String?): AutoTuningBaselineSnapshot? {
        if (raw.isNullOrBlank()) {
            cachedBaselineRaw = null
            cachedBaselineObj = null
            return null
        }
        if (raw == cachedBaselineRaw && cachedBaselineObj != null) {
            return cachedBaselineObj
        }
        val parsed = AutoTuningBaselineSnapshot.deserialize(raw)
        cachedBaselineRaw = raw
        cachedBaselineObj = parsed
        return parsed
    }

    /**
     * Isolated theme flow so MainActivity's root MaterialTheme does not recompose
     * every second when live bandwidth telemetry updates.
     */
    val themeMode: StateFlow<ThemeMode> = repo.configFlow
        .map { it.themeMode }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = ThemeMode.DARK
        )

    val appThemeConfig: StateFlow<AppThemeConfig> = repo.configFlow
        .map {
            AppThemeConfig(
                themeMode = it.themeMode,
                materialYouEnabled = it.materialYouEnabled,
                amoledDarkWhenSystem = it.amoledDarkWhenSystem,
                refreshRateMode = it.refreshRateMode
            )
        }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AppThemeConfig()
        )

    init {
        PowerModeCoordinator.init(application)
        viewModelScope.launch {
            repo.configFlow.collect { latestConfigSnapshot = it }
        }
        viewModelScope.launch {
            val savedConfig = repo.configFlow.first()
            latestConfigSnapshot = savedConfig
            RelayBackpressureController.configureBudgetMb(savedConfig.backpressureBudgetMb)
            SocketRelayEngine.configureProfile(savedConfig.throughputProfile)
            FairQosScheduler.configure(
                enabled = savedConfig.qosEnabled,
                profile = savedConfig.throughputProfile,
                priorities = savedConfig.clientPriorities
            )
            withContext(Dispatchers.Default) {
                MemoryHealthMonitor.sampleNow()
            }
            GatewayTelemetryStore.loopbackIsolationEnabled = savedConfig.loopbackIsolationEnabled
            GatewayTelemetryStore.auditLoggingEnabled = savedConfig.auditLoggingEnabled
            val appCtx = getApplication<Application>().applicationContext
            if (savedConfig.appRole == AppRole.HOST && savedConfig.zeroConfigEnabled) {
                AutoDetectEngineService.startEngine(appCtx)
            } else {
                AutoDetectEngineService.stopEngine(appCtx)
            }
            if (savedConfig.autoNetworkScanEnabled && savedConfig.appRole == AppRole.HOST) {
                NetworkDiscoveryService.startScanning(appCtx)
            } else {
                NetworkDiscoveryService.stopScanning(appCtx)
            }
            if (savedConfig.trustedHotspotAutoHandshakeEnabled) {
                TrustedHotspotHandshakeService.startService(appCtx, "app_launch")
            } else {
                TrustedHotspotHandshakeService.stopService(appCtx)
            }
            val restoredBaseline = AutoTuningBaselineSnapshot.deserialize(savedConfig.autoTuningBaselineRaw)
            if (savedConfig.autoTuningEnabled) {
                _autoTuningState.value = AutoTuningStatusState(
                    enabled = true,
                    goal = savedConfig.autoTuningGoal,
                    hasBaselineSnapshot = restoredBaseline != null,
                    activeDiffSummary = AutoTuningEngine.computeActiveDiffs(restoredBaseline, savedConfig),
                    statusSummary = "Active — resuming ${savedConfig.autoTuningGoal.shortLabel} optimization…"
                )
                startAutoTuningLoop(runImmediately = true)
            }
        }
        startReactiveTopologyObserver()
        startPeriodicLocalProxyHealthMonitor()
        startClientBackgroundHostDiscoveryLoop()
    }

    private data class TopologyConfigKey(
        val appRole: AppRole,
        val bindAddress: String,
        val zeroConfigEnabled: Boolean,
        val httpEnabled: Boolean,
        val socksEnabled: Boolean,
        val dnsEnabled: Boolean,
        val httpPort: Int,
        val socksPort: Int,
        val dnsPort: Int,
        val bindOutboundToVpn: Boolean,
        val requireVpnKillSwitch: Boolean,
        val upstreamVpnProxyEnabled: Boolean,
        val upstreamVpnHost: String,
        val upstreamVpnSocksPort: Int?,
        val upstreamVpnHttpPort: Int?
    )

    /**
     * Event-driven Auto-Detect coordinator that keeps [hotspotTopology] synchronized whenever the
     * host VPN, Hotspot/Wi-Fi Direct interface, Gateway running state, or topology config changes.
     */
    private fun startReactiveTopologyObserver() {
        viewModelScope.launch {
            val topologyConfigFlow = repo.configFlow.distinctUntilChangedBy { cfg ->
                TopologyConfigKey(
                    appRole = cfg.appRole,
                    bindAddress = cfg.bindAddress,
                    zeroConfigEnabled = cfg.zeroConfigEnabled,
                    httpEnabled = cfg.httpEnabled,
                    socksEnabled = cfg.socksEnabled,
                    dnsEnabled = cfg.dnsEnabled,
                    httpPort = cfg.httpPort,
                    socksPort = cfg.socksPort,
                    dnsPort = cfg.dnsPort,
                    bindOutboundToVpn = cfg.bindOutboundToVpn,
                    requireVpnKillSwitch = cfg.requireVpnKillSwitch,
                    upstreamVpnProxyEnabled = cfg.upstreamVpnProxyEnabled,
                    upstreamVpnHost = cfg.upstreamVpnHost,
                    upstreamVpnSocksPort = cfg.upstreamVpnSocksPort,
                    upstreamVpnHttpPort = cfg.upstreamVpnHttpPort
                )
            }
            combine(
                topologyConfigFlow,
                GatewayTelemetryStore.telemetry.map { it.status }.distinctUntilChanged(),
                networkMonitor.vpnStatus,
                networkMonitor.interfaces,
                WifiDirectHotspotManager.state
            ) { config, status, vpn, ifaces, wd ->
                val gatewayRunning = status == GatewayStatus.RUNNING
                if (config.appRole == AppRole.CLIENT && !gatewayRunning) {
                    return@combine
                }
                val lanIp = if (config.bindAddress == "0.0.0.0" && wd.isActive) {
                    wd.groupOwnerIp
                } else {
                    networkMonitor.resolvePreferredLanIp(config.bindAddress)
                }
                ZeroConfigAutoDetectEngine.updateSnapshot(
                    gatewayRunning = gatewayRunning,
                    config = config,
                    vpnStatus = vpn,
                    interfaces = ifaces,
                    wifiDirectState = wd,
                    resolvedLanIp = lanIp,
                    // Service records authoritative audit transitions when running in background
                    recordAuditTransitions = false
                )
            }.collect { }
        }
    }

    /**
     * Continuously monitors the active local proxy port (`127.0.0.1:<port>`) while RelayGate is
     * running, updating [proxyHealthState] with latency history without redundant OS interface polling.
     */
    private fun startPeriodicLocalProxyHealthMonitor() {
        viewModelScope.launch {
            val wakeSignals = merge(
                GatewayTelemetryStore.telemetry.map { it.status }.distinctUntilChanged().drop(1).map { Unit },
                repo.configFlow.map { it.localProxyHealthMonitorEnabled }.distinctUntilChanged().drop(1).map { Unit },
                healthCheckWakeup
            )

            while (isActive) {
                val cfg = repo.configFlow.first()
                val gatewayStatus = GatewayTelemetryStore.telemetry.value.status
                val isGatewayProxyRunning = gatewayStatus == GatewayStatus.RUNNING && cfg.httpEnabled
                val isMonitorEnabled = cfg.localProxyHealthMonitorEnabled

                val bind = cfg.bindAddress.trim()
                val targetHost = if (bind.isEmpty() || bind == "0.0.0.0") {
                    LocalProxyHealthMonitor.DEFAULT_LOOPBACK_HOST
                } else {
                    bind
                }
                val targetPort = cfg.httpPort
                val detectedIface = ZeroConfigAutoDetectEngine.state.value.hotspotInterfaceName

                if (!isMonitorEnabled || !isGatewayProxyRunning) {
                    _proxyHealthState.value = LocalProxyHealthState(
                        status = if (isMonitorEnabled && gatewayStatus == GatewayStatus.STARTING) {
                            ProxyHealthStatus.CHECKING
                        } else {
                            ProxyHealthStatus.STANDBY
                        },
                        targetHost = targetHost,
                        targetPort = targetPort,
                        latencyMs = null,
                        samples = emptyList(),
                        consecutiveSuccesses = 0,
                        consecutiveFailures = 0,
                        lastCheckedMillis = null,
                        autoCheckIntervalSec = LocalProxyHealthMonitor.DEFAULT_PING_INTERVAL_SEC,
                        isAutoCheckActive = false,
                        statusMessage = when {
                            !isMonitorEnabled ->
                                "Manual mode (OFF) — enable Local Proxy Health Monitor in Config to run periodic checks."
                            gatewayStatus == GatewayStatus.STARTING ->
                                "Starting local proxy listener on $targetHost:$targetPort…"
                            gatewayStatus == GatewayStatus.RUNNING && !cfg.httpEnabled ->
                                "HTTP/HTTPS proxy is disabled in Gateway bridges."
                            else ->
                                "Standby — start Gateway to begin periodic local proxy health checks."
                        },
                        detectedInterface = detectedIface
                    )
                    // Suspend without timer polling until Config toggle or Gateway state changes
                    wakeSignals.first()
                    continue
                }

                val currentState = _proxyHealthState.value
                if (currentState.samples.isEmpty() || currentState.status == ProxyHealthStatus.STANDBY) {
                    _proxyHealthState.value = currentState.copy(
                        status = ProxyHealthStatus.CHECKING,
                        targetHost = targetHost,
                        targetPort = targetPort,
                        isAutoCheckActive = true,
                        statusMessage = "Pinging local proxy $targetHost:$targetPort…"
                    )
                }

                val ping = LocalProxyHealthMonitor.pingLocalProxyPort(
                    host = targetHost,
                    port = targetPort
                )

                val prev = _proxyHealthState.value
                val nextSamples = (prev.samples + ProxyPingSample(
                    timestampMillis = ping.timestampMillis,
                    latencyMs = ping.latencyMs,
                    status = ping.status
                )).takeLast(LocalProxyHealthMonitor.MAX_HISTORY_SAMPLES)

                val isSuccess = ping.status == ProxyHealthStatus.HEALTHY
                val nextSuccesses = if (isSuccess) prev.consecutiveSuccesses + 1 else 0
                val nextFailures = if (ping.status == ProxyHealthStatus.UNREACHABLE) {
                    prev.consecutiveFailures + 1
                } else {
                    0
                }

                _proxyHealthState.value = LocalProxyHealthState(
                    status = ping.status,
                    targetHost = ping.host,
                    targetPort = ping.port,
                    latencyMs = if (ping.status == ProxyHealthStatus.UNREACHABLE) null else ping.latencyMs,
                    samples = nextSamples,
                    consecutiveSuccesses = nextSuccesses,
                    consecutiveFailures = nextFailures,
                    lastCheckedMillis = ping.timestampMillis,
                    autoCheckIntervalSec = LocalProxyHealthMonitor.DEFAULT_PING_INTERVAL_SEC,
                    isAutoCheckActive = true,
                    statusMessage = ping.detail,
                    detectedInterface = ZeroConfigAutoDetectEngine.state.value.hotspotInterfaceName
                )

                val waitMs = LocalProxyHealthMonitor.DEFAULT_PING_INTERVAL_SEC * 1_000L
                withTimeoutOrNull(waitMs) {
                    wakeSignals.first()
                }
            }
        }
    }

    fun triggerImmediateHealthCheck() {
        healthCheckWakeup.tryEmit(Unit)
    }

    /**
     * Keeps Client Mode discovered Host list updated in the background when disconnected and
     * automatically connects when a compatible Host Gateway appears (unless manually paused).
     */
    private fun startClientBackgroundHostDiscoveryLoop() {
        val ctx = getApplication<Application>().applicationContext
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        viewModelScope.launch {
            val wakeSignals = merge(
                repo.configFlow
                    .map { Triple(it.appRole, it.clientAutoReconnect, it.clientPortSelection) }
                    .distinctUntilChanged()
                    .drop(1)
                    .map { Unit },
                GatewayTelemetryStore.telemetry
                    .map { it.status == GatewayStatus.RUNNING || it.status == GatewayStatus.STARTING }
                    .distinctUntilChanged()
                    .drop(1)
                    .map { Unit },
                networkMonitor.interfaces.drop(1).map { Unit },
                ClientProxyVpnService.state
                    .map { it.status to it.autoConnectWatchActive }
                    .distinctUntilChanged()
                    .drop(1)
                    .map { Unit },
                PowerModeCoordinator.wakeEvents.map { Unit },
                clientDiscoveryWakeup
            )

            while (isActive) {
                val cfg = repo.configFlow.first()
                val gwStatus = GatewayTelemetryStore.telemetry.value.status
                val tunnel = ClientProxyVpnService.state.value
                val tunnelBusyOrWatching = tunnel.isConnected ||
                    tunnel.status == ClientTunnelStatus.CONNECTING ||
                    tunnel.isReconnecting ||
                    tunnel.isWaitingForHost ||
                    tunnel.autoConnectWatchActive

                if (cfg.appRole != AppRole.CLIENT ||
                    gwStatus == GatewayStatus.RUNNING ||
                    gwStatus == GatewayStatus.STARTING ||
                    tunnelBusyOrWatching
                ) {
                    wakeSignals.first()
                    continue
                }

                val hasLan = networkMonitor.interfaces.value.isNotEmpty() ||
                    WifiDirectHotspotManager.state.value.isActive
                val isInteractive = PowerModeCoordinator.state.value.screenInteractive &&
                    (pm?.isInteractive ?: true)

                if (hasLan) {
                    if (hostScanJob?.isActive != true) {
                        val found = runCatching {
                            RelayHostDiscovery.discoverHosts(
                                context = ctx,
                                lastSavedHostIp = cfg.lastClientHostIp,
                                defaultHttpPort = cfg.lastClientHttpPort,
                                defaultSocksPort = cfg.lastClientSocksPort,
                                defaultDnsPort = cfg.lastClientDnsPort,
                                protectSocket = ClientProxyVpnService::protectControlSocket,
                                protectDatagram = ClientProxyVpnService::protectControlDatagram
                            )
                        }.getOrNull()

                        if (found != null) {
                            val latestTunnel = ClientProxyVpnService.state.value
                            val stillIdle = !latestTunnel.isConnected &&
                                latestTunnel.status != ClientTunnelStatus.CONNECTING &&
                                !latestTunnel.isReconnecting &&
                                !latestTunnel.isWaitingForHost &&
                                !latestTunnel.autoConnectWatchActive
                            if (stillIdle && hostScanJob?.isActive != true) {
                                ClientProxyVpnService.updateDiscoveredHosts(
                                    hosts = found,
                                    isScanning = false
                                )
                            }

                            val latestCfg = repo.configFlow.first()
                            val gwStillOff = GatewayTelemetryStore.telemetry.value.status.let {
                                it != GatewayStatus.RUNNING && it != GatewayStatus.STARTING
                            }
                            if (stillIdle &&
                                latestCfg.appRole == AppRole.CLIENT &&
                                gwStillOff &&
                                latestCfg.clientAutoReconnect &&
                                !ClientProxyVpnService.wasDisconnectedManually()
                            ) {
                                val candidate = found.firstOrNull { !it.hasBlockingIssueFor(latestCfg.clientPortSelection) }
                                if (candidate != null) {
                                    val nowMs = System.currentTimeMillis()
                                    val cooldownOk = candidate.key != lastAutoConnectCandidateKey ||
                                        (nowMs - lastAutoConnectAttemptMs) >= 4_000L
                                    val hasVpnPermission = runCatching { VpnService.prepare(ctx) == null }.getOrDefault(false)
                                    if (cooldownOk && hasVpnPermission) {
                                        lastAutoConnectCandidateKey = candidate.key
                                        lastAutoConnectAttemptMs = nowMs
                                        connectClientTunnel(candidate)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    val curHosts = ClientProxyVpnService.state.value.discoveredHosts
                    if (curHosts.isNotEmpty()) {
                        ClientProxyVpnService.updateDiscoveredHosts(hosts = emptyList(), isScanning = false)
                    }
                }

                if (!hasLan && !isInteractive) {
                    // Event-driven deep wait when screen is off and offline: wake on Wi-Fi or SCREEN_ON
                    wakeSignals.first()
                } else {
                    val waitMs = when {
                        !hasLan -> 30_000L
                        !isInteractive -> 25_000L
                        else -> 6_000L
                    }
                    withTimeoutOrNull(waitMs) { wakeSignals.first() }
                }
            }
        }
    }

    val auditUiState: StateFlow<AuditUiState> by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        combine(
            _auditRange,
            auditRepo.vaultSummary,
            auditRepo.recentEvents,
            _auditRange.flatMapLatest { range -> auditRepo.observeVolumeTrends(range) },
            combine(_auditIntegrity, _auditVerifying) { res, loading -> res to loading }
        ) { range, summary, events, trends, integrityPair ->
            AuditUiState(
                selectedRange = range,
                summary = summary,
                events = events,
                volumeTrends = trends,
                integrityResult = integrityPair.first,
                isVerifying = integrityPair.second
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = AuditUiState()
        )
    }

    private data class ExtraState(
        val lookupLoading: Boolean,
        val lastLookupResult: DohLookupResult?,
        val benchmarkLoading: Boolean,
        val benchmarkResults: Map<DohProvider, DohBenchmarkItem>,
        val customBenchmarkResults: Map<String, CustomDohBenchmarkItem>,
        val fastestProvider: DohProvider?,
        val endpointTesting: Boolean,
        val endpointTestResult: DohLookupResult?
    )

    private data class BenchmarkBundle(
        val loading: Boolean,
        val builtIn: Map<DohProvider, DohBenchmarkItem>,
        val custom: Map<String, CustomDohBenchmarkItem>,
        val fastest: DohProvider?
    )

    private val benchmarkFlow = combine(
        _benchmarkLoading,
        _benchmarkResults,
        _customBenchmarkResults,
        _fastestProvider
    ) { loading, results, customResults, fastest ->
        BenchmarkBundle(loading, results, customResults, fastest)
    }

    private val endpointTestFlow = combine(
        _endpointTesting,
        _endpointTestResult
    ) { testing, res -> testing to res }

    private val extraFlow = combine(
        _lookupLoading,
        _lastLookupResult,
        benchmarkFlow,
        endpointTestFlow
    ) { loading, lookup, bench, probe ->
        ExtraState(
            lookupLoading = loading,
            lastLookupResult = lookup,
            benchmarkLoading = bench.loading,
            benchmarkResults = bench.builtIn,
            customBenchmarkResults = bench.custom,
            fastestProvider = bench.fastest,
            endpointTesting = probe.first,
            endpointTestResult = probe.second
        )
    }

    val configState: StateFlow<GatewayConfig> = repo.configFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = GatewayConfig()
        )

    val interfacesState: StateFlow<List<NetworkInterfaceInfo>> = networkMonitor.interfaces

    val vpnStatusState: StateFlow<VpnStatusInfo> = networkMonitor.vpnStatus

    val displayLanIpState: StateFlow<String> = combine(
        repo.configFlow.map { it.bindAddress }.distinctUntilChanged(),
        networkMonitor.interfaces,
        WifiDirectHotspotManager.state
    ) { bindAddress, _, wdState ->
        if (bindAddress == "0.0.0.0" && wdState.isActive) {
            wdState.groupOwnerIp
        } else {
            networkMonitor.resolvePreferredLanIp(bindAddress)
        }
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = "192.168.43.1"
        )

    val isGatewayRunningState: StateFlow<Boolean> = GatewayTelemetryStore.telemetry
        .map { it.status == GatewayStatus.RUNNING }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = false
        )

    val isGatewayProxyActiveForSpeedTest: StateFlow<Boolean> = GatewayTelemetryStore.telemetry
        .map { it.status == GatewayStatus.RUNNING && (it.httpRunning || it.socksRunning) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = false
        )

    val liveGatewaySpeedBpsState: StateFlow<Long> = GatewayTelemetryStore.telemetry
        .map { it.currentDownBps + it.currentUpBps }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0L
        )

    val activeConnectionsCountState: StateFlow<Int> = GatewayTelemetryStore.telemetry
        .map { it.activeConnections }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0
        )

    val dnsStatsSummaryState: StateFlow<DnsStatsSummary> = GatewayTelemetryStore.telemetry
        .map { DnsStatsSummary(dnsCacheEntries = it.dnsCacheEntries, avgDnsLatencyMs = it.avgDnsLatencyMs) }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DnsStatsSummary()
        )

    val dohDiagnosticState: StateFlow<DohDiagnosticState> = extraFlow
        .map { extra ->
            DohDiagnosticState(
                lookupLoading = extra.lookupLoading,
                lastLookupResult = extra.lastLookupResult,
                benchmarkLoading = extra.benchmarkLoading,
                benchmarkResults = extra.benchmarkResults,
                customBenchmarkResults = extra.customBenchmarkResults,
                fastestProvider = extra.fastestProvider,
                endpointTesting = extra.endpointTesting,
                endpointTestResult = extra.endpointTestResult
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DohDiagnosticState()
        )

    private val networkSnapshotFlow = combine(
        networkMonitor.vpnStatus,
        networkMonitor.interfaces,
        WifiDirectHotspotManager.state
    ) { vpn, ifaces, wd -> Triple(vpn, ifaces, wd) }

    private data class ClientEnrichmentKey(
        val rawClients: List<com.example.model.ConnectedClient>,
        val accessControlMode: com.example.model.AccessControlMode,
        val accessRules: List<com.example.model.AccessControlRule>,
        val clientPriorities: Map<String, ClientPriority>
    )

    private data class LanIpCacheKey(
        val bindAddress: String,
        val interfaces: List<NetworkInterfaceInfo>,
        val wifiDirectActive: Boolean,
        val groupOwnerIp: String
    )

    @Immutable
    data class GatewayLiveMetrics(
        val status: GatewayStatus = GatewayStatus.STOPPED,
        val uptimeSeconds: Long = 0L,
        val activeConnections: Int = 0,
        val clientCount: Int = 0,
        val currentDownBps: Long = 0L,
        val currentUpBps: Long = 0L,
        val totalBytesDown: Long = 0L,
        val totalBytesUp: Long = 0L,
        val avgTunnelLatencyMs: Long = 0L,
        val avgDnsLatencyMs: Long = 0L,
        val throughputHistory: List<com.example.model.ThroughputSample> = emptyList(),
        val dnsQueriesTotal: Long = 0L,
        val dnsCacheHits: Long = 0L,
        val dnsCacheEntries: Int = 0,
        val blockedCount: Long = 0L,
        val qosSnapshot: com.example.model.QosTelemetrySnapshot = com.example.model.QosTelemetrySnapshot()
    )

    private data class GatewayStaticBridgeFlags(
        val status: GatewayStatus,
        val errorMessage: String?,
        val httpRunning: Boolean,
        val socksRunning: Boolean,
        val dnsRunning: Boolean
    )

    val powerPostureState: StateFlow<PowerPostureState> = PowerModeCoordinator.state

    val dataPlaneEfficiencyState: StateFlow<DataPlaneEfficiencyState> = combine(
        GatewayTelemetryStore.telemetry.map { Triple(it.httpPoolActiveCount, it.httpPoolHitRatePercent, it.activeConnections) }.distinctUntilChanged(),
        ClientProxyVpnService.state.map { it.activeTcpSessions }.distinctUntilChanged()
    ) { (httpPoolActive, httpPoolHitPct, _), _ ->
        val poolStats = DirectBufferPool.stats()
        DataPlaneEfficiencyState(
            nioActiveSessions = NioSocketReactor.shared.activeSessionCount(),
            nioTotalSessions = NioSocketReactor.shared.totalSessionsStarted(),
            directPoolAvailable = poolStats.totalAvailable,
            directPoolInUse = poolStats.totalInUse,
            directPoolHitRatePercent = poolStats.hitRatePercent,
            httpPoolActive = httpPoolActive,
            httpPoolHitRatePercent = httpPoolHitPct
        )
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DataPlaneEfficiencyState()
        )

    val gatewayLiveMetricsState: StateFlow<GatewayLiveMetrics> = GatewayTelemetryStore.telemetry
        .map { t ->
            GatewayLiveMetrics(
                status = t.status,
                uptimeSeconds = t.uptimeSeconds,
                activeConnections = t.activeConnections,
                clientCount = t.clients.size,
                currentDownBps = t.currentDownBps,
                currentUpBps = t.currentUpBps,
                totalBytesDown = t.totalBytesDown,
                totalBytesUp = t.totalBytesUp,
                avgTunnelLatencyMs = t.avgTunnelLatencyMs,
                avgDnsLatencyMs = t.avgDnsLatencyMs,
                throughputHistory = t.throughputHistory,
                dnsQueriesTotal = t.dnsQueriesTotal,
                dnsCacheHits = t.dnsCacheHits,
                dnsCacheEntries = t.dnsCacheEntries,
                blockedCount = t.blockedCount,
                qosSnapshot = t.qosSnapshot
            )
        }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = GatewayLiveMetrics()
        )

    private var staticLanIpKey: LanIpCacheKey? = null
    private var staticResolvedLanIp: String = "192.168.43.1"

    /**
     * Config + network + bridge status slice isolated from 1 Hz throughput/uptime ticks so
     * [GatewayScreen] static bridge cards never recompose every second during active transfers.
     */
    val gatewayStaticUiState: StateFlow<GatewayUiState> = combine(
        repo.configFlow,
        GatewayTelemetryStore.telemetry
            .map { GatewayStaticBridgeFlags(it.status, it.errorMessage, it.httpRunning, it.socksRunning, it.dnsRunning) }
            .distinctUntilChanged(),
        networkSnapshotFlow
    ) { config, bridgeFlags, netSnap ->
        val (vpn, ifaces, wdState) = netSnap
        val lanIpKey = LanIpCacheKey(
            bindAddress = config.bindAddress,
            interfaces = ifaces,
            wifiDirectActive = wdState.isActive,
            groupOwnerIp = wdState.groupOwnerIp
        )
        val lanIp = if (lanIpKey == staticLanIpKey) {
            staticResolvedLanIp
        } else {
            val computed = if (config.bindAddress == "0.0.0.0" && wdState.isActive) {
                wdState.groupOwnerIp
            } else {
                networkMonitor.resolvePreferredLanIp(config.bindAddress)
            }
            staticLanIpKey = lanIpKey
            staticResolvedLanIp = computed
            computed
        }
        GatewayUiState(
            config = config,
            telemetry = GatewayTelemetry(
                status = bridgeFlags.status,
                errorMessage = bridgeFlags.errorMessage,
                httpRunning = bridgeFlags.httpRunning,
                socksRunning = bridgeFlags.socksRunning,
                dnsRunning = bridgeFlags.dnsRunning
            ),
            vpnStatus = vpn,
            interfaces = ifaces,
            displayLanIp = lanIp
        )
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = GatewayUiState()
        )

    private var lastLanIpKey: LanIpCacheKey? = null
    private var lastResolvedLanIp: String = "192.168.43.1"

    private var lastEnrichmentKey: ClientEnrichmentKey? = null
    private var lastEnrichedClients: List<com.example.model.ConnectedClient> = emptyList()

    val uiState: StateFlow<GatewayUiState> = combine(
        repo.configFlow,
        GatewayTelemetryStore.telemetry,
        networkSnapshotFlow,
        extraFlow
    ) { config, telemetry, netSnap, extra ->
        val (vpn, ifaces, wdState) = netSnap
        val lanIpKey = LanIpCacheKey(
            bindAddress = config.bindAddress,
            interfaces = ifaces,
            wifiDirectActive = wdState.isActive,
            groupOwnerIp = wdState.groupOwnerIp
        )
        val lanIp = if (lanIpKey == lastLanIpKey) {
            lastResolvedLanIp
        } else {
            val computed = if (config.bindAddress == "0.0.0.0" && wdState.isActive) {
                wdState.groupOwnerIp
            } else {
                networkMonitor.resolvePreferredLanIp(config.bindAddress)
            }
            lastLanIpKey = lanIpKey
            lastResolvedLanIp = computed
            computed
        }
        // Memoize access-control & priority enrichment so unchanged client/rule snapshots skip re-evaluation
        val enrichedClients = if (telemetry.clients.isEmpty()) {
            lastEnrichmentKey = null
            lastEnrichedClients = emptyList()
            emptyList()
        } else {
            val key = ClientEnrichmentKey(
                rawClients = telemetry.clients,
                accessControlMode = config.accessControlMode,
                accessRules = config.accessRules,
                clientPriorities = config.clientPriorities
            )
            if (key == lastEnrichmentKey) {
                lastEnrichedClients
            } else {
                telemetry.clients.map { client ->
                    val decision = com.example.network.AccessControlEngine.evaluate(
                        clientIp = client.ipAddress,
                        resolvedMac = client.macAddress,
                        config = config
                    )
                    val whitelisted = com.example.network.AccessControlEngine.isExplicitlyListed(
                        clientIp = client.ipAddress,
                        resolvedMac = client.macAddress,
                        rules = config.accessRules,
                        listType = com.example.model.AccessListType.WHITELIST
                    )
                    client.copy(
                        isBlocked = !decision.allowed,
                        isWhitelisted = whitelisted,
                        priority = config.priorityFor(client.ipAddress)
                    )
                }.also {
                    lastEnrichmentKey = key
                    lastEnrichedClients = it
                }
            }
        }
        GatewayUiState(
            config = config,
            telemetry = telemetry.copy(clients = enrichedClients),
            vpnStatus = vpn,
            interfaces = ifaces,
            displayLanIp = lanIp,
            lookupLoading = extra.lookupLoading,
            lastLookupResult = extra.lastLookupResult,
            benchmarkLoading = extra.benchmarkLoading,
            benchmarkResults = extra.benchmarkResults,
            customBenchmarkResults = extra.customBenchmarkResults,
            fastestProvider = extra.fastestProvider,
            endpointTesting = extra.endpointTesting,
            endpointTestResult = extra.endpointTestResult
        )
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = GatewayUiState()
        )

    fun toggleGateway() {
        val ctx = getApplication<Application>().applicationContext
        val currentStatus = GatewayTelemetryStore.telemetry.value.status
        if (currentStatus == GatewayStatus.RUNNING || currentStatus == GatewayStatus.STARTING) {
            ProxyGatewayService.stopService(ctx)
        } else {
            // Ensure Client Mode VPN is never active on the Host phone so external VPN apps remain untouched
            val clientState = ClientProxyVpnService.state.value
            if (clientState.isConnected || clientState.status == ClientTunnelStatus.CONNECTING) {
                ClientProxyVpnService.stopTunnel(ctx)
            }
            networkMonitor.refreshAsync()
            ProxyGatewayService.startService(ctx)
        }
        healthCheckWakeup.tryEmit(Unit)
    }

    fun setAppRole(role: AppRole) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val committed = repo.updateConfig { it.copy(appRole = role) }
            if (role == AppRole.CLIENT) {
                ClientProxyVpnService.clearManualDisconnectFlag()
                // Stop Host servers, background LAN scanner, & Wi-Fi Direct AP cleanly when switching into Client Mode
                val gwStatus = GatewayTelemetryStore.telemetry.value.status
                if (gwStatus == GatewayStatus.RUNNING || gwStatus == GatewayStatus.STARTING) {
                    ProxyGatewayService.stopService(ctx)
                }
                if (WifiDirectHotspotManager.state.value.isActive) {
                    WifiDirectHotspotManager.stopGroup(ctx)
                }
                NetworkDiscoveryService.stopScanning(ctx)
                AutoDetectEngineService.stopEngine(ctx)
                scanForRelayHosts()
                clientDiscoveryWakeup.tryEmit(Unit)
            } else {
                // Stop Client VPN tunnel & background host watch cleanly when switching back to Host Gateway mode
                val clientState = ClientProxyVpnService.state.value
                if (clientState.isConnected || clientState.status == ClientTunnelStatus.CONNECTING) {
                    ClientProxyVpnService.stopTunnel(ctx)
                } else if (clientState.autoConnectWatchActive) {
                    ClientProxyVpnService.stopBackgroundWatch(ctx)
                }
                if (committed.zeroConfigEnabled) {
                    AutoDetectEngineService.startEngine(ctx)
                } else {
                    AutoDetectEngineService.stopEngine(ctx)
                }
                if (committed.autoNetworkScanEnabled) {
                    NetworkDiscoveryService.startScanning(ctx)
                }
                withContext(Dispatchers.IO) { networkMonitor.refresh() }
            }
        }
    }

    fun startWifiDirectHotspot() {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val cfg = repo.configFlow.first()
            WifiDirectHotspotManager.startGroup(
                context = ctx,
                ssidSuffix = cfg.wifiDirectSsidSuffix,
                customPassphrase = cfg.wifiDirectPassphrase,
                onNetworkChanged = {
                    networkMonitor.refreshAsync()
                    if (uiState.value.config.zeroConfigEnabled) {
                        AutoDetectEngineService.triggerScanNow(ctx, "wifi_direct_changed")
                    }
                    if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                        ProxyGatewayService.syncZeroConfig(ctx)
                    }
                }
            )
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Wi-Fi Direct Hotspot",
                detail = "Started built-in non-root Wi-Fi Direct AP (${WifiDirectHotspotManager.buildSafeSsid(cfg.wifiDirectSsidSuffix)} • 192.168.49.1)"
            )
        }
    }

    fun setWifiDirectCredentials(
        ssidSuffix: String,
        customPassphrase: String,
        restartIfActive: Boolean = true,
        onResult: (String) -> Unit = {}
    ) {
        val passError = WifiDirectHotspotManager.validatePassphrase(customPassphrase)
        if (passError != null) {
            onResult(passError)
            return
        }
        val cleanSuffix = WifiDirectHotspotManager.sanitizeSsidSuffix(ssidSuffix)
        val cleanPass = customPassphrase.trim()
        val fullSsid = WifiDirectHotspotManager.buildSafeSsid(cleanSuffix)
        val ctx = getApplication<Application>().applicationContext

        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    wifiDirectSsidSuffix = cleanSuffix,
                    wifiDirectPassphrase = cleanPass
                )
            }
            val passSummary = if (cleanPass.isEmpty()) "auto-generated WPA2 password" else "custom WPA2 password"
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Wi-Fi Direct Credentials",
                detail = "Updated AP identity to $fullSsid ($passSummary)"
            )
            val apActive = WifiDirectHotspotManager.state.value.isActive
            if (apActive && restartIfActive) {
                WifiDirectHotspotManager.restartGroup(
                    context = ctx,
                    ssidSuffix = cleanSuffix,
                    customPassphrase = cleanPass,
                    onNetworkChanged = {
                        networkMonitor.refreshAsync()
                        if (uiState.value.config.zeroConfigEnabled) {
                            AutoDetectEngineService.triggerScanNow(ctx, "wifi_direct_restarted")
                        }
                        if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                            ProxyGatewayService.syncZeroConfig(ctx)
                        }
                    }
                )
                onResult("Restarting Wi-Fi Direct AP as $fullSsid…")
            } else {
                onResult("Saved Wi-Fi Direct AP: $fullSsid ($passSummary)")
            }
        }
    }

    fun resetWifiDirectCredentialsToDefaults(
        restartIfActive: Boolean = true,
        onResult: (String) -> Unit = {}
    ) {
        setWifiDirectCredentials(
            ssidSuffix = GatewayConfig.DEFAULT_WIFI_DIRECT_SSID_SUFFIX,
            customPassphrase = "",
            restartIfActive = restartIfActive,
            onResult = {
                val apActive = WifiDirectHotspotManager.state.value.isActive
                onResult(
                    if (apActive && restartIfActive) {
                        "Reset Wi-Fi Direct to default (DIRECT-RG-RelayGate) & restarting AP…"
                    } else {
                        "Wi-Fi Direct name & password reset to defaults."
                    }
                )
            }
        )
    }

    fun stopWifiDirectHotspot() {
        val ctx = getApplication<Application>().applicationContext
        WifiDirectHotspotManager.stopGroup(ctx)
        networkMonitor.refreshAsync()
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Wi-Fi Direct Hotspot",
            detail = "Stopped built-in Wi-Fi Direct AP"
        )
    }

    fun setBindOutboundToVpn(enabled: Boolean) {
        latestConfigSnapshot = latestConfigSnapshot.copy(bindOutboundToVpn = enabled)
        updateConfig { it.copy(bindOutboundToVpn = enabled) }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "VPN Outbound Binding",
            detail = if (enabled) "Pinned proxy/DoH outbound sockets to active VPN network" else "Using OS default outbound routing"
        )
    }

    fun scanForRelayHosts() {
        if (hostScanJob?.isActive == true) return
        val ctx = getApplication<Application>().applicationContext
        hostScanJob = viewModelScope.launch {
            val prevHosts = ClientProxyVpnService.state.value.discoveredHosts
            ClientProxyVpnService.updateDiscoveredHosts(
                hosts = prevHosts,
                isScanning = true,
                statusDetail = "Scanning Wi-Fi Direct & hotspot gateway for RelayGate Host…"
            )
            var found: List<DiscoveredRelayHost> = prevHosts
            try {
                val cfg = repo.configFlow.first()
                found = RelayHostDiscovery.discoverHosts(
                    context = ctx,
                    lastSavedHostIp = cfg.lastClientHostIp,
                    defaultHttpPort = cfg.lastClientHttpPort,
                    defaultSocksPort = cfg.lastClientSocksPort,
                    defaultDnsPort = cfg.lastClientDnsPort,
                    protectSocket = ClientProxyVpnService::protectControlSocket,
                    protectDatagram = ClientProxyVpnService::protectControlDatagram
                )
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) {
                    ClientProxyVpnService.updateDiscoveredHosts(
                        hosts = found,
                        isScanning = false
                    )
                    ClientProxyVpnService.notifyHostsRefreshed(found)
                }
            }
        }
    }

    fun selectDiscoveredHost(host: DiscoveredRelayHost) {
        ClientProxyVpnService.selectHost(host)
    }

    fun setClientPortSelection(
        useHttp: Boolean,
        useSocks: Boolean,
        useDns: Boolean,
        onResult: (String) -> Unit = {}
    ) {
        val nextPorts = ClientPortSelection(
            useHttp = useHttp,
            useSocks = useSocks,
            useDns = useDns
        )
        if (!nextPorts.isValid) {
            onResult("Keep at least 1 port enabled in Client Mode.")
            return
        }
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val updatedCfg = repo.updateConfig {
                it.copy(
                    clientUseHttpPort = nextPorts.useHttp,
                    clientUseSocksPort = nextPorts.useSocks,
                    clientUseDnsPort = nextPorts.useDns
                )
            }
            val currentTunnel = ClientProxyVpnService.state.value
            val activeHost = currentTunnel.activeHost
            if ((currentTunnel.isConnected || currentTunnel.status == ClientTunnelStatus.RECONNECTING) && activeHost != null) {
                if (activeHost.hasBlockingIssueFor(nextPorts)) {
                    onResult(
                        "Saved ${nextPorts.shortLabel} — Host doesn't support this port selection yet."
                    )
                } else {
                    ClientProxyVpnService.hotReloadTunnel(ctx, activeHost, nextPorts, updatedCfg.clientDataSettings)
                    onResult("Hot-reloaded Client tunnel with ${nextPorts.shortLabel}")
                }
            } else {
                onResult("Client Mode set to ${nextPorts.shortLabel}")
            }
        }
    }

    fun loadInstalledLaunchableApps() = loadInstalledLaunchableApps(forceRefresh = false)

    fun loadInstalledLaunchableApps(forceRefresh: Boolean) {
        val now = System.currentTimeMillis()
        if (!forceRefresh &&
            _installedApps.value.isNotEmpty() &&
            (now - installedAppsLastLoadedMs) < 60_000L
        ) {
            return
        }
        if (!forceRefresh && installedAppsJob?.isActive == true) {
            return
        }
        if (forceRefresh) {
            installedAppsJob?.cancel()
        }
        val ctx = getApplication<Application>().applicationContext
        val selfPkg = ctx.packageName
        installedAppsJob = viewModelScope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
            val pm = ctx.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolved = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(
                        launcherIntent,
                        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
                }
            }.getOrDefault(emptyList())

            val entries = resolved
                .mapNotNull { info ->
                    val appInfo = info.activityInfo?.applicationInfo ?: return@mapNotNull null
                    val pkg = appInfo.packageName ?: return@mapNotNull null
                    if (pkg == selfPkg) return@mapNotNull null
                    val label = runCatching { info.loadLabel(pm).toString().trim() }
                        .getOrNull()
                        .orEmpty()
                        .ifEmpty { pkg }
                    val isSys = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                    InstalledAppEntry(
                        packageName = pkg,
                        appName = label,
                        isSystemApp = isSys
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.appName.lowercase() }

            _installedApps.value = entries
            installedAppsLastLoadedMs = System.currentTimeMillis()
        }
    }

    fun updateClientDataSettings(
        onResult: (String) -> Unit = {},
        feedbackMessage: String? = null,
        transform: (GatewayConfig) -> GatewayConfig
    ) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            var prevCfg: GatewayConfig? = null
            val updated = repo.updateConfig { cfg ->
                prevCfg = cfg
                transform(cfg)
            }
            val tunnel = ClientProxyVpnService.state.value
            val activeHost = tunnel.activeHost
            if ((tunnel.isConnected || tunnel.status == ClientTunnelStatus.RECONNECTING) && activeHost != null) {
                val reloadMode = ClientVpnDataSettings.classifyReload(
                    prevHost = activeHost,
                    newHost = activeHost,
                    prevPorts = prevCfg?.clientPortSelection ?: updated.clientPortSelection,
                    newPorts = updated.clientPortSelection,
                    prevSettings = prevCfg?.clientDataSettings ?: updated.clientDataSettings,
                    newSettings = updated.clientDataSettings
                )
                ClientProxyVpnService.hotReloadTunnel(
                    context = ctx,
                    host = activeHost,
                    ports = updated.clientPortSelection,
                    settings = updated.clientDataSettings
                )
                val suffix = if (reloadMode == com.example.model.ClientTunnelReloadMode.IN_PLACE) {
                    "applied in-place"
                } else {
                    "applied live"
                }
                feedbackMessage?.let { onResult("$it ($suffix)") }
            } else {
                feedbackMessage?.let(onResult)
            }
        }
    }

    fun setClientMtu(mtu: Int, onResult: (String) -> Unit = {}) {
        val clamped = mtu.coerceIn(ClientVpnDataSettings.MIN_MTU, ClientVpnDataSettings.MAX_MTU)
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = "Tunnel MTU set to $clamped B (MSS ${clamped - 40} B)"
        ) { it.copy(clientMtu = clamped) }
    }

    fun setClientSessionDataLimitMb(limitMb: Int, onResult: (String) -> Unit = {}) {
        val safeMb = limitMb.coerceAtLeast(0)
        val label = when {
            safeMb == 0 -> "Unlimited"
            safeMb >= 1024 && safeMb % 1024 == 0 -> "${safeMb / 1024} GB"
            else -> "$safeMb MB"
        }
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = "Session data cap set to $label"
        ) { it.copy(clientSessionDataLimitMb = safeMb) }
    }

    fun setClientBlockIpv6Leaks(enabled: Boolean, onResult: (String) -> Unit = {}) {
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = if (enabled) "Strict IPv6 leak protection enabled" else "IPv6 leak protection disabled"
        ) { it.copy(clientBlockIpv6Leaks = enabled) }
    }

    fun setClientBypassLan(enabled: Boolean, onResult: (String) -> Unit = {}) {
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = if (enabled) "Local LAN bypass enabled" else "All LAN (except Host IP) routed via tunnel"
        ) { it.copy(clientBypassLan = enabled) }
    }

    fun setClientAutoReconnect(enabled: Boolean, onResult: (String) -> Unit = {}) {
        val ctx = getApplication<Application>().applicationContext
        if (enabled) {
            ClientProxyVpnService.clearManualDisconnectFlag()
        } else {
            ClientProxyVpnService.stopBackgroundWatch(ctx)
        }
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = if (enabled) "Auto-Reconnect watchdog enabled" else "Auto-Reconnect paused"
        ) { it.copy(clientAutoReconnect = enabled) }
        if (enabled) {
            clientDiscoveryWakeup.tryEmit(Unit)
        }
    }

    fun setClientQuicFastFailover(enabled: Boolean, onResult: (String) -> Unit = {}) {
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = if (enabled) "Fast QUIC-to-TCP failover enabled" else "QUIC fast failover disabled"
        ) { it.copy(clientQuicFastFailover = enabled) }
    }

    fun setClientMeteredDataSaver(enabled: Boolean, onResult: (String) -> Unit = {}) {
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = if (enabled) "VPN marked metered (pauses background backups)" else "VPN marked unmetered (full speed)"
        ) { it.copy(clientMeteredDataSaver = enabled) }
    }

    fun setClientSplitTunnelMode(mode: ClientSplitTunnelMode, onResult: (String) -> Unit = {}) {
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = "Split tunneling: ${mode.label}"
        ) { it.copy(clientSplitTunnelMode = mode) }
    }

    fun toggleClientSplitTunnelPackage(packageName: String) {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return
        updateClientDataSettings { cfg ->
            val next = if (cleanPkg in cfg.clientSplitTunnelPackages) {
                cfg.clientSplitTunnelPackages - cleanPkg
            } else {
                cfg.clientSplitTunnelPackages + cleanPkg
            }
            cfg.copy(clientSplitTunnelPackages = next)
        }
    }

    fun clearClientSplitTunnelPackages(onResult: (String) -> Unit = {}) {
        updateClientDataSettings(
            onResult = onResult,
            feedbackMessage = "Cleared split tunneling app list"
        ) { it.copy(clientSplitTunnelPackages = emptySet()) }
    }

    fun flushClientDnsCache(onResult: (String) -> Unit = {}) {
        val ctx = getApplication<Application>().applicationContext
        ClientProxyVpnService.flushDnsCache(ctx)
        onResult("Client Mode DNS cache flushed")
    }

    fun resetClientSessionStats(onResult: (String) -> Unit = {}) {
        val ctx = getApplication<Application>().applicationContext
        ClientProxyVpnService.resetSessionStats(ctx)
        onResult("Client Mode session counters reset")
    }

    fun connectClientTunnel(host: DiscoveredRelayHost) {
        val ctx = getApplication<Application>().applicationContext
        ClientProxyVpnService.clearManualDisconnectFlag()
        viewModelScope.launch {
            val cfg = repo.configFlow.first()
            val ports = cfg.clientPortSelection
            if (host.hasBlockingIssueFor(ports)) {
                ClientProxyVpnService.setError(
                    host.compatibilityWarningFor(ports)
                        ?: "Selected Client ports (${ports.shortLabel}) are incompatible with this Host."
                )
                return@launch
            }
            val updated = repo.updateConfig {
                it.copy(
                    lastClientHostIp = host.hostIp,
                    lastClientHttpPort = host.httpPort,
                    lastClientSocksPort = host.socksPort,
                    lastClientDnsPort = host.dnsPort
                )
            }
            ClientProxyVpnService.startTunnel(ctx, host, ports, updated.clientDataSettings)
        }
    }

    fun disconnectClientTunnel() {
        val ctx = getApplication<Application>().applicationContext
        ClientProxyVpnService.stopTunnel(ctx)
    }

    fun stopClientBackgroundWatch(onResult: (String) -> Unit = {}) {
        val ctx = getApplication<Application>().applicationContext
        ClientProxyVpnService.stopBackgroundWatch(ctx, markManual = true)
        onResult("Stopped background host scan")
    }

    fun verifyManualRelayHost(
        rawIp: String,
        httpPort: Int,
        socksPort: Int,
        dnsPort: Int,
        onResult: (String) -> Unit
    ) {
        val cleanIp = rawIp.trim()
        if (!ProxySecurityGuard.isPrivateLanIpv4(cleanIp)) {
            onResult("Enter a valid private LAN IP (e.g. 192.168.49.1 or 192.168.x.1)")
            return
        }
        viewModelScope.launch {
            val ports = repo.configFlow.first().clientPortSelection
            val validSelectedPorts = (!ports.useHttp || ProxySecurityGuard.isValidUnprivilegedPort(httpPort)) &&
                (!ports.useSocks || ProxySecurityGuard.isValidUnprivilegedPort(socksPort)) &&
                (!ports.useDns || ProxySecurityGuard.isValidUnprivilegedPort(dnsPort))
            if (!validSelectedPorts) {
                onResult("Enabled ports must be between 1024 and 65535")
                return@launch
            }
            val safeHttp = if (ProxySecurityGuard.isValidUnprivilegedPort(httpPort)) httpPort else GatewayConfig.DEFAULT_HTTP_PORT
            val safeSocks = if (ProxySecurityGuard.isValidUnprivilegedPort(socksPort)) socksPort else GatewayConfig.DEFAULT_SOCKS_PORT
            val safeDns = if (ProxySecurityGuard.isValidUnprivilegedPort(dnsPort)) dnsPort else GatewayConfig.DEFAULT_DNS_PORT

            val verified = RelayHostDiscovery.verifyHostStatus(
                hostIp = cleanIp,
                httpPort = safeHttp,
                fallbackSocksPort = safeSocks,
                fallbackDnsPort = safeDns,
                source = HostDiscoverySource.MANUAL,
                allowLoopback = false,
                protectSocket = ClientProxyVpnService::protectControlSocket
            )
            if (verified != null) {
                ClientProxyVpnService.selectHost(verified)
                repo.updateConfig {
                    it.copy(
                        lastClientHostIp = verified.hostIp,
                        lastClientHttpPort = verified.httpPort,
                        lastClientSocksPort = verified.socksPort,
                        lastClientDnsPort = verified.dnsPort
                    )
                }
                ClientProxyVpnService.notifyHostsRefreshed(listOf(verified))
                onResult("Verified RelayGate Host ${ports.endpointSummary(verified)} (${verified.latencyMs}ms)")
            } else {
                // Allow selecting even if /status probe timed out (e.g. HTTP port disabled on Host or strict firewall)
                val manualHost = DiscoveredRelayHost(
                    hostIp = cleanIp,
                    httpPort = safeHttp,
                    socksPort = safeSocks,
                    dnsPort = safeDns,
                    source = HostDiscoverySource.MANUAL
                )
                ClientProxyVpnService.selectHost(manualHost)
                repo.updateConfig {
                    it.copy(
                        lastClientHostIp = manualHost.hostIp,
                        lastClientHttpPort = manualHost.httpPort,
                        lastClientSocksPort = manualHost.socksPort,
                        lastClientDnsPort = manualHost.dnsPort
                    )
                }
                ClientProxyVpnService.notifyHostsRefreshed(listOf(manualHost))
                if (ports.useHttp) {
                    onResult("Host $cleanIp:$safeHttp didn't reply to /status yet — verify Host Gateway is RUNNING.")
                } else {
                    onResult("Selected manual Host ${ports.endpointSummary(manualHost)}.")
                }
            }
        }
    }

    fun refreshNetworkState() {
        networkMonitor.refreshAsync()
        val ctx = getApplication<Application>().applicationContext
        WifiDirectHotspotManager.refreshGroupInfo(ctx)
        com.example.network.NeighborArpResolver.forceRefresh()
        _isIgnoringBatteryOptimizations.value = checkBatteryOptimizationExempt()
        if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
            ProxyGatewayService.syncZeroConfig(ctx)
        }
        viewModelScope.launch {
            val cfg = repo.configFlow.first()
            if (cfg.autoNetworkScanEnabled && cfg.appRole == AppRole.HOST && !LocalNetworkScanner.state.value.isRunning) {
                NetworkDiscoveryService.startScanning(ctx)
            }
        }
    }

    fun setZeroConfigEnabled(enabled: Boolean, onResult: (String) -> Unit = {}) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            var disabledAuth = false
            val committed = repo.updateConfig { cfg ->
                if (enabled && cfg.authEnabled) {
                    disabledAuth = true
                }
                // Zero-Config Assist requires HTTP/PAC active and Proxy Auth OFF for zero-typing access
                cfg.copy(
                    zeroConfigEnabled = enabled,
                    httpEnabled = if (enabled) true else cfg.httpEnabled,
                    authEnabled = if (enabled) false else cfg.authEnabled
                )
            }
            if (enabled && committed.appRole == AppRole.HOST) {
                AutoDetectEngineService.startEngine(ctx)
            } else {
                AutoDetectEngineService.stopEngine(ctx)
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Zero-Config Hotspot",
                detail = when {
                    enabled && disabledAuth ->
                        "Enabled Zero-Config Auto-Detect & disabled Proxy Auth for zero-typing guest access"
                    enabled ->
                        "Enabled non-root Zero-Config Auto-Detect & WPAD/Beacon Assist"
                    else ->
                        "Turned OFF Zero-Config Auto-Detect & stopped background discovery"
                }
            )
            onResult(
                when {
                    enabled && disabledAuth ->
                        "Zero-Config enabled — Proxy Auth turned OFF for zero-typing access"
                    enabled ->
                        "Zero-Config Auto-Detect enabled"
                    else ->
                        "Zero-Config Auto-Detect turned OFF"
                }
            )
        }
    }

    fun setLocalProxyHealthMonitorEnabled(enabled: Boolean, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(localProxyHealthMonitorEnabled = enabled) }
            healthCheckWakeup.tryEmit(Unit)
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Local Proxy Health Monitor",
                detail = if (enabled) {
                    "Enabled periodic local proxy loopback health monitor"
                } else {
                    "Paused periodic local proxy health monitor (manual mode)"
                }
            )
            onResult(
                if (enabled) "Local Proxy Health Monitor turned ON"
                else "Local Proxy Health Monitor turned OFF"
            )
        }
    }

    fun setLoopbackIsolationEnabled(enabled: Boolean, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(loopbackIsolationEnabled = enabled) }
            GatewayTelemetryStore.loopbackIsolationEnabled = enabled
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Loopback Isolation",
                detail = if (enabled) {
                    "Enabled strict loopback & self-proxy isolation"
                } else {
                    "Turned OFF loopback & self-proxy isolation"
                }
            )
            onResult(
                if (enabled) "Loopback & Self-Proxy Isolation turned ON"
                else "Loopback & Self-Proxy Isolation turned OFF"
            )
        }
    }

    fun runOneTapZeroConfigDiagnostics() {
        zeroConfigDiagJob?.cancel()
        zeroConfigDiagJob = viewModelScope.launch {
            withContext(Dispatchers.IO) { networkMonitor.refresh() }
            val ctx = getApplication<Application>().applicationContext
            WifiDirectHotspotManager.refreshGroupInfo(ctx)
            val cfg = repo.configFlow.first()
            if (cfg.zeroConfigEnabled) {
                AutoDetectEngineService.triggerScanNow(ctx, "one_tap_diagnostics")
            }
            val telemetry = GatewayTelemetryStore.telemetry.value
            val vpn = networkMonitor.vpnStatus.value
            val ifaces = networkMonitor.interfaces.value
            val wd = WifiDirectHotspotManager.state.value
            val lanIp = if (cfg.bindAddress == "0.0.0.0" && wd.isActive) {
                wd.groupOwnerIp
            } else {
                networkMonitor.resolvePreferredLanIp(cfg.bindAddress)
            }
            val snapshot = ZeroConfigAutoDetectEngine.updateSnapshot(
                gatewayRunning = telemetry.status == GatewayStatus.RUNNING,
                config = cfg,
                vpnStatus = vpn,
                interfaces = ifaces,
                wifiDirectState = wd,
                resolvedLanIp = lanIp,
                recordAuditTransitions = false
            )

            ZeroConfigDiagnosticsRunner.runFullSuite(
                config = cfg,
                telemetry = telemetry,
                vpnStatus = vpn,
                topology = snapshot,
                dohResolver = diagnosticDohResolver,
                onProgress = { state -> _zeroConfigDiagnostics.value = state }
            )
            healthCheckWakeup.tryEmit(Unit)
        }
    }

    fun recheckVpnNow(onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { networkMonitor.refresh() }
            val cfg = repo.configFlow.first()
            val vpn = networkMonitor.vpnStatus.value
            val ctx = getApplication<Application>().applicationContext
            if (cfg.zeroConfigEnabled) {
                AutoDetectEngineService.triggerScanNow(ctx, "manual_vpn_recheck")
            }
            if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                ProxyGatewayService.syncZeroConfig(ctx)
            }
            healthCheckWakeup.tryEmit(Unit)
            val msg = when {
                vpn.isVpnActive ->
                    "VPN active on ${vpn.vpnInterfaceName ?: "tun0"} — outbound sockets pinned."
                cfg.hasUpstreamVpnProxyConfigured ->
                    "Upstream VPN Proxy Chaining active (${cfg.upstreamVpnHost})."
                else ->
                    "No phone VPN detected yet — hotspot continues over normal ${vpn.upstreamTransport} uplink."
            }
            onResult(msg)
        }
    }

    fun applyDiagnosticFix(
        action: DiagnosticFixAction,
        onStartGateway: () -> Unit,
        onStartWifiDirect: () -> Unit,
        onOpenHotspotSettings: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        when (action) {
            DiagnosticFixAction.START_GATEWAY -> {
                onStartGateway()
                onMessage("Starting RelayGate Gateway…")
                schedulePostFixDiagnosticRerun(delayMs = 1_100L)
            }
            DiagnosticFixAction.START_WIFI_DIRECT -> {
                onStartWifiDirect()
                schedulePostFixDiagnosticRerun(delayMs = 1_600L)
            }
            DiagnosticFixAction.OPEN_HOTSPOT_SETTINGS -> {
                onOpenHotspotSettings()
            }
            DiagnosticFixAction.ENABLE_VPN_PINNING -> {
                setBindOutboundToVpn(true)
                onMessage("Pinned outbound proxy & DoH sockets to active VPN")
                schedulePostFixDiagnosticRerun(delayMs = 450L)
            }
            DiagnosticFixAction.ENABLE_WPAD_DISCOVERY -> {
                setWpadMdnsEnabled(true)
                onMessage("Enabled WPAD & mDNS LAN auto-discovery")
                schedulePostFixDiagnosticRerun(delayMs = 600L)
            }
            DiagnosticFixAction.DISABLE_KILL_SWITCH -> {
                setRequireVpnKillSwitch(false)
                onMessage("Switched to Warn-Only Fail-Open mode so hotspot keeps sharing")
                schedulePostFixDiagnosticRerun(delayMs = 450L)
            }
            DiagnosticFixAction.RECHECK_VPN -> {
                recheckVpnNow(onMessage)
                schedulePostFixDiagnosticRerun(delayMs = 400L)
            }
        }
    }

    private fun schedulePostFixDiagnosticRerun(delayMs: Long) {
        viewModelScope.launch {
            delay(delayMs)
            runOneTapZeroConfigDiagnostics()
        }
    }

    fun setWpadMdnsEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            repo.updateConfig { it.copy(wpadMdnsEnabled = enabled) }
            if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                ProxyGatewayService.syncZeroConfig(ctx)
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "WPAD & mDNS Discovery",
                detail = if (enabled) {
                    "Manually enabled WPAD & mDNS LAN auto-discovery"
                } else {
                    "Turned OFF WPAD & mDNS LAN auto-discovery"
                }
            )
        }
    }

    fun setAutoNetworkScanEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val committed = repo.updateConfig { it.copy(autoNetworkScanEnabled = enabled) }
            if (enabled && committed.appRole == AppRole.HOST) {
                NetworkDiscoveryService.startScanning(ctx)
            } else if (!enabled) {
                NetworkDiscoveryService.stopScanning(ctx)
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "LAN Auto-Discovery",
                detail = if (enabled) "Enabled periodic background LAN node scanning" else "Paused background LAN node scanning"
            )
        }
    }

    fun setAuditLoggingEnabled(enabled: Boolean, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            repo.updateConfig { it.copy(auditLoggingEnabled = enabled) }
            GatewayTelemetryStore.auditLoggingEnabled = enabled
            if (enabled) {
                GatewayTelemetryStore.recordPolicyAuditEvent(
                    target = "Audit Vault",
                    detail = "Manually enabled AES-256-GCM encrypted local audit logging"
                )
            }
            onResult(
                if (enabled) "Audit Vault logging turned ON"
                else "Audit Vault logging turned OFF (zero disk writes)"
            )
        }
    }

    fun disableAllOptionalModules(onResult: (String) -> Unit = {}) {
        val ctx = getApplication<Application>().applicationContext
        autoTuningJob?.cancel()
        autoTuningJob = null
        viewModelScope.launch {
            val committed = repo.updateConfig { cfg ->
                cfg.copy(
                    httpEnabled = true,
                    socksEnabled = true,
                    dnsEnabled = false,
                    proxyDnsViaDoh = false,
                    qosEnabled = false,
                    autoNetworkScanEnabled = false,
                    auditLoggingEnabled = false,
                    zeroConfigEnabled = false,
                    wpadMdnsEnabled = false,
                    localProxyHealthMonitorEnabled = false,
                    loopbackIsolationEnabled = false,
                    adTrackerShieldEnabled = false,
                    requireVpnKillSwitch = false,
                    authEnabled = false,
                    upstreamVpnProxyEnabled = false,
                    autoTuningEnabled = false,
                    autoTuningBaselineRaw = null,
                    dohBackupFailoverEnabled = false,
                    idleStandbyMinutes = 0,
                    trustedHotspotAutoHandshakeEnabled = false
                )
            }
            _autoTuningState.value = AutoTuningStatusState(
                enabled = false,
                goal = committed.autoTuningGoal,
                hasBaselineSnapshot = false,
                statusSummary = "Off (Manual settings active)"
            )
            GatewayTelemetryStore.loopbackIsolationEnabled = false
            GatewayTelemetryStore.auditLoggingEnabled = false
            FairQosScheduler.configure(
                enabled = false,
                profile = committed.throughputProfile,
                priorities = committed.clientPriorities
            )
            AutoDetectEngineService.stopEngine(ctx)
            NetworkDiscoveryService.stopScanning(ctx)
            TrustedHotspotHandshakeService.stopService(ctx)
            healthCheckWakeup.tryEmit(Unit)
            if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                ProxyGatewayService.syncZeroConfig(ctx)
            }
            onResult("Lean Proxy Mode active — all optional add-ons turned OFF (HTTP & SOCKS5 ready)")
        }
    }

    fun setDohBackupFailover(
        enabled: Boolean,
        backupProvider: DohProvider? = null,
        onResult: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val committed = repo.updateConfig { cfg ->
                val resolvedBackup = (backupProvider ?: cfg.dohBackupProvider)
                    .takeIf { it != DohProvider.CUSTOM }
                    ?: DohProvider.QUAD9
                cfg.copy(
                    dohBackupFailoverEnabled = enabled,
                    dohBackupProvider = resolvedBackup
                )
            }
            val msg = if (committed.dohBackupFailoverEnabled) {
                "Pinned backup DoH: ${committed.dohBackupProvider.displayName} (prioritized on primary failover)"
            } else {
                "Pinned backup DoH disabled (built-in auto-failover active)"
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "DoH Backup Failover",
                detail = msg
            )
            onResult(msg)
        }
    }

    fun setIdleStandbyMinutes(minutes: Int, onResult: (String) -> Unit = {}) {
        val safeMinutes = minutes.coerceAtLeast(0)
        viewModelScope.launch {
            val committed = repo.updateConfig { it.copy(idleStandbyMinutes = safeMinutes) }
            val msg = if (committed.idleStandbyMinutes > 0) {
                "Idle Gateway Auto-Standby set to ${committed.idleStandbyMinutes} min"
            } else {
                "Idle Gateway Auto-Standby turned OFF (stays active indefinitely)"
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Idle Gateway Auto-Standby",
                detail = msg
            )
            onResult(msg)
        }
    }

    fun setTrustedHotspotAutoHandshakeEnabled(
        enabled: Boolean,
        onResult: (String) -> Unit = {}
    ) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            repo.updateConfig { it.copy(trustedHotspotAutoHandshakeEnabled = enabled) }
            if (enabled) {
                TrustedHotspotHandshakeService.startService(ctx, "settings_toggle")
                GatewayTelemetryStore.recordPolicyAuditEvent(
                    target = "Trusted Hotspot Auto-Handshake",
                    detail = "Enabled continuous Wi-Fi scanning & automatic RelayGate proxy handshake"
                )
                onResult("Trusted Hotspot Auto-Handshake turned ON")
            } else {
                TrustedHotspotHandshakeService.stopService(ctx)
                GatewayTelemetryStore.recordPolicyAuditEvent(
                    target = "Trusted Hotspot Auto-Handshake",
                    detail = "Turned OFF background trusted hotspot scanning"
                )
                onResult("Trusted Hotspot Auto-Handshake turned OFF")
            }
        }
    }

    fun setTrustRelayGateDirectHotspots(
        enabled: Boolean,
        onResult: (String) -> Unit = {}
    ) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val committed = repo.updateConfig { it.copy(trustRelayGateDirectHotspots = enabled) }
            if (committed.trustedHotspotAutoHandshakeEnabled) {
                TrustedHotspotHandshakeService.triggerScanNow(ctx, "direct_prefix_rule_updated")
            }
            onResult(
                if (enabled) "Auto-trust enabled for RelayGate Wi-Fi Direct (DIRECT-RG-*)"
                else "Auto-trust disabled for DIRECT-RG-* hotspots"
            )
        }
    }

    fun addTrustedHotspot(
        rawSsid: String,
        rawBssid: String? = null,
        rawPreferredHostIp: String? = null,
        note: String = "",
        onResult: (String) -> Unit = {}
    ) {
        val (rule, error) = TrustedHotspotMatcher.validateAndBuildRule(
            rawSsid = rawSsid,
            rawBssid = rawBssid,
            rawPreferredHostIp = rawPreferredHostIp,
            note = note
        )
        if (rule == null) {
            onResult(error ?: "Invalid hotspot SSID")
            return
        }
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val committed = repo.updateConfig { cfg ->
                val withoutDup = cfg.trustedHotspots.filterNot { it.key == rule.key }
                cfg.copy(
                    trustedHotspots = (withoutDup + rule)
                        .sortedBy { it.normalizedSsid.lowercase() }
                )
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Trusted Hotspot Added",
                detail = "Added trusted hotspot ${rule.normalizedSsid}${rule.normalizedBssid?.let { " ($it)" }.orEmpty()}"
            )
            if (committed.trustedHotspotAutoHandshakeEnabled) {
                TrustedHotspotHandshakeService.triggerScanNow(ctx, "trusted_hotspot_added")
            }
            onResult("Trusted hotspot saved: ${rule.normalizedSsid}")
        }
    }

    fun removeTrustedHotspot(
        rule: TrustedHotspotRule,
        onResult: (String) -> Unit = {}
    ) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val committed = repo.updateConfig { cfg ->
                cfg.copy(trustedHotspots = cfg.trustedHotspots.filterNot { it.key == rule.key })
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Trusted Hotspot Removed",
                detail = "Removed trusted hotspot ${rule.normalizedSsid}"
            )
            if (committed.trustedHotspotAutoHandshakeEnabled) {
                TrustedHotspotHandshakeService.triggerScanNow(ctx, "trusted_hotspot_removed")
            }
            onResult("Removed trusted hotspot: ${rule.normalizedSsid}")
        }
    }

    fun triggerTrustedHotspotScanNow(onResult: (String) -> Unit = {}) {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val cfg = repo.configFlow.first()
            if (!cfg.trustedHotspotAutoHandshakeEnabled) {
                onResult("Turn ON Trusted Hotspot Auto-Handshake first to scan Wi-Fi networks.")
                return@launch
            }
            TrustedHotspotHandshakeService.triggerScanNow(ctx, "manual_scan")
            onResult("Scanning nearby Wi-Fi networks for trusted hotspots…")
        }
    }

    fun setAutoTuningEnabled(enabled: Boolean, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            if (enabled) {
                autoTuningMutex.withLock {
                    val current = repo.configFlow.first()
                    val baselineRaw = current.autoTuningBaselineRaw
                        ?: AutoTuningBaselineSnapshot.fromConfig(current).serialize()
                    val committed = repo.updateConfig { cfg ->
                        cfg.copy(
                            autoTuningEnabled = true,
                            autoTuningBaselineRaw = cfg.autoTuningBaselineRaw ?: baselineRaw
                        )
                    }
                    lastAutoTuneMutationMs = 0L
                    lastAutoTuneDohBenchMs = 0L
                    lastAutoTuneDohSwitchMs = 0L
                    lastAutoTuneMtuStepDownMs = 0L
                    ewmaClientLatencyMs = null
                    consecutiveHighRttSamples = 0
                    _autoTuningState.value = _autoTuningState.value.copy(
                        enabled = true,
                        goal = committed.autoTuningGoal,
                        hasBaselineSnapshot = true,
                        statusSummary = "Starting best-effort ${committed.autoTuningGoal.shortLabel} optimization…"
                    )
                    GatewayTelemetryStore.recordPolicyAuditEvent(
                        target = "Auto Tuning Enabled",
                        detail = "Captured manual settings snapshot and started ${committed.autoTuningGoal.label} optimizer"
                    )
                }
                startAutoTuningLoop(runImmediately = true)
                onResult("Auto Tuning ON — optimizing speed & connection stability")
            } else {
                autoTuningJob?.cancel()
                autoTuningJob = null
                var restoredSnapshot = false
                autoTuningMutex.withLock {
                    val current = repo.configFlow.first()
                    val baseline = resolveCachedBaseline(current.autoTuningBaselineRaw)
                    val restored = repo.updateConfig { cfg ->
                        val base = resolveCachedBaseline(cfg.autoTuningBaselineRaw)
                        val applied = base?.restoreOnto(cfg) ?: cfg
                        applied.copy(
                            autoTuningEnabled = false,
                            autoTuningBaselineRaw = null
                        )
                    }
                    cachedBaselineRaw = null
                    cachedBaselineObj = null
                    restoredSnapshot = baseline != null
                    applyRuntimeSyncFromConfig(prevCfg = current, updatedCfg = restored)
                    _autoTuningState.value = AutoTuningStatusState(
                        enabled = false,
                        goal = restored.autoTuningGoal,
                        hasBaselineSnapshot = false,
                        statusSummary = "Off (Manual settings restored)",
                        decisionLog = _autoTuningState.value.decisionLog
                    )
                    GatewayTelemetryStore.recordPolicyAuditEvent(
                        target = "Auto Tuning Disabled",
                        detail = if (restoredSnapshot) {
                            "Stopped Auto Tuning and restored saved manual configuration snapshot"
                        } else {
                            "Stopped Auto Tuning"
                        }
                    )
                }
                onResult(
                    if (restoredSnapshot) "Auto Tuning OFF — previous manual settings restored"
                    else "Auto Tuning OFF"
                )
            }
        }
    }

    fun setAutoTuningGoal(goal: AutoTuningGoal, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val committed = repo.updateConfig { it.copy(autoTuningGoal = goal) }
            _autoTuningState.value = _autoTuningState.value.copy(goal = committed.autoTuningGoal)
            if (committed.autoTuningEnabled) {
                runAutoTuningPass(forceImmediate = true, includeDohBenchmark = false)
            }
            onResult("Auto Tuning target set to ${goal.label}")
        }
    }

    fun setAutoTunePermissions(
        proxyQos: Boolean? = null,
        clientVpn: Boolean? = null,
        dohProvider: Boolean? = null,
        safetyDiscovery: Boolean? = null,
        onResult: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val committed = repo.updateConfig { cfg ->
                cfg.copy(
                    autoTuneProxyQos = proxyQos ?: cfg.autoTuneProxyQos,
                    autoTuneClientVpn = clientVpn ?: cfg.autoTuneClientVpn,
                    autoTuneDohProvider = dohProvider ?: cfg.autoTuneDohProvider,
                    autoTuneSafetyDiscovery = safetyDiscovery ?: cfg.autoTuneSafetyDiscovery
                )
            }
            if (committed.autoTuningEnabled) {
                runAutoTuningPass(forceImmediate = true, includeDohBenchmark = dohProvider == true)
            }
            val activePerms = committed.activeAutoTunePermissionsCount
            onResult("Auto Tuning permissions: $activePerms of 4 scopes granted")
        }
    }

    fun grantAllAutoTunePermissions(onResult: (String) -> Unit = {}) {
        setAutoTunePermissions(
            proxyQos = true,
            clientVpn = true,
            dohProvider = true,
            safetyDiscovery = true,
            onResult = { onResult("All 4 Auto Tuning permissions granted") }
        )
    }

    fun runAutoTuningNow(onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val cfg = repo.configFlow.first()
            if (!cfg.autoTuningEnabled) {
                onResult("Turn ON Auto Tuning first to run optimization")
                return@launch
            }
            val appliedCount = runAutoTuningPass(forceImmediate = true, includeDohBenchmark = true)
            onResult(
                if (appliedCount > 0) "Auto Tuning applied $appliedCount optimization${if (appliedCount == 1) "" else "s"}"
                else "Settings already optimal for current network"
            )
        }
    }

    private fun startAutoTuningLoop(runImmediately: Boolean = false) {
        autoTuningJob?.cancel()
        autoTuningJob = viewModelScope.launch {
            // Wake the tuning loop immediately on link/tunnel/screen transitions or memory pressure
            val wakeObserverJob = launch {
                merge(
                    GatewayTelemetryStore.telemetry.map { it.status == GatewayStatus.RUNNING }.distinctUntilChanged().drop(1).map { Unit },
                    ClientProxyVpnService.state.map { it.isConnected }.distinctUntilChanged().drop(1).map { Unit },
                    MemoryHealthMonitor.state.map { it.tier == MemoryHealthTier.PRESSURE }.distinctUntilChanged().drop(1).map { Unit },
                    PowerModeCoordinator.wakeEvents.map { Unit }
                ).collect {
                    autoTuningWakeChannel.trySend(Unit)
                }
            }
            try {
                if (runImmediately) {
                    runAutoTuningPass(forceImmediate = true, includeDohBenchmark = true)
                }
                while (isActive) {
                    val interactive = PowerModeCoordinator.state.value.screenInteractive && isScreenInteractive()
                    val gwRunning = GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING
                    val clientConn = ClientProxyVpnService.state.value.isConnected
                    val wokenEarly = if (!interactive && !gwRunning && !clientConn) {
                        // Deep screen-off standby: suspend until SCREEN_ON or gateway/client activity
                        autoTuningWakeChannel.receive()
                        true
                    } else {
                        val loopDelayMs = _autoTuningState.value.recommendedIntervalMs
                            .coerceIn(AutoTuningEngine.FAST_LOOP_INTERVAL_MS, AutoTuningEngine.IDLE_SCREEN_OFF_INTERVAL_MS)
                        withTimeoutOrNull(loopDelayMs) {
                            autoTuningWakeChannel.receive()
                        } != null
                    }
                    val cfg = repo.configFlow.first()
                    if (!cfg.autoTuningEnabled) break
                    val now = System.currentTimeMillis()
                    val telemetry = GatewayTelemetryStore.telemetry.value
                    val tunnel = ClientProxyVpnService.state.value
                    val liveInteractive = PowerModeCoordinator.state.value.screenInteractive && isScreenInteractive()
                    val probeInputs = AutoTuningInputs(
                        config = cfg,
                        gatewayRunning = telemetry.status == GatewayStatus.RUNNING,
                        activeClientCount = telemetry.clients.size,
                        currentTotalBps = telemetry.currentUpBps + telemetry.currentDownBps,
                        clientTunnelConnected = tunnel.isConnected,
                        isScreenInteractive = liveInteractive,
                        nowMs = now
                    )
                    if (!liveInteractive && !probeInputs.gatewayRunning && !probeInputs.clientTunnelConnected) {
                        continue
                    }
                    val dueForDohBench = AutoTuningEngine.shouldRunDohBenchmark(
                        inputs = probeInputs,
                        lastDohBenchMs = lastAutoTuneDohBenchMs,
                        nowMs = now
                    )
                    runAutoTuningPass(
                        forceImmediate = wokenEarly,
                        includeDohBenchmark = dueForDohBench
                    )
                }
            } finally {
                wakeObserverJob.cancel()
            }
        }
    }

    private suspend fun runAutoTuningPass(
        forceImmediate: Boolean,
        includeDohBenchmark: Boolean
    ): Int = autoTuningMutex.withLock {
        val cfg = repo.configFlow.first()
        if (!cfg.autoTuningEnabled) return@withLock 0

        _autoTuningState.value = _autoTuningState.value.copy(isEvaluating = true)

        var customHealthy = true
        if (includeDohBenchmark && cfg.autoTuneDohProvider) {
            val benchMap = runCatching {
                diagnosticDohResolver.updateCustomBootstrapIps(cfg.customDohProviders)
                val builtIn = diagnosticDohResolver.benchmarkProviders()
                _benchmarkResults.value = builtIn.associateBy { it.provider }
                builtIn.firstOrNull { it.success && it.latencyMs != null }?.provider?.let { winner ->
                    _fastestProvider.value = winner
                }
                if (cfg.dohProvider == DohProvider.CUSTOM) {
                    val customRes = diagnosticDohResolver.performLookup(
                        domain = "cloudflare.com",
                        qType = DnsPacketParser.TYPE_A,
                        providerName = cfg.effectiveDohDisplayName(),
                        bypassCache = true,
                        overrideUrl = cfg.effectiveDohUrl()
                    )
                    customHealthy = customRes.success
                }
                builtIn
                    .filter { it.success && it.latencyMs != null }
                    .associate { it.provider to it.latencyMs!! }
            }.getOrDefault(emptyMap())

            if (benchMap.isNotEmpty()) {
                cachedAutoTuneDohLatencies = benchMap
                lastAutoTuneDohBenchMs = System.currentTimeMillis()
            }
        }

        val now = System.currentTimeMillis()
        val memory = MemoryHealthMonitor.sampleNow()
        val telemetry = GatewayTelemetryStore.telemetry.value
        val vpn = networkMonitor.vpnStatus.value
        val proxyHealth = _proxyHealthState.value
        val clientTunnel = ClientProxyVpnService.state.value
        val baseline = resolveCachedBaseline(cfg.autoTuningBaselineRaw)
        val screenInteractive = isScreenInteractive()

        val rawClientRtt = clientTunnel.hostLatencyMs
        if (rawClientRtt != null && rawClientRtt > 0L) {
            ewmaClientLatencyMs = ewmaClientLatencyMs?.let { prev -> prev * 0.65 + rawClientRtt * 0.35 }
                ?: rawClientRtt.toDouble()
            consecutiveHighRttSamples = if (rawClientRtt > 220L) consecutiveHighRttSamples + 1 else 0
        } else if (!clientTunnel.isConnected) {
            ewmaClientLatencyMs = null
            consecutiveHighRttSamples = 0
        }

        val eval = AutoTuningEngine.evaluate(
            AutoTuningInputs(
                config = cfg,
                baseline = baseline,
                gatewayRunning = telemetry.status == GatewayStatus.RUNNING,
                activeClientCount = telemetry.clients.size,
                currentTotalBps = telemetry.currentUpBps + telemetry.currentDownBps,
                proxyHealthStatus = proxyHealth.status,
                proxyLatencyMs = proxyHealth.latencyMs,
                consecutiveProxyFailures = proxyHealth.consecutiveFailures,
                memoryTier = memory.tier,
                vpnActive = vpn.isVpnActive,
                hasUpstreamVpnProxy = cfg.hasUpstreamVpnProxyConfigured,
                clientTunnelConnected = clientTunnel.isConnected,
                clientHostLatencyMs = clientTunnel.hostLatencyMs,
                smoothedClientLatencyMs = ewmaClientLatencyMs?.toLong(),
                consecutiveHighRttCount = consecutiveHighRttSamples,
                clientReconnectAttempts = clientTunnel.reconnectAttempts,
                dohLatenciesMs = cachedAutoTuneDohLatencies,
                customDohHealthy = customHealthy,
                httpPoolActiveCount = telemetry.httpPoolActiveCount,
                httpPoolHitRatePercent = telemetry.httpPoolHitRatePercent,
                httpPoolEvictions = telemetry.httpPoolEvictions,
                isScreenInteractive = screenInteractive,
                nowMs = now,
                lastMutationMs = lastAutoTuneMutationMs,
                lastDohSwitchMs = lastAutoTuneDohSwitchMs,
                lastMtuStepDownMs = lastAutoTuneMtuStepDownMs,
                forceImmediate = forceImmediate
            )
        )

        var committed = cfg
        if (eval.changed) {
            committed = repo.updateConfig { latest ->
                if (!latest.autoTuningEnabled) {
                    latest
                } else {
                    eval.nextConfig.copy(
                        autoTuningEnabled = true,
                        autoTuningGoal = latest.autoTuningGoal,
                        autoTuneProxyQos = latest.autoTuneProxyQos,
                        autoTuneClientVpn = latest.autoTuneClientVpn,
                        autoTuneDohProvider = latest.autoTuneDohProvider,
                        autoTuneSafetyDiscovery = latest.autoTuneSafetyDiscovery,
                        autoTuningBaselineRaw = latest.autoTuningBaselineRaw
                    )
                }
            }
            if (committed.autoTuningEnabled) {
                lastAutoTuneMutationMs = now
                if (eval.dohSwitched) lastAutoTuneDohSwitchMs = now
                if (eval.mtuSteppedDown) lastAutoTuneMtuStepDownMs = now
                applyRuntimeSyncFromConfig(prevCfg = cfg, updatedCfg = committed)
                eval.decisions.forEach { d ->
                    GatewayTelemetryStore.recordPolicyAuditEvent(
                        target = "Auto Tuning (${d.domain.label})",
                        detail = "${d.changeSummary} — ${d.reason}"
                    )
                }
            }
        }

        val prevLog = _autoTuningState.value.decisionLog
        val mergedLog: List<AutoTuneDecisionEntry> = if (eval.decisions.isNotEmpty()) {
            (eval.decisions + prevLog).take(15)
        } else {
            prevLog
        }
        val prevCount = _autoTuningState.value.totalAdjustmentsApplied
        val poolLabel = "${telemetry.httpPoolActiveCount}/${committed.httpUpstreamPoolMaxTotal} sockets (${telemetry.httpPoolHitRatePercent}% hit)"
        val backupLabel = if (committed.dohBackupFailoverEnabled) {
            "Backup: ${committed.dohBackupProvider.displayName}"
        } else {
            "Auto failover"
        }

        _autoTuningState.value = _autoTuningState.value.copy(
            enabled = committed.autoTuningEnabled,
            goal = committed.autoTuningGoal,
            isEvaluating = false,
            hasBaselineSnapshot = committed.autoTuningBaselineRaw != null,
            lastEvaluatedMillis = now,
            lastAppliedMillis = if (eval.changed) now else _autoTuningState.value.lastAppliedMillis,
            totalAdjustmentsApplied = prevCount + eval.decisions.size,
            activeDiffSummary = eval.activeDiffSummary,
            statusSummary = eval.statusSummary,
            decisionLog = mergedLog,
            recommendedIntervalMs = eval.nextCheckDelayMs,
            httpPoolStatusLabel = poolLabel,
            dohBackupSummary = backupLabel
        )
        eval.decisions.size
    }

    private fun applyRuntimeSyncFromConfig(
        prevCfg: GatewayConfig,
        updatedCfg: GatewayConfig
    ) {
        val ctx = getApplication<Application>().applicationContext
        RelayBackpressureController.configureBudgetMb(updatedCfg.backpressureBudgetMb)
        SocketRelayEngine.configureProfile(updatedCfg.throughputProfile)
        FairQosScheduler.configure(
            enabled = updatedCfg.qosEnabled,
            profile = updatedCfg.throughputProfile,
            priorities = updatedCfg.clientPriorities
        )
        GatewayTelemetryStore.loopbackIsolationEnabled = updatedCfg.loopbackIsolationEnabled
        GatewayTelemetryStore.auditLoggingEnabled = updatedCfg.auditLoggingEnabled
        if (diagnosticDohCreated) {
            diagnosticDohResolver.updateCustomBootstrapIps(updatedCfg.customDohProviders)
            diagnosticDohResolver.upstreamUrl = updatedCfg.effectiveDohUrl()
        }
        if (prevCfg.localProxyHealthMonitorEnabled != updatedCfg.localProxyHealthMonitorEnabled) {
            healthCheckWakeup.tryEmit(Unit)
        }
        if (prevCfg.zeroConfigEnabled != updatedCfg.zeroConfigEnabled) {
            if (updatedCfg.appRole == AppRole.HOST && updatedCfg.zeroConfigEnabled) {
                AutoDetectEngineService.startEngine(ctx)
            } else {
                AutoDetectEngineService.stopEngine(ctx)
            }
            if (GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING) {
                ProxyGatewayService.syncZeroConfig(ctx)
            }
        }
        val tunnel = ClientProxyVpnService.state.value
        val activeHost = tunnel.activeHost
        if ((tunnel.isConnected || tunnel.status == ClientTunnelStatus.RECONNECTING) &&
            activeHost != null &&
            prevCfg.clientDataSettings != updatedCfg.clientDataSettings
        ) {
            ClientProxyVpnService.hotReloadTunnel(
                context = ctx,
                host = activeHost,
                ports = updatedCfg.clientPortSelection,
                settings = updatedCfg.clientDataSettings
            )
        }
    }

    fun scanLocalNetworkNow() {
        val ctx = getApplication<Application>().applicationContext
        viewModelScope.launch {
            val cfg = repo.configFlow.first()
            if (cfg.autoNetworkScanEnabled) {
                NetworkDiscoveryService.triggerScanNow(ctx)
            } else {
                // Run a single on-demand scan cycle cleanly even when periodic auto-scan is paused
                LocalNetworkScanner.runScanCycle(ctx)
            }
        }
    }

    private fun isScreenInteractive(): Boolean {
        val ctx = getApplication<Application>().applicationContext
        return runCatching {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isInteractive ?: true
        }.getOrDefault(true)
    }

    private fun checkBatteryOptimizationExempt(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val ctx = getApplication<Application>().applicationContext
        return runCatching {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(ctx.packageName)
        }.getOrDefault(true)
    }

    fun setHttpEnabled(enabled: Boolean, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val current = repo.configFlow.first()
            if (!enabled && !current.socksEnabled && !current.dnsEnabled) {
                onResult("Keep at least one protocol bridge enabled.")
                return@launch
            }
            val pausedZeroConfig = !enabled && current.zeroConfigEnabled
            repo.updateConfig { cfg ->
                cfg.copy(
                    httpEnabled = enabled,
                    // Zero-Config Assist relies on the HTTP/PAC proxy; prevent contradictory state
                    zeroConfigEnabled = if (!enabled) false else cfg.zeroConfigEnabled
                )
            }
            healthCheckWakeup.tryEmit(Unit)
            if (pausedZeroConfig) {
                onResult("HTTPS & HTTP disabled — Zero-Config Assist paused.")
            }
        }
    }

    fun setSocksEnabled(enabled: Boolean, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val current = repo.configFlow.first()
            if (!enabled && !current.httpEnabled && !current.dnsEnabled) {
                onResult("Keep at least one protocol bridge enabled.")
                return@launch
            }
            val hasSocksRules = !enabled && current.domainRoutingRules.any { it.action == DomainRouteAction.SOCKS5 }
            repo.updateConfig { it.copy(socksEnabled = enabled) }
            if (hasSocksRules) {
                onResult("SOCKS5 disabled — SOCKS5 domain rules will fall back to HTTP until re-enabled.")
            }
        }
    }

    fun setDnsEnabled(enabled: Boolean, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val current = repo.configFlow.first()
            if (!enabled && !current.httpEnabled && !current.socksEnabled) {
                onResult("Keep at least one protocol bridge enabled.")
                return@launch
            }
            repo.updateConfig { it.copy(dnsEnabled = enabled) }
        }
    }

    fun setBindAddress(ip: String) = updateConfig { it.copy(bindAddress = ip) }

    fun setDohProvider(provider: DohProvider) {
        updateConfig { cfg ->
            if (provider != DohProvider.CUSTOM) {
                cfg.copy(dohProvider = provider, activeCustomDohProviderId = null)
            } else {
                cfg.copy(dohProvider = DohProvider.CUSTOM)
            }
        }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "DoH Provider Switched",
            detail = "Active DNS-over-HTTPS provider set to ${provider.displayName}"
        )
    }

    fun setCustomDohUrl(url: String) {
        val trimmed = url.trim()
        if (ProxySecurityGuard.validateDohEndpointUrl(trimmed) != null) return
        updateConfig { it.copy(customDohUrl = trimmed) }
    }

    fun selectCustomDohProvider(providerId: String, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val cfg = repo.configFlow.first()
            val entry = cfg.customDohProviders.firstOrNull { it.id == providerId }
            if (entry == null) {
                onResult("Custom DoH provider not found")
                return@launch
            }
            repo.updateConfig {
                it.copy(
                    dohProvider = DohProvider.CUSTOM,
                    customDohUrl = entry.url,
                    activeCustomDohProviderId = entry.id
                )
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "DoH Provider Switched",
                detail = "Active custom DoH provider: ${entry.name} (${entry.host})"
            )
            onResult("Active DoH switched to ${entry.name}")
        }
    }

    fun addCustomDohProvider(
        name: String,
        url: String,
        bootstrapIpsRaw: String = "",
        note: String = "",
        activateImmediately: Boolean = true,
        onResult: (String) -> Unit = {}
    ): String? {
        val cleanName = ProxySecurityGuard.sanitizeDohProviderName(name)
        if (cleanName.length < 2) {
            return "Enter a provider name (at least 2 characters)"
        }
        val cleanUrl = url.trim()
        val urlErr = ProxySecurityGuard.validateDohEndpointUrl(cleanUrl)
        if (urlErr != null) {
            return urlErr
        }
        val (bootstrapIps, bootErr) = ProxySecurityGuard.parseAndValidateDohBootstrapIps(bootstrapIpsRaw)
        if (bootErr != null) {
            return bootErr
        }
        val cleanNote = note.replace("|", " ").replace(Regex("[\\r\\n]"), " ").trim().take(80)
        val newEntry = CustomDohProviderEntry(
            id = "custom_${System.currentTimeMillis()}_${cleanUrl.hashCode().toUInt()}",
            name = cleanName,
            url = cleanUrl,
            bootstrapIps = bootstrapIps,
            note = cleanNote
        )

        viewModelScope.launch {
            val current = repo.configFlow.first()
            val duplicate = current.customDohProviders.firstOrNull {
                it.url.equals(cleanUrl, ignoreCase = true)
            }
            if (duplicate != null) {
                if (activateImmediately) {
                    repo.updateConfig {
                        it.copy(
                            dohProvider = DohProvider.CUSTOM,
                            customDohUrl = duplicate.url,
                            activeCustomDohProviderId = duplicate.id
                        )
                    }
                    onResult("${duplicate.name} already exists — activated now")
                } else {
                    onResult("A custom DoH provider with this URL already exists (${duplicate.name})")
                }
                return@launch
            }
            repo.updateConfig { cfg ->
                val updatedList = cfg.customDohProviders + newEntry
                if (activateImmediately) {
                    cfg.copy(
                        dohProvider = DohProvider.CUSTOM,
                        customDohUrl = newEntry.url,
                        customDohProviders = updatedList,
                        activeCustomDohProviderId = newEntry.id
                    )
                } else {
                    cfg.copy(customDohProviders = updatedList)
                }
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Custom DoH Provider Added",
                detail = "${newEntry.name} (${newEntry.host})${if (activateImmediately) " [Active]" else ""}"
            )
            onResult(
                if (activateImmediately) "Added & activated ${newEntry.name}"
                else "Saved custom DoH provider ${newEntry.name}"
            )
        }
        return null
    }

    fun removeCustomDohProvider(providerId: String, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val current = repo.configFlow.first()
            val target = current.customDohProviders.firstOrNull { it.id == providerId } ?: return@launch
            val wasActive = current.dohProvider == DohProvider.CUSTOM &&
                (current.activeCustomDohProviderId == providerId ||
                    current.customDohUrl.equals(target.url, ignoreCase = true))
            repo.updateConfig { cfg ->
                val remaining = cfg.customDohProviders.filterNot { it.id == providerId }
                if (wasActive) {
                    cfg.copy(
                        dohProvider = DohProvider.CLOUDFLARE,
                        customDohProviders = remaining,
                        activeCustomDohProviderId = null
                    )
                } else {
                    cfg.copy(customDohProviders = remaining)
                }
            }
            _customBenchmarkResults.value = _customBenchmarkResults.value - providerId
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Custom DoH Provider Removed",
                detail = "Removed ${target.name}${if (wasActive) " (reverted to Cloudflare)" else ""}"
            )
            onResult(
                if (wasActive) "Removed ${target.name} — switched back to Cloudflare"
                else "Removed ${target.name}"
            )
        }
    }

    fun testDohEndpointUrl(
        url: String,
        providerName: String,
        bootstrapIpsRaw: String = ""
    ) {
        val cleanUrl = url.trim()
        val urlErr = ProxySecurityGuard.validateDohEndpointUrl(cleanUrl)
        if (urlErr != null) {
            _endpointTestResult.value = DohLookupResult(
                domain = "cloudflare.com",
                recordType = "A",
                success = false,
                providerName = providerName.ifBlank { "Custom DoH" },
                errorMessage = urlErr
            )
            return
        }
        val (bootIps, bootErr) = ProxySecurityGuard.parseAndValidateDohBootstrapIps(bootstrapIpsRaw)
        if (bootErr != null) {
            _endpointTestResult.value = DohLookupResult(
                domain = "cloudflare.com",
                recordType = "A",
                success = false,
                providerName = providerName.ifBlank { "Custom DoH" },
                errorMessage = bootErr
            )
            return
        }

        viewModelScope.launch {
            _endpointTesting.value = true
            val cfg = repo.configFlow.first()
            val tempEntries = if (bootIps.isNotEmpty()) {
                cfg.customDohProviders + CustomDohProviderEntry(
                    id = "probe_temp",
                    name = providerName.ifBlank { "Custom DoH" },
                    url = cleanUrl,
                    bootstrapIps = bootIps
                )
            } else {
                cfg.customDohProviders
            }
            diagnosticDohResolver.updateCustomBootstrapIps(tempEntries)
            val result = diagnosticDohResolver.performLookup(
                domain = "cloudflare.com",
                qType = DnsPacketParser.TYPE_A,
                providerName = providerName.ifBlank { "Custom DoH" },
                bypassCache = true,
                overrideUrl = cleanUrl
            )
            _endpointTestResult.value = result
            _endpointTesting.value = false
        }
    }

    fun clearEndpointTestResult() {
        _endpointTestResult.value = null
    }

    fun setProxyDnsViaDoh(enabled: Boolean) {
        updateConfig { it.copy(proxyDnsViaDoh = enabled) }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Force DoH Policy",
            detail = if (enabled) "Strict DoH enabled (plaintext :53 blocked)" else "Strict Force DoH disabled"
        )
    }

    fun setRequireVpnKillSwitch(enabled: Boolean) {
        updateConfig { it.copy(requireVpnKillSwitch = enabled) }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "VPN Kill Switch",
            detail = if (enabled) "Kill Switch enabled" else "Kill Switch disabled"
        )
    }

    fun setAdTrackerShield(enabled: Boolean) = updateConfig { it.copy(adTrackerShieldEnabled = enabled) }

    fun addCustomBlockedDomain(domain: String): String? {
        val normalized = DomainRoutingEngine.normalizeAndValidatePattern(domain)
            ?.removePrefix("*.")
            ?: return "Enter a valid domain (e.g. ads.example.com)"
        if (!normalized.contains('.')) {
            return "Enter a valid domain with a TLD (e.g. ads.example.com)"
        }
        updateConfig { cfg ->
            // Prevent contradictory rule: blocking a domain removes any conflicting routing rule for the same domain
            val cleanedRules = cfg.domainRoutingRules.filterNot {
                it.pattern.removePrefix("*.").equals(normalized, ignoreCase = true)
            }
            cfg.copy(
                customBlockedDomains = cfg.customBlockedDomains + normalized,
                domainRoutingRules = cleanedRules
            )
        }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Privacy Shield Rule Added",
            detail = "Blocked custom domain: $normalized"
        )
        return null
    }

    fun removeCustomBlockedDomain(domain: String) = updateConfig {
        it.copy(customBlockedDomains = it.customBlockedDomains - domain)
    }

    fun refreshMemoryHealth() {
        MemoryHealthMonitor.sampleNow()
    }

    fun trimMemoryNow(): String {
        val summary = MemoryHealthMonitor.trimMemoryNow(aggressive = true)
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Memory Trim",
            detail = summary
        )
        return summary
    }

    fun setBackpressureBudgetMb(budgetMb: Int) {
        val clamped = budgetMb.coerceIn(1, 16)
        RelayBackpressureController.configureBudgetMb(clamped)
        updateConfig { it.copy(backpressureBudgetMb = clamped) }
        MemoryHealthMonitor.sampleNow()
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Backpressure Limit",
            detail = "Bounded relay buffer ceiling set to $clamped MB"
        )
    }

    fun setQosEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val committed = repo.updateConfig { it.copy(qosEnabled = enabled) }
            FairQosScheduler.configure(
                enabled = committed.qosEnabled,
                profile = committed.throughputProfile,
                priorities = committed.clientPriorities
            )
            GatewayTelemetryStore.refreshClientMetadata()
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Multi-Device Fair QoS",
                detail = if (enabled) "Enabled Unlimited Burst + Reserved Floor QoS" else "Switched to Raw Passthrough mode"
            )
        }
    }

    fun setThroughputProfile(profile: ThroughputProfile) {
        viewModelScope.launch {
            val nextBudget = profile.defaultBudgetMb
            val committed = repo.updateConfig {
                it.copy(
                    throughputProfile = profile,
                    backpressureBudgetMb = nextBudget
                )
            }
            SocketRelayEngine.configureProfile(committed.throughputProfile)
            RelayBackpressureController.configureBudgetMb(committed.backpressureBudgetMb)
            FairQosScheduler.configure(
                enabled = committed.qosEnabled,
                profile = committed.throughputProfile,
                priorities = committed.clientPriorities
            )
            MemoryHealthMonitor.sampleNow()
            GatewayTelemetryStore.refreshClientMetadata()
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Throughput Profile",
                detail = "Switched to ${profile.label} (${profile.summary})"
            )
        }
    }

    fun setClientPriority(clientIp: String, priority: ClientPriority) {
        val cleanIp = clientIp.trim()
        if (cleanIp.isEmpty()) return
        viewModelScope.launch {
            val committed = repo.updateConfig { cfg ->
                val next = if (priority == ClientPriority.NORMAL) {
                    cfg.clientPriorities - cleanIp
                } else {
                    cfg.clientPriorities + (cleanIp to priority)
                }
                cfg.copy(clientPriorities = next)
            }
            FairQosScheduler.configure(
                enabled = committed.qosEnabled,
                profile = committed.throughputProfile,
                priorities = committed.clientPriorities
            )
            GatewayTelemetryStore.refreshClientMetadata()
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Device QoS Priority",
                detail = "Set $cleanIp priority to ${priority.label}"
            )
        }
    }

    fun setAccessControlMode(mode: com.example.model.AccessControlMode) {
        updateConfig { it.copy(accessControlMode = mode) }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Access Policy Mode",
            detail = "Switched hotspot access control to ${mode.label} mode"
        )
    }

    /**
     * Validates and adds an IP (IPv4, IPv4 CIDR, IPv6) or MAC address to Blacklist or Whitelist.
     * Returns null on success or a user-facing validation error string.
     */
    fun addAccessRule(
        rawAddress: String,
        listType: com.example.model.AccessListType,
        label: String = ""
    ): String? {
        val validated = com.example.network.AccessControlEngine.parseAndValidateAddress(rawAddress)
            ?: return "Enter a valid IPv4, CIDR (e.g. 192.168.43.0/24), or MAC (AA:BB:CC:DD:EE:FF)"

        val newRule = com.example.model.AccessControlRule(
            address = validated.normalized,
            addressType = validated.type,
            listType = listType,
            label = label.trim()
        )
        updateConfig { cfg ->
            val withoutDuplicate = cfg.accessRules.filterNot { it.key == newRule.key }
            cfg.copy(accessRules = withoutDuplicate + newRule)
        }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "${listType.label} Rule Added",
            detail = "${validated.type.badge} ${validated.normalized}${if (label.isNotBlank()) " ($label)" else ""}"
        )
        return null
    }

    fun removeAccessRule(rule: com.example.model.AccessControlRule) {
        updateConfig { cfg ->
            cfg.copy(accessRules = cfg.accessRules.filterNot { it.key == rule.key })
        }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "${rule.listType.label} Rule Removed",
            detail = "${rule.addressType.badge} ${rule.address}"
        )
    }

    /**
     * Quick toggle from a connected device card:
     * - In WHITELIST mode: adds or removes the client IP (and MAC if known) from the Whitelist.
     * - In BLACKLIST mode: adds or removes the client IP (and MAC if known) from the Blacklist.
     * - In DISABLED (Open) mode: activates BLACKLIST mode and adds the client IP so the block takes
     *   effect immediately rather than silently doing nothing.
     */
    fun toggleDeviceAccessRule(
        clientIp: String,
        resolvedMac: String? = null,
        onResult: (String) -> Unit = {}
    ) {
        val cleanIp = clientIp.trim()
        if (cleanIp.isEmpty()) return
        viewModelScope.launch {
            var feedback = ""
            var auditTarget = "Access Rule Updated"
            var auditDetail = cleanIp
            repo.updateConfig { cfg ->
                val wasDisabled = cfg.accessControlMode == com.example.model.AccessControlMode.DISABLED
                val targetList = if (cfg.accessControlMode == com.example.model.AccessControlMode.WHITELIST) {
                    com.example.model.AccessListType.WHITELIST
                } else {
                    com.example.model.AccessListType.BLACKLIST
                }
                val alreadyListed = com.example.network.AccessControlEngine.isExplicitlyListed(
                    clientIp = cleanIp,
                    resolvedMac = resolvedMac,
                    rules = cfg.accessRules,
                    listType = targetList
                )
                if (alreadyListed && !wasDisabled) {
                    val cleanedMac = resolvedMac?.let { com.example.network.AccessControlEngine.normalizeMac(it) }
                    val remaining = cfg.accessRules.filterNot { rule ->
                        rule.listType == targetList && (
                            rule.address.equals(cleanIp, ignoreCase = true) ||
                                (cleanedMac != null && rule.address.equals(cleanedMac, ignoreCase = true))
                            )
                    }
                    if (remaining.size == cfg.accessRules.size) {
                        feedback = "$cleanIp is matched by a subnet CIDR rule — manage it in IP / MAC Rules"
                        auditTarget = "Access Rule Notice"
                        auditDetail = "$cleanIp matched by CIDR rule in ${targetList.label}"
                        cfg
                    } else {
                        feedback = "Removed $cleanIp from ${targetList.label}"
                        auditTarget = "${targetList.label} Rule Removed"
                        auditDetail = "IP $cleanIp"
                        cfg.copy(accessRules = remaining)
                    }
                } else {
                    val ipRule = com.example.model.AccessControlRule(
                        address = cleanIp,
                        addressType = com.example.model.AccessAddressType.IP,
                        listType = targetList
                    )
                    val withoutDup = cfg.accessRules.filterNot { it.key == ipRule.key }
                    val nextMode = if (wasDisabled) {
                        com.example.model.AccessControlMode.BLACKLIST
                    } else {
                        cfg.accessControlMode
                    }
                    feedback = when {
                        wasDisabled -> "Switched to Blacklist mode and blocked $cleanIp"
                        targetList == com.example.model.AccessListType.WHITELIST ->
                            "Whitelisted $cleanIp for RelayGate access"
                        else -> "Blacklisted $cleanIp across all bridges"
                    }
                    auditTarget = "${targetList.label} Rule Added"
                    auditDetail = if (wasDisabled) "Switched Open -> Blacklist and blocked $cleanIp" else "IP $cleanIp"
                    cfg.copy(
                        accessControlMode = nextMode,
                        accessRules = withoutDup + ipRule
                    )
                }
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(target = auditTarget, detail = auditDetail)
            if (feedback.isNotEmpty()) {
                onResult(feedback)
            }
        }
    }

    /**
     * Associates a hardware MAC address with a connected client IP (useful on Android 10+ where
     * SELinux hides /proc/net/arp) so MAC blacklist/whitelist rules match immediately.
     */
    fun bindDeviceMac(clientIp: String, rawMac: String): String? {
        val normalized = com.example.network.AccessControlEngine.normalizeMac(rawMac)
            ?: return "Invalid MAC format (expected AA:BB:CC:DD:EE:FF)"
        com.example.network.NeighborArpResolver.bindManualMac(clientIp, normalized)
        GatewayTelemetryStore.refreshClientMetadata()
        return null
    }

    /**
     * Validates and saves a domain-specific routing rule (Direct Bypass or SOCKS5 Proxy).
     * Returns null on success or a user-facing validation error string.
     */
    fun addDomainRoutingRule(
        rawPattern: String,
        action: DomainRouteAction,
        note: String = ""
    ): String? {
        val normalized = DomainRoutingEngine.normalizeAndValidatePattern(rawPattern)
            ?: return "Enter a valid domain or wildcard (e.g. netflix.com or *.bank.local)"

        val baseDomain = normalized.removePrefix("*.")
        val newRule = DomainRoutingRule(
            pattern = normalized,
            action = action,
            note = note.trim()
        )
        updateConfig { cfg ->
            val withoutDuplicate = cfg.domainRoutingRules.filterNot { it.key == newRule.key }
            // Prevent contradictory rule: routing a domain removes any conflicting custom Privacy Shield block
            val cleanedBlocked = cfg.customBlockedDomains.filterNot {
                it.equals(baseDomain, ignoreCase = true)
            }.toSet()
            cfg.copy(
                domainRoutingRules = withoutDuplicate + newRule,
                customBlockedDomains = cleanedBlocked,
                socksEnabled = if (action == DomainRouteAction.SOCKS5) true else cfg.socksEnabled
            )
        }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Domain Route Added",
            detail = "${action.badge} -> $normalized${if (note.isNotBlank()) " ($note)" else ""}"
        )
        return null
    }

    fun toggleSpeedtestBypassPreset(
        preset: SpeedtestBypassPreset,
        onResult: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val current = repo.configFlow.first()
            val normalizedDomains = preset.domains.mapNotNull {
                DomainRoutingEngine.normalizeAndValidatePattern(it)
            }
            val alreadyActive = normalizedDomains.all { pattern ->
                current.domainRoutingRules.any {
                    it.pattern.equals(pattern, ignoreCase = true) && it.action == DomainRouteAction.BYPASS
                }
            }
            if (alreadyActive) {
                val removeKeys = normalizedDomains.map { it.lowercase() }.toSet()
                repo.updateConfig { cfg ->
                    cfg.copy(
                        domainRoutingRules = cfg.domainRoutingRules.filterNot {
                            it.key in removeKeys && it.action == DomainRouteAction.BYPASS
                        }
                    )
                }
                GatewayTelemetryStore.recordPolicyAuditEvent(
                    target = "Speedtest VPN Bypass Removed",
                    detail = "Removed ${preset.label} bypass (${normalizedDomains.size} domains — back on VPN)"
                )
                onResult("Removed ${preset.label} VPN Bypass — traffic routed via VPN again.")
            } else {
                val baseSet = normalizedDomains.map { it.removePrefix("*.").lowercase() }.toSet()
                val newRules = normalizedDomains.map { pattern ->
                    DomainRoutingRule(
                        pattern = pattern,
                        action = DomainRouteAction.BYPASS,
                        note = preset.note
                    )
                }
                val newKeys = newRules.map { it.key }.toSet()
                repo.updateConfig { cfg ->
                    val kept = cfg.domainRoutingRules.filterNot { it.key in newKeys }
                    val cleanedBlocked = cfg.customBlockedDomains.filterNot {
                        it.lowercase() in baseSet
                    }.toSet()
                    cfg.copy(
                        domainRoutingRules = kept + newRules,
                        customBlockedDomains = cleanedBlocked
                    )
                }
                GatewayTelemetryStore.recordPolicyAuditEvent(
                    target = "Speedtest VPN Bypass Added",
                    detail = "Enabled ${preset.label} direct non-VPN bypass (${normalizedDomains.joinToString(", ")})"
                )
                onResult("Added ${preset.label} VPN Bypass (${normalizedDomains.size} domains)")
            }
        }
    }

    fun runSpeedtestServiceReachabilityCheck() {
        serviceReachabilityJob?.cancel()
        serviceReachabilityJob = viewModelScope.launch {
            _serviceReachabilityState.value = ServiceReachabilityState(
                isTesting = true,
                hasTested = false,
                summary = "Checking Ookla, Fast.com, nPerf & Cloudflare over active path…"
            )
            val cfg = repo.configFlow.first()
            val gatewayRunning = GatewayTelemetryStore.telemetry.value.status == GatewayStatus.RUNNING
            _serviceReachabilityState.value = ServiceReachabilityProbe.runProbe(
                config = cfg,
                gatewayRunning = gatewayRunning,
                outboundSocketFactory = { networkMonitor.createBoundOutboundSocket(cfg.bindOutboundToVpn) },
                bypassSocketFactory = { networkMonitor.createBypassNonVpnSocket() },
                dohResolver = diagnosticDohResolver,
                bypassDnsResolver = { host -> networkMonitor.resolveHostAddressesOnNonVpn(host) }
            )
        }
    }

    fun removeDomainRoutingRule(rule: DomainRoutingRule) {
        updateConfig { cfg ->
            cfg.copy(domainRoutingRules = cfg.domainRoutingRules.filterNot { it.key == rule.key })
        }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Domain Route Removed",
            detail = "${rule.action.badge} -> ${rule.pattern}"
        )
    }

    fun toggleDomainRoutingRuleAction(rule: DomainRoutingRule) {
        val nextAction = if (rule.action == DomainRouteAction.BYPASS) {
            DomainRouteAction.SOCKS5
        } else {
            DomainRouteAction.BYPASS
        }
        val updatedRule = rule.copy(action = nextAction)
        updateConfig { cfg ->
            cfg.copy(
                domainRoutingRules = cfg.domainRoutingRules.map { existing ->
                    if (existing.key == rule.key) updatedRule else existing
                },
                socksEnabled = if (nextAction == DomainRouteAction.SOCKS5) true else cfg.socksEnabled
            )
        }
        GatewayTelemetryStore.recordPolicyAuditEvent(
            target = "Domain Route Updated",
            detail = "${rule.pattern} switched to ${nextAction.badge}"
        )
    }

    fun openSpeedTest() {
        val snap = uiState.value
        val gatewayReady = snap.telemetry.status == GatewayStatus.RUNNING &&
            (snap.telemetry.httpRunning || snap.telemetry.socksRunning)
        _speedTestState.value = SpeedTestState(
            isVisible = true,
            phase = SpeedTestPhase.IDLE,
            viaGatewayProxy = gatewayReady,
            routeLabel = if (gatewayReady) {
                if (snap.telemetry.httpRunning) "RelayGate HTTPS Proxy (:${snap.config.httpPort})"
                else "RelayGate SOCKS5 Proxy (:${snap.config.socksPort})"
            } else {
                "Direct Host Uplink"
            }
        )
    }

    fun setSpeedTestRoute(viaGatewayProxy: Boolean) {
        if (_speedTestState.value.isRunning) return
        val snap = uiState.value
        val canProxy = snap.telemetry.status == GatewayStatus.RUNNING &&
            (snap.telemetry.httpRunning || snap.telemetry.socksRunning)
        val effectiveProxy = viaGatewayProxy && canProxy
        _speedTestState.value = _speedTestState.value.copy(
            viaGatewayProxy = effectiveProxy,
            routeLabel = if (effectiveProxy) {
                if (snap.telemetry.httpRunning) "RelayGate HTTPS Proxy (:${snap.config.httpPort})"
                else "RelayGate SOCKS5 Proxy (:${snap.config.socksPort})"
            } else {
                "Direct Host Uplink"
            }
        )
    }

    fun startSpeedTest(viaGatewayProxy: Boolean = _speedTestState.value.viaGatewayProxy) {
        speedTestJob?.cancel()
        val snap = uiState.value
        speedTestJob = viewModelScope.launch {
            val result = SpeedTestEngine.runSpeedTest(
                config = snap.config,
                gatewayRunning = snap.telemetry.status == GatewayStatus.RUNNING,
                httpRunning = snap.telemetry.httpRunning,
                socksRunning = snap.telemetry.socksRunning,
                viaGatewayProxy = viaGatewayProxy,
                dohResolver = diagnosticDohResolver,
                bypassDnsResolver = { host -> networkMonitor.resolveHostAddressesOnNonVpn(host) },
                onProgress = { progressState ->
                    _speedTestState.value = progressState
                }
            )
            if (result.phase == SpeedTestPhase.COMPLETED) {
                GatewayTelemetryStore.recordPolicyAuditEvent(
                    target = "Gateway Speed Test",
                    detail = "${result.routeLabel} | Down %.1f Mbps, Up %.1f Mbps, Ping %.0f ms".format(
                        result.downloadMbps,
                        result.uploadMbps,
                        result.pingMs ?: 0.0
                    )
                )
            }
        }
    }

    fun cancelSpeedTest() {
        speedTestJob?.cancel()
        speedTestJob = null
        _speedTestState.value = _speedTestState.value.copy(
            phase = SpeedTestPhase.IDLE,
            currentLiveMbps = 0.0
        )
    }

    fun dismissSpeedTest() {
        speedTestJob?.cancel()
        speedTestJob = null
        _speedTestState.value = SpeedTestState(isVisible = false)
    }

    fun setAuthSettings(
        enabled: Boolean,
        username: String,
        password: String,
        onResult: (String) -> Unit = {}
    ) {
        if (enabled && password.isEmpty()) {
            onResult("Password cannot be empty when Proxy Auth is enabled")
            return
        }
        viewModelScope.launch {
            var pausedZeroConfig = false
            repo.updateConfig { cfg ->
                if (enabled && cfg.zeroConfigEnabled) {
                    pausedZeroConfig = true
                }
                cfg.copy(
                    authEnabled = enabled,
                    authUsername = username.trim().ifEmpty { "relay" },
                    authPassword = password,
                    // Proxy Auth is incompatible with zero-typing Auto-Config / 1-Tap Client Mode
                    zeroConfigEnabled = if (enabled) false else cfg.zeroConfigEnabled
                )
            }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Proxy Authentication",
                detail = when {
                    enabled && pausedZeroConfig ->
                        "Enabled Basic/SOCKS5 auth & paused Zero-Config Assist"
                    enabled ->
                        "Enabled Basic/SOCKS5 authentication"
                    else ->
                        "Disabled proxy authentication"
                }
            )
            onResult(
                when {
                    enabled && pausedZeroConfig ->
                        "Proxy Auth enabled — Zero-Config Assist paused (1-Tap Client Mode requires Auth OFF)"
                    enabled ->
                        "Proxy authentication enabled (HTTP 407 & SOCKS5)"
                    else ->
                        "Proxy authentication disabled"
                }
            )
        }
    }

    fun setPorts(
        httpPort: Int,
        socksPort: Int,
        dnsPort: Int,
        onResult: (String) -> Unit = {}
    ) {
        if (!ProxySecurityGuard.isValidUnprivilegedPort(httpPort) ||
            !ProxySecurityGuard.isValidUnprivilegedPort(socksPort) ||
            !ProxySecurityGuard.isValidUnprivilegedPort(dnsPort)
        ) {
            onResult("Ports must be between 1024 and 65535.")
            return
        }
        if (setOf(httpPort, socksPort, dnsPort).size < 3) {
            onResult("HTTPS, SOCKS5, and DoH DNS ports must be unique.")
            return
        }
        viewModelScope.launch {
            val current = repo.configFlow.first()
            val candidate = current.copy(
                httpPort = httpPort,
                socksPort = socksPort,
                dnsPort = dnsPort
            )
            if (candidate.hasUpstreamVpnProxyConfigured) {
                val collision = UpstreamVpnProxyDialer.findPortCollision(
                    upstreamHost = candidate.upstreamVpnHost,
                    upstreamSocksPort = candidate.upstreamVpnSocksPort,
                    upstreamHttpPort = candidate.upstreamVpnHttpPort,
                    config = candidate
                )
                if (collision != null) {
                    onResult(collision)
                    return@launch
                }
            }
            repo.updateConfig { candidate }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Gateway Ports Updated",
                detail = "Listening ports updated ($httpPort / $socksPort / $dnsPort)"
            )
            onResult("Ports saved ($httpPort / $socksPort / $dnsPort)")
        }
    }

    fun resetPortsToDefaults(onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            val current = repo.configFlow.first()
            val candidate = current.copy(
                httpPort = GatewayConfig.DEFAULT_HTTP_PORT,
                socksPort = GatewayConfig.DEFAULT_SOCKS_PORT,
                dnsPort = GatewayConfig.DEFAULT_DNS_PORT
            )
            if (candidate.hasUpstreamVpnProxyConfigured) {
                val collision = UpstreamVpnProxyDialer.findPortCollision(
                    upstreamHost = candidate.upstreamVpnHost,
                    upstreamSocksPort = candidate.upstreamVpnSocksPort,
                    upstreamHttpPort = candidate.upstreamVpnHttpPort,
                    config = candidate
                )
                if (collision != null) {
                    onResult(collision)
                    return@launch
                }
            }
            repo.updateConfig { candidate }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Gateway Ports Reset",
                detail = "Restored default listening ports (${GatewayConfig.DEFAULT_HTTP_PORT} / ${GatewayConfig.DEFAULT_SOCKS_PORT} / ${GatewayConfig.DEFAULT_DNS_PORT})"
            )
            onResult(
                "Reset ports to defaults (${GatewayConfig.DEFAULT_HTTP_PORT} / ${GatewayConfig.DEFAULT_SOCKS_PORT} / ${GatewayConfig.DEFAULT_DNS_PORT})"
            )
        }
    }

    fun setUpstreamVpnProxyConfig(
        enabled: Boolean,
        host: String,
        socksPort: Int?,
        httpPort: Int?,
        onResult: (String) -> Unit = {}
    ) {
        val cleanHost = host.trim().ifEmpty { GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST }
        if (socksPort != null && socksPort !in 1024..65535) {
            onResult("VPN SOCKS5 port must be between 1024 and 65535.")
            return
        }
        if (httpPort != null && httpPort !in 1024..65535) {
            onResult("VPN HTTP port must be between 1024 and 65535.")
            return
        }
        if (enabled && socksPort == null && httpPort == null) {
            onResult("Enter at least one VPN SOCKS5 or HTTP port before enabling chaining.")
            return
        }
        viewModelScope.launch {
            val current = repo.configFlow.first()
            if (enabled) {
                val collision = UpstreamVpnProxyDialer.findPortCollision(
                    upstreamHost = cleanHost,
                    upstreamSocksPort = socksPort,
                    upstreamHttpPort = httpPort,
                    config = current
                )
                if (collision != null) {
                    onResult(collision)
                    return@launch
                }
            }
            repo.updateConfig {
                it.copy(
                    upstreamVpnProxyEnabled = enabled,
                    upstreamVpnHost = cleanHost,
                    upstreamVpnSocksPort = socksPort,
                    upstreamVpnHttpPort = httpPort
                )
            }
            val desc = buildList {
                if (socksPort != null) add("SOCKS5:$socksPort")
                if (httpPort != null) add("HTTP:$httpPort")
            }.joinToString(" -> ").ifEmpty { "none" }
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Upstream VPN Proxy",
                detail = if (enabled) {
                    "Auto-chaining enabled via $cleanHost ($desc)"
                } else {
                    "Upstream VPN chaining disabled (direct VPN routing)"
                }
            )
            onResult(
                if (enabled) "Upstream VPN chaining saved ($cleanHost • $desc)"
                else "Upstream VPN chaining saved (currently OFF)"
            )
        }
    }

    fun resetUpstreamVpnProxyToDefaults(onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            repo.updateConfig {
                it.copy(
                    upstreamVpnProxyEnabled = false,
                    upstreamVpnHost = GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST,
                    upstreamVpnSocksPort = null,
                    upstreamVpnHttpPort = null
                )
            }
            _upstreamVpnProbeState.value = UpstreamVpnProbeState()
            GatewayTelemetryStore.recordPolicyAuditEvent(
                target = "Upstream VPN Proxy Reset",
                detail = "Cleared custom VPN ports and restored direct VPN tunnel routing"
            )
            onResult("Upstream VPN ports reset to defaults (direct VPN routing).")
        }
    }

    fun testUpstreamVpnPorts(host: String, socksPort: Int?, httpPort: Int?) {
        upstreamProbeJob?.cancel()
        upstreamProbeJob = viewModelScope.launch {
            _upstreamVpnProbeState.value = UpstreamVpnProbeState(
                isTesting = true,
                summary = "Probing VPN local proxy ports…"
            )
            _upstreamVpnProbeState.value = UpstreamVpnProxyDialer.probeUpstreamPorts(
                host = host,
                socksPort = socksPort,
                httpPort = httpPort
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) = updateConfig { it.copy(themeMode = mode) }

    fun setMaterialYouEnabled(enabled: Boolean) =
        updateConfig { it.copy(materialYouEnabled = enabled) }

    fun setAmoledDarkWhenSystem(enabled: Boolean) =
        updateConfig { it.copy(amoledDarkWhenSystem = enabled) }

    fun setRefreshRateMode(mode: RefreshRateMode) =
        updateConfig { it.copy(refreshRateMode = mode) }

    fun flushDnsCache() {
        if (diagnosticDohCreated) {
            diagnosticDohResolver.clearCache()
        }
        ProxyGatewayService.flushDnsCache(getApplication<Application>().applicationContext)
    }

    fun clearLogs() {
        GatewayTelemetryStore.clearLogs()
    }

    fun setAuditTrendRange(range: AuditTrendRange) {
        _auditRange.value = range
    }

    fun verifyAuditIntegrity() {
        viewModelScope.launch {
            _auditVerifying.value = true
            GatewayTelemetryStore.flushPendingAuditVolume()
            _auditIntegrity.value = auditRepo.verifyIntegrity()
            _auditVerifying.value = false
        }
    }

    fun exportAuditCsv(onReady: (String) -> Unit) {
        viewModelScope.launch {
            GatewayTelemetryStore.flushPendingAuditVolume()
            val csv = auditRepo.buildCsvAuditReport()
            onReady(csv)
        }
    }

    fun purgeAuditVault(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            auditRepo.purgeVault()
            _auditIntegrity.value = null
            onDone()
        }
    }

    fun performDohLookup(domain: String, qType: Int = DnsPacketParser.TYPE_A) {
        viewModelScope.launch {
            _lookupLoading.value = true
            val cfg = repo.configFlow.first()
            diagnosticDohResolver.updateCustomBootstrapIps(cfg.customDohProviders)
            val result = diagnosticDohResolver.performLookup(
                domain = domain,
                qType = qType,
                providerName = cfg.effectiveDohDisplayName(),
                bypassCache = true,
                overrideUrl = cfg.effectiveDohUrl()
            )
            _lastLookupResult.value = result
            _lookupLoading.value = false
        }
    }

    /**
     * Benchmarks all built-in and saved custom RFC 8484 DoH providers concurrently over the active
     * VPN tunnel and optionally auto-selects the lowest-latency built-in responder.
     */
    fun benchmarkDohProviders(autoSelectFastest: Boolean = true) {
        viewModelScope.launch {
            _benchmarkLoading.value = true
            try {
                val cfg = repo.configFlow.first()
                val (builtInList, customList) = coroutineScope {
                    val builtInDeferred = async { diagnosticDohResolver.benchmarkProviders() }
                    val customDeferred = async { diagnosticDohResolver.benchmarkCustomProviders(cfg.customDohProviders) }
                    builtInDeferred.await() to customDeferred.await()
                }
                _benchmarkResults.value = builtInList.associateBy { it.provider }
                _customBenchmarkResults.value = customList.associateBy { it.providerId }
                val winner = builtInList.firstOrNull { it.success && it.latencyMs != null }?.provider
                _fastestProvider.value = winner
                if (autoSelectFastest && winner != null) {
                    setDohProvider(winner)
                }
            } finally {
                _benchmarkLoading.value = false
            }
        }
    }

    private fun updateConfig(transform: (GatewayConfig) -> GatewayConfig) {
        viewModelScope.launch {
            repo.updateConfig(transform)
        }
    }

    override fun onCleared() {
        autoTuningJob?.cancel()
        networkMonitor.releaseMonitoring()
        if (diagnosticDohCreated) {
            diagnosticDohResolver.close()
        }
        super.onCleared()
    }
}
