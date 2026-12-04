package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.model.DiscoveredRelayHost
import com.example.model.HostDiscoverySource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Client-side RelayGate Host discovery and TCP `/status` verification engine.
 *
 * Discovery sources combined in parallel:
 * 1. UDP LAN Beacon probe on port [HostBeaconBroadcaster.BEACON_PORT] (`45389`) across global,
 *    Wi-Fi Direct (`192.168.49.255`), and active local Wi-Fi/AP/P2P subnet broadcast addresses
 * 2. Active Wi-Fi DHCP gateway + local `wlan`/`p2p`/`ap` `.1` gateways + deterministic Wi-Fi Direct
 *    Group Owner (`192.168.49.1`) + classic hotspot gateways
 * 3. Previously saved Host IP (with SOCKS5/DoH fallback if Host disabled HTTP `/status`)
 *
 * Every discovered candidate is strictly validated against RFC 1918 private LAN IPv4 ranges and verified
 * live before being offered to the user.
 */
object RelayHostDiscovery {

    private val JSON_FIELD_REGEX = Regex(""""([^"]+)"\s*:\s*(?:"([^"]*)"|(true|false)|(\d+))""")
    private val PROBE_MAGIC_BYTES = HostBeaconBroadcaster.PROBE_MAGIC.toByteArray(Charsets.UTF_8)

    private data class Candidate(
        val hostIp: String,
        val httpPort: Int,
        val socksPort: Int,
        val dnsPort: Int,
        val source: HostDiscoverySource
    )

    private data class WifiDiscoveryHints(
        val gatewayIps: Set<String>,
        val subnetPrefixes: Set<String>
    )

    private data class ParsedJsonFields(
        val strings: Map<String, String>,
        val ints: Map<String, Int>,
        val bools: Map<String, Boolean>
    )

