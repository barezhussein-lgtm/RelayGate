package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.example.model.DiscoverySource
import com.example.model.InterfaceKind
import com.example.model.NetworkScannerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Active + passive local network discovery engine.
 *
 * Combines four real Android networking mechanisms (zero mock data, zero location permission):
 * 1. OS Neighbor / ARP cache harvesting ([NeighborArpResolver]).
 * 2. Passive/active mDNS / Bonjour discovery via Android [NsdManager].
 * 3. Bounded concurrent IPv4 subnet sweep (`InetAddress.isReachable` + fast TCP port connect probes
 *    where both open ports and immediate TCP `ECONNREFUSED` prove liveness and measure real RTT).
 * 4. Multi-signal device type & estimated signal strength classification via [DeviceMetadataClassifier].
 */
object LocalNetworkScanner {

    private const val MAX_CONCURRENT_PROBES = 28
    private const val ICMP_TIMEOUT_MS = 220
    private const val TCP_PROBE_TIMEOUT_MS = 130

    // Lightweight targeted ports for liveness + device type fingerprinting
    private val quickLivenessPorts = intArrayOf(80, 443, 62078, 5555, 445)
    private val fingerprintPorts = intArrayOf(22, 53, 80, 443, 445, 548, 631, 5555, 7000, 8008, 9100, 62078)

    private val mdnsServiceTypes = listOf(
        "_http._tcp.",
        "_airplay._tcp.",
        "_googlecast._tcp.",
        "_ipp._tcp.",
        "_smb._tcp.",
        "_ssh._tcp.",
        "_workstation._tcp."
    )

    private data class SubnetTarget(
        val interfaceName: String,
        val localIp: String,
        val prefixLength: Int,
        val kind: InterfaceKind
    )

    private class MdnsNodeHint(
        @Volatile var hostname: String? = null,
        val services: MutableSet<String> = ConcurrentHashMap.newKeySet()
    )

    private val _state = MutableStateFlow(NetworkScannerState())
    val state: StateFlow<NetworkScannerState> = _state.asStateFlow()

    private const val MAX_MDNS_HINTS = 128

    private val scanInFlight = AtomicBoolean(false)
    private val scanCycles = AtomicLong(0L)
    private val mdnsHints = ConcurrentHashMap<String, MdnsNodeHint>()

    @Volatile
    private var lastScannedCidr: String? = null

    private var nsdManager: NsdManager? = null
    private val activeNsdListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val pendingResolves = ArrayDeque<Pair<NsdServiceInfo, String>>()
    private val resolveInProgress = AtomicBoolean(false)
    private var multicastLock: WifiManager.MulticastLock? = null

    fun setServiceRunning(running: Boolean, message: String? = null) {
        _state.update { current ->
            current.copy(
                isRunning = running,
                isScanningNow = if (!running) false else current.isScanningNow,
                scanProgress = if (!running) 0f else current.scanProgress,
                lastStatusMessage = message ?: if (running) "Auto-scan active" else "Scanner standby"
            )
        }
    }

