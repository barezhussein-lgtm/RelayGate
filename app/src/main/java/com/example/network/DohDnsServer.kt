package com.example.network

import com.example.model.GatewayConfig
import com.example.model.TrafficStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.io.EOFException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/**
 * Local Private DNS Server (UDP + TCP) forwarding LAN/Hotspot client DNS queries over
 * HTTP/2 multiplexed DNS-over-HTTPS (DoH) with bounded concurrency, Client IP Access Control,
 * and Ad/Tracker Shield.
 */
class DohDnsServer(
    private val dohResolver: DohResolver,
    private val configProvider: () -> GatewayConfig,
    private val isVpnAllowed: () -> Boolean,
    private val preferredLanIpProvider: () -> String = { "192.168.43.1" }
) {
    private var udpSocket: DatagramSocket? = null
    private var tcpServerSocket: ServerSocket? = null
    private var udpJob: Job? = null
    private var tcpJob: Job? = null
    private val querySemaphore = Semaphore(128)
    private val activeTcpSockets = ConcurrentHashMap.newKeySet<Socket>()

    @Volatile
    var isRunning: Boolean = false
        private set

    fun isHealthy(): Boolean = isRunning &&
        udpSocket?.let { !it.isClosed && it.isBound } == true &&
        tcpServerSocket?.let { !it.isClosed && it.isBound } == true

    fun start(scope: CoroutineScope, bindAddress: String, port: Int) {
        stop()
        val bindAddr = InetAddress.getByName(bindAddress)

        val udp: DatagramSocket
        val tcp: ServerSocket
        try {
            udp = DatagramSocket(null).apply {
                reuseAddress = true
                receiveBufferSize = 256 * 1024
                sendBufferSize = 256 * 1024
                bind(InetSocketAddress(bindAddr, port))
            }
            udpSocket = udp

            tcp = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(bindAddr, port), 256)
            }
            tcpServerSocket = tcp
        } catch (e: Exception) {
            stop()
            throw e
        }
        isRunning = true

        udpJob = scope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
            RelayBufferPool.borrowPacketBuffer().use { pooled ->
                val buffer = pooled.array
                val packet = DatagramPacket(buffer, buffer.size)
                while (isActive && !udp.isClosed) {
                    try {
                        packet.setLength(buffer.size)
                        udp.receive(packet)
                        val packetLen = packet.length
                        val clientAddress = packet.address
                        val clientPort = packet.port

                        if (!querySemaphore.tryAcquire()) {
                            // Drop/SERVFAIL immediately under extreme DNS flood without copying payload
                            val busyResp = DnsPacketParser.buildErrorResponse(buffer, packetLen, rcode = 2)
                            runCatching {
                                udp.send(DatagramPacket(busyResp, busyResp.size, clientAddress, clientPort))
                            }
                            continue
                        }

                        val queryCopy = buffer.copyOf(packetLen)
                        launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                            try {
                                val responseBytes = handleDnsQuery(
                                    queryPacket = queryCopy,
                                    clientIp = clientAddress.hostAddress ?: "unknown"
                                )
                                if (responseBytes != null && !udp.isClosed) {
                                    runCatching {
                                        val outPacket = DatagramPacket(
                                            responseBytes,
                                            responseBytes.size,
                                            clientAddress,
                                            clientPort
                                        )
                                        udp.send(outPacket)
                                        GatewayTelemetryStore.recordBytes(
                                            clientIp = clientAddress.hostAddress ?: "unknown",
                                            upBytes = queryCopy.size.toLong(),
                                            downBytes = responseBytes.size.toLong()
                                        )
                                    }
                                }
                            } finally {
                                querySemaphore.release()
                            }
                        }
                    } catch (_: Exception) {
                        if (udp.isClosed) break
                    }
                }
            }
        }

        tcpJob = scope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
            while (isActive && !tcp.isClosed) {
                try {
                    val clientSocket = tcp.accept()
                    if (!querySemaphore.tryAcquire()) {
                        runCatching { clientSocket.close() }
                        continue
                    }
                    activeTcpSockets.add(clientSocket)
                    launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                        try {
                            handleTcpDnsClient(clientSocket)
                        } finally {
                            activeTcpSockets.remove(clientSocket)
                            querySemaphore.release()
                        }
                    }
                } catch (_: Exception) {
                    if (tcp.isClosed) break
                }
            }
        }
    }

    fun stop() {
        isRunning = false
        udpJob?.cancel()
        tcpJob?.cancel()
        runCatching { udpSocket?.close() }
        runCatching { tcpServerSocket?.close() }
        udpSocket = null
        tcpServerSocket = null
        activeTcpSockets.forEach { sock -> runCatching { sock.close() } }
        activeTcpSockets.clear()
    }

    private suspend fun handleTcpDnsClient(socket: Socket) {
        val clientIp = socket.inetAddress?.hostAddress ?: "unknown"
        socket.use { s ->
            try {
                SocketRelayEngine.tuneSocket(s, idleTimeoutMs = 15_000)
                val input = s.getInputStream()
                val output = s.getOutputStream()
                val scopeActive = kotlin.coroutines.coroutineContext
                RelayBufferPool.borrowPacketBuffer().use { pooled ->
                    val frameScratch = pooled.array
                    while (scopeActive.isActive && !s.isClosed) {
                        val msgLen = readUnsignedShortOrEof(input)
                        if (msgLen < 0) break
                        if (msgLen !in 12..65535) break

                        val queryBytes = ByteArray(msgLen)
                        readFully(input, queryBytes)
                        val responseBytes = handleDnsQuery(queryBytes, clientIp) ?: break
                        val respLen = responseBytes.size
                        if (respLen + 2 <= frameScratch.size) {
                            frameScratch[0] = ((respLen ushr 8) and 0xFF).toByte()
                            frameScratch[1] = (respLen and 0xFF).toByte()
                            System.arraycopy(responseBytes, 0, frameScratch, 2, respLen)
                            output.write(frameScratch, 0, respLen + 2)
                        } else {
                            frameScratch[0] = ((respLen ushr 8) and 0xFF).toByte()
                            frameScratch[1] = (respLen and 0xFF).toByte()
                            output.write(frameScratch, 0, 2)
                            output.write(responseBytes)
                        }
                        output.flush()
                        GatewayTelemetryStore.recordBytes(
                            clientIp = clientIp,
                            upBytes = queryBytes.size.toLong(),
                            downBytes = respLen.toLong()
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Client closed or timed out TCP DNS connection
            }
        }
    }

    private fun readUnsignedShortOrEof(input: InputStream): Int {
        val hi = input.read()
        if (hi < 0) return -1
        val lo = input.read()
        if (lo < 0) return -1
        return ((hi and 0xFF) shl 8) or (lo and 0xFF)
    }

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) throw EOFException("Truncated TCP DNS query")
            offset += read
        }
    }

    private suspend fun handleDnsQuery(queryPacket: ByteArray, clientIp: String): ByteArray? {
        val parsedQuery = DnsPacketParser.parseQuery(queryPacket)
        val domain = parsedQuery?.domain ?: "<malformed>"
        val qTypeName = parsedQuery?.qTypeName ?: "?"
        val config = configProvider()

        // 1. Unified IP / MAC Blacklist & Whitelist access control
        val resolvedMac = NeighborArpResolver.resolveMac(clientIp)
        val accessDecision = AccessControlEngine.evaluate(clientIp, resolvedMac, config)
        if (!accessDecision.allowed) {
            GatewayTelemetryStore.recordDnsActivity(
                clientIp = clientIp,
                domain = domain,
                qTypeName = qTypeName,
                status = TrafficStatus.BLOCKED,
                latencyMs = 0L,
                detail = accessDecision.reason,
                fromCache = false,
                cacheSize = dohResolver.cacheSize()
            )
            return DnsPacketParser.buildErrorResponse(queryPacket, queryPacket.size, rcode = 5)
        }

        // 2. VPN Kill Switch
        if (!isVpnAllowed()) {
            GatewayTelemetryStore.recordDnsActivity(
                clientIp = clientIp,
                domain = domain,
                qTypeName = qTypeName,
                status = TrafficStatus.BLOCKED,
                latencyMs = 0L,
                detail = "VPN Kill Switch active (no VPN detected)",
                fromCache = false,
                cacheSize = dohResolver.cacheSize()
            )
            return DnsPacketParser.buildErrorResponse(queryPacket, queryPacket.size, rcode = 5)
        }

        // 3. Ad & Tracker Shield / Custom Domain Blocklist
        if (SocketRelayEngine.isDomainBlocked(domain, config)) {
            GatewayTelemetryStore.recordDnsActivity(
                clientIp = clientIp,
                domain = domain,
                qTypeName = qTypeName,
                status = TrafficStatus.BLOCKED,
                latencyMs = 0L,
                detail = "Blocked by Privacy Shield (NXDOMAIN)",
                fromCache = false,
                cacheSize = dohResolver.cacheSize()
            )
            return DnsPacketParser.buildErrorResponse(queryPacket, queryPacket.size, rcode = 3)
        }

        // 4. Local WPAD / RelayGate Auto-Discovery A-record resolution when Zero-Config is active
        val normalizedDomain = domain.trim().trimEnd('.').lowercase()
        if (config.zeroConfigEnabled &&
            parsedQuery?.qType == DnsPacketParser.TYPE_A &&
            (normalizedDomain == "wpad" ||
                normalizedDomain == "wpad.local" ||
                normalizedDomain == "wpad.lan" ||
                normalizedDomain == "wpad.home.arpa" ||
                normalizedDomain == "relaygate.local")
        ) {
            val lanIp = preferredLanIpProvider()
            val localResp = DnsPacketParser.buildLocalARecordResponse(queryPacket, lanIp, ttlSeconds = 60)
            if (localResp != null) {
                GatewayTelemetryStore.recordDnsActivity(
                    clientIp = clientIp,
                    domain = domain,
                    qTypeName = qTypeName,
                    status = TrafficStatus.RESOLVED,
                    latencyMs = 1L,
                    detail = "WPAD Auto-Discovery -> $lanIp",
                    fromCache = false,
                    cacheSize = dohResolver.cacheSize()
                )
                return localResp
            }
        }

        val primaryUrl = config.effectiveDohUrl()
        val result = dohResolver.resolveWireQuery(
            queryPacket = queryPacket,
            overrideUrl = primaryUrl,
            allowFailover = true
        )
        return result.fold(
            onSuccess = { res ->
                val answerSummary = res.parsed?.answers?.take(2)?.joinToString(", ")
                    .orEmpty()
                    .ifEmpty { res.parsed?.rcodeName ?: "NOERROR" }
                val providerLabel = if (!res.fromCache &&
                    res.resolvedProviderName != null &&
                    res.resolvedUrl.isNotEmpty() &&
                    !res.resolvedUrl.equals(primaryUrl, ignoreCase = true)
                ) {
                    "${res.resolvedProviderName} (Failover)"
                } else {
                    config.effectiveDohDisplayName()
                }
                GatewayTelemetryStore.recordDnsActivity(
                    clientIp = clientIp,
                    domain = domain,
                    qTypeName = qTypeName,
                    status = if (res.fromCache) TrafficStatus.CACHED else TrafficStatus.RESOLVED,
                    latencyMs = res.latencyMs,
                    detail = if (res.fromCache) "Cache hit -> $answerSummary" else "$providerLabel -> $answerSummary",
                    fromCache = res.fromCache,
                    cacheSize = dohResolver.cacheSize()
                )
                res.responsePacket
            },
            onFailure = { err ->
                GatewayTelemetryStore.recordDnsActivity(
                    clientIp = clientIp,
                    domain = domain,
                    qTypeName = qTypeName,
                    status = TrafficStatus.ERROR,
                    latencyMs = 0L,
                    detail = err.message ?: "DoH upstream error",
                    fromCache = false,
                    cacheSize = dohResolver.cacheSize()
                )
                DnsPacketParser.buildErrorResponse(queryPacket, queryPacket.size, rcode = 2)
            }
        )
    }
}