    suspend fun discoverHosts(
        context: Context,
        lastSavedHostIp: String = "",
        defaultHttpPort: Int = 8080,
        defaultSocksPort: Int = 1080,
        defaultDnsPort: Int = 5353,
        protectSocket: ((Socket) -> Boolean)? = null,
        protectDatagram: ((DatagramSocket) -> Boolean)? = null
    ): List<DiscoveredRelayHost> = withContext(Dispatchers.IO) {
        val candidates = linkedMapOf<String, Candidate>()

        fun addCandidate(
            ip: String,
            http: Int,
            socks: Int,
            dns: Int,
            source: HostDiscoverySource
        ) {
            val cleanIp = ip.trim()
            if (!ProxySecurityGuard.isPrivateLanIpv4(cleanIp)) return
            if (!ProxySecurityGuard.isValidUnprivilegedPort(http)) return
            val key = "$cleanIp:$http"
            if (!candidates.containsKey(key) || source == HostDiscoverySource.UDP_BEACON) {
                candidates[key] = Candidate(cleanIp, http, socks, dns, source)
            }
        }

        // 1. Collect active Wi-Fi gateways & local wlan/p2p/ap subnets in a single pass
        val hints = collectWifiDiscoveryHints(context)
        for (gwIp in hints.gatewayIps) {
            addCandidate(gwIp, defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)
        }
        for (prefix in hints.subnetPrefixes) {
            addCandidate("$prefix.1", defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)
        }
        addCandidate(WifiDirectHotspotManager.DEFAULT_GROUP_OWNER_IP, defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)
        addCandidate("192.168.43.1", defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)
        addCandidate("192.168.137.1", defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)

        val cleanSavedIp = lastSavedHostIp.trim()
        if (cleanSavedIp.isNotEmpty()) {
            addCandidate(cleanSavedIp, defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.MANUAL)
        }

        // 2. Run UDP LAN Beacon Probe AND known-gateway TCP `/status` probes concurrently
        val probeTargets = buildSet {
            add("255.255.255.255")
            add(WifiDirectHotspotManager.DEFAULT_GROUP_OWNER_IP)
            add("192.168.49.255")
            for (gwIp in hints.gatewayIps) {
                add(gwIp)
                val prefix = gwIp.substringBeforeLast('.', "")
                if (prefix.isNotEmpty()) add("$prefix.255")
            }
            for (prefix in hints.subnetPrefixes) {
                add("$prefix.255")
                add("$prefix.1")
            }
            if (ProxySecurityGuard.isPrivateLanIpv4(cleanSavedIp)) {
                add(cleanSavedIp)
            }
        }

        val initialSnapshot = candidates.values.toList()
        val verified = coroutineScope {
            val beaconDeferred = async(Dispatchers.IO) {
                probeUdpBeacons(probeTargets, protectDatagram = protectDatagram)
            }
            val initialChecks = initialSnapshot.map { candidate ->
                async(Dispatchers.IO) {
                    verifyHostStatus(
                        hostIp = candidate.hostIp,
                        httpPort = candidate.httpPort,
                        fallbackSocksPort = candidate.socksPort,
                        fallbackDnsPort = candidate.dnsPort,
                        source = candidate.source,
                        allowLoopback = false,
                        connectTimeoutMs = 450,
                        soTimeoutMs = 650,
                        protectSocket = protectSocket
                    )
                }
            }

            val beaconHosts = beaconDeferred.await()
            val beaconMap = beaconHosts.associateBy { "${it.hostIp}:${it.httpPort}" }
            val initialResults = initialChecks.awaitAll().filterNotNull().map { host ->
                val key = "${host.hostIp}:${host.httpPort}"
                if (key in beaconMap) {
                    host.copy(source = HostDiscoverySource.UDP_BEACON)
                } else {
                    host
                }
            }
            val verifiedKeys = initialResults.mapTo(HashSet()) { "${it.hostIp}:${it.httpPort}" }
            val extraBeaconChecks = beaconHosts
                .distinctBy { "${it.hostIp}:${it.httpPort}" }
                .filter { "${it.hostIp}:${it.httpPort}" !in verifiedKeys }
                .map { beacon ->
                    async(Dispatchers.IO) {
                        verifyDiscoveredBeacon(
                            beacon = beacon,
                            allowLoopback = false,
                            protectSocket = protectSocket,
                            protectDatagram = protectDatagram
                        )
                    }
                }
            val verifiedExtras = extraBeaconChecks.awaitAll().filterNotNull()
            val combined = initialResults + verifiedExtras

            // Fallback probe for saved Host IP when Host is in SOCKS5-only or DoH-only mode and UDP beacons are filtered
            val savedAlreadyFound = cleanSavedIp.isNotEmpty() && combined.any { it.hostIp == cleanSavedIp }
            val savedFallback = if (!savedAlreadyFound && ProxySecurityGuard.isPrivateLanIpv4(cleanSavedIp)) {
                probeNonHttpFallbackHost(
                    hostIp = cleanSavedIp,
                    httpPort = defaultHttpPort,
                    socksPort = defaultSocksPort,
                    dnsPort = defaultDnsPort,
                    source = HostDiscoverySource.MANUAL,
                    protectSocket = protectSocket,
                    protectDatagram = protectDatagram
                )
            } else {
                null
            }

            if (savedFallback != null) combined + savedFallback else combined
        }

        verified
            .distinctBy { it.key }
            .sortedWith(
                compareBy<DiscoveredRelayHost> { it.source != HostDiscoverySource.UDP_BEACON }
                    .thenBy { !it.vpnActive }
                    .thenBy { it.latencyMs }
            )
    }

