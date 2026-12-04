package com.example.model

import androidx.compose.runtime.Immutable

enum class DohProvider(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val url: String,
    val host: String,
    val bootstrapIps: List<String>,
    val jurisdiction: String = "",
    val privacySummary: String = "",
    val noLogging: Boolean = false,
    val blocksMalware: Boolean = false,
    val blocksAds: Boolean = false,
    val supportsDnssec: Boolean = true
) {
    CLOUDFLARE(
        id = "cloudflare",
        displayName = "Cloudflare",
        subtitle = "1.1.1.1 • Fast & Private",
        url = "https://cloudflare-dns.com/dns-query",
        host = "cloudflare-dns.com",
        bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
        jurisdiction = "Global / US",
        privacySummary = "Audited no-log resolver with ultra-low global anycast latency and DNSSEC validation.",
        noLogging = true,
        blocksMalware = false,
        blocksAds = false,
        supportsDnssec = true
    ),
    CLOUDFLARE_SECURITY(
        id = "cloudflare_security",
        displayName = "Cloudflare Guard",
        subtitle = "1.1.1.2 • Malware Blocking",
        url = "https://security.cloudflare-dns.com/dns-query",
        host = "security.cloudflare-dns.com",
        bootstrapIps = listOf("1.1.1.2", "1.0.0.2"),
        jurisdiction = "Global / US",
        privacySummary = "Cloudflare's 1.1.1.2 security filter blocks phishing and malware domains automatically.",
        noLogging = true,
        blocksMalware = true,
        blocksAds = false,
        supportsDnssec = true
    ),
    GOOGLE(
        id = "google",
        displayName = "Google DoH",
        subtitle = "8.8.8.8 • Global Anycast",
        url = "https://dns.google/dns-query",
        host = "dns.google",
        bootstrapIps = listOf("8.8.8.8", "8.8.4.4"),
        jurisdiction = "Global / US",
        privacySummary = "High-availability RFC 8484 resolver with global edge PoPs and strict DNSSEC support.",
        noLogging = false,
        blocksMalware = false,
        blocksAds = false,
        supportsDnssec = true
    ),
    QUAD9(
        id = "quad9",
        displayName = "Quad9",
        subtitle = "9.9.9.9 • Threat Protection",
        url = "https://dns.quad9.net/dns-query",
        host = "dns.quad9.net",
        bootstrapIps = listOf("9.9.9.9", "149.112.112.112"),
        jurisdiction = "Switzerland",
        privacySummary = "Swiss non-profit resolver blocking malicious domains with zero IP logging and DNSSEC.",
        noLogging = true,
        blocksMalware = true,
        blocksAds = false,
        supportsDnssec = true
    ),
    ADGUARD(
        id = "adguard",
        displayName = "AdGuard DNS",
        subtitle = "Ad & Tracker Filtering",
        url = "https://dns.adguard-dns.com/dns-query",
        host = "dns.adguard-dns.com",
        bootstrapIps = listOf("94.140.14.14", "94.140.15.15"),
        jurisdiction = "Cyprus / EU",
        privacySummary = "Blocks ads, telemetry trackers, and phishing domains directly at the encrypted DNS layer.",
        noLogging = true,
        blocksMalware = true,
        blocksAds = true,
        supportsDnssec = true
    ),
    CUSTOM(
        id = "custom",
        displayName = "Custom DoH",
        subtitle = "User RFC 8484 Endpoint",
        url = "",
        host = "",
        bootstrapIps = emptyList(),
        jurisdiction = "User Defined",
        privacySummary = "Connect your own NextDNS, Control D, or self-hosted HTTPS DNS resolver.",
        noLogging = false,
        blocksMalware = false,
        blocksAds = false,
        supportsDnssec = true
    );

    companion object {
        val builtInPresets: List<DohProvider>
            get() = entries.filter { it != CUSTOM }

        fun fromId(id: String?): DohProvider =
            entries.firstOrNull { it.id == id } ?: CLOUDFLARE
    }
}

@Immutable
data class CustomDohProviderEntry(
    val id: String,
    val name: String,
    val url: String,
    val bootstrapIps: List<String> = emptyList(),
    val note: String = ""
) {
    val host: String
        get() = runCatching { java.net.URI(url.trim()).host.orEmpty().lowercase() }.getOrDefault("")
}

enum class ThemeMode(val id: String, val label: String) {
    DARK("dark", "Obsidian"),
    AMOLED("amoled", "AMOLED"),
    LIGHT("light", "Daylight"),
    SYSTEM("system", "System");

    companion object {
        fun fromId(id: String?): ThemeMode =
            entries.firstOrNull { it.id == id } ?: DARK
    }
}

@Immutable
enum class RefreshRateMode(
    val id: String,
    val label: String,
    val badge: String,
    val targetHz: Int?
) {
    ADAPTIVE("adaptive", "Adaptive (ARR)", "ARR", null),
    MAX_SUPPORTED("max", "Peak Max", "MAX", null),
    HZ_90("90", "90 Hz", "90Hz", 90),
    HZ_120("120", "120 Hz", "120Hz", 120),
    HZ_144("144", "144 Hz", "144Hz", 144),
    HZ_165("165", "165 Hz", "165Hz", 165),
    HZ_60("60", "60 Hz", "60Hz", 60);

    companion object {
        fun fromId(id: String?): RefreshRateMode =
            entries.firstOrNull { it.id == id } ?: ADAPTIVE
    }
}

@Immutable
data class AppThemeConfig(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val materialYouEnabled: Boolean = true,
    val amoledDarkWhenSystem: Boolean = false,
    val refreshRateMode: RefreshRateMode = RefreshRateMode.ADAPTIVE
)

enum class AccessControlMode(val id: String, val label: String, val summary: String) {
    BLACKLIST(
        id = "blacklist",
        label = "Blacklist",
        summary = "Allow all local devices except blacklisted IP/MAC entries"
    ),
    WHITELIST(
        id = "whitelist",
        label = "Whitelist",
        summary = "Strict allowlist: block every device unless its IP or MAC is whitelisted"
    ),
    DISABLED(
        id = "disabled",
        label = "Open",
        summary = "Allow all local network devices (saved lists paused)"
    );

    companion object {
        fun fromId(id: String?): AccessControlMode =
            entries.firstOrNull { it.id == id } ?: BLACKLIST
    }
}

enum class AccessAddressType(val id: String, val badge: String) {
    IP("ip", "IP"),
    MAC("mac", "MAC");

    companion object {
        fun fromId(id: String?): AccessAddressType =
            entries.firstOrNull { it.id == id } ?: IP
    }
}

enum class AccessListType(val id: String, val label: String) {
    BLACKLIST("blacklist", "Blacklist"),
    WHITELIST("whitelist", "Whitelist");

    companion object {
        fun fromId(id: String?): AccessListType =
            entries.firstOrNull { it.id == id } ?: BLACKLIST
    }
}

@Immutable
data class AccessControlRule(
    val address: String,
    val addressType: AccessAddressType,
    val listType: AccessListType,
    val label: String = ""
) {
    val key: String get() = "${listType.id}:${addressType.id}:${address.uppercase()}"
}

enum class DomainRouteAction(val id: String, val label: String, val badge: String) {
    BYPASS("bypass", "Bypass (Direct)", "BYPASS"),
    SOCKS5("socks5", "SOCKS5 Proxy", "SOCKS5");

    companion object {
        fun fromId(id: String?): DomainRouteAction =
            entries.firstOrNull { it.id == id } ?: BYPASS
    }
}

@Immutable
data class DomainRoutingRule(
    val pattern: String,
    val action: DomainRouteAction,
    val note: String = ""
) {
    val key: String get() = pattern.lowercase()
}

enum class GatewayStatus {
    STOPPED,
    STARTING,
    RUNNING,
    ERROR
}

enum class ProtocolType(val badge: String) {
    HTTPS("HTTPS"),
    HTTP("HTTP"),
    PAC("PAC"),
    SOCKS5("SOCKS5"),
    DOH("DoH")
}

enum class TrafficStatus(val label: String) {
    TUNNELED("TUNNELED"),
    RESOLVED("DOH OK"),
    CACHED("CACHED"),
    BLOCKED("BLOCKED"),
    ERROR("FAILED")
}

enum class InterfaceKind(val label: String) {
    ALL("All LAN / Hotspot"),
    HOTSPOT("Hotspot AP"),
    WIFI("Wi-Fi LAN"),
    USB_TETHER("USB Tether"),
    ETHERNET("Ethernet"),
    OTHER("Local Interface")
}

@Immutable
data class NetworkInterfaceInfo(
    val name: String,
    val ipAddress: String,
    val kind: InterfaceKind
)

@Immutable
data class VpnStatusInfo(
    val isVpnActive: Boolean = false,
    val vpnInterfaceName: String? = null,
    val upstreamTransport: String = "Checking…",
    val hasInternet: Boolean = false
)

