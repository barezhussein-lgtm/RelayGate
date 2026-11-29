package com.example.network

import android.util.Base64
import com.example.model.DomainRouteAction
import com.example.model.GatewayConfig
import com.example.model.ServiceReachabilityItem
import com.example.model.ServiceReachabilityState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Live reachability probe for external speedtest services (Ookla, Fast.com, nPerf, Cloudflare).
 *
 * Probes each endpoint through the real active routing path (local RelayGate HTTP CONNECT bridge
 * when running, Upstream VPN proxy when configured, or bound outbound socket) so users immediately
 * see whether their VPN blocks/throttles a specific speedtest service or if a Bypass rule fixed it.
 */
object ServiceReachabilityProbe {

    private data class ServiceTarget(
        val serviceName: String,
        val host: String,
        val port: Int,
        val suggestedPresetId: String?
    )

    private val TARGETS = listOf(
        ServiceTarget("Ookla Speedtest", "www.speedtest.net", 443, "ookla"),
        ServiceTarget("Fast.com", "api.fast.com", 443, "fast"),
        ServiceTarget("nPerf", "www.nperf.com", 443, "nperf"),
        ServiceTarget("Cloudflare Speed", "speed.cloudflare.com", 443, null)
    )

    suspend fun runProbe(
        config: GatewayConfig,
        gatewayRunning: Boolean,
        outboundSocketFactory: () -> Socket = { Socket() },
        bypassSocketFactory: () -> Pair<Socket, Boolean> = { Socket() to false },
        dohResolver: DohResolver? = null,
        bypassDnsResolver: (String) -> List<InetAddress> = { host ->
            InetAddress.getAllByName(host).toList().sortedBy { if (it is Inet4Address) 0 else 1 }
        }
    ): ServiceReachabilityState = withContext(Dispatchers.IO) {
        val results = coroutineScope {
            TARGETS.map { target ->
                async(Dispatchers.IO) {
                    probeTarget(
                        target = target,
                        config = config,
                        gatewayRunning = gatewayRunning,
                        outboundSocketFactory = outboundSocketFactory,
                        bypassSocketFactory = bypassSocketFactory,
                        dohResolver = dohResolver,
                        bypassDnsResolver = bypassDnsResolver
                    )
                }
            }.awaitAll()
        }

        val reachableCount = results.count { it.reachable }
        val failedNames = results.filterNot { it.reachable }.map { it.serviceName }
        val summary = when {
            reachableCount == results.size ->
                "All ${results.size} speedtest services are reachable on the active path."
            reachableCount == 0 ->
                "0/${results.size} services reachable — check your VPN connection, Upstream ports, or apply a VPN Bypass preset."
            else ->
                "$reachableCount/${results.size} reachable • Blocked/failed: ${failedNames.joinToString(", ")}. Tap a preset below to bypass VPN for failing services."
        }

        ServiceReachabilityState(
            isTesting = false,
            hasTested = true,
            items = results,
            summary = summary
        )
    }

    private suspend fun probeTarget(
        target: ServiceTarget,
        config: GatewayConfig,
        gatewayRunning: Boolean,
        outboundSocketFactory: () -> Socket,
        bypassSocketFactory: () -> Pair<Socket, Boolean>,
        dohResolver: DohResolver?,
        bypassDnsResolver: (String) -> List<InetAddress>
    ): ServiceReachabilityItem {
        val started = System.nanoTime()
        val matchedRule = DomainRoutingEngine.matchRule(target.host, config.domainRoutingRules)
        val isBypassed = matchedRule?.action == DomainRouteAction.BYPASS

        return runCatching {
            if (gatewayRunning && config.httpEnabled) {
                probeViaLocalHttpProxy(target, config)
            } else if (gatewayRunning && config.socksEnabled) {
                DomainRoutingEngine.connectViaLocalSocks5(
                    targetHost = target.host,
                    targetPort = target.port,
                    config = config,
                    timeoutMs = 6_000,
                    isInternalChain = false
                ).use { }
                "Via Gateway SOCKS5"
            } else if (config.hasUpstreamVpnProxyConfigured && !isBypassed) {
                val (sock, label) = UpstreamVpnProxyDialer.connectThroughUpstreamVpn(
                    targetHost = target.host,
                    targetPort = target.port,
                    config = config,
                    connectTimeoutMs = 6_000
                )
                runCatching { sock.close() }
                label
            } else {
                probeDirectSocket(
                    target = target,
                    config = config,
                    isBypassed = isBypassed,
                    outboundSocketFactory = outboundSocketFactory,
                    bypassSocketFactory = bypassSocketFactory,
                    dohResolver = dohResolver,
                    bypassDnsResolver = bypassDnsResolver
                )
            }
        }.fold(
            onSuccess = { routeLabel ->
                val ms = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                ServiceReachabilityItem(
                    serviceName = target.serviceName,
                    host = target.host,
                    port = target.port,
                    reachable = true,
                    latencyMs = ms,
                    detail = if (isBypassed) "VPN Bypass • $routeLabel" else routeLabel,
                    suggestedPresetId = target.suggestedPresetId
                )
            },
            onFailure = { err ->
                ServiceReachabilityItem(
                    serviceName = target.serviceName,
                    host = target.host,
                    port = target.port,
                    reachable = false,
                    latencyMs = null,
                    detail = err.message?.take(88) ?: "Connection failed",
                    suggestedPresetId = target.suggestedPresetId
                )
            }
        )
    }

