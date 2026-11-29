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
import java.net.Socket

/**
 * Client-side RelayGate Host discovery and TCP `/status` verification engine.
 *
 * Discovery sources combined in parallel:
 * 1. UDP LAN Beacon probe on port [HostBeaconBroadcaster.BEACON_PORT] (`45389`)
 * 2. Active Wi-Fi DHCP gateway + deterministic Wi-Fi Direct Group Owner (`192.168.49.1`) + classic hotspot gateways
 * 3. Previously saved Host IP (if valid private RFC 1918 LAN IP)
 *
 * Every discovered candidate is strictly validated against RFC 1918 private LAN IPv4 ranges and verified
 * live over TCP (`GET /status`) before being offered to the user.
 */
object RelayHostDiscovery {

    private val JSON_STRING_REGEX = Regex(""""([^"]+)"\s*:\s*"([^"]*)"""")
    private val JSON_INT_REGEX = Regex(""""([^"]+)"\s*:\s*(\d+)""")
    private val JSON_BOOL_REGEX = Regex(""""([^"]+)"\s*:\s*(true|false)""")

    private data class Candidate(
        val hostIp: String,
        val httpPort: Int,
        val socksPort: Int,
        val dnsPort: Int,
        val source: HostDiscoverySource
    )

    suspend fun discoverHosts(
        context: Context,
        lastSavedHostIp: String = "",
        defaultHttpPort: Int = 8080,
        defaultSocksPort: Int = 1080,
        defaultDnsPort: Int = 5353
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

        // 1. Always check active Wi-Fi gateway + Wi-Fi Direct 192.168.49.1 + standard hotspot gateways
        val wifiGatewayIp = resolveCurrentWifiGatewayIp(context)
        if (!wifiGatewayIp.isNullOrBlank()) {
            addCandidate(wifiGatewayIp, defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)
        }
        addCandidate(WifiDirectHotspotManager.DEFAULT_GROUP_OWNER_IP, defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)
        addCandidate("192.168.43.1", defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)
        addCandidate("192.168.137.1", defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.GATEWAY_PROBE)

        if (lastSavedHostIp.isNotBlank()) {
            addCandidate(lastSavedHostIp, defaultHttpPort, defaultSocksPort, defaultDnsPort, HostDiscoverySource.MANUAL)
        }

        // 2. Run UDP LAN Beacon Probe AND known-gateway TCP /status probes concurrently!
        val probeTargets = buildSet {
            add("255.255.255.255")
            add("192.168.49.1")
            add("192.168.49.255")
            if (!wifiGatewayIp.isNullOrBlank()) {
                add(wifiGatewayIp)
                val prefix = wifiGatewayIp.substringBeforeLast('.', "")
                if (prefix.isNotEmpty()) add("$prefix.255")
            }
        }

        val initialSnapshot = candidates.values.toList()
        val verified = coroutineScope {
            val beaconDeferred = async(Dispatchers.IO) { probeUdpBeacons(probeTargets) }
            val initialChecks = initialSnapshot.map { candidate ->
                async(Dispatchers.IO) {
                    verifyHostStatus(
                        hostIp = candidate.hostIp,
                        httpPort = candidate.httpPort,
                        fallbackSocksPort = candidate.socksPort,
                        fallbackDnsPort = candidate.dnsPort,
                        source = candidate.source,
                        allowLoopback = false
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
            val verifiedKeys = initialResults.map { "${it.hostIp}:${it.httpPort}" }.toSet()
            val extraBeaconChecks = beaconHosts
                .distinctBy { "${it.hostIp}:${it.httpPort}" }
                .filter { "${it.hostIp}:${it.httpPort}" !in verifiedKeys }
                .map { beacon ->
                    async(Dispatchers.IO) {
                        verifyDiscoveredBeacon(beacon, allowLoopback = false)
                    }
                }
            initialResults + extraBeaconChecks.awaitAll().filterNotNull()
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
        val strings = parseJsonStrings(rawPayload)
        val ints = parseJsonInts(rawPayload)
        val bools = parseJsonBools(rawPayload)

        if (strings["service"] != "RelayGate") return null
        val advertisedIp = strings["ip"]?.trim().orEmpty()
        val ip = when {
            ProxySecurityGuard.isPrivateLanIpv4(advertisedIp) -> advertisedIp
            ProxySecurityGuard.isPrivateLanIpv4(senderIpFallback) -> senderIpFallback!!.trim()
            else -> return null
        }
        val httpPort = ints["http"] ?: 8080
        val socksPort = ints["socks"] ?: 1080
        val dnsPort = ints["dns"] ?: 5353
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
            vpnActive = bools["vpn"] ?: false,
            dohProviderName = strings["doh"].orEmpty().ifBlank { "DoH" },
            latencyMs = 1L,
            source = HostDiscoverySource.UDP_BEACON,
            httpRunning = bools["httpUp"] ?: true,
            socksRunning = bools["socksUp"] ?: true,
            dnsRunning = bools["dnsUp"] ?: true,
            authRequired = bools["auth"] ?: false
        )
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
        allowLoopback: Boolean = false
    ): DiscoveredRelayHost? = withContext(Dispatchers.IO) {
        val cleanIp = hostIp.trim()
        val ipAllowed = ProxySecurityGuard.isPrivateLanIpv4(cleanIp) ||
            (allowLoopback && cleanIp == "127.0.0.1")
        if (!ipAllowed || !ProxySecurityGuard.isValidUnprivilegedPort(httpPort)) return@withContext null

        val started = System.nanoTime()
        runCatching {
            Socket().use { sock ->
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(cleanIp, httpPort), 600)
                sock.soTimeout = 800
                val req = "GET /status HTTP/1.1\r\nHost: $cleanIp:$httpPort\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()

                val rawBytes = readBounded(sock.getInputStream(), maxBytes = 8_192)
                val text = String(rawBytes, Charsets.UTF_8)
                val bodyStart = text.indexOf("\r\n\r\n")
                val body = if (bodyStart >= 0) text.substring(bodyStart + 4).trim() else text.trim()
                if (!body.contains("\"RelayGate\"")) return@use null

                val strings = parseJsonStrings(body)
                val ints = parseJsonInts(body)
                val bools = parseJsonBools(body)
                if (strings["service"] != "RelayGate" || strings["status"] != "running") return@use null

                val verifiedHttp = ints["httpProxyPort"]?.takeIf(ProxySecurityGuard::isValidUnprivilegedPort) ?: httpPort
                val verifiedSocks = ints["socks5Port"]?.takeIf(ProxySecurityGuard::isValidUnprivilegedPort) ?: fallbackSocksPort
                val verifiedDns = ints["dnsDohPort"]?.takeIf(ProxySecurityGuard::isValidUnprivilegedPort) ?: fallbackDnsPort
                val rttMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)

                DiscoveredRelayHost(
                    hostIp = cleanIp,
                    httpPort = verifiedHttp,
                    socksPort = verifiedSocks,
                    dnsPort = verifiedDns,
                    vpnActive = bools["vpnActive"] ?: false,
                    dohProviderName = strings["dohProvider"].orEmpty().ifBlank { "DoH" },
                    latencyMs = rttMs,
                    source = source,
                    verifiedAtMillis = System.currentTimeMillis(),
                    httpRunning = bools["httpRunning"] ?: true,
                    socksRunning = bools["socksRunning"] ?: true,
                    dnsRunning = bools["dnsRunning"] ?: true,
                    authRequired = bools["authRequired"] ?: false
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
        allowLoopback: Boolean = false
    ): DiscoveredRelayHost? = withContext(Dispatchers.IO) {
        if (beacon.httpRunning) {
            verifyHostStatus(
                hostIp = beacon.hostIp,
                httpPort = beacon.httpPort,
                fallbackSocksPort = beacon.socksPort,
                fallbackDnsPort = beacon.dnsPort,
                source = HostDiscoverySource.UDP_BEACON,
                allowLoopback = allowLoopback
            )?.let { return@withContext it }
        }
        val ipAllowed = ProxySecurityGuard.isPrivateLanIpv4(beacon.hostIp) ||
            (allowLoopback && beacon.hostIp == "127.0.0.1")
        if (!ipAllowed) return@withContext null

        if (beacon.socksRunning && ProxySecurityGuard.isValidUnprivilegedPort(beacon.socksPort)) {
            val started = System.nanoTime()
            val socksReachable = runCatching {
                Socket().use { sock ->
                    sock.tcpNoDelay = true
                    sock.soTimeout = 600
                    sock.connect(InetSocketAddress(beacon.hostIp, beacon.socksPort), 600)
                    // Confirm RFC 1928 SOCKS5 greeting
                    val methods = if (beacon.authRequired) byteArrayOf(0x05, 0x01, 0x02) else byteArrayOf(0x05, 0x01, 0x00)
                    sock.getOutputStream().write(methods)
                    sock.getOutputStream().flush()
                    val reply = ByteArray(2)
                    val n = sock.getInputStream().read(reply)
                    n == 2 && reply[0] == 0x05.toByte()
                }
            }.getOrDefault(false)
            if (socksReachable) {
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
            val dnsReachable = runCatching {
                DatagramSocket().use { udp ->
                    udp.soTimeout = 700
                    val q = DnsPacketParser.buildQueryPacket("wpad.local", DnsPacketParser.TYPE_A)
                    udp.send(DatagramPacket(q, q.size, InetAddress.getByName(beacon.hostIp), beacon.dnsPort))
                    val buf = ByteArray(512)
                    val pkt = DatagramPacket(buf, buf.size)
                    udp.receive(pkt)
                    pkt.length >= 12
                }
            }.getOrDefault(false)
            if (dnsReachable) {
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

    private fun probeUdpBeacons(targetIps: Set<String>): List<DiscoveredRelayHost> {
        val found = mutableListOf<DiscoveredRelayHost>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 180
                val probeBytes = HostBeaconBroadcaster.PROBE_MAGIC.toByteArray(Charsets.UTF_8)
                for (ip in targetIps) {
                    runCatching {
                        val addr = InetAddress.getByName(ip)
                        socket.send(DatagramPacket(probeBytes, probeBytes.size, addr, HostBeaconBroadcaster.BEACON_PORT))
                    }
                }
                var deadline = System.currentTimeMillis() + 650L
                val buf = ByteArray(1024)
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(pkt)
                        val senderIp = pkt.address?.hostAddress
                        val payload = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val parsed = parseBeaconPacket(payload, senderIpFallback = senderIp)
                        if (parsed != null) {
                            found.add(parsed)
                            // Shorten remaining window right after first verified beacon hit
                            deadline = minOf(deadline, System.currentTimeMillis() + 120L)
                        }
                    } catch (_: Exception) {
                        // Read timeout slice; continue until overall deadline
                    }
                }
            }
        }
        return found
    }

    private fun resolveCurrentWifiGatewayIp(context: Context): String? {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            @Suppress("DEPRECATION")
            for (net in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(net) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                ) {
                    val lp = cm.getLinkProperties(net) ?: continue
                    val gw = lp.routes.firstOrNull { route ->
                        route.gateway is Inet4Address && !route.gateway!!.isAnyLocalAddress
                    }?.gateway?.hostAddress
                    if (ProxySecurityGuard.isPrivateLanIpv4(gw)) {
                        return@runCatching gw
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun parseJsonStrings(json: String): Map<String, String> =
        JSON_STRING_REGEX.findAll(json).associate { it.groupValues[1] to it.groupValues[2] }

    private fun parseJsonInts(json: String): Map<String, Int> =
        JSON_INT_REGEX.findAll(json).mapNotNull { m ->
            m.groupValues[2].toIntOrNull()?.let { m.groupValues[1] to it }
        }.toMap()

    private fun parseJsonBools(json: String): Map<String, Boolean> =
        JSON_BOOL_REGEX.findAll(json).associate { it.groupValues[1] to (it.groupValues[2] == "true") }
}
