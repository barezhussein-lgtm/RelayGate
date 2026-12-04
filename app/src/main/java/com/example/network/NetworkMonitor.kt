package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.model.InterfaceKind
import com.example.model.NetworkInterfaceInfo
import com.example.model.VpnStatusInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.channels.SocketChannel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.SocketFactory

class NetworkMonitor(context: Context) {

    companion object {
        @Volatile
        private var sharedInstance: NetworkMonitor? = null

        /**
         * Returns a process-wide shared [NetworkMonitor] instance so UI ViewModels and
         * foreground Services reuse a single [ConnectivityManager.NetworkCallback] and
         * background refresh thread instead of running duplicate netlink/Binder scans.
         */
        fun getInstance(context: Context): NetworkMonitor =
            sharedInstance ?: synchronized(this) {
                sharedInstance ?: NetworkMonitor(context.applicationContext).also {
                    sharedInstance = it
                }
            }

        private val IGNORED_INTERFACE_PREFIXES = arrayOf(
            "rmnet",
            "r_rmnet",
            "ccmni",
            "tun",
            "wg",
            "dummy",
            "lo",
            "v4-",
            "clat",
            "sit",
            "ip6tnl"
        )

        /**
         * Classifies a local Android network interface, handling:
         * - Wi-Fi Direct Group Owner interfaces (`p2p*`, `192.168.49.*`) -> [InterfaceKind.HOTSPOT]
         * - Modern Android 11–16 randomized SoftAP interfaces (`ap*`, `swlan*`, `softap*`, `ap_br*`, `wlan_ap*`,
         *   secondary `wlan1`/`wlan2` not matching the upstream Wi-Fi client interface, or `.1` hotspot gateways)
         * - Standard Wi-Fi client, USB tether, and Ethernet interfaces.
         */
        fun classifyInterface(
            nameLower: String,
            ip: String,
            upstreamWifiInterfaceLower: String? = null
        ): InterfaceKind {
            val isP2p = nameLower.startsWith("p2p") || ip.startsWith("192.168.49.")
            val isExplicitHotspot = isP2p ||
                nameLower.startsWith("ap") ||
                nameLower.startsWith("swlan") ||
                nameLower.startsWith("softap") ||
                nameLower.startsWith("wlan_ap") ||
                ip.startsWith("192.168.43.") ||
                ip.startsWith("192.168.137.")
            if (isExplicitHotspot) return InterfaceKind.HOTSPOT

            if (nameLower.startsWith("wlan")) {
                // On modern Android (11-16), concurrent SoftAP often spawns wlan1/wlan2 with a randomized
                // 192.168.x.1 gateway while upstream Wi-Fi stays on wlan0.
                val isSecondaryWlan = if (!upstreamWifiInterfaceLower.isNullOrBlank()) {
                    nameLower != upstreamWifiInterfaceLower
                } else {
                    nameLower != "wlan0"
                }
                val looksLikeSoftApGateway = ip.endsWith(".1") &&
                    (ip.startsWith("192.168.") || ip.startsWith("10."))
                return if (isSecondaryWlan || (upstreamWifiInterfaceLower == null && looksLikeSoftApGateway)) {
                    InterfaceKind.HOTSPOT
                } else {
                    InterfaceKind.WIFI
                }
            }

            return when {
                nameLower.startsWith("rndis") || nameLower.startsWith("usb") ||
                    nameLower.startsWith("ncm") -> InterfaceKind.USB_TETHER
                nameLower.startsWith("eth") -> InterfaceKind.ETHERNET
                else -> InterfaceKind.OTHER
            }
        }
    }

    private data class SinglePassNetworkSnapshot(
        val vpnStatus: VpnStatusInfo,
        val preferredUpstream: Network?,
        val nonVpnInternet: Network?,
        val upstreamWifiInterfaceLower: String?
    )

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val lifecycleLock = Any()
    private val monitoringRefCount = AtomicInteger(0)

    // Dedicated single-thread background executor keeps ConnectivityManager & netlink I/O off Main/ConnectivityThread
    @Volatile
    private var refreshExecutor: ExecutorService? = null
    private val refreshPending = AtomicBoolean(false)

    private val _vpnStatus = MutableStateFlow(VpnStatusInfo())
    val vpnStatus: StateFlow<VpnStatusInfo> = _vpnStatus.asStateFlow()

    private val _interfaces = MutableStateFlow<List<NetworkInterfaceInfo>>(emptyList())
    val interfaces: StateFlow<List<NetworkInterfaceInfo>> = _interfaces.asStateFlow()

