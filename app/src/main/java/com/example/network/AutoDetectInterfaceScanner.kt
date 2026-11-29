package com.example.network

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.os.Build
import com.example.model.AutoDetectEngineStatus
import com.example.model.AutoDetectScanResult
import com.example.model.DetectedTetheringInterface
import com.example.model.DetectedVpnInterface
import com.example.model.GatewayConfig
import com.example.model.InterfaceKind
import com.example.model.NetworkInterfaceInfo
import com.example.model.TetheringChannelType
import com.example.model.VpnDetectionSource
import com.example.model.VpnStatusInfo
import com.example.model.WifiDirectHotspotState
import com.example.model.WifiHotspotApState
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * High-performance scanner and classifier for active VPN tunnel interfaces and local network
 * tethering states.
 *
 * Optimizations:
 * - Zero-IPC cached path ([scanFromCache]) powered directly by `ConnectivityManager.NetworkCallback`
 *   events, eliminating deprecated `allNetworks` Binder IPC storms.
 * - Single-pass network inspection when falling back to [scanSystem].
 * - Prefix-first string filtering on OS network interfaces before invoking JNI/ioctl syscalls
 *   (`isUp`, `isLoopback`, `mtu`, `interfaceAddresses`), skipping cellular/dummy/tunnel noise.
 * - Optional OS interface snapshot reuse for config-only triggers (0 syscalls).
 */
object AutoDetectInterfaceScanner {

    /** Standard Android WifiManager hidden AP state codes (android.net.wifi.WIFI_AP_STATE_CHANGED). */
    const val WIFI_AP_STATE_DISABLING = 10
    const val WIFI_AP_STATE_DISABLED = 11
    const val WIFI_AP_STATE_ENABLING = 12
    const val WIFI_AP_STATE_ENABLED = 13
    const val WIFI_AP_STATE_FAILED = 14

    data class CachedNetworkEntry(
        val capabilities: NetworkCapabilities? = null,
        val linkProperties: LinkProperties? = null
    )

    data class OsInterfaceSnapshot(
        val vpnInterfaces: List<DetectedVpnInterface>,
        val tetheringInterfaces: List<DetectedTetheringInterface>,
        val capturedAtMillis: Long = System.currentTimeMillis()
    )

    private val VPN_INTERFACE_PREFIXES = arrayOf(
        "tun",
        "wg",
        "wireguard",
        "ppp",
        "ipsec",
        "tailscale",
        "utun"
    )

    private val IGNORED_LOCAL_PREFIXES = arrayOf(
        "rmnet",
        "r_rmnet",
        "ccmni",
        "dummy",
        "lo",
        "v4-",
        "clat",
        "sit",
        "ip6tnl",
        "ip_vti",
        "ip6_vti",
        "gre",
        "erspan"
    )

    fun parseWifiApStateCode(rawState: Int): WifiHotspotApState = when (rawState) {
        WIFI_AP_STATE_DISABLING -> WifiHotspotApState.DISABLING
        WIFI_AP_STATE_DISABLED -> WifiHotspotApState.DISABLED
        WIFI_AP_STATE_ENABLING -> WifiHotspotApState.ENABLING
        WIFI_AP_STATE_ENABLED -> WifiHotspotApState.ENABLED
        WIFI_AP_STATE_FAILED -> WifiHotspotApState.FAILED
        else -> WifiHotspotApState.UNKNOWN
    }

    fun isVpnInterfaceName(name: String): Boolean {
        val lower = name.trim().lowercase()
        if (lower.isEmpty()) return false
        for (prefix in VPN_INTERFACE_PREFIXES) {
            if (lower.startsWith(prefix)) return true
        }
        return false
    }

    internal fun isIgnoredOsInterfaceName(lowerName: String): Boolean {
        if (lowerName.isEmpty()) return true
        for (prefix in IGNORED_LOCAL_PREFIXES) {
            if (lowerName.startsWith(prefix)) return true
        }
        return false
    }