    /**
     * Starts passive/active mDNS (NSD) discovery listeners so Bonjour/Chromecast/AirPlay/printer
     * and workstation nodes populate immediately with real hostnames and service types.
     */
    fun startMdnsDiscovery(context: Context) {
        stopMdnsDiscovery()
        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                multicastLock = wm.createMulticastLock("RelayGate::MdnsScanLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        }

        val manager = runCatching {
            context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
        }.getOrNull() ?: return
        nsdManager = manager

        for (serviceType in mdnsServiceTypes) {
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) = Unit
                override fun onDiscoveryStopped(serviceType: String) = Unit
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    runCatching { manager.stopServiceDiscovery(this) }
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    runCatching { manager.stopServiceDiscovery(this) }
                }
                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    resolveNsdService(manager, serviceInfo, serviceType)
                }
            }
            val registered = runCatching {
                manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
                true
            }.getOrDefault(false)
            if (registered) {
                synchronized(activeNsdListeners) {
                    activeNsdListeners.add(listener)
                }
            }
        }
    }

    fun stopMdnsDiscovery() {
        val manager = nsdManager
        synchronized(activeNsdListeners) {
            if (manager != null) {
                activeNsdListeners.forEach { listener ->
                    runCatching { manager.stopServiceDiscovery(listener) }
                }
            }
            activeNsdListeners.clear()
        }
        synchronized(pendingResolves) {
            pendingResolves.clear()
        }
        resolveInProgress.set(false)
        nsdManager = null
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    private fun resolveNsdService(
        manager: NsdManager,
        serviceInfo: NsdServiceInfo,
        serviceType: String
    ) {
        synchronized(pendingResolves) {
            if (pendingResolves.size < 64) {
                pendingResolves.addLast(serviceInfo to serviceType)
            }
        }
        drainNextNsdResolve(manager)
    }

    @Suppress("DEPRECATION")
    private fun drainNextNsdResolve(manager: NsdManager) {
        if (!resolveInProgress.compareAndSet(false, true)) return
        val next = synchronized(pendingResolves) { pendingResolves.removeFirstOrNull() }
        if (next == null) {
            resolveInProgress.set(false)
            return
        }
        val (serviceInfo, serviceType) = next
        val started = runCatching {
            manager.resolveService(
                serviceInfo,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        resolveInProgress.set(false)
                        if (nsdManager === manager) drainNextNsdResolve(manager)
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        try {
                            val hostAddr = resolved.host?.hostAddress ?: return
                            if (hostAddr.startsWith("127.") || hostAddr.contains(':')) return
                            val cleanName = resolved.serviceName?.trim()?.takeIf { it.isNotEmpty() }
                            if (mdnsHints.size >= MAX_MDNS_HINTS && !mdnsHints.containsKey(hostAddr)) {
                                mdnsHints.keys.firstOrNull()?.let { mdnsHints.remove(it) }
                            }
                            val hint = mdnsHints.computeIfAbsent(hostAddr) { MdnsNodeHint() }
                            hint.services.add(serviceType)
                            if (cleanName != null) {
                                hint.hostname = cleanName
                            }

                            val mac = NeighborArpResolver.resolveMac(hostAddr)
                            val vendor = DeviceMetadataClassifier.lookupVendorFromMac(mac)
                            val servicesSnapshot = hint.services.toSet()
                            val deviceType = DeviceMetadataClassifier.classifyDeviceType(
                                ipAddress = hostAddr,
                                hostname = cleanName ?: hint.hostname,
                                vendorName = vendor,
                                mdnsServices = servicesSnapshot
                            )
                            val serviceBadges = servicesSnapshot.map { friendlyMdnsBadge(it) }.toSet()
                            GatewayTelemetryStore.upsertDiscoveredNode(
                                ipAddress = hostAddr,
                                macAddress = mac,
                                hostname = cleanName ?: hint.hostname,
                                vendorName = vendor,
                                deviceType = deviceType,
                                estimatedSignalDbm = null,
                                signalStrength = null,
                                probeLatencyMs = null,
                                openServiceHints = serviceBadges,
                                discoverySource = DiscoverySource.MDNS,
                                refreshLastSeen = true
                            )
                        } finally {
                            resolveInProgress.set(false)
                            if (nsdManager === manager) drainNextNsdResolve(manager)
                        }
                    }
                }
            )
            true
        }.getOrDefault(false)
        if (!started) {
            resolveInProgress.set(false)
            if (nsdManager === manager) drainNextNsdResolve(manager)
        }
    }

    /**
     * Executes one full, bounded local network discovery cycle on [Dispatchers.IO].
     * Populates [GatewayTelemetryStore] live as nodes respond with real RTT, signal estimate,
     * MAC/vendor OUI, hostname, and device type.
     */
    suspend fun runScanCycle(context: Context): Int = withContext(Dispatchers.IO) {
        if (!scanInFlight.compareAndSet(false, true)) {
            return@withContext _state.value.discoveredCount
        }

        try {
            val target = resolvePrimaryLanSubnet()
            if (target == null) {
                _state.update {
                    it.copy(
                        isScanningNow = false,
                        scannedSubnet = null,
                        scanProgress = 0f,
                        lastStatusMessage = "No active Wi-Fi or Hotspot LAN interface"
                    )
                }
                return@withContext 0
            }

            val cidr = DeviceMetadataClassifier.formatSubnetCidr(target.localIp, target.prefixLength)
            if (lastScannedCidr != null && lastScannedCidr != cidr) {
                mdnsHints.clear()
            }
            lastScannedCidr = cidr
            val hostWifiRssi = readHostWifiRssi(context)
            val gatewayIp = resolveGatewayIp(context)
            val isHotspot = target.kind == InterfaceKind.HOTSPOT

            _state.update {
                it.copy(
                    isScanningNow = true,
                    scannedSubnet = cidr,
                    scanProgress = 0.04f,
                    lastStatusMessage = "Scanning $cidr…"
                )
            }

            // Start bounded mDNS burst only for the duration of the scan cycle so MulticastLock
            // is never held indefinitely while idle (saving Wi-Fi radio battery).
            startMdnsDiscovery(context)

            // 1. Harvest known neighbors from OS ARP / `ip neigh` table immediately
            val arpNeighbors = NeighborArpResolver.refreshBlockingFromWorker()

            // 2. Build ordered host sweep list: gateway & known ARP/mDNS IPs first for fast UI feedback
            val allSubnetHosts = DeviceMetadataClassifier.enumerateSubnetHosts(target.localIp, target.prefixLength)
            val prioritySet = LinkedHashSet<String>()
            if (gatewayIp != null && gatewayIp != target.localIp) prioritySet.add(gatewayIp)
            arpNeighbors.keys.filter { it != target.localIp && !it.startsWith("127.") }.forEach { prioritySet.add(it) }
            mdnsHints.keys.filter { it != target.localIp && !it.startsWith("127.") }.forEach { prioritySet.add(it) }
            allSubnetHosts.forEach { prioritySet.add(it) }

            val hostsToProbe = prioritySet.toList()
            val totalHosts = hostsToProbe.size.coerceAtLeast(1)
            val probedCount = AtomicInteger(0)
            val foundCount = AtomicInteger(0)
            val gate = Semaphore(MAX_CONCURRENT_PROBES)

            coroutineScope {
                hostsToProbe.map { candidateIp ->
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            val discovered = probeAndPublishNode(
                                ipAddress = candidateIp,
                                knownMac = arpNeighbors[candidateIp],
                                gatewayIp = gatewayIp,
                                hostWifiRssiDbm = hostWifiRssi,
                                isLocalHotspot = isHotspot
                            )
                            if (discovered) {
                                foundCount.incrementAndGet()
                            }
                            val done = probedCount.incrementAndGet()
                            if (done % 12 == 0 || done == totalHosts) {
                                if (foundCount.get() > 0) {
                                    GatewayTelemetryStore.refreshClientMetadata()
                                }
                                _state.update { cur ->
                                    cur.copy(
                                        scanProgress = (done.toFloat() / totalHosts.toFloat()).coerceIn(0.05f, 1f),
                                        discoveredCount = foundCount.get()
                                    )
                                }
                            }
                        }
                    }
                }.awaitAll()
            }

            // Refresh ARP cache once more after the sweep so newly resolved neighbors pick up MACs
            NeighborArpResolver.refreshBlockingFromWorker()
            GatewayTelemetryStore.refreshClientMetadata()

            // Evict passive LAN nodes that have not responded for > 3 minutes
            GatewayTelemetryStore.pruneStaleDiscoveredNodes()

            val totalFound = foundCount.get()
            val cycles = scanCycles.incrementAndGet()
            _state.update {
                it.copy(
                    isScanningNow = false,
                    scannedSubnet = cidr,
                    scanProgress = 1f,
                    lastScanCompletedMillis = System.currentTimeMillis(),
                    discoveredCount = totalFound,
                    scanCycleCount = cycles,
                    lastStatusMessage = if (totalFound > 0) {
                        "Found $totalFound active node${if (totalFound == 1) "" else "s"} on $cidr"
                    } else {
                        "No peer nodes detected on $cidr"
                    }
                )
            }
            totalFound
        } catch (ce: CancellationException) {
            _state.update { it.copy(isScanningNow = false, scanProgress = 0f) }
            throw ce
        } catch (e: Exception) {
            _state.update {
                it.copy(
                    isScanningNow = false,
                    scanProgress = 0f,
                    lastStatusMessage = "Scan interrupted: ${e.message ?: "network error"}"
                )
            }
            0
        } finally {
            stopMdnsDiscovery()
            scanInFlight.set(false)
        }
    }

    private suspend fun probeAndPublishNode(
        ipAddress: String,
        knownMac: String?,
        gatewayIp: String?,
        hostWifiRssiDbm: Int?,
        isLocalHotspot: Boolean
    ): Boolean {
        val mdnsHint = mdnsHints[ipAddress]
        val rttSamples = ArrayList<Long>(3)
        val openPorts = LinkedHashSet<Int>()
        var alive = false

        // 1. ICMP / OS isReachable probe
        val addr = runCatching { InetAddress.getByName(ipAddress) }.getOrNull() ?: return false
        val t0 = System.nanoTime()
        val icmpAlive = runCatching { addr.isReachable(ICMP_TIMEOUT_MS) }.getOrDefault(false)
        if (icmpAlive) {
            alive = true
            rttSamples.add(((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L))
        }

        // 2. If not yet proven alive, run quick TCP probes (open OR instant ECONNREFUSED proves host is up)
        if (!alive) {
            for (port in quickLivenessPorts) {
                val res = probeTcpPort(ipAddress, port, TCP_PROBE_TIMEOUT_MS)
                if (res.hostAlive) {
                    alive = true
                    rttSamples.add(res.rttMs)
                    if (res.portOpen) openPorts.add(port)
                    break
                }
            }
        }

        // Also treat known ARP/mDNS entries as valid nodes even if strict firewall drops probes
        val discoverySource = when {
            mdnsHint != null -> DiscoverySource.MDNS
            knownMac != null && !alive -> DiscoverySource.ARP_TABLE
            alive -> DiscoverySource.LAN_SCAN
            else -> return false
        }

        // 3. Parallelize service fingerprinting on alive hosts (~100ms total instead of 1.2s sequential)
        if (alive) {
            val portsToScan = fingerprintPorts.filter { it !in openPorts }
            val probeResults = coroutineScope {
                portsToScan.map { port ->
                    async(Dispatchers.IO) {
                        port to probeTcpPort(ipAddress, port, 95)
                    }
                }.awaitAll()
            }
            for ((port, res) in probeResults) {
                if (res.hostAlive && rttSamples.size < 3) {
                    rttSamples.add(res.rttMs)
                }
                if (res.portOpen) {
                    openPorts.add(port)
                }
            }
        }

        val minRttMs = rttSamples.minOrNull()
        val jitterMs = if (rttSamples.size >= 2) {
            abs(rttSamples.max() - rttSamples.min())
        } else {
            0L
        }

        // 4. Reverse DNS lookup (skipped when mDNS already resolved hostname; strictly time-bounded)
        val resolvedHostname = mdnsHint?.hostname ?: if (alive) {
            withTimeoutOrNull(400L) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val canonical = addr.canonicalHostName?.trim()
                        if (!canonical.isNullOrBlank() && canonical != ipAddress) {
                            canonical.removeSuffix(".local").removeSuffix(".lan").take(40)
                        } else {
                            null
                        }
                    }.getOrNull()
                }
            }
        } else {
            null
        }

        val effectiveMac = knownMac ?: NeighborArpResolver.resolveMac(ipAddress)
        val vendor = DeviceMetadataClassifier.lookupVendorFromMac(effectiveMac)
        val mdnsServices = mdnsHint?.services?.toSet().orEmpty()
        val deviceType = DeviceMetadataClassifier.classifyDeviceType(
            ipAddress = ipAddress,
            hostname = resolvedHostname,
            vendorName = vendor,
            openPorts = openPorts,
            mdnsServices = mdnsServices,
            gatewayIp = gatewayIp
        )
        val (signalDbm, signalLevel) = DeviceMetadataClassifier.estimateSignalStrength(
            rttMs = minRttMs,
            jitterMs = jitterMs,
            hostWifiRssiDbm = hostWifiRssiDbm,
            isLocalHotspot = isLocalHotspot
        )

        val hints = LinkedHashSet<String>()
        openPorts.mapNotNull { DeviceMetadataClassifier.serviceHintForPort(it) }.forEach { hints.add(it) }
        mdnsServices.map { friendlyMdnsBadge(it) }.forEach { hints.add(it) }

        GatewayTelemetryStore.upsertDiscoveredNode(
            ipAddress = ipAddress,
            macAddress = effectiveMac,
            hostname = resolvedHostname,
            vendorName = vendor,
            deviceType = deviceType,
            estimatedSignalDbm = signalDbm,
            signalStrength = signalLevel,
            probeLatencyMs = minRttMs,
            openServiceHints = hints,
            discoverySource = discoverySource,
            refreshLastSeen = alive || mdnsHint != null,
            publishUpdate = false
        )
        return true
    }

    private data class TcpProbeResult(
        val hostAlive: Boolean,
        val portOpen: Boolean,
        val rttMs: Long
    )

    internal fun isConnectionRefusedMessage(message: String?): Boolean {
        val msg = message?.lowercase() ?: return false
        return msg.contains("refused") || msg.contains("econnrefused")
    }

    private fun probeTcpPort(ip: String, port: Int, timeoutMs: Int): TcpProbeResult {
        val start = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
            }
            val rtt = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            TcpProbeResult(hostAlive = true, portOpen = true, rttMs = rtt)
        } catch (ce: ConnectException) {
            // Immediate TCP RST (ECONNREFUSED) proves an active IP stack responded on the LAN!
            // Fast kernel errors like ENETUNREACH / EHOSTUNREACH must NOT mark non-existent IPs alive.
            val rtt = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            val refused = isConnectionRefusedMessage(ce.message)
            TcpProbeResult(hostAlive = refused, portOpen = false, rttMs = rtt)
        } catch (_: Exception) {
            TcpProbeResult(hostAlive = false, portOpen = false, rttMs = timeoutMs.toLong())
        }
    }

    private fun resolvePrimaryLanSubnet(): SubnetTarget? {
        val candidates = mutableListOf<SubnetTarget>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val lower = nif.name.lowercase()
                if (lower.startsWith("rmnet") || lower.startsWith("ccmni") ||
                    lower.startsWith("tun") || lower.startsWith("wg") || lower.startsWith("dummy")
                ) continue

                for (ifaceAddr in nif.interfaceAddresses) {
                    val addr = ifaceAddr.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val prefix = ifaceAddr.networkPrefixLength.toInt().coerceIn(8, 30)
                        val kind = when {
                            lower.startsWith("p2p") || ip.startsWith("192.168.49.") ||
                                lower.startsWith("ap") || lower.startsWith("swlan") ||
                                lower.startsWith("softap") || ip.startsWith("192.168.43.") ||
                                ip.startsWith("192.168.137.") -> InterfaceKind.HOTSPOT
                            lower.startsWith("wlan") -> InterfaceKind.WIFI
                            lower.startsWith("rndis") || lower.startsWith("usb") ||
                                lower.startsWith("ncm") -> InterfaceKind.USB_TETHER
                            lower.startsWith("eth") -> InterfaceKind.ETHERNET
                            else -> InterfaceKind.OTHER
                        }
                        candidates.add(SubnetTarget(nif.name, ip, prefix, kind))
                    }
                }
            }
        }
        return candidates.minByOrNull {
            when (it.kind) {
                InterfaceKind.HOTSPOT -> 0
                InterfaceKind.WIFI -> 1
                InterfaceKind.USB_TETHER -> 2
                InterfaceKind.ETHERNET -> 3
                else -> 4
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readHostWifiRssi(context: Context): Int? {
        return runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cm != null) {
                val active = cm.activeNetwork
                val caps = cm.getNetworkCapabilities(active)
                val wifiInfo = caps?.transportInfo as? WifiInfo
                if (wifiInfo != null && wifiInfo.rssi in -100..-20) {
                    return@runCatching wifiInfo.rssi
                }
            }
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val rssi = wm?.connectionInfo?.rssi
            if (rssi != null && rssi in -100..-20) rssi else null
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun resolveGatewayIp(context: Context): String? {
        return runCatching {
            val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.activeNetwork
            val linkProps = cm?.getLinkProperties(active)
            val routeGateway = linkProps?.routes
                ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
                ?.gateway
                ?.hostAddress
            if (!routeGateway.isNullOrBlank() && routeGateway != "0.0.0.0") {
                return@runCatching routeGateway
            }
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val gwInt = wm?.dhcpInfo?.gateway ?: 0
            if (gwInt != 0) {
                "${gwInt and 0xFF}.${(gwInt ushr 8) and 0xFF}.${(gwInt ushr 16) and 0xFF}.${(gwInt ushr 24) and 0xFF}"
            } else {
                null
            }
        }.getOrNull()
    }

    private fun friendlyMdnsBadge(serviceType: String): String {
        val lower = serviceType.lowercase()
        return when {
            lower.contains("airplay") -> "AirPlay"
            lower.contains("googlecast") -> "Cast"
            lower.contains("ipp") -> "AirPrint"
            lower.contains("smb") -> "SMB"
            lower.contains("ssh") -> "SSH"
            lower.contains("workstation") -> "mDNS"
            lower.contains("http") -> "Web"
            else -> "mDNS"
        }
    }
}
