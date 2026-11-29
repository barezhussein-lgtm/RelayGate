package com.example.network

import com.example.model.ProxyHealthStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

data class LocalProxyPingResult(
    val status: ProxyHealthStatus,
    val host: String,
    val port: Int,
    val latencyMs: Long,
    val detail: String,
    val timestampMillis: Long = System.currentTimeMillis()
)

/**
 * Lightweight, non-intrusive periodic health checker for RelayGate's local loopback proxy port.
 * Connects strictly via [InetAddress.getByName] on the local endpoint (default `127.0.0.1`),
 * issues a tiny `GET /status HTTP/1.1` probe, verifies the RelayGate JSON signature, and measures
 * exact round-trip latency with bounded memory and deterministic socket teardown.
 */
object LocalProxyHealthMonitor {

    const val DEFAULT_LOOPBACK_HOST = "127.0.0.1"
    const val DEFAULT_PING_INTERVAL_SEC = 4
    const val DEFAULT_TIMEOUT_MS = 1_500
    const val DEGRADED_LATENCY_THRESHOLD_MS = 250L
    const val MAX_HISTORY_SAMPLES = 12
    private const val MAX_RESPONSE_BYTES = 2048

    /**
     * Pings [host]:[port] by opening a local TCP socket and verifying RelayGate's `/status`
     * endpoint response. Classifies the endpoint as:
     * - [ProxyHealthStatus.HEALTHY]: HTTP 200 OK with `"service":"RelayGate"` within latency budget.
     * - [ProxyHealthStatus.DEGRADED]: Responding slowly (> 250ms), unexpected HTTP status, or a
     *   non-RelayGate process is listening on the port.
     * - [ProxyHealthStatus.UNREACHABLE]: Connection refused, timed out, or port invalid.
     */
    suspend fun pingLocalProxyPort(
        host: String = DEFAULT_LOOPBACK_HOST,
        port: Int,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS
    ): LocalProxyPingResult = withContext(Dispatchers.IO) {
        val cleanHost = host.trim().ifEmpty { DEFAULT_LOOPBACK_HOST }
        if (port !in 1..65535) {
            return@withContext LocalProxyPingResult(
                status = ProxyHealthStatus.UNREACHABLE,
                host = cleanHost,
                port = port,
                latencyMs = 0L,
                detail = "Invalid proxy port ($port)"
            )
        }

        val startedNanos = System.nanoTime()
        try {
            val response = executeStatusPing(cleanHost, port, timeoutMs)
            val latencyMs = ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(1L)
            val isRelayGateOk = response.contains("200 OK") &&
                response.contains("\"service\":\"RelayGate\"")

            when {
                isRelayGateOk && latencyMs <= DEGRADED_LATENCY_THRESHOLD_MS -> {
                    LocalProxyPingResult(
                        status = ProxyHealthStatus.HEALTHY,
                        host = cleanHost,
                        port = port,
                        latencyMs = latencyMs,
                        detail = "Proxy responding on $cleanHost:$port (${latencyMs}ms)"
                    )
                }
                isRelayGateOk -> {
                    LocalProxyPingResult(
                        status = ProxyHealthStatus.DEGRADED,
                        host = cleanHost,
                        port = port,
                        latencyMs = latencyMs,
                        detail = "Elevated loopback latency (${latencyMs}ms) on $cleanHost:$port"
                    )
                }
                else -> {
                    val statusLine = response.lineSequence().firstOrNull()?.trim().orEmpty()
                    val detail = if (statusLine.isNotEmpty()) {
                        "Unexpected reply '$statusLine' from $cleanHost:$port"
                    } else {
                        "Empty response from $cleanHost:$port (possible port conflict)"
                    }
                    LocalProxyPingResult(
                        status = ProxyHealthStatus.DEGRADED,
                        host = cleanHost,
                        port = port,
                        latencyMs = latencyMs,
                        detail = detail
                    )
                }
            }
        } catch (_: ConnectException) {
            val latencyMs = ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(1L)
            LocalProxyPingResult(
                status = ProxyHealthStatus.UNREACHABLE,
                host = cleanHost,
                port = port,
                latencyMs = latencyMs,
                detail = "Connection refused on $cleanHost:$port — waiting for listener…"
            )
        } catch (_: SocketTimeoutException) {
            val latencyMs = ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(1L)
            LocalProxyPingResult(
                status = ProxyHealthStatus.UNREACHABLE,
                host = cleanHost,
                port = port,
                latencyMs = latencyMs,
                detail = "Health ping timed out after ${timeoutMs}ms on $cleanHost:$port"
            )
        } catch (e: Exception) {
            val latencyMs = ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(1L)
            LocalProxyPingResult(
                status = ProxyHealthStatus.UNREACHABLE,
                host = cleanHost,
                port = port,
                latencyMs = latencyMs,
                detail = e.message ?: "Unable to reach $cleanHost:$port"
            )
        }
    }

    private fun executeStatusPing(host: String, port: Int, timeoutMs: Int): String {
        val inet = InetAddress.getByName(host)
        Socket().use { socket ->
            socket.tcpNoDelay = true
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(inet, port), timeoutMs)
            val request = buildString {
                append("GET /status HTTP/1.1\r\n")
                append("Host: $host:$port\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
            socket.getOutputStream().flush()

            val input = socket.getInputStream()
            val out = ByteArrayOutputStream(512)
            val buf = ByteArray(512)
            var total = 0
            while (total < MAX_RESPONSE_BYTES) {
                val read = try {
                    input.read(buf, 0, minOf(buf.size, MAX_RESPONSE_BYTES - total))
                } catch (_: SocketTimeoutException) {
                    break
                }
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
                // Early exit once complete RelayGate JSON body is received
                val current = out.toString(Charsets.UTF_8.name())
                if (current.contains("\r\n\r\n") && current.trimEnd().endsWith("}")) {
                    return current
                }
            }
            return out.toByteArray().toString(Charsets.UTF_8)
        }
    }
}