    fun classifyTetheringChannel(
        interfaceName: String,
        ipAddress: String,
        upstreamWifiInterfaceLower: String? = null,
        tetheredInterfacesLower: Set<String> = emptySet()
    ): TetheringChannelType {
        val lower = interfaceName.trim().lowercase()
        if (lower.isEmpty() || ipAddress.isBlank()) return TetheringChannelType.NONE

        val isBroadcastTethered = lower in tetheredInterfacesLower

        if (lower.startsWith("p2p") || ipAddress.startsWith("192.168.49.")) {
            return TetheringChannelType.WIFI_DIRECT_AP
        }

        if (lower.startsWith("bt-pan") || lower.startsWith("bnep")) {
            return TetheringChannelType.BLUETOOTH_TETHER
        }

        if (lower.startsWith("rndis") || lower.startsWith("usb") || lower.startsWith("ncm")) {
            return TetheringChannelType.USB_TETHER
        }

        if (lower.startsWith("ap") ||
            lower.startsWith("swlan") ||
            lower.startsWith("softap") ||
            lower.startsWith("wlan_ap") ||
            ipAddress.startsWith("192.168.43.") ||
            ipAddress.startsWith("192.168.137.")
        ) {
            return TetheringChannelType.WIFI_HOTSPOT
        }

        if (lower.startsWith("wlan")) {
            if (isBroadcastTethered) return TetheringChannelType.WIFI_HOTSPOT
            val isSecondaryWlan = if (!upstreamWifiInterfaceLower.isNullOrBlank()) {
                lower != upstreamWifiInterfaceLower
            } else {
                lower != "wlan0"
            }
            val looksLikeSoftApGateway = ipAddress.endsWith(".1") &&
                (ipAddress.startsWith("192.168.") || ipAddress.startsWith("10."))
            return if (isSecondaryWlan || (upstreamWifiInterfaceLower == null && looksLikeSoftApGateway)) {
                TetheringChannelType.WIFI_HOTSPOT
            } else {
                TetheringChannelType.WIFI_LAN
            }
        }

        if (lower.startsWith("eth")) {
            return TetheringChannelType.ETHERNET_TETHER
        }

        if (isBroadcastTethered) {
            return TetheringChannelType.WIFI_HOTSPOT
        }

        return TetheringChannelType.NONE
    }

    /**
     * Zero-Binder-IPC fast path: computes a full [AutoDetectScanResult] from in-memory
     * `NetworkCallback` entries and an optional cached [OsInterfaceSnapshot].
     */
    fun scanFromCache(
        cachedNetworks: Collection<CachedNetworkEntry>,
        cachedOsSnapshot: OsInterfaceSnapshot?,
        refreshOsInterfaces: Boolean,
        wifiDirectState: WifiDirectHotspotState,
        wifiApState: WifiHotspotApState,
        broadcastTetheredInterfaces: Set<String>,
        gatewayRunning: Boolean,
        config: GatewayConfig,
        scanCount: Long,
        triggerReason: String,
        recordAuditTransitions: Boolean = false
    ): Pair<AutoDetectScanResult, OsInterfaceSnapshot> {
        val startedNs = System.nanoTime()
        val cmScan = extractFromCachedEntries(cachedNetworks)
        val knownVpnNamesLower = cmScan.vpnInterfaces.mapTo(HashSet()) { it.interfaceName.lowercase() }
        val tetheredLower = if (broadcastTetheredInterfaces.isEmpty()) {
            emptySet()
        } else {
            broadcastTetheredInterfaces.mapTo(HashSet()) { it.lowercase() }
        }

        val osSnapshot = if (!refreshOsInterfaces && cachedOsSnapshot != null) {
            cachedOsSnapshot
        } else {
            queryOsNetworkInterfaces(
                upstreamWifiInterfaceLower = cmScan.upstreamWifiInterfaceLower,
                tetheredInterfacesLower = tetheredLower,
                skipVpnNamesLower = knownVpnNamesLower
            )
        }

        val result = mergeAndEvaluate(
            cmScan = cmScan,
            osScan = osSnapshot,
            wifiDirectState = wifiDirectState,
            wifiApState = wifiApState,
            broadcastTetheredInterfaces = broadcastTetheredInterfaces,
            gatewayRunning = gatewayRunning,
            config = config,
            scanCount = scanCount,
            triggerReason = triggerReason,
            recordAuditTransitions = recordAuditTransitions,
            startedNs = startedNs
        )
        return result to osSnapshot
    }

