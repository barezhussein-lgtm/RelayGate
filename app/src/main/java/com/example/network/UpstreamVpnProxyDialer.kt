package com.example.network

import com.example.model.GatewayConfig
import com.example.model.UpstreamVpnProbeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Outbound proxy chaining dialer for external phone VPN apps that expose their own local
 * SOCKS5 and/or HTTP proxy ports (e.g., V2Ray, Clash, Sing-box, Shadowsocks, Orbot, SSH tunnels).
 *
 * Strategy:
 * 1. Automatically tries the configured VPN SOCKS5 port first (RFC 1928 with `ATYP=0x03` remote DNS).
 * 2. Seamlessly falls back to the configured VPN HTTP CONNECT port if SOCKS5 is unset or fails.
 */
object UpstreamVpnProxyDialer {

    /**
     * Checks whether any configured upstream loopback port collides with RelayGate's own listening
     * ports, preventing accidental infinite self-proxy loops.
     */
    fun findPortCollision(
        upstreamHost: String,
        upstreamSocksPort: Int?,
        upstreamHttpPort: Int?,
        config: GatewayConfig
    ): String? {
        val cleanHost = upstreamHost.trim().lowercase()
        val isLoopback = cleanHost.isEmpty() ||
            cleanHost == "127.0.0.1" ||
            cleanHost == "localhost" ||
            cleanHost == "::1"
        if (!isLoopback) return null

        val gatewayPorts = buildMap<Int, String> {
            if (config.httpEnabled) put(config.httpPort, "RelayGate HTTPS proxy")
            if (config.socksEnabled) put(config.socksPort, "RelayGate SOCKS5 proxy")
            if (config.dnsEnabled) put(config.dnsPort, "RelayGate DoH DNS")
        }

        if (upstreamSocksPort != null && upstreamSocksPort in gatewayPorts) {
            return "VPN SOCKS5 port :$upstreamSocksPort conflicts with ${gatewayPorts[upstreamSocksPort]}. Change one port so they don't loop."
        }
        if (upstreamHttpPort != null && upstreamHttpPort in gatewayPorts) {
            return "VPN HTTP port :$upstreamHttpPort conflicts with ${gatewayPorts[upstreamHttpPort]}. Change one port so they don't loop."
        }
        return null
    }

    /**
     * Establishes a tunneled TCP [Socket] to [targetHost]:[targetPort] by auto-chaining through
     * the user's configured local VPN SOCKS5 port first, with automatic fallback to VPN HTTP CONNECT.
     */
    fun connectThroughUpstreamVpn(
        targetHost: String,
        targetPort: Int,
        config: GatewayConfig,
        connectTimeoutMs: Int = 12_000
    ): Pair<Socket, String> {
        val host = config.upstreamVpnHost.trim().ifEmpty { GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST }
        val socksPort = config.upstreamVpnSocksPort?.takeIf { it in 1024..65535 }
        val httpPort = config.upstreamVpnHttpPort?.takeIf { it in 1024..65535 }

        if (socksPort == null && httpPort == null) {
            throw IOException("Upstream VPN chaining is enabled, but neither a VPN SOCKS5 nor HTTP port is configured.")
        }

        findPortCollision(host, socksPort, httpPort, config)?.let { collision ->
            throw IOException(collision)
        }

        var socksFailure: Throwable? = null
        if (socksPort != null) {
            try {
                val sock = dialSocks5Tunnel(
                    proxyHost = host,
                    proxyPort = socksPort,
                    targetHost = targetHost,
                    targetPort = targetPort,
                    timeoutMs = connectTimeoutMs
                )
                return sock to "VPN SOCKS5 ($host:$socksPort)"
            } catch (t: Throwable) {
                socksFailure = t
            }
        }

        if (httpPort != null) {
            try {
                val sock = dialHttpConnectTunnel(
                    proxyHost = host,
                    proxyPort = httpPort,
                    targetHost = targetHost,
                    targetPort = targetPort,
                    timeoutMs = connectTimeoutMs
                )
                val label = if (socksFailure != null) {
                    "VPN HTTP fallback ($host:$httpPort)"
                } else {
                    "VPN HTTP ($host:$httpPort)"
                }
                return sock to label
            } catch (httpFailure: Throwable) {
                val socksMsg = socksFailure?.message?.let { "SOCKS5 :$socksPort ($it); " }.orEmpty()
                val portHint = if (targetPort != 443 && targetPort != 80) {
                    " (Hint: HTTP proxies often restrict CONNECT on port :$targetPort — set VPN SOCKS5 port or add VPN Bypass)"
                } else {
                    ""
                }
                throw IOException("Upstream VPN proxy failed: ${socksMsg}HTTP :$httpPort (${httpFailure.message ?: "unreachable"})$portHint")
            }
        }

        throw IOException("Upstream VPN SOCKS5 ($host:$socksPort) failed: ${socksFailure?.message ?: "unreachable"}")
    }