    /**
     * Parses a UDP beacon JSON packet from [HostBeaconBroadcaster] and validates private LAN IPv4 + ports.
     * Pure helper suitable for JVM unit testing.
     */
    fun parseBeaconPacket(rawPayload: String, senderIpFallback: String? = null): DiscoveredRelayHost? {
        if (!rawPayload.contains("\"RelayGate\"")) return null
        val fields = parseJsonFields(rawPayload)

        if (fields.strings["service"] != "RelayGate") return null
        if (fields.strings["status"] == "stopped") return null
        val advertisedIp = fields.strings["ip"]?.trim().orEmpty()
        val ip = when {
            ProxySecurityGuard.isPrivateLanIpv4(advertisedIp) -> advertisedIp
            ProxySecurityGuard.isPrivateLanIpv4(senderIpFallback) -> senderIpFallback!!.trim()
            else -> return null
        }
        val httpPort = fields.ints["http"] ?: 8080
        val socksPort = fields.ints["socks"] ?: 1080
        val dnsPort = fields.ints["dns"] ?: 5353
        if (!ProxySecurityGuard.isValidUnprivilegedPort(httpPort) ||
            !ProxySecurityGuard.isValidUnprivilegedPort(socksPort) ||
            !ProxySecurityGuard.isValidUnprivilegedPort(dnsPort)
        ) {
            return null
        }
        return DiscoveredRelayHost(
            hostIp = ip,
            httpPort = httpPort,
            socksPort = socksPort,
            dnsPort = dnsPort,
            vpnActive = fields.bools["vpn"] ?: false,
            dohProviderName = fields.strings["doh"].orEmpty().ifBlank { "DoH" },
            latencyMs = 1L,
            source = HostDiscoverySource.UDP_BEACON,
            httpRunning = fields.bools["httpUp"] ?: true,
            socksRunning = fields.bools["socksUp"] ?: true,
            dnsRunning = fields.bools["dnsUp"] ?: true,
            authRequired = fields.bools["auth"] ?: false
        )
    }

    /**
     * Parses a UDP Host shutdown goodbye beacon from [HostBeaconBroadcaster.buildGoodbyePayload]
     * and returns the verified private LAN Host IP, or `null` otherwise.
     */
    fun parseGoodbyeHostIp(rawPayload: String, senderIpFallback: String? = null): String? {
        if (!rawPayload.contains("\"RelayGate\"") || !rawPayload.contains("\"stopped\"")) return null
        val fields = parseJsonFields(rawPayload)
        if (fields.strings["service"] != "RelayGate" || fields.strings["status"] != "stopped") return null
        val advertisedIp = fields.strings["ip"]?.trim().orEmpty()
        return when {
            ProxySecurityGuard.isPrivateLanIpv4(advertisedIp) -> advertisedIp
            ProxySecurityGuard.isPrivateLanIpv4(senderIpFallback) -> senderIpFallback!!.trim()
            else -> null
        }
    }