    /**
     * Single-pass fallback scan across Android [ConnectivityManager] and OS [NetworkInterface]
     * tables (used on cold boot before callbacks populate or when called directly).
     */
    fun scanSystem(
        connectivityManager: ConnectivityManager,
        wifiDirectState: WifiDirectHotspotState,
        wifiApState: WifiHotspotApState,
        broadcastTetheredInterfaces: Set<String>,
        gatewayRunning: Boolean,
        config: GatewayConfig,
        scanCount: Long,
        triggerReason: String,
        recordAuditTransitions: Boolean = false
    ): AutoDetectScanResult {
        val startedNs = System.nanoTime()
        val cmScan = queryConnectivityManagerSinglePass(connectivityManager)
        val knownVpnNamesLower = cmScan.vpnInterfaces.mapTo(HashSet()) { it.interfaceName.lowercase() }
        val tetheredLower = if (broadcastTetheredInterfaces.isEmpty()) {
            emptySet()
        } else {
            broadcastTetheredInterfaces.mapTo(HashSet()) { it.lowercase() }
        }
        val osScan = queryOsNetworkInterfaces(
            upstreamWifiInterfaceLower = cmScan.upstreamWifiInterfaceLower,
            tetheredInterfacesLower = tetheredLower,
            skipVpnNamesLower = knownVpnNamesLower
        )

        return mergeAndEvaluate(
            cmScan = cmScan,
            osScan = osScan,
            wifiDirectState = wifiDirectState,
            wifiApState = wifiApState,
            broadcastTetheredInterfaces = broadcastTetheredInterfaces,
            gatewayRunning = gatewayRunning,
            config = config,
            scanCount = scanCount,
            triggerReason = triggerReason,
            recordAuditTransitions = recordAuditTransitions,
            startedNs = startedNs
        )
    }

    private fun mergeAndEvaluate(
        cmScan: CmScanOutput,
        osScan: OsInterfaceSnapshot,
        wifiDirectState: WifiDirectHotspotState,
        wifiApState: WifiHotspotApState,
        broadcastTetheredInterfaces: Set<String>,
        gatewayRunning: Boolean,
        config: GatewayConfig,
        scanCount: Long,
        triggerReason: String,
        recordAuditTransitions: Boolean,
        startedNs: Long
    ): AutoDetectScanResult {
        val mergedVpns = if (osScan.vpnInterfaces.isEmpty()) {
            cmScan.vpnInterfaces
        } else {
            val map = LinkedHashMap<String, DetectedVpnInterface>(cmScan.vpnInterfaces.size + osScan.vpnInterfaces.size)
            for (vpn in cmScan.vpnInterfaces) {
                map[vpn.interfaceName.lowercase()] = vpn
            }
            for (osVpn in osScan.vpnInterfaces) {
                val key = osVpn.interfaceName.lowercase()
                if (key !in map) {
                    map[key] = osVpn.copy(underlyingTransports = cmScan.underlyingTransports)
                }
            }
            map.values.toList()
        }

        val tetheringInterfaces = if (wifiDirectState.isActive &&
            osScan.tetheringInterfaces.none { it.channelType == TetheringChannelType.WIFI_DIRECT_AP }
        ) {
            osScan.tetheringInterfaces + DetectedTetheringInterface(
                interfaceName = "p2p0",
                ipAddress = wifiDirectState.groupOwnerIp,
                prefixLength = 24,
                channelType = TetheringChannelType.WIFI_DIRECT_AP,
                isTetherBroadcastConfirmed = false
            )
        } else {
            osScan.tetheringInterfaces
        }

        val eval = evaluateScanSnapshot(
            activeVpnInterfaces = mergedVpns,
            activeTetheringInterfaces = tetheringInterfaces,
            underlyingTransports = cmScan.underlyingTransports,
            hasInternet = cmScan.hasInternet,
            wifiDirectState = wifiDirectState,
            wifiApState = wifiApState,
            broadcastTetheredInterfaces = broadcastTetheredInterfaces,
            gatewayRunning = gatewayRunning,
            config = config,
            scanCount = scanCount,
            triggerReason = triggerReason,
            recordAuditTransitions = recordAuditTransitions
        )
        val durationMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(0L)
        return eval.copy(lastScanDurationMs = durationMs)
    }