    private var registered = false
    private val lastCallbackRefreshMs = AtomicLong(0L)
    @Volatile
    private var hasInitialized = false
    @Volatile
    private var cachedPreferredUpstreamNetwork: Network? = null
    @Volatile
    private var cachedNonVpnInternetNetwork: Network? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = scheduleAsyncRefresh(throttled = true)
        override fun onLost(network: Network) = scheduleAsyncRefresh(throttled = false)
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = scheduleAsyncRefresh(throttled = true)
        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = scheduleAsyncRefresh(throttled = true)
    }

    private fun getOrCreateExecutor(): ExecutorService {
        val current = refreshExecutor
        if (current != null && !current.isShutdown) return current
        return synchronized(lifecycleLock) {
            val existing = refreshExecutor
            if (existing != null && !existing.isShutdown) {
                existing
            } else {
                Executors.newSingleThreadExecutor { runnable ->
                    Thread(runnable, "RelayGate-NetMonitor").apply { isDaemon = true }
                }.also { refreshExecutor = it }
            }
        }
    }

    private fun scheduleAsyncRefresh(throttled: Boolean) {
        if (throttled) {
            val now = System.currentTimeMillis()
            val prev = lastCallbackRefreshMs.get()
            if (now - prev < 350L) return
            lastCallbackRefreshMs.set(now)
        }
        if (refreshPending.compareAndSet(false, true)) {
            runCatching {
                getOrCreateExecutor().execute {
                    try {
                        refresh()
                    } finally {
                        refreshPending.set(false)
                    }
                }
            }.onFailure {
                refreshPending.set(false)
            }
        }
    }

    /**
     * Reference-counted start for shared [getInstance] callers (ViewModel + Foreground Service).
     */
    fun retainMonitoring() {
        val count = monitoringRefCount.incrementAndGet()
        if (count == 1) {
            startMonitoring()
        } else {
            scheduleAsyncRefresh(throttled = true)
        }
    }

    /**
     * Reference-counted stop matching [retainMonitoring]. Tears down the callback & thread only
     * when the last active consumer releases it.
     */
    fun releaseMonitoring() {
        val remaining = monitoringRefCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (remaining == 0) {
            stopMonitoring()
        }
    }

    fun startMonitoring() {
        synchronized(lifecycleLock) {
            getOrCreateExecutor()
            if (!registered) {
                runCatching {
                    val request = NetworkRequest.Builder()
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                        .build()
                    connectivityManager.registerNetworkCallback(request, networkCallback)
                    registered = true
                }
            }
        }
        // Dispatch initial scan off the Main Thread so Service.onCreate() & ViewModel.init() stay instant
        scheduleAsyncRefresh(throttled = false)
    }

    fun stopMonitoring() {
        synchronized(lifecycleLock) {
            if (registered) {
                runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
                registered = false
            }
            refreshExecutor?.let { runCatching { it.shutdownNow() } }
            refreshExecutor = null
            refreshPending.set(false)
        }
    }

    /**
     * Dispatches a non-blocking network refresh onto the dedicated background executor so
     * Main-thread callers (Activity.onResume, UI buttons) never stall on Binder/netlink IPC.
     */
    fun refreshAsync() {
        scheduleAsyncRefresh(throttled = false)
    }

    /**
     * Performs a single-pass ConnectivityManager + prefix-filtered OS interface refresh
     * (cutting Binder IPC by ~67% compared to separate VPN/upstream/Wi-Fi queries).
     */
    fun refresh() {
        val cmSnapshot = querySinglePassNetworkSnapshot()
        val localIfaces = enumerateLocalInterfaces(cmSnapshot.upstreamWifiInterfaceLower)

        if (_vpnStatus.value != cmSnapshot.vpnStatus) {
            _vpnStatus.value = cmSnapshot.vpnStatus
        }
        if (_interfaces.value != localIfaces) {
            _interfaces.value = localIfaces
        }
        cachedPreferredUpstreamNetwork = cmSnapshot.preferredUpstream
        cachedNonVpnInternetNetwork = cmSnapshot.nonVpnInternet
        hasInitialized = true
    }

    /**
     * O(1) cached check kept fresh by [ConnectivityManager.NetworkCallback] and [refresh],
     * avoiding expensive per-request Binder IPC on the proxy hot path.
     */
    fun isVpnCurrentlyActive(): Boolean {
        if (!hasInitialized) {
            refresh()
        }
        return _vpnStatus.value.isVpnActive
    }

    /**
     * Resolves the Host phone's best outbound upstream [Network], prioritizing an active external
     * `TRANSPORT_VPN` network so proxy and DoH traffic always exits through the phone's VPN even
     * while Wi-Fi Direct AP or Android Hotspot is running concurrently.
     */
    fun resolvePreferredUpstreamNetwork(): Network? {
        if (!hasInitialized) {
            refresh()
        }
        return cachedPreferredUpstreamNetwork
    }

    /**
     * Resolves the Host phone's underlying non-VPN internet [Network] (Cellular, Wi-Fi, or Ethernet)
     * so `BYPASS` domain routing rules can genuinely bypass an active Android OS VPN when permitted.
     */
    fun resolveNonVpnUplinkNetwork(): Network? {
        if (!hasInitialized) {
            refresh()
        }
        return cachedNonVpnInternetNetwork
    }

    /**
     * Creates an outbound TCP [Socket] explicitly bound to the active VPN (or validated internet)
     * network when [bindToVpn] is enabled, preventing Android multi-interface routing stalls when
     * Wi-Fi Direct / Hotspot and an external VPN are both active.
     */
    fun createBoundOutboundSocket(bindToVpn: Boolean = true): Socket {
        val upstream = if (bindToVpn) resolvePreferredUpstreamNetwork() else null
        var channel: SocketChannel? = null
        val nioSock = runCatching {
            SocketChannel.open().also { ch ->
                channel = ch
                if (upstream != null) {
                    upstream.bindSocket(ch.socket())
                }
            }.socket()
        }.onFailure {
            runCatching { channel?.close() }
        }.getOrNull()
        if (nioSock != null) return nioSock

        val socket = Socket()
        if (upstream != null) {
            runCatching { upstream.bindSocket(socket) }
        }
        return socket
    }

    /**
     * Creates an outbound TCP [Socket] bound directly to the underlying non-VPN Cellular/Wi-Fi
     * uplink for `DomainRouteAction.BYPASS` rules. Returns the socket paired with whether a
     * dedicated non-VPN network binding succeeded.
     */
    fun createBypassNonVpnSocket(): Pair<Socket, Boolean> {
        val nonVpn = resolveNonVpnUplinkNetwork()
        var channel: SocketChannel? = null
        val nioResult = runCatching {
            SocketChannel.open().also { ch ->
                channel = ch
                if (nonVpn != null) {
                    nonVpn.bindSocket(ch.socket())
                }
            }.socket() to (nonVpn != null)
        }.onFailure {
            runCatching { channel?.close() }
        }.getOrNull()
        if (nioResult != null) return nioResult

        val socket = Socket()
        val bound = if (nonVpn != null) {
            runCatching {
                nonVpn.bindSocket(socket)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        return socket to bound
    }

    /**
     * Resolves all candidate [InetAddress] records for [host] using the underlying non-VPN uplink
     * network when available (falling back to OS DNS), ordering IPv4 addresses ahead of IPv6 so
     * multi-record speedtest CDNs connect reliably.
     */
    fun resolveHostAddressesOnNonVpn(host: String): List<InetAddress> {
        val nonVpn = resolveNonVpnUplinkNetwork()
        val raw = runCatching {
            nonVpn?.getAllByName(host)?.toList()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: InetAddress.getAllByName(host).toList()
        return raw.sortedBy { if (it is Inet4Address) 0 else 1 }
    }

    /**
     * OkHttp-compatible [SocketFactory] that binds outbound DoH sockets to the active VPN/internet
     * [Network] dynamically on each connection attempt, or chains through the user's configured
     * Upstream VPN Proxy when [upstreamConfigProvider] reports active chaining.
     */
    fun createVpnAwareSocketFactory(
        bindToVpnProvider: () -> Boolean,
        upstreamConfigProvider: (() -> com.example.model.GatewayConfig)? = null
    ): SocketFactory {
        fun isLoopbackOrLocalProxyHost(host: String?): Boolean {
            val h = host?.trim()?.lowercase().orEmpty()
            return h == "127.0.0.1" || h == "localhost" || h == "::1" || h.startsWith("127.")
        }

        fun createAppropriateSocket(targetHost: String? = null): Socket {
            val cfg = upstreamConfigProvider?.invoke()
            // CRITICAL: When OkHttp chains through a local upstream VPN proxy (e.g. 127.0.0.1:10808),
            // OkHttp calls createSocket() and connects to the proxy's loopback address. Binding a
            // loopback socket to TRANSPORT_VPN fails with ENETUNREACH/EACCES on Android!
            if ((cfg != null && cfg.hasUpstreamVpnProxyConfigured) || isLoopbackOrLocalProxyHost(targetHost)) {
                return Socket()
            }
            return createBoundOutboundSocket(bindToVpnProvider())
        }

        fun dialDirectOrChained(host: String?, port: Int): Socket {
            val cfg = upstreamConfigProvider?.invoke()
            if (cfg != null && cfg.hasUpstreamVpnProxyConfigured && !host.isNullOrBlank() && !isLoopbackOrLocalProxyHost(host)) {
                val chained = runCatching {
                    UpstreamVpnProxyDialer.connectThroughUpstreamVpn(
                        targetHost = host,
                        targetPort = port,
                        config = cfg,
                        connectTimeoutMs = 6_000
                    ).first
                }.getOrNull()
                if (chained != null) return chained
            }
            return createAppropriateSocket(host).apply {
                connect(java.net.InetSocketAddress(host, port), 10_000)
            }
        }

        return object : SocketFactory() {
            override fun createSocket(): Socket = createAppropriateSocket()

            override fun createSocket(host: String?, port: Int): Socket = dialDirectOrChained(host, port)

            override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
                createAppropriateSocket(host).apply {
                    if (localHost != null) bind(java.net.InetSocketAddress(localHost, localPort))
                    connect(java.net.InetSocketAddress(host, port), 10_000)
                }

            override fun createSocket(host: InetAddress?, port: Int): Socket {
                val ip = host?.hostAddress
                return if (!ip.isNullOrBlank()) {
                    dialDirectOrChained(ip, port)
                } else {
                    createAppropriateSocket().apply {
                        connect(java.net.InetSocketAddress(host, port), 10_000)
                    }
                }
            }

            override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
                createAppropriateSocket(address?.hostAddress).apply {
                    if (localAddress != null) bind(java.net.InetSocketAddress(localAddress, localPort))
                    connect(java.net.InetSocketAddress(address, port), 10_000)
                }
        }
    }

    /**
     * Picks the best client-facing LAN/Hotspot IPv4 address to display in connection instructions & PAC scripts.
     * Prioritizes active Wi-Fi Direct Group Owner (`192.168.49.1` / `p2p*`), then System Hotspot AP, then Wi-Fi LAN.
     */
    fun resolvePreferredLanIp(configuredBindAddress: String): String {
        if (configuredBindAddress != "0.0.0.0" && configuredBindAddress.isNotBlank()) {
            return configuredBindAddress
        }
        val list = _interfaces.value.ifEmpty {
            if (!hasInitialized) refresh()
            _interfaces.value
        }
        val p2pHotspot = list.firstOrNull {
            it.kind == InterfaceKind.HOTSPOT &&
                (it.name.lowercase().startsWith("p2p") || it.ipAddress == "192.168.49.1")
        }
        if (p2pHotspot != null) return p2pHotspot.ipAddress
        val hotspot = list.firstOrNull { it.kind == InterfaceKind.HOTSPOT }
        if (hotspot != null) return hotspot.ipAddress
        val wifi = list.firstOrNull { it.kind == InterfaceKind.WIFI }
        if (wifi != null) return wifi.ipAddress
        val usb = list.firstOrNull { it.kind == InterfaceKind.USB_TETHER }
        if (usb != null) return usb.ipAddress
        val eth = list.firstOrNull { it.kind == InterfaceKind.ETHERNET }
        if (eth != null) return eth.ipAddress
        return list.firstOrNull { it.ipAddress != "0.0.0.0" }?.ipAddress ?: "192.168.49.1"
    }

    private fun querySinglePassNetworkSnapshot(): SinglePassNetworkSnapshot {
        var vpnActive = false
        var vpnIfName: String? = null
        var hasInternet = false
        var upstreamWifiLower: String? = null
        var vpnWithInternet: Network? = null
        var anyVpn: Network? = null
        var validatedInternet: Network? = null
        var anyNonVpnInternet: Network? = null
        val transports = linkedSetOf<String>()

        runCatching {
            @Suppress("DEPRECATION")
            val allNetworks = connectivityManager.allNetworks
            for (net in allNetworks) {
                val caps = connectivityManager.getNetworkCapabilities(net) ?: continue
                val isVpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                val netHasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                if (netHasInternet) hasInternet = true

                if (isVpn) {
                    vpnActive = true
                    if (vpnIfName == null) {
                        vpnIfName = connectivityManager.getLinkProperties(net)?.interfaceName ?: "tun0"
                    }
                    if (netHasInternet && vpnWithInternet == null) {
                        vpnWithInternet = net
                    } else if (anyVpn == null) {
                        anyVpn = net
                    }
                } else {
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        transports.add("Wi-Fi")
                        if (upstreamWifiLower == null) {
                            upstreamWifiLower = connectivityManager.getLinkProperties(net)?.interfaceName?.lowercase()
                        }
                    }
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transports.add("Cellular")
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transports.add("Ethernet")
                    if (netHasInternet) {
                        if (anyNonVpnInternet == null) {
                            anyNonVpnInternet = net
                        }
                        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                            validatedInternet == null
                        ) {
                            validatedInternet = net
                        }
                    }
                }
            }

            val active = connectivityManager.activeNetwork
            if (!vpnActive && active != null) {
                val activeCaps = connectivityManager.getNetworkCapabilities(active)
                if (activeCaps != null) {
                    if (activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                        vpnActive = true
                        vpnIfName = connectivityManager.getLinkProperties(active)?.interfaceName ?: "tun0"
                        anyVpn = active
                    }
                    if (activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        hasInternet = true
                    }
                }
            }

            val nonVpnUplink = validatedInternet ?: anyNonVpnInternet
            val preferred = vpnWithInternet ?: anyVpn ?: active ?: nonVpnUplink

            // OS fallback for OEMs that hide VPN transport from ConnectivityManager
            if (!vpnActive) {
                runCatching {
                    val ifaces = NetworkInterface.getNetworkInterfaces()
                    while (ifaces != null && ifaces.hasMoreElements()) {
                        val nif = ifaces.nextElement()
                        val lower = nif.name.lowercase()
                        if ((lower.startsWith("tun") || lower.startsWith("wg") || lower.startsWith("ppp")) && nif.isUp) {
                            vpnActive = true
                            vpnIfName = nif.name
                            break
                        }
                    }
                }
            }

            val upstream = when {
                transports.isEmpty() -> if (hasInternet) "Connected" else "Offline"
                else -> transports.joinToString(" + ")
            }

            return SinglePassNetworkSnapshot(
                vpnStatus = VpnStatusInfo(
                    isVpnActive = vpnActive,
                    vpnInterfaceName = vpnIfName,
                    upstreamTransport = upstream,
                    hasInternet = hasInternet
                ),
                preferredUpstream = preferred,
                nonVpnInternet = nonVpnUplink,
                upstreamWifiInterfaceLower = upstreamWifiLower
            )
        }

        return SinglePassNetworkSnapshot(
            vpnStatus = VpnStatusInfo(),
            preferredUpstream = null,
            nonVpnInternet = null,
            upstreamWifiInterfaceLower = null
        )
    }

    private fun enumerateLocalInterfaces(upstreamWifiLower: String?): List<NetworkInterfaceInfo> {
        val result = mutableListOf(
            NetworkInterfaceInfo(
                name = "any",
                ipAddress = "0.0.0.0",
                kind = InterfaceKind.ALL
            )
        )
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                val lower = nif.name.lowercase()
                // Skip irrelevant carrier/VPN/dummy interfaces by string prefix BEFORE calling isUp/isLoopback ioctl
                var ignored = false
                for (prefix in IGNORED_INTERFACE_PREFIXES) {
                    if (lower.startsWith(prefix)) {
                        ignored = true
                        break
                    }
                }
                if (ignored) continue
                if (!nif.isUp || nif.isLoopback) continue

                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val kind = classifyInterface(lower, ip, upstreamWifiLower)
                        result.add(
                            NetworkInterfaceInfo(
                                name = nif.name,
                                ipAddress = ip,
                                kind = kind
                            )
                        )
                    }
                }
            }
        }

        return result.sortedWith(
            compareBy<NetworkInterfaceInfo> {
                when (it.kind) {
                    InterfaceKind.ALL -> 0
                    InterfaceKind.HOTSPOT -> if (it.name.lowercase().startsWith("p2p") || it.ipAddress == "192.168.49.1") 1 else 2
                    InterfaceKind.WIFI -> 3
                    InterfaceKind.USB_TETHER -> 4
                    InterfaceKind.ETHERNET -> 5
                    InterfaceKind.OTHER -> 6
                }
            }.thenBy { it.name }
        )
    }
}