enum class ThroughputProfile(
    val id: String,
    val label: String,
    val summary: String,
    val socketBufferBytes: Int,
    val enableBulk64KbSlabs: Boolean,
    val defaultBudgetMb: Int
) {
    MAX_THROUGHPUT(
        id = "max_throughput",
        label = "Max Throughput",
        summary = "256 KB TCP windows • 64 KB bulk slabs • 6 MB+ buffer ceiling",
        socketBufferBytes = 256 * 1024,
        enableBulk64KbSlabs = true,
        defaultBudgetMb = 6
    ),
    BALANCED_RAM(
        id = "balanced_ram",
        label = "Balanced RAM",
        summary = "128 KB TCP windows • 16 KB slabs • 2 MB lean buffer ceiling",
        socketBufferBytes = 128 * 1024,
        enableBulk64KbSlabs = false,
        defaultBudgetMb = 2
    );

    companion object {
        fun fromId(id: String?): ThroughputProfile =
            entries.firstOrNull { it.id == id } ?: MAX_THROUGHPUT
    }
}

enum class ClientPriority(
    val id: String,
    val label: String,
    val weight: Double
) {
    HIGH("high", "High", 3.0),
    NORMAL("normal", "Normal", 1.5),
    LOW("low", "Low", 0.75);

    companion object {
        fun fromId(id: String?): ClientPriority =
            entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

enum class ClientQosLane(val badge: String) {
    FULL_SPEED("FULL SPEED"),
    FAST_LANE("FAST LANE"),
    RESERVED_FLOOR("RESERVED"),
    PACED("PACED"),
    IDLE("IDLE")
}

@Immutable
data class QosTelemetrySnapshot(
    val qosEnabled: Boolean = false,
    val throughputProfile: ThroughputProfile = ThroughputProfile.MAX_THROUGHPUT,
    val activeTransferClients: Int = 0,
    val floorProtectedClients: Int = 0,
    val fastLanePackets: Long = 0L,
    val pacedEvents: Long = 0L,
    val totalConnectionCapacity: Int = 448
)

@Immutable
data class GatewayConfig(
    val httpEnabled: Boolean = true,
    val httpPort: Int = 8080,
    val socksEnabled: Boolean = true,
    val socksPort: Int = 1080,
    val dnsEnabled: Boolean = false,
    val dnsPort: Int = 5353,
    val bindAddress: String = "0.0.0.0",
    val dohProvider: DohProvider = DohProvider.CLOUDFLARE,
    val customDohUrl: String = "https://dns.nextdns.io/",
    val customDohProviders: List<CustomDohProviderEntry> = emptyList(),
    val activeCustomDohProviderId: String? = null,
    val proxyDnsViaDoh: Boolean = false,
    val requireVpnKillSwitch: Boolean = false,
    val adTrackerShieldEnabled: Boolean = false,
    val customBlockedDomains: Set<String> = emptySet(),
    val accessControlMode: AccessControlMode = AccessControlMode.BLACKLIST,
    val accessRules: List<AccessControlRule> = emptyList(),
    val domainRoutingRules: List<DomainRoutingRule> = emptyList(),
    val authEnabled: Boolean = false,
    val authUsername: String = "relay",
    val authPassword: String = "",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val materialYouEnabled: Boolean = true,
    val amoledDarkWhenSystem: Boolean = false,
    val refreshRateMode: RefreshRateMode = RefreshRateMode.ADAPTIVE,
    val backpressureBudgetMb: Int = 6,
    val qosEnabled: Boolean = false,
    val throughputProfile: ThroughputProfile = ThroughputProfile.MAX_THROUGHPUT,
    val clientPriorities: Map<String, ClientPriority> = emptyMap(),
    val autoNetworkScanEnabled: Boolean = false,
    val auditLoggingEnabled: Boolean = false,
    val zeroConfigEnabled: Boolean = false,
    val wpadMdnsEnabled: Boolean = false,
    val localProxyHealthMonitorEnabled: Boolean = false,
    val loopbackIsolationEnabled: Boolean = false,
    val appRole: AppRole = AppRole.HOST,
    val wifiDirectSsidSuffix: String = DEFAULT_WIFI_DIRECT_SSID_SUFFIX,
    val wifiDirectPassphrase: String = "",
    val bindOutboundToVpn: Boolean = true,
    val upstreamVpnProxyEnabled: Boolean = false,
    val upstreamVpnHost: String = DEFAULT_UPSTREAM_VPN_HOST,
    val upstreamVpnSocksPort: Int? = null,
    val upstreamVpnHttpPort: Int? = null,
    val lastClientHostIp: String = "",
    val lastClientHttpPort: Int = DEFAULT_HTTP_PORT,
    val lastClientSocksPort: Int = DEFAULT_SOCKS_PORT,
    val lastClientDnsPort: Int = DEFAULT_DNS_PORT,
    val clientUseHttpPort: Boolean = true,
    val clientUseSocksPort: Boolean = true,
    val clientUseDnsPort: Boolean = true,
    val clientMtu: Int = ClientVpnDataSettings.DEFAULT_MTU,
    val clientBypassLan: Boolean = true,
    val clientBlockIpv6Leaks: Boolean = true,
    val clientAutoReconnect: Boolean = true,
    val clientQuicFastFailover: Boolean = true,
    val clientMeteredDataSaver: Boolean = false,
    val clientSessionDataLimitMb: Int = 0,
    val clientSplitTunnelMode: ClientSplitTunnelMode = ClientSplitTunnelMode.OFF,
    val clientSplitTunnelPackages: Set<String> = emptySet(),
    val autoTuningEnabled: Boolean = false,
    val autoTuningGoal: AutoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
    val autoTuneProxyQos: Boolean = true,
    val autoTuneClientVpn: Boolean = true,
    val autoTuneDohProvider: Boolean = true,
    val autoTuneSafetyDiscovery: Boolean = true,
    val autoTuningBaselineRaw: String? = null,
    val dohBackupFailoverEnabled: Boolean = false,
    val dohBackupProvider: DohProvider = DohProvider.QUAD9,
    val idleStandbyMinutes: Int = 0,
    val httpUpstreamPoolMaxTotal: Int = 24,
    val httpUpstreamPoolIdleTtlSec: Int = 20,
    val trustedHotspotAutoHandshakeEnabled: Boolean = false,
    val trustRelayGateDirectHotspots: Boolean = true,
    val trustedHotspots: List<TrustedHotspotRule> = emptyList()
) {
    companion object {
        const val DEFAULT_HTTP_PORT = 8080
        const val DEFAULT_SOCKS_PORT = 1080
        const val DEFAULT_DNS_PORT = 5353
        const val DEFAULT_UPSTREAM_VPN_HOST = "127.0.0.1"
        const val DEFAULT_WIFI_DIRECT_SSID_SUFFIX = "RelayGate"
    }

    val clientPortSelection: ClientPortSelection
        get() = ClientPortSelection(
            useHttp = clientUseHttpPort,
            useSocks = clientUseSocksPort,
            useDns = clientUseDnsPort
        ).normalizedOrDefault()

    val clientDataSettings: ClientVpnDataSettings
        get() = ClientVpnDataSettings(
            mtu = clientMtu.coerceIn(ClientVpnDataSettings.MIN_MTU, ClientVpnDataSettings.MAX_MTU),
            bypassLan = clientBypassLan,
            blockIpv6Leaks = clientBlockIpv6Leaks,
            autoReconnect = clientAutoReconnect,
            quicFastFailover = clientQuicFastFailover,
            meteredDataSaver = clientMeteredDataSaver,
            sessionDataLimitMb = clientSessionDataLimitMb.coerceAtLeast(0),
            splitTunnelMode = clientSplitTunnelMode,
            splitTunnelPackages = clientSplitTunnelPackages
        )

    val hasCustomGatewayPorts: Boolean
        get() = httpPort != DEFAULT_HTTP_PORT ||
            socksPort != DEFAULT_SOCKS_PORT ||
            dnsPort != DEFAULT_DNS_PORT

    val hasUpstreamVpnProxyConfigured: Boolean
        get() = upstreamVpnProxyEnabled &&
            (upstreamVpnSocksPort != null || upstreamVpnHttpPort != null)

    val hasCustomWifiDirectCredentials: Boolean
        get() = wifiDirectSsidSuffix != DEFAULT_WIFI_DIRECT_SSID_SUFFIX ||
            wifiDirectPassphrase.isNotBlank()

    val activeZeroNetFeatureCount: Int
        get() = (if (zeroConfigEnabled) 1 else 0) +
            (if (wpadMdnsEnabled) 1 else 0) +
            (if (localProxyHealthMonitorEnabled) 1 else 0) +
            (if (loopbackIsolationEnabled) 1 else 0)

    val activeAutoTunePermissionsCount: Int
        get() = (if (autoTuneProxyQos) 1 else 0) +
            (if (autoTuneClientVpn) 1 else 0) +
            (if (autoTuneDohProvider) 1 else 0) +
            (if (autoTuneSafetyDiscovery) 1 else 0)

    val activeOptionalFeaturesCount: Int
        get() = activeZeroNetFeatureCount +
            (if (autoTuningEnabled) 1 else 0) +
            (if (dnsEnabled) 1 else 0) +
            (if (proxyDnsViaDoh) 1 else 0) +
            (if (qosEnabled) 1 else 0) +
            (if (autoNetworkScanEnabled) 1 else 0) +
            (if (auditLoggingEnabled) 1 else 0) +
            (if (adTrackerShieldEnabled) 1 else 0) +
            (if (requireVpnKillSwitch) 1 else 0) +
            (if (authEnabled) 1 else 0) +
            (if (upstreamVpnProxyEnabled) 1 else 0) +
            (if (dohBackupFailoverEnabled) 1 else 0) +
            (if (idleStandbyMinutes > 0) 1 else 0)

    val blacklistedRules: List<AccessControlRule>
        get() = accessRules.filter { it.listType == AccessListType.BLACKLIST }

    val whitelistedRules: List<AccessControlRule>
        get() = accessRules.filter { it.listType == AccessListType.WHITELIST }

    val bypassDomainRules: List<DomainRoutingRule>
        get() = domainRoutingRules.filter { it.action == DomainRouteAction.BYPASS }

    val socks5DomainRules: List<DomainRoutingRule>
        get() = domainRoutingRules.filter { it.action == DomainRouteAction.SOCKS5 }

    fun priorityFor(clientIp: String): ClientPriority =
        clientPriorities[clientIp.trim()] ?: ClientPriority.NORMAL

    fun activeCustomDohProvider(): CustomDohProviderEntry? {
        if (dohProvider != DohProvider.CUSTOM) return null
        val id = activeCustomDohProviderId?.trim()?.takeIf { it.isNotEmpty() }
        if (id != null) {
            customDohProviders.firstOrNull { it.id == id }?.let { return it }
        }
        val currentUrl = customDohUrl.trim()
        if (currentUrl.isNotEmpty()) {
            customDohProviders.firstOrNull { it.url.equals(currentUrl, ignoreCase = true) }?.let { return it }
        }
        return null
    }

    fun effectiveDohDisplayName(): String {
        if (dohProvider == DohProvider.CUSTOM) {
            activeCustomDohProvider()?.let { return it.name }
            val host = runCatching { java.net.URI(customDohUrl.trim()).host }.getOrNull()
            return if (!host.isNullOrBlank()) "Custom ($host)" else dohProvider.displayName
        }
        return dohProvider.displayName
    }

    fun effectiveDohUrl(): String {
        return if (dohProvider == DohProvider.CUSTOM) {
            activeCustomDohProvider()?.url?.trim()?.takeIf { it.isNotEmpty() }
                ?: customDohUrl.trim().ifEmpty { DohProvider.CLOUDFLARE.url }
        } else {
            dohProvider.url
        }
    }
}

enum class NetworkDeviceType(val id: String, val label: String) {
    ROUTER("router", "Router"),
    SMARTPHONE("smartphone", "Smartphone"),
    TABLET("tablet", "Tablet"),
    LAPTOP("laptop", "Laptop / PC"),
    SMART_TV("smart_tv", "Smart TV"),
    PRINTER("printer", "Printer"),
    IOT("iot", "IoT Device"),
    SERVER("server", "Server / NAS"),
    UNKNOWN("unknown", "Network Node")
}

enum class SignalStrengthLevel(val label: String, val bars: Int) {
    EXCELLENT("Excellent", 4),
    GOOD("Good", 3),
    FAIR("Fair", 2),
    WEAK("Weak", 1),
    UNKNOWN("Unknown", 0)
}

enum class DiscoverySource(val label: String) {
    PROXY_TRAFFIC("Proxy"),
    LAN_SCAN("LAN Scan"),
    ARP_TABLE("ARP"),
    MDNS("mDNS")
}

@Immutable
data class NetworkScannerState(
    val isRunning: Boolean = false,
    val isScanningNow: Boolean = false,
    val scannedSubnet: String? = null,
    val scanProgress: Float = 0f,
    val lastScanCompletedMillis: Long? = null,
    val discoveredCount: Int = 0,
    val scanCycleCount: Long = 0L,
    val lastStatusMessage: String = "Scanner standby"
)

enum class ClientConnectionStatus(val label: String) {
    ACTIVE("CONNECTED"),
    DISCOVERED("LAN NODE"),
    IDLE("IDLE"),
    BLOCKED("BLOCKED")
}

@Immutable
data class ConnectedClient(
    val ipAddress: String,
    val macAddress: String? = null,
    val activeConnections: Int,
    val totalBytesUp: Long,
    val totalBytesDown: Long,
    val currentUpBps: Long = 0L,
    val currentDownBps: Long = 0L,
    val bandwidthHistory: List<ThroughputSample> = emptyList(),
    val protocols: Set<ProtocolType>,
    val lastHost: String,
    val lastSeenMillis: Long,
    val isBlocked: Boolean = false,
    val isWhitelisted: Boolean = false,
    val colorIndex: Int = 0,
    val priority: ClientPriority = ClientPriority.NORMAL,
    val qosLane: ClientQosLane = ClientQosLane.IDLE,
    val hostname: String? = null,
    val vendorName: String? = null,
    val deviceType: NetworkDeviceType = NetworkDeviceType.UNKNOWN,
    val estimatedSignalDbm: Int? = null,
    val signalStrength: SignalStrengthLevel = SignalStrengthLevel.UNKNOWN,
    val probeLatencyMs: Long? = null,
    val openServiceHints: Set<String> = emptySet(),
    val discoverySource: DiscoverySource = DiscoverySource.PROXY_TRAFFIC
) {
    val connectionStatus: ClientConnectionStatus
        get() = effectiveConnectionStatus(gatewayRunning = true)

    fun effectiveConnectionStatus(gatewayRunning: Boolean): ClientConnectionStatus = when {
        isBlocked -> ClientConnectionStatus.BLOCKED
        gatewayRunning && activeConnections > 0 -> ClientConnectionStatus.ACTIVE
        discoverySource != DiscoverySource.PROXY_TRAFFIC && totalBytes == 0L && protocols.isEmpty() ->
            ClientConnectionStatus.DISCOVERED
        gatewayRunning && (System.currentTimeMillis() - lastSeenMillis) <= 12_000L ->
            ClientConnectionStatus.ACTIVE
        else -> ClientConnectionStatus.IDLE
    }

    val currentTotalBps: Long
        get() = currentUpBps + currentDownBps

    val totalBytes: Long
        get() = totalBytesUp + totalBytesDown
}

@Immutable
data class TrafficLogEntry(
    val id: Long,
    val timestampMillis: Long,
    val clientIp: String,
    val protocol: ProtocolType,
    val target: String,
    val detail: String,
    val status: TrafficStatus,
    val latencyMs: Long? = null,
    val bytesTransferred: Long = 0L
)

@Immutable
data class ThroughputSample(
    val timestampMillis: Long,
    val upBytesPerSec: Long,
    val downBytesPerSec: Long
)

@Immutable
data class GatewayTelemetry(
    val status: GatewayStatus = GatewayStatus.STOPPED,
    val errorMessage: String? = null,
    val startedAtMillis: Long? = null,
    val uptimeSeconds: Long = 0L,
    val httpRunning: Boolean = false,
    val socksRunning: Boolean = false,
    val dnsRunning: Boolean = false,
    val activeConnections: Int = 0,
    val totalBytesUp: Long = 0L,
    val totalBytesDown: Long = 0L,
    val currentUpBps: Long = 0L,
    val currentDownBps: Long = 0L,
    val throughputHistory: List<ThroughputSample> = emptyList(),
    val dnsQueriesTotal: Long = 0L,
    val dnsCacheHits: Long = 0L,
    val dnsCacheEntries: Int = 0,
    val avgDnsLatencyMs: Long = 0L,
    val avgTunnelLatencyMs: Long = 0L,
    val blockedCount: Long = 0L,
    val privacyShieldBlockedCount: Long = 0L,
    val clients: List<ConnectedClient> = emptyList(),
    val logs: List<TrafficLogEntry> = emptyList(),
    val qosSnapshot: QosTelemetrySnapshot = QosTelemetrySnapshot(),
    val httpKeepAliveReusedCount: Long = 0L,
    val httpPoolActiveCount: Int = 0,
    val httpPoolMaxTotal: Int = 24,
    val httpPoolHitRatePercent: Int = 0,
    val httpPoolEvictions: Long = 0L,
    val dohFailoverCount: Long = 0L,
    val activeFailoverDohName: String? = null
)

@Immutable
data class DohLookupResult(
    val domain: String,
    val recordType: String,
    val success: Boolean,
    val answers: List<String> = emptyList(),
    val latencyMs: Long = 0L,
    val fromCache: Boolean = false,
    val providerName: String = "",
    val errorMessage: String? = null
)

@Immutable
data class DohBenchmarkItem(
    val provider: DohProvider,
    val latencyMs: Long?,
    val success: Boolean
)

@Immutable
data class CustomDohBenchmarkItem(
    val providerId: String,
    val latencyMs: Long?,
    val success: Boolean,
    val errorMessage: String? = null
)

enum class SpeedTestPhase(val label: String) {
    IDLE("READY"),
    PING("MEASURING PING"),
    DOWNLOAD("TESTING DOWNLOAD"),
    UPLOAD("TESTING UPLOAD"),
    COMPLETED("COMPLETE"),
    ERROR("FAILED")
}

@Immutable
data class SpeedTestState(
    val isVisible: Boolean = false,
    val phase: SpeedTestPhase = SpeedTestPhase.IDLE,
    val viaGatewayProxy: Boolean = true,
    val routeLabel: String = "Gateway Proxy",
    val progress: Float = 0f,
    val pingMs: Double? = null,
    val jitterMs: Double? = null,
    val currentLiveMbps: Double = 0.0,
    val downloadMbps: Double = 0.0,
    val uploadMbps: Double = 0.0,
    val bytesDownloaded: Long = 0L,
    val bytesUploaded: Long = 0L,
    val downloadSamplesMbps: List<Double> = emptyList(),
    val uploadSamplesMbps: List<Double> = emptyList(),
    val errorMessage: String? = null
) {
    val isRunning: Boolean
        get() = phase == SpeedTestPhase.PING ||
            phase == SpeedTestPhase.DOWNLOAD ||
            phase == SpeedTestPhase.UPLOAD
}

enum class MemoryHealthTier(val label: String) {
    OPTIMAL("Optimal"),
    MODERATE("Warm"),
    PRESSURE("Pressure")
}

enum class BackpressureLevel(val label: String) {
    NORMAL("FLOWING"),
    SOFT_THROTTLE("THROTTLING"),
    HARD_PAUSE("PAUSED")
}

@Immutable
data class MemoryHealthState(
    val usedHeapMb: Int = 0,
    val maxHeapMb: Int = 256,
    val heapUsagePercent: Int = 0,
    val tier: MemoryHealthTier = MemoryHealthTier.OPTIMAL,
    val pooledBuffersAvailable: Int = 0,
    val pooledBuffersInUse: Int = 0,
    val bufferPoolCap: Int = 128,
    val bufferHitRatePercent: Int = 0,
    val smallBuffersAvailable: Int = 0,
    val headerBuffersAvailable: Int = 0,
    val bulkBuffersAvailable: Int = 0,
    val backpressureLevel: BackpressureLevel = BackpressureLevel.NORMAL,
    val inFlightBufferKb: Int = 0,
    val backpressureBudgetKb: Int = 6144,
    val backpressureUtilizationPercent: Int = 0,
    val backpressureThrottleEvents: Long = 0L,
    val backpressurePausedMs: Long = 0L,
    val activeSockets: Int = 0,
    val maxSockets: Int = 448,
    val auditQueuePending: Int = 0,
    val auditQueueCap: Int = 512,
    val dnsCacheEntries: Int = 0,
    val trackedClients: Int = 0,
    val lastTrimTimestampMillis: Long? = null
)

enum class ProxyHealthStatus(val badge: String) {
    STANDBY("STANDBY"),
    CHECKING("PINGING…"),
    HEALTHY("HEALTHY"),
    DEGRADED("DEGRADED"),
    UNREACHABLE("UNREACHABLE")
}

@Immutable
data class ProxyPingSample(
    val timestampMillis: Long,
    val latencyMs: Long,
    val status: ProxyHealthStatus
)

@Immutable
data class LocalProxyHealthState(
    val status: ProxyHealthStatus = ProxyHealthStatus.STANDBY,
    val targetHost: String = "127.0.0.1",
    val targetPort: Int = 8080,
    val latencyMs: Long? = null,
    val samples: List<ProxyPingSample> = emptyList(),
    val consecutiveSuccesses: Int = 0,
    val consecutiveFailures: Int = 0,
    val lastCheckedMillis: Long? = null,
    val autoCheckIntervalSec: Int = 4,
    val isAutoCheckActive: Boolean = false,
    val statusMessage: String = "Start Gateway to begin automatic local proxy health checks.",
    val detectedInterface: String? = null
)

enum class AppRole(val id: String, val label: String) {
    HOST("host", "Host Gateway"),
    CLIENT("client", "Client Mode");

    companion object {
        fun fromId(id: String?): AppRole =
            entries.firstOrNull { it.id == id } ?: HOST
    }
}

enum class WifiDirectHotspotStatus(val label: String) {
    OFF("STANDBY"),
    STARTING("STARTING…"),
    ACTIVE("AP LIVE"),
    ERROR("ERROR")
}

@Immutable
data class WifiDirectHotspotState(
    val status: WifiDirectHotspotStatus = WifiDirectHotspotStatus.OFF,
    val ssid: String? = null,
    val passphrase: String? = null,
    val groupOwnerIp: String = "192.168.49.1",
    val connectedPeerCount: Int = 0,
    val isP2pEnabled: Boolean = true,
    val errorMessage: String? = null
) {
    val isActive: Boolean
        get() = status == WifiDirectHotspotStatus.ACTIVE && !ssid.isNullOrBlank()
}

enum class HostDiscoverySource(val badge: String) {
    UDP_BEACON("BEACON"),
    MDNS("mDNS"),
    GATEWAY_PROBE("GATEWAY"),
    MANUAL("MANUAL")
}

@Immutable
data class ClientPortSelection(
    val useHttp: Boolean = true,
    val useSocks: Boolean = true,
    val useDns: Boolean = true
) {
    val activeCount: Int
        get() = (if (useHttp) 1 else 0) + (if (useSocks) 1 else 0) + (if (useDns) 1 else 0)

    val isValid: Boolean
        get() = activeCount > 0

    val activePortNames: List<String>
        get() = buildList {
            if (useHttp) add("HTTP")
            if (useSocks) add("SOCKS5")
            if (useDns) add("DoH")
        }

    val countBadge: String
        get() = when (activeCount) {
            1 -> "1 PORT"
            2 -> "2 PORTS"
            3 -> "ALL 3 PORTS"
            else -> "0 PORTS"
        }

    val shortLabel: String
        get() = when (activeCount) {
            1 -> "1 Port (${activePortNames.first()})"
            2 -> "2 Ports (${activePortNames.joinToString(" + ")})"
            3 -> "All 3 Ports (HTTP + SOCKS5 + DoH)"
            else -> "No Ports Selected"
        }

    val routingExplanation: String
        get() = when {
            useHttp && useSocks && useDns ->
                "All 3 Ports: Full stack — Android system HTTP/HTTPS proxy, raw TCP via SOCKS5, and encrypted DoH DNS."
            useHttp && useDns && !useSocks ->
                "2 Ports (HTTP + DoH): Fast system HTTP/HTTPS proxy + encrypted DoH DNS without raw TCP TUN overhead."
            useHttp && useSocks && !useDns ->
                "2 Ports (HTTP + SOCKS5): System HTTP/HTTPS proxy + raw TCP via SOCKS5 while keeping native Wi-Fi DNS."
            !useHttp && useSocks && useDns ->
                "2 Ports (SOCKS5 + DoH): Full raw TCP tunnel over SOCKS5 + encrypted DoH DNS without system HTTP proxy."
            useHttp && !useSocks && !useDns ->
                "1 Port (HTTP only): Routes Android system HTTP/HTTPS proxy via Host with minimal overhead and native DNS."
            !useHttp && useSocks && !useDns ->
                "1 Port (SOCKS5 only): Routes public TCP streams via Host SOCKS5 while keeping native Wi-Fi DNS."
            !useHttp && !useSocks && useDns ->
                "1 Port (DoH DNS only): Encrypts device DNS queries via Host DoH while leaving data traffic direct."
            else ->
                "Select at least 1 port to route Client Mode traffic."
        }

    fun normalizedOrDefault(): ClientPortSelection =
        if (isValid) this else ClientPortSelection(useHttp = true, useSocks = true, useDns = true)

    fun withTargetCount(targetCount: Int): ClientPortSelection {
        return when (targetCount.coerceIn(1, 3)) {
            3 -> ClientPortSelection(useHttp = true, useSocks = true, useDns = true)
            2 -> when (activeCount) {
                2 -> this
                1 -> when {
                    useHttp -> ClientPortSelection(useHttp = true, useSocks = false, useDns = true)
                    useSocks -> ClientPortSelection(useHttp = false, useSocks = true, useDns = true)
                    else -> ClientPortSelection(useHttp = true, useSocks = false, useDns = true)
                }
                else -> ClientPortSelection(useHttp = true, useSocks = false, useDns = true)
            }
            else -> when (activeCount) {
                1 -> this
                else -> when {
                    useHttp -> ClientPortSelection(useHttp = true, useSocks = false, useDns = false)
                    useSocks -> ClientPortSelection(useHttp = false, useSocks = true, useDns = false)
                    else -> ClientPortSelection(useHttp = false, useSocks = false, useDns = true)
                }
            }
        }
    }

    fun primaryPortFor(host: DiscoveredRelayHost): Int = when {
        useHttp -> host.httpPort
        useSocks -> host.socksPort
        else -> host.dnsPort
    }

    fun endpointSummary(host: DiscoveredRelayHost): String {
        val parts = buildList {
            if (useHttp) add("HTTP :${host.httpPort}")
            if (useSocks) add("SOCKS5 :${host.socksPort}")
            if (useDns) add("DoH :${host.dnsPort}")
        }
        return if (parts.isEmpty()) host.hostIp else "${host.hostIp} • ${parts.joinToString(" + ")}"
    }
}

@Immutable
data class DiscoveredRelayHost(
    val hostIp: String,
    val httpPort: Int = 8080,
    val socksPort: Int = 1080,
    val dnsPort: Int = 5353,
    val vpnActive: Boolean = false,
    val dohProviderName: String = "DoH",
    val latencyMs: Long = 1L,
    val source: HostDiscoverySource = HostDiscoverySource.GATEWAY_PROBE,
    val verifiedAtMillis: Long = System.currentTimeMillis(),
    val httpRunning: Boolean = true,
    val socksRunning: Boolean = true,
    val dnsRunning: Boolean = true,
    val authRequired: Boolean = false
) {
    val key: String get() = "$hostIp:$httpPort"

    val hasClientModeBlockingIssue: Boolean
        get() = hasBlockingIssueFor(ClientPortSelection())

    val clientCompatibilityWarning: String?
        get() = compatibilityWarningFor(ClientPortSelection())

    fun hasBlockingIssueFor(ports: ClientPortSelection): Boolean {
        val normalized = ports.normalizedOrDefault()
        if (authRequired && (normalized.useHttp || normalized.useSocks)) return true
        val anySelectedRunning = (normalized.useHttp && httpRunning) ||
            (normalized.useSocks && socksRunning) ||
            (normalized.useDns && dnsRunning)
        if (!anySelectedRunning) return true
        if (normalized.useHttp && !httpRunning) return true
        return false
    }

    fun compatibilityWarningFor(ports: ClientPortSelection): String? {
        val normalized = ports.normalizedOrDefault()
        val missingHttp = normalized.useHttp && !httpRunning
        val missingSocks = normalized.useSocks && !socksRunning
        val missingDns = normalized.useDns && !dnsRunning
        val anySelectedRunning = (normalized.useHttp && httpRunning) ||
            (normalized.useSocks && socksRunning) ||
            (normalized.useDns && dnsRunning)

        return when {
            authRequired && (normalized.useHttp || normalized.useSocks) ->
                "Host has Proxy Authentication enabled. Disable Proxy Auth on the Host phone (or switch Client Mode to 1-Port DoH only)."
            !anySelectedRunning -> {
                val missing = buildList {
                    if (missingHttp) add("HTTP")
                    if (missingSocks) add("SOCKS5")
                    if (missingDns) add("Private DNS (DoH)")
                }.joinToString(" + ")
                "Selected Client port${if (normalized.activeCount > 1) "s" else ""} ($missing) ${if (normalized.activeCount > 1) "are" else "is"} OFF on the Host phone. Enable on Host or choose another active port."
            }
            missingHttp ->
                "Host HTTP/HTTPS proxy bridge is disabled. Enable HTTPS & HTTP on the Host phone or uncheck HTTP in Client Port Mode."
            missingSocks && missingDns ->
                "Host has SOCKS5 and Private DNS disabled — raw TCP apps (like Ookla Speedtest :8080) and DoH DNS will not work until enabled on Host."
            missingSocks ->
                "Host SOCKS5 bridge is OFF — native TCP apps (like Ookla Speedtest :8080) require SOCKS5 enabled on the Host (or uncheck SOCKS5 above)."
            missingDns ->
                "Host Private DNS (DoH) bridge is OFF — Client Mode DNS queries require Private DNS enabled on the Host (or uncheck DoH above)."
            else -> null
        }
    }
}

enum class ClientSplitTunnelMode(
    val id: String,
    val label: String,
    val summary: String
) {
    OFF(
        id = "off",
        label = "All Apps",
        summary = "Route every app on this device through the RelayGate Host tunnel."
    ),
    EXCLUDE(
        id = "exclude",
        label = "Exclude Apps",
        summary = "Selected apps bypass the VPN tunnel directly over Wi-Fi (ideal for banking, LAN cast, or local apps)."
    ),
    INCLUDE_ONLY(
        id = "include_only",
        label = "Only Selected",
        summary = "Only the selected apps route through the RelayGate Host; all other apps stay direct."
    );

    companion object {
        fun fromId(id: String?): ClientSplitTunnelMode =
            entries.firstOrNull { it.id == id } ?: OFF
    }
}

@Immutable
data class InstalledAppEntry(
    val packageName: String,
    val appName: String,
    val isSystemApp: Boolean = false
)

enum class ClientTunnelReloadMode {
    NONE,
    IN_PLACE,
    TUN_REBIND
}

enum class ClientVpnLaunchOrigin {
    APP_CONNECT,
    APP_HOT_RELOAD,
    APP_DISCONNECT,
    APP_FLUSH_DNS,
    APP_RESET_STATS,
    SYSTEM_ALWAYS_ON
}

@Immutable
data class ClientVpnDataSettings(
    val mtu: Int = DEFAULT_MTU,
    val bypassLan: Boolean = true,
    val blockIpv6Leaks: Boolean = true,
    val autoReconnect: Boolean = true,
    val quicFastFailover: Boolean = true,
    val meteredDataSaver: Boolean = false,
    val sessionDataLimitMb: Int = 0,
    val splitTunnelMode: ClientSplitTunnelMode = ClientSplitTunnelMode.OFF,
    val splitTunnelPackages: Set<String> = emptySet()
) {
    companion object {
        const val MIN_MTU = 1280
        const val DEFAULT_MTU = 1420
        const val MAX_MTU = 1500
        val MTU_PRESETS = listOf(1280, 1380, 1420, 1500)
        val DATA_LIMIT_PRESETS_MB = listOf(0, 250, 500, 1024, 2048, 5120)

        fun classifyReload(
            prevHost: DiscoveredRelayHost?,
            newHost: DiscoveredRelayHost,
            prevPorts: ClientPortSelection?,
            newPorts: ClientPortSelection,
            prevSettings: ClientVpnDataSettings?,
            newSettings: ClientVpnDataSettings
        ): ClientTunnelReloadMode {
            if (prevHost == null || prevPorts == null || prevSettings == null) {
                return ClientTunnelReloadMode.TUN_REBIND
            }
            val normPrevPorts = prevPorts.normalizedOrDefault()
            val normNewPorts = newPorts.normalizedOrDefault()
            val hostOrPortsChanged = prevHost.hostIp != newHost.hostIp ||
                prevHost.httpPort != newHost.httpPort ||
                prevHost.socksPort != newHost.socksPort ||
                prevHost.dnsPort != newHost.dnsPort ||
                normPrevPorts != normNewPorts
            if (hostOrPortsChanged) return ClientTunnelReloadMode.TUN_REBIND

            val tunStructuralChanged = prevSettings.normalizedMtu != newSettings.normalizedMtu ||
                prevSettings.bypassLan != newSettings.bypassLan ||
                prevSettings.blockIpv6Leaks != newSettings.blockIpv6Leaks ||
                prevSettings.meteredDataSaver != newSettings.meteredDataSaver ||
                prevSettings.splitTunnelMode != newSettings.splitTunnelMode ||
                prevSettings.splitTunnelPackages != newSettings.splitTunnelPackages
            if (tunStructuralChanged) return ClientTunnelReloadMode.TUN_REBIND

            val inPlaceChanged = prevSettings.autoReconnect != newSettings.autoReconnect ||
                prevSettings.quicFastFailover != newSettings.quicFastFailover ||
                prevSettings.sessionDataLimitMb != newSettings.sessionDataLimitMb
            return if (inPlaceChanged) ClientTunnelReloadMode.IN_PLACE else ClientTunnelReloadMode.NONE
        }
    }

    val normalizedMtu: Int
        get() = mtu.coerceIn(MIN_MTU, MAX_MTU)

    fun effectiveTcpMss(): Int = (normalizedMtu - 40).coerceIn(536, 1460)

    val hasSessionDataLimit: Boolean
        get() = sessionDataLimitMb > 0

    val sessionDataLimitBytes: Long
        get() = sessionDataLimitMb.coerceAtLeast(0).toLong() * 1024L * 1024L

    fun dataLimitProgress(totalBytes: Long): Float {
        if (!hasSessionDataLimit) return 0f
        val limit = sessionDataLimitBytes.coerceAtLeast(1L)
        return (totalBytes.coerceAtLeast(0L).toDouble() / limit.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun isDataLimitExceeded(totalBytes: Long): Boolean =
        hasSessionDataLimit && totalBytes >= sessionDataLimitBytes

    fun sanitizedPackages(selfPackageName: String): Set<String> =
        splitTunnelPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != selfPackageName }
            .toSet()

    fun effectiveSplitTunnelMode(selfPackageName: String): ClientSplitTunnelMode {
        val pkgs = sanitizedPackages(selfPackageName)
        return when (splitTunnelMode) {
            ClientSplitTunnelMode.OFF -> ClientSplitTunnelMode.OFF
            ClientSplitTunnelMode.EXCLUDE -> if (pkgs.isEmpty()) ClientSplitTunnelMode.OFF else ClientSplitTunnelMode.EXCLUDE
            ClientSplitTunnelMode.INCLUDE_ONLY -> if (pkgs.isEmpty()) ClientSplitTunnelMode.OFF else ClientSplitTunnelMode.INCLUDE_ONLY
        }
    }

    /**
     * Resolves effective tunnel policy when Android System Always-On VPN or Lockdown
     * ("Block connections without VPN") is active, without mutating saved user preferences.
     */
    fun resolveEffectiveForSystem(
        isAlwaysOn: Boolean,
        isLockdownEnabled: Boolean
    ): ClientVpnDataSettings {
        if (!isAlwaysOn && !isLockdownEnabled) return this
        return if (isLockdownEnabled) {
            copy(
                bypassLan = false,
                blockIpv6Leaks = true,
                autoReconnect = true,
                sessionDataLimitMb = 0,
                splitTunnelMode = ClientSplitTunnelMode.OFF,
                splitTunnelPackages = emptySet()
            )
        } else {
            copy(autoReconnect = true)
        }
    }
}

enum class ClientTunnelStatus(val label: String) {
    DISCONNECTED("DISCONNECTED"),
    DISCOVERING("SCANNING…"),
    CONNECTING("CONNECTING…"),
    RECONNECTING("RECONNECTING…"),
    CONNECTED("TUNNEL ACTIVE"),
    ERROR("ERROR")
}

@Immutable
data class ClientTunnelState(
    val status: ClientTunnelStatus = ClientTunnelStatus.DISCONNECTED,
    val isScanning: Boolean = false,
    val discoveredHosts: List<DiscoveredRelayHost> = emptyList(),
    val selectedHost: DiscoveredRelayHost? = null,
    val activeHost: DiscoveredRelayHost? = null,
    val activePorts: ClientPortSelection = ClientPortSelection(),
    val tunnelBytesUp: Long = 0L,
    val tunnelBytesDown: Long = 0L,
    val currentUpBps: Long = 0L,
    val currentDownBps: Long = 0L,
    val peakUpBps: Long = 0L,
    val peakDownBps: Long = 0L,
    val throughputHistory: List<ThroughputSample> = emptyList(),
    val dnsQueriesForwarded: Long = 0L,
    val dnsCacheHits: Long = 0L,
    val dnsCacheEntries: Int = 0,
    val tcpStreamsForwarded: Long = 0L,
    val activeTcpSessions: Int = 0,
    val ipv6PacketsBlocked: Long = 0L,
    val quicPacketsRejected: Long = 0L,
    val hostLatencyMs: Long? = null,
    val reconnectAttempts: Int = 0,
    val activeMtu: Int = ClientVpnDataSettings.DEFAULT_MTU,
    val bypassLanActive: Boolean = true,
    val ipv6ProtectionActive: Boolean = true,
    val meteredDataSaverActive: Boolean = false,
    val sessionDataLimitMb: Int = 0,
    val dataLimitReached: Boolean = false,
    val appliedSplitTunnelMode: ClientSplitTunnelMode = ClientSplitTunnelMode.OFF,
    val appliedSplitTunnelCount: Int = 0,
    val isAlwaysOn: Boolean = false,
    val isLockdownEnabled: Boolean = false,
    val lockdownRulesEnforced: Boolean = false,
    val isWaitingForHost: Boolean = false,
    val autoConnectWatchActive: Boolean = false,
    val uptimeSeconds: Long = 0L,
    val statusDetail: String = "Join the Host phone's Wi-Fi Direct or Hotspot, then tap Connect.",
    val errorMessage: String? = null
) {
    val isConnected: Boolean
        get() = status == ClientTunnelStatus.CONNECTED

    val isReconnecting: Boolean
        get() = status == ClientTunnelStatus.RECONNECTING

    val totalSessionBytes: Long
        get() = tunnelBytesUp + tunnelBytesDown
}

enum class VpnProtectionState(val badge: String) {
    PROTECTED("VPN PROTECTED"),
    FALLBACK_UNPROTECTED("VPN DROPPED • NORMAL NET"),
    KILL_SWITCH_BLOCKING("KILL SWITCH BLOCKING"),
    IDLE_NO_VPN("NO VPN ACTIVE")
}

enum class HotspotSourceType(val label: String) {
    WIFI_DIRECT_AP("Wi-Fi Direct AP"),
    SYSTEM_HOTSPOT("System Hotspot"),
    USB_TETHER("USB Tether"),
    WIFI_LAN_ONLY("Wi-Fi LAN Only"),
    NONE("No Hotspot AP")
}

@Immutable
data class HotspotTopologySnapshot(
    val vpnProtectionState: VpnProtectionState = VpnProtectionState.IDLE_NO_VPN,
    val activeHotspotSource: HotspotSourceType = HotspotSourceType.NONE,
    val hotspotInterfaceName: String? = null,
    val resolvedGatewayIp: String = "192.168.49.1",
    val vpnInterfaceName: String? = null,
    val upstreamTransport: String = "Checking…",
    val wpadMdnsActive: Boolean = false,
    val udpBeaconActive: Boolean = false,
    val pacEndpointActive: Boolean = false,
    val vpnDropTimestampMillis: Long? = null,
    val vpnDropCount: Int = 0,
    val lastUpdatedMillis: Long = System.currentTimeMillis()
) {
    val hasActiveHotspotAp: Boolean
        get() = activeHotspotSource == HotspotSourceType.WIFI_DIRECT_AP ||
            activeHotspotSource == HotspotSourceType.SYSTEM_HOTSPOT ||
            activeHotspotSource == HotspotSourceType.USB_TETHER
}

enum class DiagnosticStageStatus {
    PENDING,
    RUNNING,
    PASS,
    WARN,
    FAIL
}

enum class DiagnosticStageId(val stepNumber: Int, val defaultTitle: String) {
    VPN_TUNNEL(1, "External VPN & Outbound Pinning"),
    HOTSPOT_AP(2, "Hotspot / Wi-Fi Direct AP"),
    LOCAL_PROXY(3, "Local Proxy & Loopback Isolation"),
    DISCOVERY_STACK(4, "PAC / WPAD / Beacon Discovery"),
    PROXIED_EGRESS(5, "Live Proxied Egress & DoH"),
    CLIENT_TRAFFIC(6, "Connected Guest Verification")
}

enum class DiagnosticFixAction(val buttonLabel: String) {
    START_GATEWAY("Start Gateway"),
    START_WIFI_DIRECT("Start Wi-Fi Direct"),
    OPEN_HOTSPOT_SETTINGS("Hotspot Settings"),
    ENABLE_VPN_PINNING("Pin to VPN"),
    ENABLE_WPAD_DISCOVERY("Enable Discovery"),
    DISABLE_KILL_SWITCH("Warn-Only Mode"),
    RECHECK_VPN("Re-Check VPN")
}

@Immutable
data class DiagnosticStageResult(
    val stageId: DiagnosticStageId,
    val title: String = stageId.defaultTitle,
    val status: DiagnosticStageStatus = DiagnosticStageStatus.PENDING,
    val summary: String = "Ready to verify",
    val latencyMs: Long? = null,
    val fixAction: DiagnosticFixAction? = null
)

enum class DiagnosticOverallVerdict(val badge: String) {
    IDLE("READY TO TEST"),
    RUNNING("VERIFYING…"),
    READY("VPN HOTSPOT READY"),
    WARNING_UNPROTECTED("WARNING • NORMAL NET"),
    ACTION_REQUIRED("ACTION REQUIRED")
}

@Immutable
data class ZeroConfigDiagnosticSuiteState(
    val isRunning: Boolean = false,
    val startedAtMillis: Long? = null,
    val completedAtMillis: Long? = null,
    val overallVerdict: DiagnosticOverallVerdict = DiagnosticOverallVerdict.IDLE,
    val stages: List<DiagnosticStageResult> = DiagnosticStageId.entries.map {
        DiagnosticStageResult(stageId = it)
    }
)

enum class VpnDetectionSource(val label: String) {
    CONNECTIVITY_MANAGER("ConnectivityManager"),
    NETWORK_INTERFACE("OS Interface")
}

@Immutable
data class DetectedVpnInterface(
    val interfaceName: String,
    val addresses: List<String> = emptyList(),
    val dnsServers: List<String> = emptyList(),
    val mtu: Int = 0,
    val source: VpnDetectionSource = VpnDetectionSource.CONNECTIVITY_MANAGER,
    val isValidatedInternet: Boolean = false,
    val underlyingTransports: List<String> = emptyList()
)

enum class TetheringChannelType(val label: String, val priority: Int) {
    WIFI_DIRECT_AP("Wi-Fi Direct AP", 0),
    WIFI_HOTSPOT("Wi-Fi Hotspot (SoftAP)", 1),
    USB_TETHER("USB Tethering", 2),
    BLUETOOTH_TETHER("Bluetooth Tethering", 3),
    ETHERNET_TETHER("Ethernet Tethering", 4),
    WIFI_LAN("Wi-Fi LAN Only", 5),
    NONE("No Tethering Active", 6);

    val isDedicatedHotspotOrTether: Boolean
        get() = this == WIFI_DIRECT_AP ||
            this == WIFI_HOTSPOT ||
            this == USB_TETHER ||
            this == BLUETOOTH_TETHER ||
            this == ETHERNET_TETHER
}

enum class WifiHotspotApState(val label: String) {
    DISABLED("Disabled"),
    ENABLING("Enabling…"),
    ENABLED("Active"),
    DISABLING("Disabling…"),
    FAILED("Failed"),
    UNKNOWN("Unknown")
}

@Immutable
data class DetectedTetheringInterface(
    val interfaceName: String,
    val ipAddress: String,
    val prefixLength: Int = 24,
    val channelType: TetheringChannelType,
    val isTetherBroadcastConfirmed: Boolean = false
)

enum class AutoDetectEngineStatus(val label: String) {
    STOPPED("STOPPED"),
    SCANNING("SCANNING…"),
    ACTIVE("MONITORING"),
    ERROR("ERROR")
}

@Immutable
data class AutoDetectScanResult(
    val engineStatus: AutoDetectEngineStatus = AutoDetectEngineStatus.STOPPED,
    val scanCount: Long = 0L,
    val lastScanTimestampMillis: Long = 0L,
    val lastScanDurationMs: Long = 0L,
    val activeVpnInterfaces: List<DetectedVpnInterface> = emptyList(),
    val primaryVpnInterface: DetectedVpnInterface? = null,
    val wifiApState: WifiHotspotApState = WifiHotspotApState.UNKNOWN,
    val tetheredInterfaceNames: Set<String> = emptySet(),
    val activeTetheringInterfaces: List<DetectedTetheringInterface> = emptyList(),
    val primaryTetheringInterface: DetectedTetheringInterface? = null,
    val primaryTetheringChannel: TetheringChannelType = TetheringChannelType.NONE,
    val isVpnActive: Boolean = false,
    val isTetheringActive: Boolean = false,
    val isZeroConfigReady: Boolean = false,
    val readinessSummary: String = "Auto-Detect Engine standby",
    val lastTriggerReason: String = "init",
    val topologySnapshot: HotspotTopologySnapshot = HotspotTopologySnapshot()
)

@Immutable
data class UpstreamVpnProbeState(
    val isTesting: Boolean = false,
    val hasTested: Boolean = false,
    val socksReachable: Boolean? = null,
    val socksLatencyMs: Long? = null,
    val httpReachable: Boolean? = null,
    val httpLatencyMs: Long? = null,
    val summary: String = ""
)

@Immutable
data class SpeedtestBypassPreset(
    val id: String,
    val label: String,
    val domains: List<String>,
    val note: String
)

@Immutable
data class ServiceReachabilityItem(
    val serviceName: String,
    val host: String,
    val port: Int,
    val reachable: Boolean,
    val latencyMs: Long? = null,
    val detail: String = "",
    val suggestedPresetId: String? = null
)

@Immutable
data class ServiceReachabilityState(
    val isTesting: Boolean = false,
    val hasTested: Boolean = false,
    val items: List<ServiceReachabilityItem> = emptyList(),
    val summary: String = ""
)

enum class AutoTuningGoal(
    val id: String,
    val label: String,
    val shortLabel: String,
    val summary: String
) {
    MAX_SPEED_LATENCY(
        id = "max_speed_latency",
        label = "Max Speed & Latency",
        shortLabel = "MAX SPEED",
        summary = "Prioritizes 256 KB TCP windows, expanded relay buffers, MTU 1420, and the lowest-latency DoH resolver."
    ),
    BALANCED(
        id = "balanced",
        label = "Balanced Speed & Stability",
        shortLabel = "BALANCED",
        summary = "Balances high throughput with proactive jitter protection, moderate RAM buffers, and fast DoH."
    ),
    STABILITY_FIRST(
        id = "stability_first",
        label = "Stability First",
        shortLabel = "STABLE",
        summary = "Favors resilient buffers, defensive MTU 1380/1280 clamping under jitter, strict VPN pinning, and persistent reconnect."
    );

    companion object {
        fun fromId(id: String?): AutoTuningGoal =
            entries.firstOrNull { it.id == id } ?: MAX_SPEED_LATENCY
    }
}

enum class AutoTuneDomain(val label: String) {
    PROXY_QOS("Proxy & QoS"),
    CLIENT_VPN("Client VPN"),
    DOH_DNS("DoH Resolver"),
    SAFETY_DISCOVERY("Safety & Health")
}

@Immutable
data class AutoTuneDecisionEntry(
    val id: Long,
    val timestampMillis: Long,
    val domain: AutoTuneDomain,
    val changeSummary: String,
    val reason: String
)

@Immutable
data class AutoTuningStatusState(
    val enabled: Boolean = false,
    val goal: AutoTuningGoal = AutoTuningGoal.MAX_SPEED_LATENCY,
    val isEvaluating: Boolean = false,
    val hasBaselineSnapshot: Boolean = false,
    val lastEvaluatedMillis: Long? = null,
    val lastAppliedMillis: Long? = null,
    val totalAdjustmentsApplied: Int = 0,
    val activeDiffSummary: List<String> = emptyList(),
    val statusSummary: String = "Off (Manual settings active)",
    val decisionLog: List<AutoTuneDecisionEntry> = emptyList(),
    val recommendedIntervalMs: Long = 25_000L,
    val httpPoolStatusLabel: String = "",
    val dohBackupSummary: String = ""
)

@Immutable
data class AutoTuningBaselineSnapshot(
    val qosEnabled: Boolean,
    val throughputProfile: ThroughputProfile,
    val backpressureBudgetMb: Int,
    val dohProvider: DohProvider,
    val customDohUrl: String,
    val activeCustomDohProviderId: String?,
    val proxyDnsViaDoh: Boolean,
    val dnsEnabled: Boolean,
    val bindOutboundToVpn: Boolean,
    val requireVpnKillSwitch: Boolean,
    val zeroConfigEnabled: Boolean,
    val localProxyHealthMonitorEnabled: Boolean,
    val clientMtu: Int,
    val clientBypassLan: Boolean,
    val clientAutoReconnect: Boolean,
    val clientQuicFastFailover: Boolean,
    val clientMeteredDataSaver: Boolean,
    val httpUpstreamPoolMaxTotal: Int = 24,
    val httpUpstreamPoolIdleTtlSec: Int = 20,
    val dohBackupFailoverEnabled: Boolean = false,
    val dohBackupProvider: DohProvider = DohProvider.QUAD9
) {
    fun restoreOnto(config: GatewayConfig): GatewayConfig = config.copy(
        qosEnabled = qosEnabled,
        throughputProfile = throughputProfile,
        backpressureBudgetMb = backpressureBudgetMb.coerceIn(1, 16),
        dohProvider = dohProvider,
        customDohUrl = customDohUrl,
        activeCustomDohProviderId = activeCustomDohProviderId,
        proxyDnsViaDoh = proxyDnsViaDoh,
        dnsEnabled = dnsEnabled,
        bindOutboundToVpn = bindOutboundToVpn,
        requireVpnKillSwitch = requireVpnKillSwitch,
        zeroConfigEnabled = zeroConfigEnabled,
        localProxyHealthMonitorEnabled = localProxyHealthMonitorEnabled,
        clientMtu = clientMtu.coerceIn(ClientVpnDataSettings.MIN_MTU, ClientVpnDataSettings.MAX_MTU),
        clientBypassLan = clientBypassLan,
        clientAutoReconnect = clientAutoReconnect,
        clientQuicFastFailover = clientQuicFastFailover,
        clientMeteredDataSaver = clientMeteredDataSaver,
        httpUpstreamPoolMaxTotal = httpUpstreamPoolMaxTotal.coerceIn(4, 128),
        httpUpstreamPoolIdleTtlSec = httpUpstreamPoolIdleTtlSec.coerceIn(2, 120),
        dohBackupFailoverEnabled = dohBackupFailoverEnabled,
        dohBackupProvider = dohBackupProvider.takeIf { it != DohProvider.CUSTOM } ?: DohProvider.QUAD9
    )

    fun serialize(): String = listOf(
        "qosEnabled=$qosEnabled",
        "throughputProfile=${throughputProfile.id}",
        "backpressureBudgetMb=$backpressureBudgetMb",
        "dohProvider=${dohProvider.id}",
        "customDohUrl=${customDohUrl.replace("\n", "").replace("\r", "")}",
        "activeCustomDohProviderId=${activeCustomDohProviderId.orEmpty().replace("\n", "").replace("\r", "")}",
        "proxyDnsViaDoh=$proxyDnsViaDoh",
        "dnsEnabled=$dnsEnabled",
        "bindOutboundToVpn=$bindOutboundToVpn",
        "requireVpnKillSwitch=$requireVpnKillSwitch",
        "zeroConfigEnabled=$zeroConfigEnabled",
        "localProxyHealthMonitorEnabled=$localProxyHealthMonitorEnabled",
        "clientMtu=$clientMtu",
        "clientBypassLan=$clientBypassLan",
        "clientAutoReconnect=$clientAutoReconnect",
        "clientQuicFastFailover=$clientQuicFastFailover",
        "clientMeteredDataSaver=$clientMeteredDataSaver",
        "httpUpstreamPoolMaxTotal=$httpUpstreamPoolMaxTotal",
        "httpUpstreamPoolIdleTtlSec=$httpUpstreamPoolIdleTtlSec",
        "dohBackupFailoverEnabled=$dohBackupFailoverEnabled",
        "dohBackupProvider=${dohBackupProvider.id}"
    ).joinToString("\n")

    companion object {
        fun fromConfig(config: GatewayConfig): AutoTuningBaselineSnapshot = AutoTuningBaselineSnapshot(
            qosEnabled = config.qosEnabled,
            throughputProfile = config.throughputProfile,
            backpressureBudgetMb = config.backpressureBudgetMb,
            dohProvider = config.dohProvider,
            customDohUrl = config.customDohUrl,
            activeCustomDohProviderId = config.activeCustomDohProviderId,
            proxyDnsViaDoh = config.proxyDnsViaDoh,
            dnsEnabled = config.dnsEnabled,
            bindOutboundToVpn = config.bindOutboundToVpn,
            requireVpnKillSwitch = config.requireVpnKillSwitch,
            zeroConfigEnabled = config.zeroConfigEnabled,
            localProxyHealthMonitorEnabled = config.localProxyHealthMonitorEnabled,
            clientMtu = config.clientMtu,
            clientBypassLan = config.clientBypassLan,
            clientAutoReconnect = config.clientAutoReconnect,
            clientQuicFastFailover = config.clientQuicFastFailover,
            clientMeteredDataSaver = config.clientMeteredDataSaver,
            httpUpstreamPoolMaxTotal = config.httpUpstreamPoolMaxTotal,
            httpUpstreamPoolIdleTtlSec = config.httpUpstreamPoolIdleTtlSec,
            dohBackupFailoverEnabled = config.dohBackupFailoverEnabled,
            dohBackupProvider = config.dohBackupProvider
        )

        fun deserialize(raw: String?): AutoTuningBaselineSnapshot? {
            if (raw.isNullOrBlank()) return null
            val map = mutableMapOf<String, String>()
            raw.lineSequence().forEach { line ->
                val eq = line.indexOf('=')
                if (eq > 0) {
                    val key = line.substring(0, eq).trim()
                    val value = line.substring(eq + 1).trim()
                    map[key] = value
                }
            }
            if (!map.containsKey("throughputProfile") || !map.containsKey("clientMtu")) {
                return null
            }
            val defaults = GatewayConfig()
            return AutoTuningBaselineSnapshot(
                qosEnabled = map["qosEnabled"]?.toBooleanStrictOrNull() ?: defaults.qosEnabled,
                throughputProfile = ThroughputProfile.fromId(map["throughputProfile"]),
                backpressureBudgetMb = (map["backpressureBudgetMb"]?.toIntOrNull() ?: defaults.backpressureBudgetMb)
                    .coerceIn(1, 16),
                dohProvider = DohProvider.fromId(map["dohProvider"]),
                customDohUrl = map["customDohUrl"].orEmpty().ifBlank { defaults.customDohUrl },
                activeCustomDohProviderId = map["activeCustomDohProviderId"]?.takeIf { it.isNotBlank() },
                proxyDnsViaDoh = map["proxyDnsViaDoh"]?.toBooleanStrictOrNull() ?: defaults.proxyDnsViaDoh,
                dnsEnabled = map["dnsEnabled"]?.toBooleanStrictOrNull() ?: defaults.dnsEnabled,
                bindOutboundToVpn = map["bindOutboundToVpn"]?.toBooleanStrictOrNull() ?: defaults.bindOutboundToVpn,
                requireVpnKillSwitch = map["requireVpnKillSwitch"]?.toBooleanStrictOrNull() ?: defaults.requireVpnKillSwitch,
                zeroConfigEnabled = map["zeroConfigEnabled"]?.toBooleanStrictOrNull() ?: defaults.zeroConfigEnabled,
                localProxyHealthMonitorEnabled = map["localProxyHealthMonitorEnabled"]?.toBooleanStrictOrNull()
                    ?: defaults.localProxyHealthMonitorEnabled,
                clientMtu = (map["clientMtu"]?.toIntOrNull() ?: defaults.clientMtu)
                    .coerceIn(ClientVpnDataSettings.MIN_MTU, ClientVpnDataSettings.MAX_MTU),
                clientBypassLan = map["clientBypassLan"]?.toBooleanStrictOrNull() ?: defaults.clientBypassLan,
                clientAutoReconnect = map["clientAutoReconnect"]?.toBooleanStrictOrNull() ?: defaults.clientAutoReconnect,
                clientQuicFastFailover = map["clientQuicFastFailover"]?.toBooleanStrictOrNull()
                    ?: defaults.clientQuicFastFailover,
                clientMeteredDataSaver = map["clientMeteredDataSaver"]?.toBooleanStrictOrNull()
                    ?: defaults.clientMeteredDataSaver,
                httpUpstreamPoolMaxTotal = (map["httpUpstreamPoolMaxTotal"]?.toIntOrNull()
                    ?: defaults.httpUpstreamPoolMaxTotal).coerceIn(4, 128),
                httpUpstreamPoolIdleTtlSec = (map["httpUpstreamPoolIdleTtlSec"]?.toIntOrNull()
                    ?: defaults.httpUpstreamPoolIdleTtlSec).coerceIn(2, 120),
                dohBackupFailoverEnabled = map["dohBackupFailoverEnabled"]?.toBooleanStrictOrNull()
                    ?: defaults.dohBackupFailoverEnabled,
                dohBackupProvider = DohProvider.fromId(map["dohBackupProvider"])
                    .takeIf { it != DohProvider.CUSTOM } ?: defaults.dohBackupProvider
            )
        }
    }
}

@Immutable
data class TrustedHotspotRule(
    val ssid: String,
    val bssid: String? = null,
    val preferredHostIp: String? = null,
    val note: String = ""
) {
    val normalizedSsid: String
        get() = ssid.trim()

    val normalizedBssid: String?
        get() = bssid?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }

    val key: String
        get() = "${normalizedSsid.lowercase()}|${normalizedBssid.orEmpty()}"
}

enum class TrustedHotspotServiceStatus(val badge: String) {
    STOPPED("OFF"),
    SCANNING("SCANNING"),
    MATCHED("MATCHED"),
    HANDSHAKING("HANDSHAKE…"),
    CONNECTED("CONNECTED"),
    NEEDS_VPN_CONSENT("VPN APPROVAL"),
    PAUSED_HOST_ACTIVE("HOST ACTIVE")
}

@Immutable
data class ObservedWifiNetwork(
    val ssid: String,
    val bssid: String? = null,
    val rssiDbm: Int = -100,
    val frequencyMhz: Int = 0,
    val isTrusted: Boolean = false,
    val isCurrentlyConnected: Boolean = false
)

@Immutable
data class TrustedHotspotScannerState(
    val status: TrustedHotspotServiceStatus = TrustedHotspotServiceStatus.STOPPED,
    val isEnabled: Boolean = false,
    val hasWifiScanPermission: Boolean = false,
    val hasVpnConsent: Boolean = false,
    val isWifiEnabled: Boolean = true,
    val currentConnectedSsid: String? = null,
    val currentConnectedBssid: String? = null,
    val matchedHotspotSsid: String? = null,
    val discoveredHostIp: String? = null,
    val nearbyTrustedCount: Int = 0,
    val nearbyTotalCount: Int = 0,
    val nearbyNetworks: List<ObservedWifiNetwork> = emptyList(),
    val scanCount: Long = 0L,
    val lastScanMillis: Long? = null,
    val lastHandshakeMillis: Long? = null,
    val statusMessage: String = "Auto-Handshake is OFF. Turn on in Settings to scan for trusted hotspots."
)