    /**
     * Returns true when two scan results represent the exact same VPN, tethering, AP, and
     * readiness state, allowing idle sweeps to skip redundant StateFlow emissions.
     */
    fun hasSameTopologySemantics(a: AutoDetectScanResult, b: AutoDetectScanResult): Boolean {
        return a.engineStatus == b.engineStatus &&
            a.isVpnActive == b.isVpnActive &&
            a.isTetheringActive == b.isTetheringActive &&
            a.isZeroConfigReady == b.isZeroConfigReady &&
            a.wifiApState == b.wifiApState &&
            a.primaryTetheringChannel == b.primaryTetheringChannel &&
            a.primaryVpnInterface == b.primaryVpnInterface &&
            a.primaryTetheringInterface == b.primaryTetheringInterface &&
            a.activeVpnInterfaces == b.activeVpnInterfaces &&
            a.activeTetheringInterfaces == b.activeTetheringInterfaces &&
            a.tetheredInterfaceNames == b.tetheredInterfaceNames &&
            a.readinessSummary == b.readinessSummary &&
            a.topologySnapshot.vpnProtectionState == b.topologySnapshot.vpnProtectionState &&
            a.topologySnapshot.activeHotspotSource == b.topologySnapshot.activeHotspotSource &&
            a.topologySnapshot.resolvedGatewayIp == b.topologySnapshot.resolvedGatewayIp
    }

