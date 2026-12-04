package com.example.network

import com.example.model.DomainRouteAction
import com.example.model.GatewayConfig
import com.example.model.ProtocolType
import com.example.model.TrafficStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap

/**
 * Optimized RFC 1928 / RFC 1929 SOCKS5 Proxy Server with NioSocketReactor / SocketRelayEngine
 * half-close streaming, Force DoH fail-closed resolution, Privacy Shield filtering, and Client IP Access Control.
 */
class Socks5ProxyServer(
    private val dohResolver: DohResolver,
    private val configProvider: () -> GatewayConfig,
    private val isVpnAllowed: () -> Boolean,
    private val preferredLanIpProvider: () -> String = { "" },
    private val outboundSocketFactory: () -> Socket = { SocketChannel.open().socket() },
    private val bypassSocketFactory: () -> Pair<Socket, Boolean> = { SocketChannel.open().socket() to false },
    private val bypassDnsResolver: (String) -> List<InetAddress> = { host ->
        InetAddress.getAllByName(host).toList().sortedBy { if (it is Inet4Address) 0 else 1 }
    }
) {
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val quotaManager = ClientConnectionQuotaManager(
        maxTotalSlots = ProxyConcurrencyPools.SOCKS_MAX_CONNECTIONS,
        reservedNeighborPercent = 25,
        guaranteedFloorPerClient = 12
    )
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()

    companion object {
        private val REPLY_NO_ACCEPTABLE = byteArrayOf(0x05, 0xFF.toByte())
        private val REPLY_METHOD_NONE = byteArrayOf(0x05, 0x00)
        private val REPLY_METHOD_USERPASS = byteArrayOf(0x05, 0x02)
        private val REPLY_AUTH_OK = byteArrayOf(0x01, 0x00)
        private val REPLY_AUTH_FAIL = byteArrayOf(0x01, 0x01)
        private val REPLY_SUCCESS = byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0)
        private val REPLY_NOT_ALLOWED = byteArrayOf(0x05, 0x02, 0x00, 0x01, 0, 0, 0, 0, 0, 0)
        private val REPLY_HOST_UNREACHABLE = byteArrayOf(0x05, 0x04, 0x00, 0x01, 0, 0, 0, 0, 0, 0)
        private val REPLY_CMD_UNSUPPORTED = byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0)
        private val REPLY_ATYP_UNSUPPORTED = byteArrayOf(0x05, 0x08, 0x00, 0x01, 0, 0, 0, 0, 0, 0)
    }

    @Volatile
    var isRunning: Boolean = false
        private set

    fun isHealthy(): Boolean = isRunning && serverSocket?.let { !it.isClosed && it.isBound } == true

    fun start(scope: CoroutineScope, bindAddress: String, port: Int) {
        stop()
        val socket = try {
            ServerSocketChannel.open().apply {
                socket().apply {
                    reuseAddress = true
                    receiveBufferSize = SocketRelayEngine.currentSocketBufferBytes()
                    bind(InetSocketAddress(InetAddress.getByName(bindAddress), port), 256)
                }
            }.socket()
        } catch (e: Exception) {
            stop()
            throw e
        }
        serverSocket = socket
        isRunning = true

        acceptJob = scope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
            val serverChannel = socket.channel
            while (isActive && !socket.isClosed) {
                try {
                    val client = if (serverChannel != null) {
                        serverChannel.accept()?.socket() ?: continue
                    } else {
                        socket.accept()
                    }
                    val clientIp = client.inetAddress?.hostAddress ?: "unknown"
                    val cfg = configProvider()
                    val priority = cfg.priorityFor(clientIp)

                    if (!quotaManager.tryAcquire(clientIp, priority, cfg.qosEnabled)) {
                        runCatching { client.close() }
                        continue
                    }
                    activeSockets.add(client)
                    launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                        try {
                            handleClient(client)
                        } finally {
                            activeSockets.remove(client)
                            quotaManager.release(clientIp)
                        }
                    }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }
    }

    fun stop() {
        isRunning = false
        acceptJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeSockets.forEach { sock -> runCatching { sock.close() } }
        activeSockets.clear()
        quotaManager.reset()
    }

    private suspend fun handleClient(clientSocket: Socket) {
        val clientIp = clientSocket.inetAddress?.hostAddress ?: "unknown"
        val currentBind = configProvider().bindAddress.trim()
        val isLocalSelfClient = GatewayTelemetryStore.isLoopbackClient(clientIp) ||
            (currentBind.isNotEmpty() && currentBind != "0.0.0.0" && clientIp == currentBind)
        val isInternalHop = isLocalSelfClient &&
            DomainRoutingEngine.consumeInternalHop(clientSocket.port)
        clientSocket.use { client ->
            try {
                SocketRelayEngine.tuneSocket(client, idleTimeoutMs = 30_000)

                val rawInput = client.getInputStream()
                val output = client.getOutputStream()

                val config = configProvider()
                val resolvedMac = NeighborArpResolver.resolveMac(clientIp)
                val accessDecision = AccessControlEngine.evaluate(clientIp, resolvedMac, config)
                if (!accessDecision.allowed) {
                    output.write(REPLY_NO_ACCEPTABLE)
                    output.flush()
                    GatewayTelemetryStore.addLog(
                        clientIp = clientIp,
                        protocol = ProtocolType.SOCKS5,
                        target = "handshake",
                        detail = accessDecision.reason,
                        status = TrafficStatus.BLOCKED
                    )
                    return
                }

                val targetHost: String
                val targetPort: Int
                val atyp: Int

                RelayBufferPool.borrowPacketBuffer().use { pooled ->
                    val scratch = pooled.array
                    // 1. Greeting header (VER + NMETHODS) in 1 read call
                    readExact(rawInput, scratch, 0, 2)
                    val ver = scratch[0].toInt() and 0xFF
                    if (ver != 0x05) return
                    val nMethods = scratch[1].toInt() and 0xFF
                    readExact(rawInput, scratch, 0, nMethods)

                    val requiredMethod = if (config.authEnabled) 0x02.toByte() else 0x00.toByte()
                    var methodSupported = false
                    for (i in 0 until nMethods) {
                        if (scratch[i] == requiredMethod) {
                            methodSupported = true
                            break
                        }
                    }
                    if (!methodSupported) {
                        output.write(REPLY_NO_ACCEPTABLE)
                        output.flush()
                        return
                    }
                    output.write(if (config.authEnabled) REPLY_METHOD_USERPASS else REPLY_METHOD_NONE)
                    output.flush()

                    if (config.authEnabled) {
                        // RFC 1929: VER + ULEN
                        readExact(rawInput, scratch, 0, 2)
                        val authVer = scratch[0].toInt() and 0xFF
                        val uLen = scratch[1].toInt() and 0xFF
                        // Username + PLEN in 1 read call
                        readExact(rawInput, scratch, 0, uLen + 1)
                        val user = String(scratch, 0, uLen, Charsets.UTF_8)
                        val pLen = scratch[uLen].toInt() and 0xFF
                        readExact(rawInput, scratch, 0, pLen)
                        val pass = String(scratch, 0, pLen, Charsets.UTF_8)

                        val authValid = authVer == 0x01 && ProxySecurityGuard.verifyCredentialsConstantTime(
                            expectedUsername = config.authUsername,
                            expectedPassword = config.authPassword,
                            providedUsername = user,
                            providedPassword = pass
                        )
                        if (!authValid) {
                            output.write(REPLY_AUTH_FAIL)
                            output.flush()
                            GatewayTelemetryStore.addLog(
                                clientIp = clientIp,
                                protocol = ProtocolType.SOCKS5,
                                target = "auth",
                                detail = "SOCKS5 authentication failed",
                                status = TrafficStatus.BLOCKED
                            )
                            return
                        }
                        output.write(REPLY_AUTH_OK)
                        output.flush()
                    }

                    // 2. Request header (VER, CMD, RSV, ATYP) in 1 read call
                    readExact(rawInput, scratch, 0, 4)
                    val reqVer = scratch[0].toInt() and 0xFF
                    val cmd = scratch[1].toInt() and 0xFF
                    atyp = scratch[3].toInt() and 0xFF
                    if (reqVer != 0x05) return

                    if (cmd != 0x01) {
                        sendReply(output, 0x07)
                        return
                    }

                    when (atyp) {
                        0x01 -> {
                            // IPv4 (4 bytes) + Port (2 bytes) in 1 read call
                            readExact(rawInput, scratch, 0, 6)
                            targetHost = "${scratch[0].toInt() and 0xFF}.${scratch[1].toInt() and 0xFF}.${scratch[2].toInt() and 0xFF}.${scratch[3].toInt() and 0xFF}"
                            targetPort = ((scratch[4].toInt() and 0xFF) shl 8) or (scratch[5].toInt() and 0xFF)
                        }
                        0x03 -> {
                            // Domain length (1 byte), then domain + port in 1 read call
                            readExact(rawInput, scratch, 0, 1)
                            val len = scratch[0].toInt() and 0xFF
                            readExact(rawInput, scratch, 0, len + 2)
                            targetHost = String(scratch, 0, len, Charsets.UTF_8)
                            targetPort = ((scratch[len].toInt() and 0xFF) shl 8) or (scratch[len + 1].toInt() and 0xFF)
                        }
                        0x04 -> {
                            // IPv6 (16 bytes) + Port (2 bytes) in 1 read call
                            readExact(rawInput, scratch, 0, 18)
                            val addr = scratch.copyOfRange(0, 16)
                            targetHost = InetAddress.getByAddress(addr).hostAddress ?: return
                            targetPort = ((scratch[16].toInt() and 0xFF) shl 8) or (scratch[17].toInt() and 0xFF)
                        }
                        else -> {
                            sendReply(output, 0x08)
                            return
                        }
                    }
                }

                if (targetHost.isBlank() || !ProxySecurityGuard.isValidPort(targetPort)) {
                    sendReply(output, 0x02)
                    return
                }

                if (config.loopbackIsolationEnabled &&
                    ProxySecurityGuard.isSelfProxyTarget(targetHost, targetPort, config, preferredLanIpProvider())
                ) {
                    sendReply(output, 0x02)
                    GatewayTelemetryStore.addLog(
                        clientIp = clientIp,
                        protocol = ProtocolType.SOCKS5,
                        target = "$targetHost:$targetPort",
                        detail = "Blocked self-proxy recursion loop",
                        status = TrafficStatus.BLOCKED
                    )
                    return
                }

                if (!isVpnAllowed()) {
                    sendReply(output, 0x02)
                    GatewayTelemetryStore.addLog(
                        clientIp = clientIp,
                        protocol = ProtocolType.SOCKS5,
                        target = "$targetHost:$targetPort",
                        detail = "Blocked by VPN Kill Switch",
                        status = TrafficStatus.BLOCKED
                    )
                    return
                }

                if (config.proxyDnsViaDoh && targetPort == 53) {
                    sendReply(output, 0x02)
                    GatewayTelemetryStore.addLog(
                        clientIp = clientIp,
                        protocol = ProtocolType.SOCKS5,
                        target = "$targetHost:$targetPort",
                        detail = "Blocked plaintext DNS :53 (Force DoH active)",
                        status = TrafficStatus.BLOCKED
                    )
                    return
                }

                if (SocketRelayEngine.isDomainBlocked(targetHost, config)) {
                    sendReply(output, 0x02)
                    GatewayTelemetryStore.addLog(
                        clientIp = clientIp,
                        protocol = ProtocolType.SOCKS5,
                        target = "$targetHost:$targetPort",
                        detail = "Blocked by Privacy Shield",
                        status = TrafficStatus.BLOCKED
                    )
                    return
                }

                val routingRule = DomainRoutingEngine.matchRule(targetHost, config.domainRoutingRules)
                val isBypass = routingRule?.action == DomainRouteAction.BYPASS
                val started = System.nanoTime()
                val (remoteSocket, routeDetail) = if (config.hasUpstreamVpnProxyConfigured && !isBypass) {
                    try {
                        UpstreamVpnProxyDialer.connectThroughUpstreamVpn(
                            targetHost = targetHost,
                            targetPort = targetPort,
                            config = config
                        )
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        sendReply(output, 0x04)
                        GatewayTelemetryStore.addLog(
                            clientIp = clientIp,
                            protocol = ProtocolType.SOCKS5,
                            target = "$targetHost:$targetPort",
                            detail = e.message ?: "Upstream VPN proxy connect failed",
                            status = TrafficStatus.ERROR
                        )
                        return
                    }
                } else {
                    val candidates = try {
                        val raw = when {
                            isBypass && atyp == 0x03 -> bypassDnsResolver(targetHost).ifEmpty {
                                InetAddress.getAllByName(targetHost).toList()
                            }
                            !isBypass && atyp == 0x03 && config.proxyDnsViaDoh ->
                                dohResolver.resolveHostAddresses(
                                    host = targetHost,
                                    strictDoh = true,
                                    overrideUrl = config.effectiveDohUrl()
                                )
                            atyp == 0x03 -> InetAddress.getAllByName(targetHost).toList()
                            else -> listOf(InetAddress.getByName(targetHost))
                        }
                        val filtered = raw.sortedBy { if (it is Inet4Address) 0 else 1 }
                            .distinctBy { it.hostAddress }
                            .take(3)
                        if (filtered.isNotEmpty()) {
                            filtered
                        } else if (!isBypass && atyp == 0x03 && config.proxyDnsViaDoh) {
                            throw java.io.IOException("Force DoH returned no addresses for $targetHost")
                        } else {
                            listOf(InetAddress.getByName(targetHost))
                        }
                    } catch (e: Exception) {
                        sendReply(output, 0x04)
                        GatewayTelemetryStore.addLog(
                            clientIp = clientIp,
                            protocol = ProtocolType.SOCKS5,
                            target = "$targetHost:$targetPort",
                            detail = e.message ?: "Strict DoH resolution failed",
                            status = if (config.proxyDnsViaDoh && !isBypass) TrafficStatus.BLOCKED else TrafficStatus.ERROR
                        )
                        return
                    }

                    val dialResult = try {
                        SocketRelayEngine.connectHappyEyeballs(
                            candidates = candidates,
                            host = targetHost,
                            port = targetPort,
                            socketFactory = {
                                if (isBypass) {
                                    bypassSocketFactory()
                                } else {
                                    outboundSocketFactory() to false
                                }
                            },
                            idleTimeoutMs = 30_000,
                            singleCandidateTimeoutMs = 10_000,
                            multiCandidateTimeoutMs = 4_500,
                            onSocketCreated = { activeSockets.add(it) },
                            onSocketClosed = { activeSockets.remove(it) }
                        ).also { activeSockets.remove(it.socket) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        sendReply(output, 0x04)
                        val detailMsg = if (isBypass) {
                            "SOCKS5 VPN Bypass blocked or unreachable (${e.message ?: "connect failed"}) — check Android 'Block connections without VPN'"
                        } else {
                            e.message ?: "SOCKS5 upstream connect failed"
                        }
                        GatewayTelemetryStore.addLog(
                            clientIp = clientIp,
                            protocol = ProtocolType.SOCKS5,
                            target = "$targetHost:$targetPort",
                            detail = detailMsg,
                            status = TrafficStatus.ERROR
                        )
                        return
                    }
                    val connectedSocket = dialResult.socket
                    val connectedIp = dialResult.connectedIp
                    val bypassedNonVpn = dialResult.bypassedNonVpn
                    val detail = when {
                        isBypass && bypassedNonVpn ->
                            "SOCKS5 VPN Bypass (Direct Uplink, ${routingRule!!.pattern}) -> $connectedIp"
                        isBypass ->
                            "SOCKS5 Bypass (${routingRule!!.pattern}) -> $connectedIp"
                        atyp == 0x03 && config.proxyDnsViaDoh ->
                            "SOCKS5 TCP via DoH ($connectedIp)"
                        else ->
                            "SOCKS5 TCP ($connectedIp)"
                    }
                    connectedSocket to detail
                }

                val connectMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                if (!isInternalHop) {
                    GatewayTelemetryStore.onConnectionOpened(
                        clientIp,
                        ProtocolType.SOCKS5,
                        "$targetHost:$targetPort",
                        connectMs
                    )
                    GatewayTelemetryStore.addLog(
                        clientIp = clientIp,
                        protocol = ProtocolType.SOCKS5,
                        target = "$targetHost:$targetPort",
                        detail = routeDetail,
                        status = TrafficStatus.TUNNELED,
                        latencyMs = connectMs
                    )
                }

                try {
                    remoteSocket.use { remote ->
                        sendReply(output, 0x00)
                        SocketRelayEngine.relayBidirectional(
                            clientSocket = client,
                            clientIn = rawInput,
                            clientOut = output,
                            remoteSocket = remote,
                            remoteIn = remote.getInputStream(),
                            remoteOut = remote.getOutputStream(),
                            clientIp = clientIp,
                            recordTelemetry = !isInternalHop
                        )
                    }
                } finally {
                    if (!isInternalHop) {
                        GatewayTelemetryStore.onConnectionClosed(clientIp)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Client disconnected or handshake aborted
            }
        }
    }

    private fun readExact(input: InputStream, dest: ByteArray, offset: Int, length: Int) {
        var pos = offset
        val end = offset + length
        while (pos < end) {
            val read = input.read(dest, pos, end - pos)
            if (read < 0) throw EOFException("Truncated SOCKS5 handshake")
            pos += read
        }
    }

    private fun sendReply(output: OutputStream, rep: Int) {
        val packet = when (rep) {
            0x00 -> REPLY_SUCCESS
            0x02 -> REPLY_NOT_ALLOWED
            0x04 -> REPLY_HOST_UNREACHABLE
            0x07 -> REPLY_CMD_UNSUPPORTED
            0x08 -> REPLY_ATYP_UNSUPPORTED
            else -> byteArrayOf(0x05, rep.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0)
        }
        output.write(packet)
        output.flush()
    }
}