    /**
     * Performs an RFC 1928 SOCKS5 no-auth CONNECT handshake sending the remote hostname (`ATYP=0x03`)
     * so the external VPN app performs DNS resolution inside the VPN tunnel.
     */
    internal fun dialSocks5Tunnel(
        proxyHost: String,
        proxyPort: Int,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int = 12_000
    ): Socket {
        val sock = Socket()
        try {
            SocketRelayEngine.tuneSocket(sock, idleTimeoutMs = 30_000)
            sock.connect(InetSocketAddress(proxyHost, proxyPort), timeoutMs)
            sock.soTimeout = timeoutMs

            val out = sock.getOutputStream()
            val input = sock.getInputStream()

            // 1. Greeting: VER=5, NMETHODS=1, NO_AUTH(0x00)
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()

            val greetingReply = readExact(input, 2)
            if (greetingReply[0] != 0x05.toByte() || greetingReply[1] != 0x00.toByte()) {
                throw IOException("SOCKS5 greeting rejected (method=${greetingReply[1].toInt() and 0xFF})")
            }

            // 2. CONNECT request with ATYP=0x03 (domain name)
            val hostBytes = targetHost.toByteArray(Charsets.UTF_8)
            if (hostBytes.isEmpty() || hostBytes.size > 255) {
                throw IOException("Invalid target hostname length for SOCKS5")
            }
            val req = ByteArray(4 + 1 + hostBytes.size + 2)
            req[0] = 0x05
            req[1] = 0x01 // CONNECT
            req[2] = 0x00 // RSV
            req[3] = 0x03 // DOMAINNAME
            req[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
            val portOffset = 5 + hostBytes.size
            req[portOffset] = ((targetPort shr 8) and 0xFF).toByte()
            req[portOffset + 1] = (targetPort and 0xFF).toByte()
            out.write(req)
            out.flush()

            // 3. Parse reply header: VER, REP, RSV, ATYP
            val repHeader = readExact(input, 4)
            if (repHeader[0] != 0x05.toByte()) {
                throw IOException("Invalid SOCKS5 reply version")
            }
            val repCode = repHeader[1].toInt() and 0xFF
            if (repCode != 0x00) {
                throw IOException("SOCKS5 CONNECT failed (code=0x${repCode.toString(16)})")
            }
            when (repHeader[3].toInt() and 0xFF) {
                0x01 -> readExact(input, 4 + 2) // IPv4 + port
                0x03 -> {
                    val len = input.read()
                    if (len < 0) throw EOFException("Truncated SOCKS5 domain reply")
                    readExact(input, len + 2)
                }
                0x04 -> readExact(input, 16 + 2) // IPv6 + port
                else -> throw IOException("Unsupported SOCKS5 reply ATYP=${repHeader[3]}")
            }

            sock.soTimeout = 30_000
            return sock
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }

    /**
     * Opens an HTTP `CONNECT targetHost:targetPort HTTP/1.1` tunnel through the VPN app's local
     * HTTP proxy port.
     */
    internal fun dialHttpConnectTunnel(
        proxyHost: String,
        proxyPort: Int,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int = 12_000
    ): Socket {
        val sock = Socket()
        try {
            SocketRelayEngine.tuneSocket(sock, idleTimeoutMs = 30_000)
            sock.connect(InetSocketAddress(proxyHost, proxyPort), timeoutMs)
            sock.soTimeout = timeoutMs

            val out = sock.getOutputStream()
            val input = sock.getInputStream()

            val formattedHost = if (targetHost.contains(":") && !targetHost.startsWith("[")) {
                "[$targetHost]"
            } else {
                targetHost
            }
            val connectReq = "CONNECT $formattedHost:$targetPort HTTP/1.1\r\n" +
                "Host: $formattedHost:$targetPort\r\n" +
                "Proxy-Connection: Keep-Alive\r\n\r\n"
            out.write(connectReq.toByteArray(Charsets.US_ASCII))
            out.flush()

            val statusLine = readHttpResponseHeaders(input)
            val statusCode = statusLine.split(" ").getOrNull(1)?.toIntOrNull() ?: -1
            if (statusCode !in 200..299) {
                val baseMsg = "Upstream HTTP CONNECT rejected: ${statusLine.ifBlank { "no response" }}"
                val hint = if (targetPort != 443 && targetPort != 80) {
                    " (port $targetPort blocked by VPN HTTP proxy — configure VPN SOCKS5 port for speedtests/custom ports)"
                } else {
                    ""
                }
                throw IOException("$baseMsg$hint")
            }

            sock.soTimeout = 30_000
            return sock
        } catch (t: Throwable) {
            runCatching { sock.close() }
            throw t
        }
    }

    /**
     * Probes the user's configured VPN SOCKS5 and HTTP local ports in parallel to verify that the
     * external VPN app is actively listening and accepting proxy handshakes.
     */
    suspend fun probeUpstreamPorts(
        host: String,
        socksPort: Int?,
        httpPort: Int?,
        timeoutMs: Int = 2_500
    ): UpstreamVpnProbeState = withContext(Dispatchers.IO) {
        val cleanHost = host.trim().ifEmpty { GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST }
        if (socksPort == null && httpPort == null) {
            return@withContext UpstreamVpnProbeState(
                isTesting = false,
                hasTested = true,
                summary = "Enter at least one VPN SOCKS5 or HTTP port to test."
            )
        }

        coroutineScope {
            val socksDeferred = async {
                socksPort?.let { port -> probeSocks5Port(cleanHost, port, timeoutMs) }
            }
            val httpDeferred = async {
                httpPort?.let { port -> probeHttpPort(cleanHost, port, timeoutMs) }
            }

            val socksRes = socksDeferred.await()
            val httpRes = httpDeferred.await()

            val summaryParts = buildList {
                if (socksPort != null && socksRes != null) {
                    if (socksRes.first) add("SOCKS5 :$socksPort OK (${socksRes.second}ms)")
                    else add("SOCKS5 :$socksPort unreachable")
                }
                if (httpPort != null && httpRes != null) {
                    if (httpRes.first) add("HTTP :$httpPort OK (${httpRes.second}ms)")
                    else add("HTTP :$httpPort unreachable")
                }
            }

            UpstreamVpnProbeState(
                isTesting = false,
                hasTested = true,
                socksReachable = socksRes?.first,
                socksLatencyMs = socksRes?.second?.takeIf { socksRes.first },
                httpReachable = httpRes?.first,
                httpLatencyMs = httpRes?.second?.takeIf { httpRes.first },
                summary = summaryParts.joinToString(" • ")
            )
        }
    }

    private fun probeSocks5Port(host: String, port: Int, timeoutMs: Int): Pair<Boolean, Long> {
        val started = System.nanoTime()
        val ok = runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                s.soTimeout = timeoutMs
                s.getOutputStream().write(byteArrayOf(0x05, 0x01, 0x00))
                s.getOutputStream().flush()
                val reply = readExact(s.getInputStream(), 2)
                reply[0] == 0x05.toByte() && reply[1] != 0xFF.toByte()
            }
        }.getOrDefault(false)
        val latency = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        return ok to latency
    }