    /**
     * Pure deterministic evaluator that turns raw scanned VPN and tethering interfaces into an
     * [AutoDetectScanResult] and synchronizes [ZeroConfigAutoDetectEngine].
     */
    fun evaluateScanSnapshot(
        activeVpnInterfaces: List<DetectedVpnInterface>,
        activeTetheringInterfaces: List<DetectedTetheringInterface>,
        underlyingTransports: List<String>,
        hasInternet: Boolean,
        wifiDirectState: WifiDirectHotspotState,
        wifiApState: WifiHotspotApState,
        broadcastTetheredInterfaces: Set<String>,
        gatewayRunning: Boolean,
        config: GatewayConfig,
        scanCount: Long,
        triggerReason: String,
        recordAuditTransitions: Boolean = false
    ): AutoDetectScanResult {
        val now = System.currentTimeMillis()
        val sortedVpns = if (activeVpnInterfaces.size <= 1) {
            activeVpnInterfaces
        } else {
            activeVpnInterfaces.sortedWith(
                compareByDescending<DetectedVpnInterface> { it.source == VpnDetectionSource.CONNECTIVITY_MANAGER }
                    .thenByDescending { it.isValidatedInternet }
                    .thenBy { it.interfaceName }
            )
        }
        val primaryVpn = sortedVpns.firstOrNull()

        val sortedTethers = activeTetheringInterfaces
            .filter { it.channelType != TetheringChannelType.NONE }
            .sortedWith(
                compareBy<DetectedTetheringInterface> { it.channelType.priority }
                    .thenByDescending { it.isTetherBroadcastConfirmed }
                    .thenBy { it.interfaceName }
            )
        val primaryTether = sortedTethers.firstOrNull()
        val primaryChannel = primaryTether?.channelType ?: when {
            wifiDirectState.isActive -> TetheringChannelType.WIFI_DIRECT_AP
            wifiApState == WifiHotspotApState.ENABLED -> TetheringChannelType.WIFI_HOTSPOT
            else -> TetheringChannelType.NONE
        }

        val isVpnActive = primaryVpn != null
        val isTetheringActive = primaryChannel.isDedicatedHotspotOrTether ||
            wifiDirectState.isActive ||
            wifiApState == WifiHotspotApState.ENABLED ||
            broadcastTetheredInterfaces.isNotEmpty()

        val upstreamLabel = when {
            underlyingTransports.isNotEmpty() -> underlyingTransports.distinct().joinToString(" + ")
            hasInternet -> "Connected"
            else -> "Offline"
        }

        val vpnStatus = VpnStatusInfo(
            isVpnActive = isVpnActive,
            vpnInterfaceName = primaryVpn?.interfaceName,
            upstreamTransport = upstreamLabel,
            hasInternet = hasInternet || isVpnActive
        )

        val mappedInterfaces = sortedTethers.map { detected ->
            NetworkInterfaceInfo(
                name = detected.interfaceName,
                ipAddress = detected.ipAddress,
                kind = when (detected.channelType) {
                    TetheringChannelType.WIFI_DIRECT_AP,
                    TetheringChannelType.WIFI_HOTSPOT -> InterfaceKind.HOTSPOT
                    TetheringChannelType.USB_TETHER -> InterfaceKind.USB_TETHER
                    TetheringChannelType.ETHERNET_TETHER -> InterfaceKind.ETHERNET
                    TetheringChannelType.WIFI_LAN -> InterfaceKind.WIFI
                    TetheringChannelType.BLUETOOTH_TETHER,
                    TetheringChannelType.NONE -> InterfaceKind.OTHER
                }
            )
        }

        val resolvedIp = when {
            config.bindAddress.isNotBlank() && config.bindAddress != "0.0.0.0" -> config.bindAddress
            wifiDirectState.isActive -> wifiDirectState.groupOwnerIp
            primaryTether != null -> primaryTether.ipAddress
            else -> "192.168.49.1"
        }

        val topologySnapshot = ZeroConfigAutoDetectEngine.updateSnapshot(
            gatewayRunning = gatewayRunning,
            config = config,
            vpnStatus = vpnStatus,
            interfaces = mappedInterfaces,
            wifiDirectState = wifiDirectState,
            resolvedLanIp = resolvedIp,
            recordAuditTransitions = recordAuditTransitions
        )

        val isZeroConfigReady = isTetheringActive && (isVpnActive || !config.requireVpnKillSwitch)
        val summary = buildReadinessSummary(
            primaryVpn = primaryVpn,
            primaryTether = primaryTether,
            primaryChannel = primaryChannel,
            isTetheringActive = isTetheringActive,
            killSwitchEnabled = config.requireVpnKillSwitch,
            upstreamLabel = upstreamLabel
        )

        return AutoDetectScanResult(
            engineStatus = AutoDetectEngineStatus.ACTIVE,
            scanCount = scanCount,
            lastScanTimestampMillis = now,
            activeVpnInterfaces = sortedVpns,
            primaryVpnInterface = primaryVpn,
            wifiApState = wifiApState,
            tetheredInterfaceNames = broadcastTetheredInterfaces,
            activeTetheringInterfaces = sortedTethers,
            primaryTetheringInterface = primaryTether,
            primaryTetheringChannel = primaryChannel,
            isVpnActive = isVpnActive,
            isTetheringActive = isTetheringActive,
            isZeroConfigReady = isZeroConfigReady,
            readinessSummary = summary,
            lastTriggerReason = triggerReason,
            topologySnapshot = topologySnapshot
        )
    }

