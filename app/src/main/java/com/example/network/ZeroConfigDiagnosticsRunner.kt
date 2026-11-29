package com.example.network

import com.example.model.DiagnosticFixAction
import com.example.model.DiagnosticOverallVerdict
import com.example.model.DiagnosticStageId
import com.example.model.DiagnosticStageResult
import com.example.model.DiagnosticStageStatus
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.model.GatewayTelemetry
import com.example.model.HotspotSourceType
import com.example.model.HotspotTopologySnapshot
import com.example.model.ProxyHealthStatus
import com.example.model.VpnStatusInfo
import com.example.model.ZeroConfigDiagnosticSuiteState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Unified 6-stage One-Tap Non-Root Zero-Config VPN Hotspot Diagnostics Runner.
 *
 * Verifies every hop of the real non-root VPN tethering chain:
 * 1. External VPN Tunnel & Outbound Socket Pinning (with Fail-Open warning support)
 * 2. Hotspot / Wi-Fi Direct AP Readiness
 * 3. Local Proxy Listener & Loopback Isolation (HTTP/HTTPS, SOCKS5, Private DoH)
 * 4. LAN Discovery Stack (/proxy.pac, /setup, mDNS/WPAD, UDP Host Beacon)
 * 5. Live Proxied Egress & Encrypted DoH Resolution
 * 6. Connected Guest Device Traffic Verification
 */
object ZeroConfigDiagnosticsRunner {

    suspend fun runFullSuite(
        config: GatewayConfig,
        telemetry: GatewayTelemetry,
        vpnStatus: VpnStatusInfo,
        topology: HotspotTopologySnapshot,
        dohResolver: DohResolver,
        onProgress: (ZeroConfigDiagnosticSuiteState) -> Unit = {}
    ): ZeroConfigDiagnosticSuiteState = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val gatewayRunning = telemetry.status == GatewayStatus.RUNNING
        val probeHost = config.bindAddress.trim().let {
            if (it.isEmpty() || it == "0.0.0.0") LocalProxyHealthMonitor.DEFAULT_LOOPBACK_HOST else it
        }

        val stages = DiagnosticStageId.entries.associateWith { id ->
            DiagnosticStageResult(
                stageId = id,
                status = DiagnosticStageStatus.RUNNING,
                summary = "Checking…"
            )
        }.toMutableMap()

        var effectiveVpnProtected = vpnStatus.isVpnActive

        fun emitState(running: Boolean): ZeroConfigDiagnosticSuiteState {
            val ordered = DiagnosticStageId.entries.map { stages.getValue(it) }
            val verdict = if (running) {
                DiagnosticOverallVerdict.RUNNING
            } else {
                computeOverallVerdict(ordered, effectiveVpnProtected)
            }
            return ZeroConfigDiagnosticSuiteState(
                isRunning = running,
                startedAtMillis = startedAt,
                completedAtMillis = if (running) null else System.currentTimeMillis(),
                overallVerdict = verdict,
                stages = ordered
            ).also(onProgress)
        }

        emitState(running = true)

        // Stage 2: Hotspot / Wi-Fi Direct AP Readiness (instant)
        stages[DiagnosticStageId.HOTSPOT_AP] = evaluateHotspotStage(topology)
        // Stage 6: Connected Guest Verification (instant snapshot)
        stages[DiagnosticStageId.CLIENT_TRAFFIC] = evaluateClientTrafficStage(config, telemetry, topology)
        // Stage 1: External VPN Tunnel & Upstream Proxy Chaining probe
        val vpnResult = evaluateVpnStage(config, vpnStatus)
        stages[DiagnosticStageId.VPN_TUNNEL] = vpnResult
        effectiveVpnProtected = vpnStatus.isVpnActive ||
            (config.hasUpstreamVpnProxyConfigured && vpnResult.status == DiagnosticStageStatus.PASS)
        emitState(running = true)

        // Stages 3, 4, 5 run concurrently over real sockets
        coroutineScope {
            val proxyDeferred = async {
                evaluateLocalProxyStage(
                    gatewayRunning = gatewayRunning,
                    config = config,
                    probeHost = probeHost
                )
            }
            val discoveryDeferred = async {
                evaluateDiscoveryStackStage(
                    gatewayRunning = gatewayRunning,
                    config = config,
                    topology = topology,
                    probeHost = probeHost
                )
            }
            val egressDeferred = async {
                evaluateProxiedEgressStage(
                    gatewayRunning = gatewayRunning,
                    config = config,
                    vpnStatus = vpnStatus,
                    effectiveVpnProtected = effectiveVpnProtected,
                    dohResolver = dohResolver
                )
            }

            stages[DiagnosticStageId.LOCAL_PROXY] = proxyDeferred.await()
            emitState(running = true)

            stages[DiagnosticStageId.DISCOVERY_STACK] = discoveryDeferred.await()
            emitState(running = true)

            stages[DiagnosticStageId.PROXIED_EGRESS] = egressDeferred.await()
        }