    private fun probeHttpPort(host: String, port: Int, timeoutMs: Int): Pair<Boolean, Long> {
        val started = System.nanoTime()
        val ok = runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                s.soTimeout = timeoutMs
                // Send a benign OPTIONS probe; any HTTP/1.x response line confirms an HTTP proxy listener is live
                val probe = "OPTIONS / HTTP/1.1\r\nHost: $host:$port\r\nConnection: close\r\n\r\n"
                s.getOutputStream().write(probe.toByteArray(Charsets.US_ASCII))
                s.getOutputStream().flush()
                val buf = ByteArray(16)
                val read = s.getInputStream().read(buf)
                if (read > 0) {
                    String(buf, 0, read, Charsets.US_ASCII).startsWith("HTTP/")
                } else {
                    // Some HTTP proxies close idle OPTIONS without body after accepting TCP; TCP connect succeeded
                    true
                }
            }
        }.getOrDefault(false)
        val latency = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
        return ok to latency
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = input.read(out, offset, count - offset)
            if (n < 0) throw EOFException("Unexpected EOF while reading upstream proxy response")
            offset += n
        }
        return out
    }

    private fun readHttpResponseHeaders(input: InputStream): String {
        val buf = ByteArrayOutputStream(256)
        var state = 0
        while (buf.size() < 8192) {
            val b = input.read()
            if (b < 0) break
            buf.write(b)
            state = when (state) {
                0 -> if (b == '\r'.code) 1 else 0
                1 -> if (b == '\n'.code) 2 else if (b == '\r'.code) 1 else 0
                2 -> if (b == '\r'.code) 3 else 0
                3 -> if (b == '\n'.code) 4 else 0
                else -> 4
            }
            if (state == 4) break
        }
        val text = buf.toString(Charsets.US_ASCII.name())
        return text.lineSequence().firstOrNull()?.trim().orEmpty()
    }
}