    private fun buildReadinessSummary(
        primaryVpn: DetectedVpnInterface?,
        primaryTether: DetectedTetheringInterface?,
        primaryChannel: TetheringChannelType,
        isTetheringActive: Boolean,
        killSwitchEnabled: Boolean,
        upstreamLabel: String
    ): String {
        val tetherTarget = primaryTether?.let { "${it.channelType.label} (${it.interfaceName} • ${it.ipAddress})" }
            ?: primaryChannel.label
        return when {
            primaryVpn != null && isTetheringActive ->
                "Ready: VPN ${primaryVpn.interfaceName} -> $tetherTarget"
            primaryVpn != null && primaryChannel == TetheringChannelType.WIFI_LAN ->
                "VPN ${primaryVpn.interfaceName} active; start Hotspot or Wi-Fi Direct AP to share"
            primaryVpn != null ->
                "VPN ${primaryVpn.interfaceName} detected; waiting for Hotspot or Tether interface"
            isTetheringActive && killSwitchEnabled ->
                "$tetherTarget active — waiting for phone VPN (Kill Switch blocking)"
            isTetheringActive ->
                "$tetherTarget active — no VPN detected (Fail-Open over $upstreamLabel)"
            else ->
                "Standby — connect phone VPN and enable Hotspot or Wi-Fi Direct AP"
        }
    }

    private data class CmScanOutput(
        val vpnInterfaces: List<DetectedVpnInterface>,
        val underlyingTransports: List<String>,
        val hasInternet: Boolean,
        val upstreamWifiInterfaceLower: String?
    )