        emitState(running = false)
    }

    internal fun computeOverallVerdict(
        stages: List<DiagnosticStageResult>,
        vpnActive: Boolean
    ): DiagnosticOverallVerdict {
        val hasFail = stages.any { it.status == DiagnosticStageStatus.FAIL }
        if (hasFail) return DiagnosticOverallVerdict.ACTION_REQUIRED
        if (!vpnActive) return DiagnosticOverallVerdict.WARNING_UNPROTECTED
        val hasCriticalWarn = stages.any {
            it.status == DiagnosticStageStatus.WARN && it.stageId != DiagnosticStageId.CLIENT_TRAFFIC
        }
        return if (hasCriticalWarn) DiagnosticOverallVerdict.ACTION_REQUIRED else DiagnosticOverallVerdict.READY
    }

    internal suspend fun evaluateVpnStage(
        config: GatewayConfig,
        vpnStatus: VpnStatusInfo
    ): DiagnosticStageResult {
        if (config.hasUpstreamVpnProxyConfigured) {
            val probe = UpstreamVpnProxyDialer.probeUpstreamPorts(
                host = config.upstreamVpnHost,
                socksPort = config.upstreamVpnSocksPort,
                httpPort = config.upstreamVpnHttpPort,
                timeoutMs = 2_000
            )
            val reachable = probe.socksReachable == true || probe.httpReachable == true
            val bestLatency = probe.socksLatencyMs ?: probe.httpLatencyMs
            if (reachable) {
                return DiagnosticStageResult(
                    stageId = DiagnosticStageId.VPN_TUNNEL,
                    status = DiagnosticStageStatus.PASS,
                    summary = "Upstream VPN Proxy Chaining live (${config.upstreamVpnHost}) • ${probe.summary}",
                    latencyMs = bestLatency
                )
            }
            return if (vpnStatus.isVpnActive) {
                DiagnosticStageResult(
                    stageId = DiagnosticStageId.VPN_TUNNEL,
                    status = DiagnosticStageStatus.WARN,
                    summary = "OS VPN active (${vpnStatus.vpnInterfaceName ?: "tun0"}), but configured upstream proxy ports unreachable (${probe.summary}).",
                    fixAction = DiagnosticFixAction.RECHECK_VPN
                )
            } else {
                DiagnosticStageResult(
                    stageId = DiagnosticStageId.VPN_TUNNEL,
                    status = DiagnosticStageStatus.FAIL,
                    summary = "Upstream VPN proxy unreachable (${probe.summary}) — check your VPN app's local proxy port.",
                    fixAction = DiagnosticFixAction.RECHECK_VPN
                )
            }
        }

        return when {
            vpnStatus.isVpnActive && config.bindOutboundToVpn -> DiagnosticStageResult(
                stageId = DiagnosticStageId.VPN_TUNNEL,
                status = DiagnosticStageStatus.PASS,
                summary = "Active (${vpnStatus.vpnInterfaceName ?: "tun0"}) • Outbound sockets pinned to VPN"
            )
            vpnStatus.isVpnActive && !config.bindOutboundToVpn -> DiagnosticStageResult(
                stageId = DiagnosticStageId.VPN_TUNNEL,
                status = DiagnosticStageStatus.WARN,
                summary = "VPN active (${vpnStatus.vpnInterfaceName ?: "tun0"}), but VPN socket pinning is OFF.",
                fixAction = DiagnosticFixAction.ENABLE_VPN_PINNING
            )
            !vpnStatus.isVpnActive && config.requireVpnKillSwitch -> DiagnosticStageResult(
                stageId = DiagnosticStageId.VPN_TUNNEL,
                status = DiagnosticStageStatus.FAIL,
                summary = "No active phone VPN — Kill Switch is currently blocking hotspot traffic.",
                fixAction = DiagnosticFixAction.DISABLE_KILL_SWITCH
            )
            else -> DiagnosticStageResult(
                stageId = DiagnosticStageId.VPN_TUNNEL,
                status = DiagnosticStageStatus.WARN,
                summary = "No phone VPN detected — Fail-Open active, sharing normal ${vpnStatus.upstreamTransport} connection.",
                fixAction = DiagnosticFixAction.RECHECK_VPN
            )
        }
    }

    internal fun evaluateHotspotStage(topology: HotspotTopologySnapshot): DiagnosticStageResult {
        return when (topology.activeHotspotSource) {
            HotspotSourceType.WIFI_DIRECT_AP -> DiagnosticStageResult(
                stageId = DiagnosticStageId.HOTSPOT_AP,
                status = DiagnosticStageStatus.PASS,
                summary = "Wi-Fi Direct AP live (${topology.hotspotInterfaceName ?: "p2p0"} • ${topology.resolvedGatewayIp})"
            )
            HotspotSourceType.SYSTEM_HOTSPOT -> DiagnosticStageResult(
                stageId = DiagnosticStageId.HOTSPOT_AP,
                status = DiagnosticStageStatus.PASS,
                summary = "System Hotspot active (${topology.hotspotInterfaceName ?: "ap0"} • ${topology.resolvedGatewayIp})"
            )
            HotspotSourceType.USB_TETHER -> DiagnosticStageResult(
                stageId = DiagnosticStageId.HOTSPOT_AP,
                status = DiagnosticStageStatus.PASS,
                summary = "USB Tether active (${topology.hotspotInterfaceName ?: "rndis0"} • ${topology.resolvedGatewayIp})"
            )
            HotspotSourceType.WIFI_LAN_ONLY -> DiagnosticStageResult(
                stageId = DiagnosticStageId.HOTSPOT_AP,
                status = DiagnosticStageStatus.WARN,
                summary = "Wi-Fi LAN only (${topology.resolvedGatewayIp}) — start Wi-Fi Direct AP for a standalone hotspot.",
                fixAction = DiagnosticFixAction.START_WIFI_DIRECT
            )
            HotspotSourceType.NONE -> DiagnosticStageResult(
                stageId = DiagnosticStageId.HOTSPOT_AP,
                status = DiagnosticStageStatus.FAIL,
                summary = "No active Hotspot or Wi-Fi Direct AP detected on this phone.",
                fixAction = DiagnosticFixAction.START_WIFI_DIRECT
            )
        }
    }

    internal suspend fun evaluateLocalProxyStage(
        gatewayRunning: Boolean,
        config: GatewayConfig,
        probeHost: String
    ): DiagnosticStageResult {
        if (!gatewayRunning) {
            return DiagnosticStageResult(
                stageId = DiagnosticStageId.LOCAL_PROXY,
                status = DiagnosticStageStatus.FAIL,
                summary = "RelayGate Gateway is stopped — start Gateway to bind local proxy ports.",
                fixAction = DiagnosticFixAction.START_GATEWAY
            )
        }
        if (!config.httpEnabled) {
            return DiagnosticStageResult(
                stageId = DiagnosticStageId.LOCAL_PROXY,
                status = DiagnosticStageStatus.FAIL,
                summary = "HTTP/HTTPS proxy is disabled; enable it for hotspot sharing.",
                fixAction = DiagnosticFixAction.START_GATEWAY
            )
        }

        val httpPing = LocalProxyHealthMonitor.pingLocalProxyPort(
            host = probeHost,
            port = config.httpPort,
            timeoutMs = 2_500
        )

        val socksOk = if (config.socksEnabled) {
            probeSocks5(probeHost, config.socksPort, config.authEnabled)
        } else {
            true
        }
        val dnsOk = if (config.dnsEnabled) {
            probeUdpDns(probeHost, config.dnsPort)
        } else {
            true
        }

        return when {
            httpPing.status == ProxyHealthStatus.HEALTHY && socksOk && dnsOk -> {
                val activeList = buildList {
                    add("HTTP :${httpPing.port}")
                    if (config.socksEnabled) add("SOCKS5 :${config.socksPort}")
                    if (config.dnsEnabled) add("DoH :${config.dnsPort}")
                }.joinToString(" • ")
                val isolationNote = if (config.loopbackIsolationEnabled) {
                    "loopback isolation ON"
                } else {
                    "loopback isolation OFF (enable in Config)"
                }
                DiagnosticStageResult(
                    stageId = DiagnosticStageId.LOCAL_PROXY,
                    status = DiagnosticStageStatus.PASS,
                    summary = "Verified ($activeList) • $isolationNote",
                    latencyMs = httpPing.latencyMs
                )
            }
            httpPing.status == ProxyHealthStatus.HEALTHY -> {
                val degraded = buildList {
                    if (!socksOk) add("SOCKS5 :${config.socksPort}")
                    if (!dnsOk) add("DoH :${config.dnsPort}")
                }.joinToString(", ")
                DiagnosticStageResult(
                    stageId = DiagnosticStageId.LOCAL_PROXY,
                    status = DiagnosticStageStatus.WARN,
                    summary = "HTTP proxy healthy (${httpPing.latencyMs}ms), but $degraded did not reply.",
                    latencyMs = httpPing.latencyMs
                )
            }
            else -> DiagnosticStageResult(
                stageId = DiagnosticStageId.LOCAL_PROXY,
                status = DiagnosticStageStatus.FAIL,
                summary = httpPing.detail,
                latencyMs = httpPing.latencyMs.takeIf { it > 0L },
                fixAction = DiagnosticFixAction.START_GATEWAY
            )
        }
    }

    private fun evaluateDiscoveryStackStage(
        gatewayRunning: Boolean,
        config: GatewayConfig,
        topology: HotspotTopologySnapshot,
        probeHost: String
    ): DiagnosticStageResult {
        if (!gatewayRunning || !config.httpEnabled) {
            return DiagnosticStageResult(
                stageId = DiagnosticStageId.DISCOVERY_STACK,
                status = DiagnosticStageStatus.FAIL,
                summary = "Discovery endpoints offline until Gateway starts.",
                fixAction = DiagnosticFixAction.START_GATEWAY
            )
        }

        val startedNs = System.nanoTime()
        val pacBody = fetchLocalPath(probeHost, config.httpPort, "/proxy.pac")
        val latencyMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)

        val pacValid = pacBody != null &&
            pacBody.contains("200 OK") &&
            pacBody.contains("FindProxyForURL")

        val beaconLive = topology.udpBeaconActive
        val wpadLive = topology.wpadMdnsActive

        return when {
            !pacValid -> DiagnosticStageResult(
                stageId = DiagnosticStageId.DISCOVERY_STACK,
                status = DiagnosticStageStatus.FAIL,
                summary = "Auto-config /proxy.pac did not return a valid PAC script on :${config.httpPort}.",
                latencyMs = latencyMs,
                fixAction = DiagnosticFixAction.START_GATEWAY
            )
            !config.wpadMdnsEnabled -> DiagnosticStageResult(
                stageId = DiagnosticStageId.DISCOVERY_STACK,
                status = DiagnosticStageStatus.WARN,
                summary = "PAC & QR live for ${topology.resolvedGatewayIp}, but WPAD/mDNS LAN discovery is OFF.",
                latencyMs = latencyMs,
                fixAction = DiagnosticFixAction.ENABLE_WPAD_DISCOVERY
            )
            else -> {
                val badges = buildList {
                    add("PAC/WPAD")
                    if (wpadLive) add("mDNS")
                    if (beaconLive) add("UDP Beacon")
                }.joinToString(" + ")
                DiagnosticStageResult(
                    stageId = DiagnosticStageId.DISCOVERY_STACK,
                    status = DiagnosticStageStatus.PASS,
                    summary = "$badges active for ${topology.resolvedGatewayIp}:${config.httpPort}",
                    latencyMs = latencyMs
                )
            }
        }
    }

    private suspend fun evaluateProxiedEgressStage(
        gatewayRunning: Boolean,
        config: GatewayConfig,
        vpnStatus: VpnStatusInfo,
        effectiveVpnProtected: Boolean,
        dohResolver: DohResolver
    ): DiagnosticStageResult {
        if (!gatewayRunning) {
            return DiagnosticStageResult(
                stageId = DiagnosticStageId.PROXIED_EGRESS,
                status = DiagnosticStageStatus.WARN,
                summary = "Start Gateway to verify live hotspot egress.",
                fixAction = DiagnosticFixAction.START_GATEWAY
            )
        }
        if (config.requireVpnKillSwitch && !effectiveVpnProtected) {
            return DiagnosticStageResult(
                stageId = DiagnosticStageId.PROXIED_EGRESS,
                status = DiagnosticStageStatus.FAIL,
                summary = "Egress blocked by VPN Kill Switch while phone VPN is disconnected.",
                fixAction = DiagnosticFixAction.DISABLE_KILL_SWITCH
            )
        }

        val providerLabel = config.effectiveDohDisplayName()
        val lookup = dohResolver.performLookup(
            domain = "cloudflare.com",
            qType = DnsPacketParser.TYPE_A,
            providerName = providerLabel,
            bypassCache = true,
            overrideUrl = config.effectiveDohUrl()
        )

        return if (lookup.success) {
            val routeTag = when {
                config.hasUpstreamVpnProxyConfigured && effectiveVpnProtected ->
                    "via VPN Proxy (${config.upstreamVpnHost})"
                vpnStatus.isVpnActive ->
                    "via VPN (${vpnStatus.vpnInterfaceName ?: "tun0"})"
                else ->
                    "via normal ${vpnStatus.upstreamTransport} (unprotected)"
            }
            DiagnosticStageResult(
                stageId = DiagnosticStageId.PROXIED_EGRESS,
                status = if (effectiveVpnProtected) DiagnosticStageStatus.PASS else DiagnosticStageStatus.WARN,
                summary = "$providerLabel DoH verified $routeTag -> ${lookup.answers.firstOrNull() ?: "OK"}",
                latencyMs = lookup.latencyMs
            )
        } else {
            DiagnosticStageResult(
                stageId = DiagnosticStageId.PROXIED_EGRESS,
                status = DiagnosticStageStatus.FAIL,
                summary = lookup.errorMessage ?: "Upstream DoH egress probe failed — check phone internet/VPN.",
                latencyMs = lookup.latencyMs.takeIf { it > 0L },
                fixAction = DiagnosticFixAction.RECHECK_VPN
            )
        }
    }

    private fun evaluateClientTrafficStage(
        config: GatewayConfig,
        telemetry: GatewayTelemetry,
        topology: HotspotTopologySnapshot
    ): DiagnosticStageResult {
        val activeClients = telemetry.clients.filter { it.protocols.isNotEmpty() || it.totalBytes > 0L }
        return if (activeClients.isNotEmpty()) {
            val latest = activeClients.maxByOrNull { it.lastSeenMillis }
            val label = latest?.hostname?.takeIf { it.isNotBlank() } ?: latest?.ipAddress ?: "client"
            DiagnosticStageResult(
                stageId = DiagnosticStageId.CLIENT_TRAFFIC,
                status = DiagnosticStageStatus.PASS,
                summary = "${activeClients.size} guest device(s) verified (latest: $label)"
            )
        } else {
            DiagnosticStageResult(
                stageId = DiagnosticStageId.CLIENT_TRAFFIC,
                status = DiagnosticStageStatus.WARN,
                summary = "Ready on ${topology.resolvedGatewayIp}:${config.httpPort} — connect a guest device via Client Mode, QR, or PAC."
            )
        }
    }

    private fun fetchLocalPath(host: String, port: Int, path: String): String? {
        return runCatching {
            Socket().use { sock ->
                sock.soTimeout = 2_500
                sock.connect(InetSocketAddress(host, port), 2_000)
                val req = "GET $path HTTP/1.1\r\nHost: $host:$port\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                val buf = ByteArray(4096)
                var total = 0
                val input = sock.getInputStream()
                while (total < buf.size) {
                    val n = input.read(buf, total, buf.size - total)
                    if (n <= 0) break
                    total += n
                }
                String(buf, 0, total, Charsets.UTF_8)
            }
        }.getOrNull()
    }

    private fun probeSocks5(host: String, port: Int, authEnabled: Boolean): Boolean {
        return runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), 2_000)
                s.soTimeout = 2_000
                val method = if (authEnabled) 0x02.toByte() else 0x00.toByte()
                s.getOutputStream().write(byteArrayOf(0x05, 0x01, method))
                s.getOutputStream().flush()
                val reply = ByteArray(2)
                val read = s.getInputStream().read(reply)
                read == 2 && reply[0] == 0x05.toByte() && reply[1] == method
            }
        }.getOrDefault(false)
    }

    private fun probeUdpDns(host: String, port: Int): Boolean {
        return runCatching {
            DatagramSocket().use { udp ->
                udp.soTimeout = 3_000
                val query = DnsPacketParser.buildQueryPacket("example.com", DnsPacketParser.TYPE_A)
                udp.send(DatagramPacket(query, query.size, InetAddress.getByName(host), port))
                val buf = ByteArray(512)
                val reply = DatagramPacket(buf, buf.size)
                udp.receive(reply)
                val parsed = DnsPacketParser.parseResponse(reply.data, reply.length)
                parsed != null && (parsed.rcode == 0 || parsed.rcode == 5)
            }
        }.getOrDefault(false)
    }
}