    /**
     * Verifies a specific Host IP:port via live TCP `GET /status` and returns a validated [DiscoveredRelayHost].
     */
    suspend fun verifyHostStatus(
        hostIp: String,
        httpPort: Int,
        fallbackSocksPort: Int = 1080,
        fallbackDnsPort: Int = 5353,
        source: HostDiscoverySource = HostDiscoverySource.MANUAL,
        allowLoopback: Boolean = false,
        connectTimeoutMs: Int = 550,
        soTimeoutMs: Int = 750,
        protectSocket: ((Socket) -> Boolean)? = null
    ): DiscoveredRelayHost? = withContext(Dispatchers.IO) {
        val cleanIp = hostIp.trim()
        val ipAllowed = ProxySecurityGuard.isPrivateLanIpv4(cleanIp) ||
            (allowLoopback && cleanIp == "127.0.0.1")
        if (!ipAllowed || !ProxySecurityGuard.isValidUnprivilegedPort(httpPort)) return@withContext null

        val started = System.nanoTime()
        runCatching {
            Socket().use { sock ->
                protectSocket?.invoke(sock)
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(cleanIp, httpPort), connectTimeoutMs)
                sock.soTimeout = soTimeoutMs
                val req = "GET /status HTTP/1.1\r\nHost: $cleanIp:$httpPort\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()

                val rawBytes = readBounded(sock.getInputStream(), maxBytes = 8_192)
                val text = String(rawBytes, Charsets.UTF_8)
                val bodyStart = text.indexOf("\r\n\r\n")
                val body = if (bodyStart >= 0) text.substring(bodyStart + 4).trim() else text.trim()
                if (!body.contains("\"RelayGate\"")) return@use null

                val fields = parseJsonFields(body)
                if (fields.strings["service"] != "RelayGate" || fields.strings["status"] != "running") return@use null

                val verifiedHttp = fields.ints["httpProxyPort"]?.takeIf(ProxySecurityGuard::isValidUnprivilegedPort) ?: httpPort
                val verifiedSocks = fields.ints["socks5Port"]?.takeIf(ProxySecurityGuard::isValidUnprivilegedPort) ?: fallbackSocksPort
                val verifiedDns = fields.ints["dnsDohPort"]?.takeIf(ProxySecurityGuard::isValidUnprivilegedPort) ?: fallbackDnsPort
                val rttMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)

                DiscoveredRelayHost(
                    hostIp = cleanIp,
                    httpPort = verifiedHttp,
                    socksPort = verifiedSocks,
                    dnsPort = verifiedDns,
                    vpnActive = fields.bools["vpnActive"] ?: false,
                    dohProviderName = fields.strings["dohProvider"].orEmpty().ifBlank { "DoH" },
                    latencyMs = rttMs,
                    source = source,
                    verifiedAtMillis = System.currentTimeMillis(),
                    httpRunning = fields.bools["httpRunning"] ?: true,
                    socksRunning = fields.bools["socksRunning"] ?: true,
                    dnsRunning = fields.bools["dnsRunning"] ?: true,
                    authRequired = fields.bools["authRequired"] ?: false
                )
            }
        }.getOrNull()
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(512)
        val buf = ByteArray(1024)
        var total = 0
        while (total < maxBytes) {
            val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    /**
     * Verifies a UDP-discovered Host beacon. Uses live TCP `/status` when the Host's HTTP port
     * is active, and falls back to verifying the Host's active SOCKS5 TCP port or DoH UDP port
     * when the Host is running in SOCKS5-only or DoH-only mode.
     */
    internal suspend fun verifyDiscoveredBeacon(
        beacon: DiscoveredRelayHost,
        allowLoopback: Boolean = false,
        protectSocket: ((Socket) -> Boolean)? = null,
        protectDatagram: ((DatagramSocket) -> Boolean)? = null
    ): DiscoveredRelayHost? = withContext(Dispatchers.IO) {
        if (beacon.httpRunning) {
            verifyHostStatus(
                hostIp = beacon.hostIp,
                httpPort = beacon.httpPort,
                fallbackSocksPort = beacon.socksPort,
                fallbackDnsPort = beacon.dnsPort,
                source = HostDiscoverySource.UDP_BEACON,
                allowLoopback = allowLoopback,
                protectSocket = protectSocket
            )?.let { return@withContext it }
        }
        val ipAllowed = ProxySecurityGuard.isPrivateLanIpv4(beacon.hostIp) ||
            (allowLoopback && beacon.hostIp == "127.0.0.1")
        if (!ipAllowed) return@withContext null

        if (beacon.socksRunning && ProxySecurityGuard.isValidUnprivilegedPort(beacon.socksPort)) {
            val started = System.nanoTime()
            if (probeSocks5Port(beacon.hostIp, beacon.socksPort, authRequired = beacon.authRequired, timeoutMs = 500, protectSocket = protectSocket)) {
                val rtt = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                return@withContext beacon.copy(
                    latencyMs = rtt,
                    verifiedAtMillis = System.currentTimeMillis(),
                    source = HostDiscoverySource.UDP_BEACON
                )
            }
        }

        if (beacon.dnsRunning && ProxySecurityGuard.isValidUnprivilegedPort(beacon.dnsPort)) {
            val started = System.nanoTime()
            if (probeDnsUdpPort(beacon.hostIp, beacon.dnsPort, timeoutMs = 550, protectDatagram = protectDatagram)) {
                val rtt = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                return@withContext beacon.copy(
                    latencyMs = rtt,
                    verifiedAtMillis = System.currentTimeMillis(),
                    source = HostDiscoverySource.UDP_BEACON
                )
            }
        }
        null
    }

    internal suspend fun probeNonHttpFallbackHost(
        hostIp: String,
        httpPort: Int,
        socksPort: Int,
        dnsPort: Int,
        source: HostDiscoverySource,
        protectSocket: ((Socket) -> Boolean)? = null,
        protectDatagram: ((DatagramSocket) -> Boolean)? = null
    ): DiscoveredRelayHost? = coroutineScope {
        val started = System.nanoTime()
        val socksJob = async(Dispatchers.IO) {
            if (ProxySecurityGuard.isValidUnprivilegedPort(socksPort)) {
                probeSocks5Port(hostIp, socksPort, authRequired = true, timeoutMs = 450, protectSocket = protectSocket)
            } else {
                false
            }
        }
        val dnsJob = async(Dispatchers.IO) {
            if (ProxySecurityGuard.isValidUnprivilegedPort(dnsPort)) {
                probeDnsUdpPort(hostIp, dnsPort, timeoutMs = 450, protectDatagram = protectDatagram)
            } else {
                false
            }
        }
        val socksReachable = socksJob.await()
        val dnsReachable = dnsJob.await()
        if (!socksReachable && !dnsReachable) return@coroutineScope null

        val rttMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        DiscoveredRelayHost(
            hostIp = hostIp,
            httpPort = httpPort,
            socksPort = socksPort,
            dnsPort = dnsPort,
            vpnActive = false,
            dohProviderName = "DoH",
            latencyMs = rttMs,
            source = source,
            verifiedAtMillis = System.currentTimeMillis(),
            httpRunning = false,
            socksRunning = socksReachable,
            dnsRunning = dnsReachable,
            authRequired = false
        )
    }

    private fun probeSocks5Port(
        hostIp: String,
        socksPort: Int,
        authRequired: Boolean,
        timeoutMs: Int,
        protectSocket: ((Socket) -> Boolean)? = null
    ): Boolean = runCatching {
        Socket().use { sock ->
            protectSocket?.invoke(sock)
            sock.tcpNoDelay = true
            sock.soTimeout = timeoutMs
            sock.connect(InetSocketAddress(hostIp, socksPort), timeoutMs)
            val methods = if (authRequired) {
                byteArrayOf(0x05, 0x02, 0x00, 0x02)
            } else {
                byteArrayOf(0x05, 0x01, 0x00)
            }
            sock.getOutputStream().write(methods)
            sock.getOutputStream().flush()
            val reply = ByteArray(2)
            val n = sock.getInputStream().read(reply)
            n == 2 && reply[0] == 0x05.toByte()
        }
    }.getOrDefault(false)

    private fun probeDnsUdpPort(
        hostIp: String,
        dnsPort: Int,
        timeoutMs: Int,
        protectDatagram: ((DatagramSocket) -> Boolean)? = null
    ): Boolean =
        runCatching {
            DatagramSocket().use { udp ->
                protectDatagram?.invoke(udp)
                udp.soTimeout = timeoutMs
                val q = DnsPacketParser.buildQueryPacket("wpad.local", DnsPacketParser.TYPE_A)
                udp.send(DatagramPacket(q, q.size, InetAddress.getByName(hostIp), dnsPort))
                val buf = ByteArray(512)
                val pkt = DatagramPacket(buf, buf.size)
                udp.receive(pkt)
                pkt.length >= 12
            }
        }.getOrDefault(false)

    private fun probeUdpBeacons(
        targetIps: Set<String>,
        listenWindowMs: Long = 450L,
        protectDatagram: ((DatagramSocket) -> Boolean)? = null
    ): List<DiscoveredRelayHost> {
        val found = mutableListOf<DiscoveredRelayHost>()
        runCatching {
            DatagramSocket().use { socket ->
                protectDatagram?.invoke(socket)
                socket.broadcast = true
                socket.soTimeout = 120
                val sendPkt = DatagramPacket(PROBE_MAGIC_BYTES, PROBE_MAGIC_BYTES.size)
                sendPkt.port = HostBeaconBroadcaster.BEACON_PORT
                for (ip in targetIps) {
                    runCatching {
                        sendPkt.address = InetAddress.getByName(ip)
                        socket.send(sendPkt)
                    }
                }
                var deadline = System.currentTimeMillis() + listenWindowMs
                val buf = ByteArray(1024)
                val pkt = DatagramPacket(buf, buf.size)
                while (System.currentTimeMillis() < deadline) {
                    pkt.setLength(buf.size)
                    try {
                        socket.receive(pkt)
                        val senderIp = pkt.address?.hostAddress
                        val payload = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val parsed = parseBeaconPacket(payload, senderIpFallback = senderIp)
                        if (parsed != null) {
                            found.add(parsed)
                            // Shorten remaining window right after first verified beacon hit
                            deadline = minOf(deadline, System.currentTimeMillis() + 80L)
                        }
                    } catch (_: Exception) {
                        // Read timeout slice; continue until overall deadline
                    }
                }
            }
        }
        return found
    }

    private fun collectWifiDiscoveryHints(context: Context): WifiDiscoveryHints {
        val gateways = linkedSetOf<String>()
        val prefixes = linkedSetOf<String>()

        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            @Suppress("DEPRECATION")
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                ) {
                    val lp = cm.getLinkProperties(net) ?: continue
                    for (route in lp.routes) {
                        val gw = route.gateway
                        if (gw is Inet4Address && !gw.isAnyLocalAddress) {
                            val ip = gw.hostAddress
                            if (ProxySecurityGuard.isPrivateLanIpv4(ip)) {
                                gateways.add(ip!!)
                                prefixes.add(ip.substringBeforeLast('.'))
                            }
                        }
                    }
                    for (linkAddr in lp.linkAddresses) {
                        val addr = linkAddr.address
                        if (addr is Inet4Address) {
                            val ip = addr.hostAddress
                            if (ProxySecurityGuard.isPrivateLanIpv4(ip)) {
                                prefixes.add(ip!!.substringBeforeLast('.'))
                            }
                        }
                    }
                }
            }
        }

        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (!name.startsWith("wlan") && !name.startsWith("p2p") && !name.startsWith("ap")) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        val ip = addr.hostAddress
                        if (ProxySecurityGuard.isPrivateLanIpv4(ip)) {
                            prefixes.add(ip!!.substringBeforeLast('.'))
                        }
                    }
                }
            }
        }

        return WifiDiscoveryHints(gatewayIps = gateways, subnetPrefixes = prefixes)
    }

    private fun parseJsonFields(json: String): ParsedJsonFields {
        val strings = HashMap<String, String>(8)
        val ints = HashMap<String, Int>(8)
        val bools = HashMap<String, Boolean>(8)
        for (match in JSON_FIELD_REGEX.findAll(json)) {
            val key = match.groupValues[1]
            val strVal = match.groups[2]?.value
            if (strVal != null) {
                strings[key] = strVal
                continue
            }
            val boolVal = match.groups[3]?.value
            if (boolVal != null) {
                bools[key] = (boolVal == "true")
                continue
            }
            val intVal = match.groups[4]?.value?.toIntOrNull()
            if (intVal != null) {
                ints[key] = intVal
            }
        }
        return ParsedJsonFields(strings = strings, ints = ints, bools = bools)
    }
}