    private fun extractFromCachedEntries(entries: Collection<CachedNetworkEntry>): CmScanOutput {
        val rawVpns = mutableListOf<Pair<NetworkCapabilities, LinkProperties?>>()
        val transports = linkedSetOf<String>()
        var hasInternet = false
        var upstreamWifiIface: String? = null

        for (entry in entries) {
            val caps = entry.capabilities ?: continue
            val lp = entry.linkProperties
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                hasInternet = true
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                rawVpns.add(caps to lp)
            } else {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    transports.add("Wi-Fi")
                    if (upstreamWifiIface == null) {
                        upstreamWifiIface = lp?.interfaceName?.lowercase()
                    }
                }
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.add("Cellular")
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.add("Ethernet")
            }
        }

        val transportList = transports.toList()
        val vpns = rawVpns.map { (caps, lp) -> buildDetectedVpn(caps, lp, transportList) }
        return CmScanOutput(
            vpnInterfaces = vpns,
            underlyingTransports = transportList,
            hasInternet = hasInternet,
            upstreamWifiInterfaceLower = upstreamWifiIface
        )
    }

    /**
     * Single-pass ConnectivityManager scan (half the Binder IPC of looping twice).
     */
    private fun queryConnectivityManagerSinglePass(connectivityManager: ConnectivityManager): CmScanOutput {
        val rawVpns = mutableListOf<Pair<NetworkCapabilities, LinkProperties?>>()
        val transports = linkedSetOf<String>()
        var hasInternet = false
        var upstreamWifiIface: String? = null

        runCatching {
            @Suppress("DEPRECATION")
            val allNetworks = connectivityManager.allNetworks
            for (net in allNetworks) {
                val caps = connectivityManager.getNetworkCapabilities(net) ?: continue
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                    hasInternet = true
                }
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    rawVpns.add(caps to connectivityManager.getLinkProperties(net))
                } else {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        transports.add("Wi-Fi")
                        if (upstreamWifiIface == null) {
                            upstreamWifiIface = connectivityManager.getLinkProperties(net)?.interfaceName?.lowercase()
                        }
                    }
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.add("Cellular")
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.add("Ethernet")
                }
            }

            if (rawVpns.isEmpty()) {
                val active = connectivityManager.activeNetwork
                val activeCaps = connectivityManager.getNetworkCapabilities(active)
                if (activeCaps != null && activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                    rawVpns.add(activeCaps to connectivityManager.getLinkProperties(active))
                }
            }
        }

        val transportList = transports.toList()
        val vpns = rawVpns.map { (caps, lp) -> buildDetectedVpn(caps, lp, transportList) }
        return CmScanOutput(
            vpnInterfaces = vpns,
            underlyingTransports = transportList,
            hasInternet = hasInternet,
            upstreamWifiInterfaceLower = upstreamWifiIface
        )
    }

    private fun buildDetectedVpn(
        caps: NetworkCapabilities,
        lp: LinkProperties?,
        transportList: List<String>
    ): DetectedVpnInterface {
        val ifName = lp?.interfaceName?.takeIf { it.isNotBlank() } ?: "tun0"
        val addresses = lp?.linkAddresses?.mapNotNull { it.address?.hostAddress }.orEmpty()
        val dns = lp?.dnsServers?.mapNotNull { it.hostAddress }.orEmpty()
        val mtu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) lp?.mtu ?: 0 else 0
        return DetectedVpnInterface(
            interfaceName = ifName,
            addresses = addresses,
            dnsServers = dns,
            mtu = mtu,
            source = VpnDetectionSource.CONNECTIVITY_MANAGER,
            isValidatedInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            underlyingTransports = transportList
        )
    }

    private fun queryOsNetworkInterfaces(
        upstreamWifiInterfaceLower: String?,
        tetheredInterfacesLower: Set<String>,
        skipVpnNamesLower: Set<String>
    ): OsInterfaceSnapshot {
        val osVpns = mutableListOf<DetectedVpnInterface>()
        val tethers = mutableListOf<DetectedTetheringInterface>()

        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                val name = nif.name ?: continue
                val lower = name.lowercase()

                // Fast string-prefix skip BEFORE making native ioctl syscalls (isUp / isLoopback / mtu)
                if (isIgnoredOsInterfaceName(lower)) continue

                val isVpn = isVpnInterfaceName(lower)
                if (isVpn && lower in skipVpnNamesLower) continue

                if (!nif.isUp || nif.isLoopback) continue

                if (isVpn) {
                    val addrs = nif.interfaceAddresses
                        .mapNotNull { it.address?.hostAddress }
                        .filter { it.isNotBlank() }
                    osVpns.add(
                        DetectedVpnInterface(
                            interfaceName = name,
                            addresses = addrs,
                            mtu = runCatching { nif.mtu }.getOrDefault(0),
                            source = VpnDetectionSource.NETWORK_INTERFACE,
                            isValidatedInternet = addrs.isNotEmpty()
                        )
                    )
                    continue
                }

                for (ifAddr in nif.interfaceAddresses) {
                    val addr = ifAddr.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val channel = classifyTetheringChannel(
                            interfaceName = name,
                            ipAddress = ip,
                            upstreamWifiInterfaceLower = upstreamWifiInterfaceLower,
                            tetheredInterfacesLower = tetheredInterfacesLower
                        )
                        if (channel != TetheringChannelType.NONE) {
                            tethers.add(
                                DetectedTetheringInterface(
                                    interfaceName = name,
                                    ipAddress = ip,
                                    prefixLength = ifAddr.networkPrefixLength.toInt().coerceIn(8, 32),
                                    channelType = channel,
                                    isTetherBroadcastConfirmed = lower in tetheredInterfacesLower
                                )
                            )
                        }
                    }
                }
            }
        }

        return OsInterfaceSnapshot(
            vpnInterfaces = osVpns,
            tetheringInterfaces = tethers
        )
    }
}
