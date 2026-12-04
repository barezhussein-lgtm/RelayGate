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
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * Optimized multi-client HTTP & HTTPS (CONNECT) proxy server with PAC Auto-Config,
 * Force DoH fail-closed resolution, Privacy Shield blocking, Client IP Access Control,
 * TCP low-latency tuning, and half-close socket teardown.
 */
class HttpHttpsProxyServer(
    private val dohResolver: DohResolver,
    private val configProvider: () -> GatewayConfig,
    private val preferredLanIpProvider: () -> String,
    private val isVpnAllowed: () -> Boolean,
    private val outboundSocketFactory: () -> Socket = { SocketChannel.open().socket() },
    private val isVpnActiveProvider: () -> Boolean = { false },
    private val bypassSocketFactory: () -> Pair<Socket, Boolean> = { SocketChannel.open().socket() to false },
    private val bypassDnsResolver: (String) -> List<InetAddress> = { host ->
        InetAddress.getAllByName(host).toList().sortedBy { if (it is Inet4Address) 0 else 1 }
    },
    private val bridgeRunningProvider: () -> Triple<Boolean, Boolean, Boolean> = { Triple(true, true, true) }
) {
    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"

        /**
         * Explicitly verifies whether [port] is available to bind exclusively on [address]
         * (e.g. `InetAddress.getByName("127.0.0.1")`) before initiating the proxy stream.
         */
        fun verifyPortAvailable(address: InetAddress, port: Int): Result<Unit> {
            if (port !in 1..65535) {
                return Result.failure(IllegalArgumentException("Port $port out of valid TCP range (1..65535)"))
            }
            return runCatching {
                ServerSocket().use { probe ->
                    probe.reuseAddress = false
                    probe.bind(InetSocketAddress(address, port), 1)
                }
            }
        }

        fun verifyLoopbackPortAvailable(port: Int): Result<Unit> =
            verifyPortAvailable(InetAddress.getByName(LOOPBACK_HOST), port)
    }

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val quotaManager = ClientConnectionQuotaManager(
        maxTotalSlots = ProxyConcurrencyPools.HTTP_MAX_CONNECTIONS,
        reservedNeighborPercent = 25,
        guaranteedFloorPerClient = 16
    )
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val upstreamPool = UpstreamSocketPoolManager()

    @Volatile
    var isRunning: Boolean = false
        private set

    @Volatile
    var boundAddress: String? = null
        private set

    @Volatile
    var boundPort: Int = -1
        private set

    fun isHealthy(): Boolean = isRunning && serverSocket?.let { !it.isClosed && it.isBound } == true

    fun trimUpstreamPool(aggressive: Boolean): Int = upstreamPool.trim(aggressive)

    fun configureUpstreamPool(maxTotal: Int, idleTtlSec: Int): Int {
        return upstreamPool.configure(
            maxTotalConnections = maxTotal,
            maxPerOrigin = UpstreamSocketPoolManager.defaultPerOriginFor(maxTotal),
            idleTtlMs = idleTtlSec.coerceIn(2, 120) * 1000L
        )
    }

    fun invalidateUpstreamPoolOnNetworkChange(): Int = upstreamPool.invalidateAllOnNetworkChange()

    fun upstreamPoolStats(): UpstreamPoolStats = upstreamPool.stats()

    internal fun pooledOriginCount(): Int = upstreamPool.totalCount()

    /**
     * Explicitly initializes the proxy server on `InetAddress.getByName("127.0.0.1")` instead of
     * `0.0.0.0`, verifying port availability on `127.0.0.1` before starting the proxy stream.
     *
     * @return the verified loopback port the server is actively listening on.
     */
    fun startOnLoopback(
        scope: CoroutineScope,
        preferredPort: Int,
        allowEphemeralFallback: Boolean = false
    ): Int {
        val loopbackInet = InetAddress.getByName(LOOPBACK_HOST)
        val availability = verifyPortAvailable(loopbackInet, preferredPort)
        val targetPort = if (availability.isSuccess) {
            preferredPort
        } else if (allowEphemeralFallback) {
            0
        } else {
            throw java.net.BindException(
                "Port $preferredPort is already in use on $LOOPBACK_HOST: ${availability.exceptionOrNull()?.message ?: "address in use"}"
            )
        }
        startInternal(
            scope = scope,
            bindInet = loopbackInet,
            port = targetPort,
            verifyPortAvailabilityFirst = false
        )
        return boundPort
    }

    fun start(
        scope: CoroutineScope,
        bindAddress: String,
        port: Int,
        verifyPortAvailabilityFirst: Boolean = false
    ) {
        val bindInet = InetAddress.getByName(bindAddress)
        startInternal(
            scope = scope,
            bindInet = bindInet,
            port = port,
            verifyPortAvailabilityFirst = verifyPortAvailabilityFirst
        )
    }

    private fun startInternal(
        scope: CoroutineScope,
        bindInet: InetAddress,
        port: Int,
        verifyPortAvailabilityFirst: Boolean
    ) {
        stop()
        if (verifyPortAvailabilityFirst && port > 0) {
            val check = verifyPortAvailable(bindInet, port)
            if (check.isFailure) {
                throw java.net.BindException(
                    "Port $port unavailable on ${bindInet.hostAddress}: ${check.exceptionOrNull()?.message ?: "bind failed"}"
                )
            }
        }

        val socket = try {
            ServerSocketChannel.open().apply {
                socket().apply {
                    // Disable SO_REUSEADDR when binding exclusively to 127.0.0.1 so collisions fail fast
                    reuseAddress = !bindInet.isLoopbackAddress
                    receiveBufferSize = SocketRelayEngine.currentSocketBufferBytes()
                    bind(InetSocketAddress(bindInet, port), 256)
                }
            }.socket()
        } catch (e: Exception) {
            stop()
            throw e
        }
        serverSocket = socket
        boundAddress = socket.inetAddress?.hostAddress ?: bindInet.hostAddress
        boundPort = socket.localPort
        isRunning = true

        val cfg = configProvider()
        configureUpstreamPool(cfg.httpUpstreamPoolMaxTotal, cfg.httpUpstreamPoolIdleTtlSec)
        upstreamPool.startReaper(scope)
        acceptJob = launchAcceptLoop(scope, socket)
    }

    private fun launchAcceptLoop(
        scope: CoroutineScope,
        socket: ServerSocket
    ): Job = scope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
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

                // Enforce per-client fair quota BEFORE launching a coroutine so one heavy device
                // can never exhaust slots and starve neighboring devices.
                if (!quotaManager.tryAcquire(clientIp, priority, cfg.qosEnabled)) {
                    runCatching {
                        sendSimpleError(
                            client.getOutputStream(),
                            "503 Service Unavailable",
                            "RelayGate fair device connection quota reached; retry momentarily."
                        )
                        client.close()
                    }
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

    fun stop() {
        isRunning = false
        boundAddress = null
        boundPort = -1
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        upstreamPool.stopReaper()
        upstreamPool.clear()
        // Immediately close all active sockets so zero zombie handlers linger in RAM
        activeSockets.forEach { sock -> runCatching { sock.close() } }
        activeSockets.clear()
        quotaManager.reset()
    }

    private suspend fun handleClient(clientSocket: Socket) {
        val clientIp = clientSocket.inetAddress?.hostAddress ?: "unknown"
        clientSocket.use { client ->
            try {
                SocketRelayEngine.tuneSocket(client, idleTimeoutMs = 30_000)

                val clientStream = PrefetchedInputStream(client.getInputStream())
                val output = client.getOutputStream()

                while (coroutineContext.isActive && !client.isClosed) {
                    val parsedHead = readHttpHead(clientStream, isResponse = false)
                    val headSuccess = when (parsedHead) {
                        is ParsedHeadResult.Eof -> return
                        is ParsedHeadResult.Error -> {
                            sendSimpleError(output, parsedHead.status, parsedHead.message)
                            return
                        }
                        is ParsedHeadResult.Success -> parsedHead
                    }
                    val requestLine = headSuccess.startLine
                    val headers = headSuccess.headers
                    val proxyAuthHeader = headSuccess.proxyAuthHeader
                    val hostHeader = headSuccess.hostHeader

                    val parts = requestLine.split(" ")
                    if (parts.size != 3) {
                        sendSimpleError(output, "400 Bad Request", "Malformed HTTP request line.")
                        return
                    }
                    val method = parts[0].uppercase()
                    val target = parts[1]
                    val version = parts[2].uppercase()
                    if (!ProxySecurityGuard.isValidHttpMethod(method) ||
                        !ProxySecurityGuard.isValidHttpVersion(version) ||
                        target.isEmpty() ||
                        ProxySecurityGuard.hasControlChars(target)
                    ) {
                        sendSimpleError(output, "400 Bad Request", "Invalid HTTP method, target, or version.")
                        return
                    }

                    val clientWantsKeepAlive = isClientKeepAlive(version, headers)
                    val config = configProvider()
                    val isLocalEndpoint = method == "GET" && (
                        target.startsWith("/proxy.pac") ||
                            target.startsWith("/wpad.dat") ||
                            target.startsWith("/setup") ||
                            target.startsWith("/relaygate.mobileconfig") ||
                            target == "/" ||
                            target.startsWith("/status")
                        )
                    val proto = when {
                        isLocalEndpoint -> ProtocolType.PAC
                        method == "CONNECT" -> ProtocolType.HTTPS
                        else -> ProtocolType.HTTP
                    }

                    val resolvedMac = NeighborArpResolver.resolveMac(clientIp)
                    val accessDecision = AccessControlEngine.evaluate(clientIp, resolvedMac, config)
                    if (!accessDecision.allowed) {
                        sendSimpleError(output, "403 Forbidden", "RelayGate Access Control: ${accessDecision.reason}")
                        GatewayTelemetryStore.addLog(
                            clientIp = clientIp,
                            protocol = proto,
                            target = target,
                            detail = accessDecision.reason,
                            status = TrafficStatus.BLOCKED
                        )
                        return
                    }

                    // Built-in PAC Auto-Config, Onboarding Setup Portal, Apple Profile, and Status endpoints
                    if (method == "GET" && (target.startsWith("/proxy.pac") || target.startsWith("/wpad.dat"))) {
                        servePacScript(output, clientIp, keepAlive = clientWantsKeepAlive)
                        if (clientWantsKeepAlive) continue else return
                    }
                    if (method == "GET" && target.startsWith("/setup")) {
                        serveOnboardingPortal(output, clientIp, keepAlive = clientWantsKeepAlive)
                        if (clientWantsKeepAlive) continue else return
                    }
                    if (method == "GET" && target.startsWith("/relaygate.mobileconfig")) {
                        serveAppleMobileConfig(output, clientIp, keepAlive = clientWantsKeepAlive)
                        if (clientWantsKeepAlive) continue else return
                    }
                    if (method == "GET" && (target == "/" || target.startsWith("/status"))) {
                        serveStatusPage(output, clientIp, keepAlive = clientWantsKeepAlive)
                        if (clientWantsKeepAlive) continue else return
                    }

                    if (config.authEnabled && !ProxySecurityGuard.verifyBasicAuthHeader(
                            proxyAuthHeader,
                            config.authUsername,
                            config.authPassword
                        )
                    ) {
                        val resp = "HTTP/1.1 407 Proxy Authentication Required\r\n" +
                            "Proxy-Authenticate: Basic realm=\"RelayGate\"\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n"
                        output.write(resp.toByteArray(Charsets.US_ASCII))
                        output.flush()
                        GatewayTelemetryStore.addLog(
                            clientIp = clientIp,
                            protocol = proto,
                            target = target,
                            detail = "407 Proxy Auth Required",
                            status = TrafficStatus.BLOCKED
                        )
                        return
                    }

                    if (!isVpnAllowed()) {
                        sendSimpleError(
                            output,
                            "503 Service Unavailable",
                            "RelayGate VPN Kill Switch is active. Connect VPN on host device."
                        )
                        GatewayTelemetryStore.addLog(
                            clientIp = clientIp,
                            protocol = proto,
                            target = target,
                            detail = "Blocked by VPN Kill Switch",
                            status = TrafficStatus.BLOCKED
                        )
                        return
                    }

                    if (method == "CONNECT") {
                        handleHttpsConnect(
                            clientSocket = client,
                            clientIn = clientStream,
                            clientOut = output,
                            clientIp = clientIp,
                            authority = target,
                            config = config,
                            initialClientBytes = clientStream.drainPrefetched()
                        )
                        return
                    } else {
                        val keepClientOpen = handlePlainHttp(
                            clientSocket = client,
                            clientIn = clientStream,
                            clientOut = output,
                            clientIp = clientIp,
                            method = method,
                            rawTarget = target,
                            version = version,
                            headers = headers,
                            hostHeader = hostHeader,
                            config = config,
                            clientWantsKeepAlive = clientWantsKeepAlive
                        )
                        if (!keepClientOpen) return
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Client disconnected or malformed stream
            }
        }
    }

    private suspend fun handleHttpsConnect(
        clientSocket: Socket,
        clientIn: InputStream,
        clientOut: OutputStream,
        clientIp: String,
        authority: String,
        config: GatewayConfig,
        initialClientBytes: ByteArray? = null
    ) {
        val (host, port) = parseHostPort(authority, defaultPort = 443)
        if (host.isBlank() || !ProxySecurityGuard.isValidPort(port)) {
            sendSimpleError(clientOut, "400 Bad Request", "Invalid CONNECT host or port.")
            return
        }

        if (config.loopbackIsolationEnabled &&
            ProxySecurityGuard.isSelfProxyTarget(host, port, config, preferredLanIpProvider())
        ) {
            sendSimpleError(clientOut, "403 Forbidden", "Self-proxy loopback target blocked.")
            GatewayTelemetryStore.addLog(
                clientIp = clientIp,
                protocol = ProtocolType.HTTPS,
                target = "$host:$port",
                detail = "Blocked self-proxy recursion loop",
                status = TrafficStatus.BLOCKED
            )
            return
        }

        if (config.proxyDnsViaDoh && port == 53) {
            sendSimpleError(clientOut, "403 Forbidden", "Plaintext DNS port 53 blocked by Force DoH.")
            GatewayTelemetryStore.addLog(
                clientIp = clientIp,
                protocol = ProtocolType.HTTPS,
                target = "$host:$port",
                detail = "Blocked plaintext DNS :53 (Force DoH active)",
                status = TrafficStatus.BLOCKED
            )
            return
        }

        if (SocketRelayEngine.isDomainBlocked(host, config)) {
            sendSimpleError(clientOut, "403 Forbidden", "Domain blocked by RelayGate Privacy Shield.")
            GatewayTelemetryStore.addLog(
                clientIp = clientIp,
                protocol = ProtocolType.HTTPS,
                target = "$host:$port",
                detail = "Blocked by Privacy Shield",
                status = TrafficStatus.BLOCKED
            )
            return
        }

        val routingRule = DomainRoutingEngine.matchRule(host, config.domainRoutingRules)
        val started = System.nanoTime()

        val (upstreamSocket, routeDetail) = if (
            routingRule?.action == DomainRouteAction.SOCKS5 && config.socksEnabled
        ) {
            try {
                val socksSock = DomainRoutingEngine.connectViaLocalSocks5(
                    targetHost = host,
                    targetPort = port,
                    config = config,
                    isInternalChain = true
                )
                socksSock to "Routed via SOCKS5 rule (${routingRule.pattern})"
            } catch (e: Exception) {
                sendSimpleError(clientOut, "502 Bad Gateway", e.message ?: "SOCKS5 rule route failed")
                GatewayTelemetryStore.addLog(
                    clientIp = clientIp,
                    protocol = ProtocolType.HTTPS,
                    target = "$host:$port",
                    detail = "SOCKS5 rule failed: ${e.message ?: "unreachable"}",
                    status = TrafficStatus.ERROR
                )
                return
            }
        } else if (config.hasUpstreamVpnProxyConfigured && routingRule?.action != DomainRouteAction.BYPASS) {
            try {
                UpstreamVpnProxyDialer.connectThroughUpstreamVpn(
                    targetHost = host,
                    targetPort = port,
                    config = config
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                sendSimpleError(clientOut, "502 Bad Gateway", e.message ?: "Upstream VPN proxy failed")
                GatewayTelemetryStore.addLog(
                    clientIp = clientIp,
                    protocol = ProtocolType.HTTPS,
                    target = "$host:$port",
                    detail = e.message ?: "Upstream VPN proxy unreachable",
                    status = TrafficStatus.ERROR
                )
                return
            }
        } else {
            val isBypass = routingRule?.action == DomainRouteAction.BYPASS
            val candidates = try {
                resolveTargetAddresses(host, isBypass, config)
            } catch (e: Exception) {
                sendSimpleError(clientOut, "502 Bad Gateway", e.message ?: "DNS resolution failed")
                GatewayTelemetryStore.addLog(
                    clientIp = clientIp,
                    protocol = ProtocolType.HTTPS,
                    target = "$host:$port",
                    detail = e.message ?: "Strict DoH resolution failed",
                    status = if (config.proxyDnsViaDoh && !isBypass) TrafficStatus.BLOCKED else TrafficStatus.ERROR
                )
                return
            }

            val dialResult = try {
                dialCandidates(candidates, host, port, isBypass)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                sendSimpleError(clientOut, "502 Bad Gateway", e.message ?: "Upstream unreachable")
                GatewayTelemetryStore.addLog(
                    clientIp = clientIp,
                    protocol = ProtocolType.HTTPS,
                    target = "$host:$port",
                    detail = e.message ?: "Upstream connect failed",
                    status = TrafficStatus.ERROR
                )
                return
            }

            val detailText = when {
                isBypass && dialResult.bypassedNonVpn ->
                    "VPN Bypass (Direct Uplink, ${routingRule!!.pattern}) -> ${dialResult.connectedIp}"
                isBypass ->
                    "Bypass (${routingRule!!.pattern}, default route) -> ${dialResult.connectedIp}"
                config.proxyDnsViaDoh ->
                    "TLS Tunnel via DoH (${dialResult.connectedIp})"
                else ->
                    "TLS Tunnel (${dialResult.connectedIp})"
            }
            dialResult.socket to detailText
        }

        val connectMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        GatewayTelemetryStore.onConnectionOpened(clientIp, ProtocolType.HTTPS, "$host:$port", connectMs)
        GatewayTelemetryStore.addLog(
            clientIp = clientIp,
            protocol = ProtocolType.HTTPS,
            target = "$host:$port",
            detail = routeDetail,
            status = TrafficStatus.TUNNELED,
            latencyMs = connectMs
        )

        try {
            upstreamSocket.use { remote ->
                val established = "HTTP/1.1 200 Connection Established\r\nProxy-Agent: RelayGate/2.0\r\n\r\n"
                clientOut.write(established.toByteArray(Charsets.US_ASCII))
                clientOut.flush()

                SocketRelayEngine.relayBidirectional(
                    clientSocket = clientSocket,
                    clientIn = clientIn,
                    clientOut = clientOut,
                    remoteSocket = remote,
                    remoteIn = remote.getInputStream(),
                    remoteOut = remote.getOutputStream(),
                    clientIp = clientIp,
                    initialClientBytes = initialClientBytes
                )
            }
        } finally {
            GatewayTelemetryStore.onConnectionClosed(clientIp)
        }
    }

    private sealed interface BodyFraming {
        data object None : BodyFraming
        data class Fixed(val length: Long) : BodyFraming
        data object Chunked : BodyFraming
        data object Unframed : BodyFraming
    }

    private fun determineRequestFraming(
        method: String,
        headers: List<Pair<String, String>>
    ): BodyFraming? {
        var hasChunked = false
        var contentLength: Long? = null
        for ((k, v) in headers) {
            if (k.equals("Transfer-Encoding", ignoreCase = true) && v.contains("chunked", ignoreCase = true)) {
                hasChunked = true
            } else if (k.equals("Content-Length", ignoreCase = true)) {
                val parsed = v.trim().toLongOrNull() ?: return null
                if (parsed < 0L) return null
                if (contentLength != null && contentLength != parsed) return null
                contentLength = parsed
            }
        }
        if (hasChunked && contentLength != null) return null
        return when {
            hasChunked -> BodyFraming.Chunked
            contentLength == 0L -> BodyFraming.None
            contentLength != null -> BodyFraming.Fixed(contentLength)
            method in setOf("GET", "HEAD", "DELETE", "OPTIONS", "TRACE") -> BodyFraming.None
            else -> BodyFraming.Unframed
        }
    }

    private fun determineResponseFraming(
        method: String,
        statusCode: Int,
        headers: List<Pair<String, String>>
    ): BodyFraming {
        if (method == "HEAD" || statusCode == 204 || statusCode == 304 || statusCode in 100..199) {
            return BodyFraming.None
        }
        var hasChunked = false
        var contentLength: Long? = null
        for ((k, v) in headers) {
            if (k.equals("Transfer-Encoding", ignoreCase = true) && v.contains("chunked", ignoreCase = true)) {
                hasChunked = true
            } else if (k.equals("Content-Length", ignoreCase = true)) {
                val parsed = v.trim().toLongOrNull()
                if (parsed != null && parsed >= 0L) {
                    contentLength = parsed
                }
            }
        }
        return when {
            hasChunked -> BodyFraming.Chunked
            contentLength == 0L -> BodyFraming.None
            contentLength != null -> BodyFraming.Fixed(contentLength)
            else -> BodyFraming.Unframed
        }
    }

    private data class UpstreamAcquireResult(
        val socket: Socket,
        val connectedIp: String,
        val bypassedNonVpn: Boolean,
        val detail: String,
        val reusedFromPool: Boolean
    )

    private suspend fun dialPlainHttpUpstream(
        host: String,
        port: Int,
        method: String,
        config: GatewayConfig,
        routingRule: com.example.model.DomainRoutingRule?
    ): UpstreamAcquireResult {
        return if (routingRule?.action == DomainRouteAction.SOCKS5 && config.socksEnabled) {
            val socksSock = DomainRoutingEngine.connectViaLocalSocks5(
                targetHost = host,
                targetPort = port,
                config = config,
                isInternalChain = true
            )
            UpstreamAcquireResult(
                socket = socksSock,
                connectedIp = host,
                bypassedNonVpn = false,
                detail = "$method via SOCKS5 rule (${routingRule.pattern})",
                reusedFromPool = false
            )
        } else if (config.hasUpstreamVpnProxyConfigured && routingRule?.action != DomainRouteAction.BYPASS) {
            val (chainedSock, chainLabel) = UpstreamVpnProxyDialer.connectThroughUpstreamVpn(
                targetHost = host,
                targetPort = port,
                config = config
            )
            UpstreamAcquireResult(
                socket = chainedSock,
                connectedIp = host,
                bypassedNonVpn = false,
                detail = "$method via $chainLabel",
                reusedFromPool = false
            )
        } else {
            val isBypass = routingRule?.action == DomainRouteAction.BYPASS
            val candidates = resolveTargetAddresses(host, isBypass, config)
            val dialResult = dialCandidates(candidates, host, port, isBypass)
            val detailText = when {
                isBypass && dialResult.bypassedNonVpn ->
                    "$method VPN Bypass (Direct Uplink, ${routingRule!!.pattern}) -> ${dialResult.connectedIp}"
                isBypass ->
                    "$method Bypass (${routingRule!!.pattern}) -> ${dialResult.connectedIp}"
                else ->
                    "$method via ${dialResult.connectedIp}"
            }
            UpstreamAcquireResult(
                socket = dialResult.socket,
                connectedIp = dialResult.connectedIp,
                bypassedNonVpn = dialResult.bypassedNonVpn,
                detail = detailText,
                reusedFromPool = false
            )
        }
    }

    private suspend fun handlePlainHttp(
        clientSocket: Socket,
        clientIn: PrefetchedInputStream,
        clientOut: OutputStream,
        clientIp: String,
        method: String,
        rawTarget: String,
        version: String,
        headers: List<Pair<String, String>>,
        hostHeader: String?,
        config: GatewayConfig,
        clientWantsKeepAlive: Boolean
    ): Boolean {
        val uri = runCatching { URI(rawTarget) }.getOrNull()
        val parsedHostHeader = hostHeader?.let { parseHostPort(it, defaultPort = 80) }
        val host = uri?.host?.removePrefix("[")?.removeSuffix("]")
            ?: parsedHostHeader?.first
            ?: return false
        val port = when {
            uri != null && uri.port > 0 -> uri.port
            uri != null && !uri.host.isNullOrBlank() -> if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
            parsedHostHeader != null -> parsedHostHeader.second
            else -> 80
        }
        if (host.isBlank() || !ProxySecurityGuard.isValidPort(port)) {
            sendSimpleError(clientOut, "400 Bad Request", "Invalid HTTP target host or port.")
            return false
        }
        val path = buildString {
            val rawPath = uri?.rawPath?.ifEmpty { "/" } ?: if (rawTarget.startsWith("/")) rawTarget else "/"
            append(rawPath)
            if (!uri?.rawQuery.isNullOrEmpty()) {
                append('?')
                append(uri?.rawQuery)
            }
        }
        if (ProxySecurityGuard.hasControlChars(path)) {
            sendSimpleError(clientOut, "400 Bad Request", "Malformed HTTP request path.")
            return false
        }

        if (config.loopbackIsolationEnabled &&
            ProxySecurityGuard.isSelfProxyTarget(host, port, config, preferredLanIpProvider())
        ) {
            sendSimpleError(clientOut, "403 Forbidden", "Self-proxy loopback target blocked.")
            GatewayTelemetryStore.addLog(
                clientIp = clientIp,
                protocol = ProtocolType.HTTP,
                target = "$host:$port",
                detail = "Blocked self-proxy recursion loop",
                status = TrafficStatus.BLOCKED
            )
            return false
        }

        if (config.proxyDnsViaDoh && port == 53) {
            sendSimpleError(clientOut, "403 Forbidden", "Plaintext DNS port 53 blocked by Force DoH.")
            GatewayTelemetryStore.addLog(
                clientIp = clientIp,
                protocol = ProtocolType.HTTP,
                target = "$host:$port",
                detail = "Blocked plaintext DNS :53 (Force DoH active)",
                status = TrafficStatus.BLOCKED
            )
            return false
        }

        if (SocketRelayEngine.isDomainBlocked(host, config)) {
            sendSimpleError(clientOut, "403 Forbidden", "Domain blocked by RelayGate Privacy Shield.")
            GatewayTelemetryStore.addLog(
                clientIp = clientIp,
                protocol = ProtocolType.HTTP,
                target = "$host$path",
                detail = "Blocked by Privacy Shield",
                status = TrafficStatus.BLOCKED
            )
            return false
        }

        val reqFraming = determineRequestFraming(method, headers)
        if (reqFraming == null) {
            sendSimpleError(clientOut, "400 Bad Request", "Invalid or conflicting Content-Length / Transfer-Encoding headers.")
            return false
        }
        val hasUpgrade = headers.any { (k, _) -> k.equals("Upgrade", ignoreCase = true) }
        val canUseKeepAlivePool = !hasUpgrade && reqFraming != BodyFraming.Unframed

        val routingRule = DomainRoutingEngine.matchRule(host, config.domainRoutingRules)
        val routeTag = when {
            routingRule?.action == DomainRouteAction.SOCKS5 && config.socksEnabled ->
                "socks5:${config.socksPort}"
            config.hasUpstreamVpnProxyConfigured && routingRule?.action != DomainRouteAction.BYPASS ->
                "upstream_vpn:${config.upstreamVpnHost}:${config.upstreamVpnSocksPort}:${config.upstreamVpnHttpPort}"
            routingRule?.action == DomainRouteAction.BYPASS -> "bypass"
            else -> "direct"
        }
        val poolKey = UpstreamPoolKey(host = host.lowercase(), port = port, routeTag = routeTag)

        val started = System.nanoTime()
        val pooledHit = if (canUseKeepAlivePool) upstreamPool.borrow(poolKey) else null
        var acquired = if (pooledHit != null) {
            GatewayTelemetryStore.recordHttpKeepAliveReuse()
            UpstreamAcquireResult(
                socket = pooledHit.socket,
                connectedIp = pooledHit.connectedIp,
                bypassedNonVpn = pooledHit.bypassedNonVpn,
                detail = "$method (Keep-Alive reused) -> ${pooledHit.connectedIp}",
                reusedFromPool = true
            )
        } else {
            try {
                dialPlainHttpUpstream(host, port, method, config, routingRule)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sendSimpleError(clientOut, "502 Bad Gateway", e.message ?: "Upstream HTTP connect failed")
                GatewayTelemetryStore.addLog(
                    clientIp = clientIp,
                    protocol = ProtocolType.HTTP,
                    target = "$host:$port",
                    detail = e.message ?: "Upstream HTTP connect failed",
                    status = if (config.proxyDnsViaDoh && routingRule?.action != DomainRouteAction.BYPASS && e.message?.contains("DoH", ignoreCase = true) == true) {
                        TrafficStatus.BLOCKED
                    } else {
                        TrafficStatus.ERROR
                    }
                )
                return false
            }
        }

        val connectMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        GatewayTelemetryStore.onConnectionOpened(clientIp, ProtocolType.HTTP, "$host:$port", connectMs)
        GatewayTelemetryStore.addLog(
            clientIp = clientIp,
            protocol = ProtocolType.HTTP,
            target = "$host$path",
            detail = acquired.detail,
            status = TrafficStatus.TUNNELED,
            latencyMs = connectMs
        )

        val headerBuilder = StringBuilder()
        headerBuilder.append("$method $path $version\r\n")
        var hasHost = false
        for ((k, v) in headers) {
            if (k.equals("Proxy-Connection", ignoreCase = true) ||
                k.equals("Proxy-Authorization", ignoreCase = true) ||
                k.equals("Keep-Alive", ignoreCase = true)
            ) continue
            if (k.equals("Connection", ignoreCase = true) && !hasUpgrade) continue
            if (k.equals("Host", ignoreCase = true)) hasHost = true
            headerBuilder.append("$k: $v\r\n")
        }
        if (!hasHost) {
            val hostLine = if (port == 80) host else "$host:$port"
            headerBuilder.append("Host: $hostLine\r\n")
        }
        if (!hasUpgrade) {
            headerBuilder.append(if (canUseKeepAlivePool) "Connection: keep-alive\r\n" else "Connection: close\r\n")
        }
        headerBuilder.append("\r\n")
        val headerBytes = headerBuilder.toString().toByteArray(Charsets.US_ASCII)

        var remote = acquired.socket
        activeSockets.add(remote)
        var returnedToPool = false

        try {
            if (hasUpgrade || reqFraming == BodyFraming.Unframed) {
                val remoteOut = remote.getOutputStream()
                remoteOut.write(headerBytes)
                remoteOut.flush()
                GatewayTelemetryStore.recordBytes(clientIp, upBytes = headerBytes.size.toLong(), downBytes = 0L)

                SocketRelayEngine.relayBidirectional(
                    clientSocket = clientSocket,
                    clientIn = clientIn,
                    clientOut = clientOut,
                    remoteSocket = remote,
                    remoteIn = remote.getInputStream(),
                    remoteOut = remoteOut,
                    clientIp = clientIp,
                    closeClientOnRemoteEof = !hasUpgrade,
                    initialClientBytes = clientIn.drainPrefetched()
                )
                return false
            }

            // Send request & receive framed response head (with single stale-pool retry for bodyless requests)
            var remoteStream: PrefetchedInputStream
            var respHead: ParsedHeadResult
            var attempt = 0
            while (true) {
                try {
                    val remoteOut = remote.getOutputStream()
                    remoteOut.write(headerBytes)
                    remoteOut.flush()
                    if (attempt == 0) {
                        GatewayTelemetryStore.recordBytes(clientIp, upBytes = headerBytes.size.toLong(), downBytes = 0L)
                        when (reqFraming) {
                            is BodyFraming.Fixed -> {
                                SocketRelayEngine.pumpExactBytes(clientIn, remoteOut, reqFraming.length, clientIp) { bytes ->
                                    GatewayTelemetryStore.recordBytes(clientIp, upBytes = bytes, downBytes = 0L)
                                }
                            }
                            BodyFraming.Chunked -> {
                                copyChunkedStream(clientIn, remoteOut, clientIp) { bytes ->
                                    GatewayTelemetryStore.recordBytes(clientIp, upBytes = bytes, downBytes = 0L)
                                }
                            }
                            else -> Unit
                        }
                        remoteOut.flush()
                    }
                    remoteStream = PrefetchedInputStream(remote.getInputStream())
                    respHead = readHttpHead(remoteStream, isResponse = true)
                    if (respHead is ParsedHeadResult.Eof && attempt == 0 && acquired.reusedFromPool && reqFraming == BodyFraming.None) {
                        throw EOFException("Stale pooled upstream socket closed cleanly before response")
                    }
                    break
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (attempt == 0 && acquired.reusedFromPool && reqFraming == BodyFraming.None) {
                        activeSockets.remove(remote)
                        runCatching { remote.close() }
                        acquired = dialPlainHttpUpstream(host, port, method, config, routingRule)
                        remote = acquired.socket
                        activeSockets.add(remote)
                        attempt++
                        continue
                    }
                    sendSimpleError(clientOut, "502 Bad Gateway", e.message ?: "Upstream HTTP response error")
                    return false
                }
            }

            val respSuccess = when (respHead) {
                is ParsedHeadResult.Success -> respHead
                is ParsedHeadResult.Eof -> {
                    sendSimpleError(clientOut, "502 Bad Gateway", "Upstream server closed connection without response.")
                    return false
                }
                is ParsedHeadResult.Error -> {
                    sendSimpleError(clientOut, "502 Bad Gateway", respHead.message)
                    return false
                }
            }

            val statusParts = respSuccess.startLine.split(" ", limit = 3)
            val respVersion = statusParts.getOrNull(0)?.uppercase() ?: "HTTP/1.1"
            val statusCode = statusParts.getOrNull(1)?.toIntOrNull() ?: 200
            if (statusCode == 101) {
                // Switching Protocols (e.g. WebSocket): write headers verbatim and tunnel raw streams
                val rawResp = buildString {
                    append(respSuccess.startLine).append("\r\n")
                    for ((k, v) in respSuccess.headers) {
                        append(k).append(": ").append(v).append("\r\n")
                    }
                    append("\r\n")
                }.toByteArray(Charsets.US_ASCII)
                clientOut.write(rawResp)
                clientOut.flush()
                GatewayTelemetryStore.recordBytes(clientIp, upBytes = 0L, downBytes = rawResp.size.toLong())
                SocketRelayEngine.relayBidirectional(
                    clientSocket = clientSocket,
                    clientIn = clientIn,
                    clientOut = clientOut,
                    remoteSocket = remote,
                    remoteIn = remoteStream,
                    remoteOut = remote.getOutputStream(),
                    clientIp = clientIp,
                    initialClientBytes = clientIn.drainPrefetched()
                )
                return false
            }

            val respFraming = determineResponseFraming(method, statusCode, respSuccess.headers)
            val upstreamClosed = isUpstreamConnectionClose(respVersion, respSuccess.headers)
            val keepAlivePolicy = UpstreamSocketPoolManager.parseKeepAliveHeader(respSuccess.headers)
            val canKeepClient = clientWantsKeepAlive && respFraming != BodyFraming.Unframed
            val canPoolUpstream = canUseKeepAlivePool && !upstreamClosed && respFraming != BodyFraming.Unframed

            val respHeaderBuilder = StringBuilder()
            respHeaderBuilder.append(respSuccess.startLine).append("\r\n")
            for ((k, v) in respSuccess.headers) {
                if (k.equals("Connection", ignoreCase = true) ||
                    k.equals("Keep-Alive", ignoreCase = true) ||
                    k.equals("Proxy-Connection", ignoreCase = true)
                ) continue
                respHeaderBuilder.append(k).append(": ").append(v).append("\r\n")
            }
            respHeaderBuilder.append(if (canKeepClient) "Connection: keep-alive\r\n\r\n" else "Connection: close\r\n\r\n")
            val respHeaderBytes = respHeaderBuilder.toString().toByteArray(Charsets.US_ASCII)
            clientOut.write(respHeaderBytes)
            GatewayTelemetryStore.recordBytes(clientIp, upBytes = 0L, downBytes = respHeaderBytes.size.toLong())

            when (respFraming) {
                BodyFraming.None -> clientOut.flush()
                is BodyFraming.Fixed -> {
                    SocketRelayEngine.pumpExactBytes(remoteStream, clientOut, respFraming.length, clientIp) { bytes ->
                        GatewayTelemetryStore.recordBytes(clientIp, upBytes = 0L, downBytes = bytes)
                    }
                    clientOut.flush()
                }
                BodyFraming.Chunked -> {
                    copyChunkedStream(remoteStream, clientOut, clientIp) { bytes ->
                        GatewayTelemetryStore.recordBytes(clientIp, upBytes = 0L, downBytes = bytes)
                    }
                    clientOut.flush()
                }
                BodyFraming.Unframed -> {
                    clientOut.flush()
                    SocketRelayEngine.pumpStream(remoteStream, clientOut, clientIp) { bytes ->
                        GatewayTelemetryStore.recordBytes(clientIp, upBytes = 0L, downBytes = bytes)
                    }
                    clientOut.flush()
                }
            }

            if (canPoolUpstream && !remoteStream.hasBufferedBytes()) {
                activeSockets.remove(remote)
                val priorRemaining = if (acquired.reusedFromPool) pooledHit?.remainingRequests else null
                val nextRemaining = priorRemaining?.let { (it - 1).coerceAtLeast(0) }
                val adjustedPolicy = if (keepAlivePolicy.maxRequests != null && !acquired.reusedFromPool) {
                    keepAlivePolicy.copy(maxRequests = (keepAlivePolicy.maxRequests - 1).coerceAtLeast(0))
                } else {
                    keepAlivePolicy
                }
                returnedToPool = upstreamPool.release(
                    key = poolKey,
                    socket = remote,
                    connectedIp = acquired.connectedIp,
                    bypassedNonVpn = acquired.bypassedNonVpn,
                    keepAlivePolicy = adjustedPolicy,
                    remainingRequests = nextRemaining
                )
            }
            return canKeepClient
        } finally {
            activeSockets.remove(remote)
            if (!returnedToPool) {
                runCatching { remote.close() }
            }
            GatewayTelemetryStore.onConnectionClosed(clientIp)
        }
    }

    private suspend fun copyChunkedStream(
        input: PrefetchedInputStream,
        output: OutputStream,
        clientIp: String,
        onBytes: (Long) -> Unit
    ) {
        RelayBufferPool.borrowHeaderBuffer().use { scratchLease ->
            val scratch = scratchLease.array
            while (true) {
                val sizeLine = readAsciiLineBuffered(input, scratch)
                    ?: throw EOFException("Unexpected EOF reading chunk size")
                val semiIdx = sizeLine.indexOf(';')
                val hexPart = (if (semiIdx >= 0) sizeLine.substring(0, semiIdx) else sizeLine).trim()
                val chunkSize = hexPart.toLongOrNull(16)
                    ?: throw IOException("Malformed HTTP chunk size: $sizeLine")
                val lineOut = "$sizeLine\r\n".toByteArray(Charsets.US_ASCII)
                output.write(lineOut)
                onBytes(lineOut.size.toLong())

                if (chunkSize == 0L) {
                    while (true) {
                        val trailer = readAsciiLineBuffered(input, scratch)
                            ?: throw EOFException("Unexpected EOF reading HTTP chunk trailers")
                        if (trailer.isEmpty()) {
                            output.write(CRLF_BYTES)
                            onBytes(2L)
                            output.flush()
                            return
                        }
                        val trailerBytes = "$trailer\r\n".toByteArray(Charsets.US_ASCII)
                        output.write(trailerBytes)
                        onBytes(trailerBytes.size.toLong())
                    }
                }

                SocketRelayEngine.pumpExactBytes(input, output, chunkSize, clientIp, onBytes)
                consumeCrlfBuffered(input, scratch)
                output.write(CRLF_BYTES)
                onBytes(2L)
            }
        }
    }

    private fun readAsciiLineBuffered(
        input: PrefetchedInputStream,
        scratch: ByteArray,
        maxLength: Int = 8192
    ): String? {
        val cap = minOf(scratch.size, maxLength)
        var filled = 0
        while (true) {
            val avail = cap - filled
            if (avail <= 0) {
                throw IOException("HTTP chunk line exceeds $maxLength bytes")
            }
            val n = input.read(scratch, filled, avail)
            if (n < 0) {
                if (filled == 0) return null
                return String(scratch, 0, filled, Charsets.US_ASCII)
            }
            val prevFilled = filled
            filled += n
            var newlineIdx = -1
            for (i in prevFilled until filled) {
                if (scratch[i] == '\n'.code.toByte()) {
                    newlineIdx = i
                    break
                }
            }
            if (newlineIdx >= 0) {
                val remainderStart = newlineIdx + 1
                if (remainderStart < filled) {
                    input.unread(scratch, remainderStart, filled - remainderStart)
                }
                val lineEnd = if (newlineIdx > 0 && scratch[newlineIdx - 1] == '\r'.code.toByte()) {
                    newlineIdx - 1
                } else {
                    newlineIdx
                }
                return String(scratch, 0, lineEnd, Charsets.US_ASCII)
            }
        }
    }

    private fun consumeCrlfBuffered(input: PrefetchedInputStream, scratch: ByteArray) {
        val n = input.read(scratch, 0, minOf(64, scratch.size))
        if (n <= 0) throw EOFException("Unexpected EOF after chunk body")
        val first = scratch[0].toInt() and 0xFF
        if (first == '\r'.code) {
            if (n >= 2) {
                if ((scratch[1].toInt() and 0xFF) != '\n'.code) {
                    throw IOException("Expected LF after CR in HTTP chunked body")
                }
                if (n > 2) {
                    input.unread(scratch, 2, n - 2)
                }
            } else {
                val second = input.read()
                if (second != '\n'.code) {
                    throw IOException("Expected LF after CR in HTTP chunked body")
                }
            }
        } else if (first == '\n'.code) {
            if (n > 1) {
                input.unread(scratch, 1, n - 1)
            }
        } else {
            throw IOException("Expected CRLF after HTTP chunk body")
        }
    }

    private fun isClientKeepAlive(version: String, headers: List<Pair<String, String>>): Boolean {
        var wantsClose = false
        var wantsKeepAlive = false
        for ((k, v) in headers) {
            if (k.equals("Connection", ignoreCase = true) || k.equals("Proxy-Connection", ignoreCase = true)) {
                for (token in v.split(',')) {
                    when (token.trim().lowercase()) {
                        "close" -> wantsClose = true
                        "keep-alive" -> wantsKeepAlive = true
                    }
                }
            }
        }
        return if (version == "HTTP/1.0") {
            wantsKeepAlive && !wantsClose
        } else {
            !wantsClose
        }
    }

    private fun isUpstreamConnectionClose(version: String, headers: List<Pair<String, String>>): Boolean {
        var wantsClose = false
        var wantsKeepAlive = false
        for ((k, v) in headers) {
            if (k.equals("Connection", ignoreCase = true) || k.equals("Proxy-Connection", ignoreCase = true)) {
                for (token in v.split(',')) {
                    when (token.trim().lowercase()) {
                        "close" -> wantsClose = true
                        "keep-alive" -> wantsKeepAlive = true
                    }
                }
            }
        }
        return if (version == "HTTP/1.0") {
            !wantsKeepAlive || wantsClose
        } else {
            wantsClose
        }
    }

    private fun sendSimpleError(output: OutputStream, status: String, message: String) {
        HttpProxyStaticResponder.sendSimpleError(output, status, message)
    }

    private fun servePacScript(output: OutputStream, clientIp: String, keepAlive: Boolean = false) {
        HttpProxyStaticResponder.servePacScript(
            output = output,
            clientIp = clientIp,
            config = configProvider(),
            lanIp = preferredLanIpProvider(),
            keepAlive = keepAlive
        )
    }

    private fun serveStatusPage(output: OutputStream, clientIp: String, keepAlive: Boolean = false) {
        HttpProxyStaticResponder.serveStatusPage(
            output = output,
            clientIp = clientIp,
            config = configProvider(),
            rawLanIp = preferredLanIpProvider(),
            vpnActive = isVpnActiveProvider(),
            bridgesRunning = bridgeRunningProvider(),
            keepAlive = keepAlive
        )
    }

    private fun serveOnboardingPortal(output: OutputStream, clientIp: String, keepAlive: Boolean = false) {
        HttpProxyStaticResponder.serveOnboardingPortal(
            output = output,
            clientIp = clientIp,
            config = configProvider(),
            rawLanIp = preferredLanIpProvider(),
            keepAlive = keepAlive
        )
    }

    private fun serveAppleMobileConfig(output: OutputStream, clientIp: String, keepAlive: Boolean = false) {
        HttpProxyStaticResponder.serveAppleMobileConfig(
            output = output,
            clientIp = clientIp,
            config = configProvider(),
            rawLanIp = preferredLanIpProvider(),
            keepAlive = keepAlive
        )
    }

    private data class DialAttemptResult(
        val socket: Socket,
        val connectedIp: String,
        val bypassedNonVpn: Boolean
    )

    private suspend fun resolveTargetAddresses(
        host: String,
        isBypass: Boolean,
        config: GatewayConfig
    ): List<InetAddress> {
        val raw = when {
            isBypass -> {
                bypassDnsResolver(host).ifEmpty {
                    InetAddress.getAllByName(host).toList()
                }
            }
            config.proxyDnsViaDoh -> {
                dohResolver.resolveHostAddresses(
                    host = host,
                    strictDoh = true,
                    overrideUrl = config.effectiveDohUrl()
                )
            }
            else -> {
                InetAddress.getAllByName(host).toList()
            }
        }
        val filtered = raw
            .sortedBy { if (it is Inet4Address) 0 else 1 }
            .distinctBy { it.hostAddress }
            .take(3)
        if (filtered.isNotEmpty()) return filtered
        if (config.proxyDnsViaDoh && !isBypass) {
            throw java.io.IOException("Force DoH returned no addresses for $host")
        }
        return listOf(InetAddress.getByName(host))
    }

    private suspend fun dialCandidates(
        candidates: List<InetAddress>,
        host: String,
        port: Int,
        isBypass: Boolean
    ): DialAttemptResult {
        return try {
            val res = SocketRelayEngine.connectHappyEyeballs(
                candidates = candidates,
                host = host,
                port = port,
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
            )
            activeSockets.remove(res.socket)
            DialAttemptResult(
                socket = res.socket,
                connectedIp = res.connectedIp,
                bypassedNonVpn = res.bypassedNonVpn
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isBypass) {
                throw java.io.IOException(
                    "VPN Bypass blocked or unreachable for $host:$port (${e.message ?: "connect failed"}) — check Android 'Block connections without VPN'",
                    e
                )
            }
            throw e
        }
    }

    private sealed interface ParsedHeadResult {
        data class Success(
            val startLine: String,
            val headers: List<Pair<String, String>>,
            val proxyAuthHeader: String?,
            val hostHeader: String?
        ) : ParsedHeadResult
        data class Error(val status: String, val message: String) : ParsedHeadResult
        data object Eof : ParsedHeadResult
    }

    private fun readHttpHead(input: PrefetchedInputStream, isResponse: Boolean): ParsedHeadResult {
        RelayBufferPool.borrowHeaderBuffer().use { headerBuf ->
            val buf = headerBuf.array
            var filled = 0
            var scanStart = 0
            var startLine: String? = null
            val headers = mutableListOf<Pair<String, String>>()
            var proxyAuthHeader: String? = null
            var hostHeader: String? = null
            var headerCount = 0

            while (true) {
                var newlineIdx = -1
                for (i in scanStart until filled) {
                    if (buf[i] == '\n'.code.toByte()) {
                        newlineIdx = i
                        break
                    }
                }
                if (newlineIdx >= 0) {
                    val lineEnd = if (newlineIdx > scanStart && buf[newlineIdx - 1] == '\r'.code.toByte()) {
                        newlineIdx - 1
                    } else {
                        newlineIdx
                    }
                    val line = String(buf, scanStart, lineEnd - scanStart, Charsets.US_ASCII)
                    scanStart = newlineIdx + 1

                    if (startLine == null) {
                        if (line.isBlank()) return ParsedHeadResult.Eof
                        startLine = line
                    } else if (line.isEmpty()) {
                        if (scanStart < filled) {
                            input.unread(buf, scanStart, filled - scanStart)
                        }
                        return ParsedHeadResult.Success(
                            startLine = startLine,
                            headers = headers,
                            proxyAuthHeader = proxyAuthHeader,
                            hostHeader = hostHeader
                        )
                    } else {
                        headerCount++
                        if (headerCount > ProxySecurityGuard.MAX_HTTP_HEADERS) {
                            return ParsedHeadResult.Error(
                                "431 Request Header Fields Too Large",
                                "Too many HTTP headers."
                            )
                        }
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            val key = line.substring(0, colon).trim()
                            val value = line.substring(colon + 1).trim()
                            if (key.isEmpty() || ProxySecurityGuard.hasControlChars(key) ||
                                ProxySecurityGuard.hasControlChars(value)
                            ) {
                                return ParsedHeadResult.Error("400 Bad Request", "Malformed HTTP header.")
                            }
                            headers.add(key to value)
                            if (!isResponse) {
                                if (key.equals("Proxy-Authorization", ignoreCase = true)) {
                                    proxyAuthHeader = value
                                } else if (key.equals("Host", ignoreCase = true)) {
                                    hostHeader = value
                                }
                            }
                        }
                    }
                    continue
                }

                if (scanStart > 0) {
                    val remaining = filled - scanStart
                    if (remaining > 0) {
                        System.arraycopy(buf, scanStart, buf, 0, remaining)
                    }
                    filled = remaining
                    scanStart = 0
                }
                if (filled >= buf.size) {
                    return ParsedHeadResult.Error(
                        "431 Request Header Fields Too Large",
                        "HTTP header line exceeds 8 KB limit."
                    )
                }
                val n = input.read(buf, filled, buf.size - filled)
                if (n == -1) {
                    return if (startLine != null && filled == 0) {
                        ParsedHeadResult.Success(startLine, headers, proxyAuthHeader, hostHeader)
                    } else {
                        ParsedHeadResult.Eof
                    }
                }
                filled += n
            }
        }
    }

    private fun parseHostPort(authority: String, defaultPort: Int): Pair<String, Int> {
        val trimmed = authority.trim()
        if (trimmed.startsWith("[")) {
            val closeBracket = trimmed.indexOf(']')
            if (closeBracket > 0) {
                val host = trimmed.substring(1, closeBracket)
                val portStr = trimmed.substring(closeBracket + 1)
                val port = if (portStr.isEmpty()) defaultPort else portStr.removePrefix(":").toIntOrNull() ?: -1
                return host to port
            }
        }
        val colon = trimmed.lastIndexOf(':')
        return if (colon > 0) {
            val host = trimmed.substring(0, colon)
            val port = trimmed.substring(colon + 1).toIntOrNull() ?: -1
            host to port
        } else {
            trimmed to defaultPort
        }
    }

    private class PrefetchedInputStream(
        private val delegate: InputStream
    ) : InputStream() {
        private var buf: ByteArray? = null
        private var pos: Int = 0
        private var end: Int = 0

        fun unread(source: ByteArray, offset: Int, length: Int) {
            if (length <= 0) return
            val existingRemaining = end - pos
            val current = buf
            if (existingRemaining == 0) {
                if (current != null && current.size >= length) {
                    System.arraycopy(source, offset, current, 0, length)
                    pos = 0
                    end = length
                    return
                }
                val fresh = ByteArray(length)
                System.arraycopy(source, offset, fresh, 0, length)
                buf = fresh
                pos = 0
                end = length
                return
            }
            val combined = ByteArray(length + existingRemaining)
            System.arraycopy(source, offset, combined, 0, length)
            if (current != null) {
                System.arraycopy(current, pos, combined, length, existingRemaining)
            }
            buf = combined
            pos = 0
            end = combined.size
        }

        fun hasBufferedBytes(): Boolean = buf != null && pos < end

        fun drainPrefetched(): ByteArray? {
            val active = buf ?: return null
            val remaining = end - pos
            if (remaining <= 0) {
                buf = null
                pos = 0
                end = 0
                return null
            }
            val result = if (pos == 0 && end == active.size) {
                active
            } else {
                active.copyOfRange(pos, end)
            }
            buf = null
            pos = 0
            end = 0
            return result
        }

        override fun read(): Int {
            val active = buf
            if (active != null && pos < end) {
                val value = active[pos++].toInt() and 0xFF
                if (pos >= end) {
                    buf = null
                    pos = 0
                    end = 0
                }
                return value
            }
            return delegate.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val active = buf
            if (active != null && pos < end) {
                val toCopy = minOf(len, end - pos)
                System.arraycopy(active, pos, b, off, toCopy)
                pos += toCopy
                if (pos >= end) {
                    buf = null
                    pos = 0
                    end = 0
                }
                return toCopy
            }
            return delegate.read(b, off, len)
        }

        override fun available(): Int {
            val buffered = if (buf != null) (end - pos).coerceAtLeast(0) else 0
            return buffered + delegate.available()
        }

        override fun close() {
            buf = null
            pos = 0
            end = 0
            delegate.close()
        }
    }
}

private val CRLF_BYTES = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte())