    private fun probeViaLocalHttpProxy(target: ServiceTarget, config: GatewayConfig): String {
        val proxyHost = if (config.bindAddress == "0.0.0.0" || config.bindAddress.isBlank()) {
            "127.0.0.1"
        } else {
            config.bindAddress
        }
        Socket().use { sock ->
            sock.tcpNoDelay = true
            sock.soTimeout = 7_000
            sock.connect(InetSocketAddress(proxyHost, config.httpPort), 3_000)

            val out = sock.getOutputStream()
            val req = buildString {
                append("CONNECT ${target.host}:${target.port} HTTP/1.1\r\n")
                append("Host: ${target.host}:${target.port}\r\n")
                if (config.authEnabled && config.authPassword.isNotEmpty()) {
                    val token = Base64.encodeToString(
                        "${config.authUsername}:${config.authPassword}".toByteArray(Charsets.UTF_8),
                        Base64.NO_WRAP
                    )
                    append("Proxy-Authorization: Basic $token\r\n")
                }
                append("Proxy-Connection: close\r\n\r\n")
            }
            out.write(req.toByteArray(Charsets.US_ASCII))
            out.flush()

            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.US_ASCII))
            val statusLine = reader.readLine()?.trim()
                ?: throw IllegalStateException("Empty response from Gateway proxy")
            if (!statusLine.contains(" 200")) {
                throw IllegalStateException("Gateway returned $statusLine")
            }
            return "Via Gateway Proxy"
        }
    }

    private suspend fun probeDirectSocket(
        target: ServiceTarget,
        config: GatewayConfig,
        isBypassed: Boolean,
        outboundSocketFactory: () -> Socket,
        bypassSocketFactory: () -> Pair<Socket, Boolean>,
        dohResolver: DohResolver?,
        bypassDnsResolver: (String) -> List<InetAddress>
    ): String {
        val resolved = when {
            isBypassed -> bypassDnsResolver(target.host).ifEmpty {
                InetAddress.getAllByName(target.host).toList()
            }
            config.proxyDnsViaDoh && dohResolver != null -> dohResolver.resolveHostAddresses(
                host = target.host,
                strictDoh = true,
                overrideUrl = config.effectiveDohUrl()
            )
            else -> InetAddress.getAllByName(target.host).toList()
        }
        val addresses = resolved
            .sortedBy { if (it is Inet4Address) 0 else 1 }
            .distinctBy { it.hostAddress }
            .take(3)
        var lastErr: Exception? = null
        for (addr in addresses) {
            val (sock, boundNonVpn) = if (isBypassed) {
                bypassSocketFactory()
            } else {
                outboundSocketFactory() to false
            }
            try {
                sock.use { s ->
                    s.tcpNoDelay = true
                    s.connect(InetSocketAddress(addr, target.port), 5_500)
                }
                return if (isBypassed && boundNonVpn) "Direct Non-VPN Uplink" else "Host Uplink"
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: IllegalStateException("Unable to reach ${target.host}:${target.port}")
    }
}
