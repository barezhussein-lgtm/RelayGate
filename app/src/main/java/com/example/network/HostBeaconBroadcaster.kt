package com.example.network

import com.example.model.GatewayConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface

/**
 * Lightweight Host-side UDP LAN discovery beacon & responder on port [BEACON_PORT] (`45389`).
 *
 * Allows connected Android devices running RelayGate in Client Mode to discover the Host phone's
 * verified LAN/Wi-Fi Direct IP and proxy ports in under 1 second with zero manual IP entry.
 *
 * Security invariant: Never broadcasts passwords, auth tokens, or Wi-Fi Direct passphrases.
 */
class HostBeaconBroadcaster(
    private val configProvider: () -> GatewayConfig,
    private val preferredLanIpProvider: () -> String,
    private val isVpnActiveProvider: () -> Boolean,
    private val bridgeRunningProvider: () -> Triple<Boolean, Boolean, Boolean> = { Triple(true, true, true) },
    private val isScreenInteractiveProvider: () -> Boolean = { true }
) {
    companion object {
        const val BEACON_PORT = 45389
        const val PROBE_MAGIC = "RELAYGATE_DISCOVER_V1"
        internal const val BEACON_BURST_INTERVAL_MS = 4_000L
        internal const val BEACON_STEADY_INTERACTIVE_MS = 12_000L
        internal const val BEACON_STEADY_SCREEN_OFF_MS = 20_000L
        private const val BEACON_BURST_PULSES = 6
        private const val BROADCAST_ADDR_CACHE_TTL_MS = 30_000L
        private const val MAX_PACKET_BYTES = 512

        internal fun computePulseIntervalMs(
            pulseIndex: Int,
            isScreenInteractive: Boolean = true
        ): Long = when {
            pulseIndex < BEACON_BURST_PULSES -> BEACON_BURST_INTERVAL_MS
            isScreenInteractive -> BEACON_STEADY_INTERACTIVE_MS
            else -> BEACON_STEADY_SCREEN_OFF_MS
        }

        fun buildBeaconPayload(
            hostIp: String,
            config: GatewayConfig,
            vpnActive: Boolean,
            httpRunning: Boolean = config.httpEnabled,
            socksRunning: Boolean = config.socksEnabled,
            dnsRunning: Boolean = config.dnsEnabled
        ): String {
            val safeIp = ProxySecurityGuard.escapeJsonString(hostIp)
            val safeDoh = ProxySecurityGuard.escapeJsonString(config.effectiveDohDisplayName())
            return """{"service":"RelayGate","v":1,"ip":"$safeIp","http":${config.httpPort},"socks":${config.socksPort},"dns":${config.dnsPort},"vpn":$vpnActive,"httpUp":$httpRunning,"socksUp":$socksRunning,"dnsUp":$dnsRunning,"auth":${config.authEnabled},"doh":"$safeDoh"}"""
        }

        fun buildGoodbyePayload(
            hostIp: String,
            config: GatewayConfig
        ): String {
            val safeIp = ProxySecurityGuard.escapeJsonString(hostIp)
            return """{"service":"RelayGate","v":1,"ip":"$safeIp","http":${config.httpPort},"socks":${config.socksPort},"dns":${config.dnsPort},"status":"stopped"}"""
        }
    }

    private var listenerSocket: DatagramSocket? = null
    private var listenerJob: Job? = null
    private var pulseJob: Job? = null

    @Volatile
    private var cachedPayloadJson: String = ""
    @Volatile
    private var cachedPayloadBytes: ByteArray = ByteArray(0)
    @Volatile
    private var cachedBroadcastTargets: Set<InetAddress> = emptySet()
    @Volatile
    private var cachedBroadcastLanIp: String = ""
    @Volatile
    private var cachedBroadcastAtMs: Long = 0L

    @Volatile
    var isRunning: Boolean = false
        private set

    fun start(scope: CoroutineScope) {
        stop()
        val socket = runCatching {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress("0.0.0.0", BEACON_PORT))
            }
        }.getOrNull() ?: return

        listenerSocket = socket
        isRunning = true

        // 1. Responder loop: immediately answers any Client Mode UDP discovery probe
        listenerJob = scope.launch(ProxyConcurrencyPools.acceptorDispatcher) {
            val recvBuf = ByteArray(MAX_PACKET_BYTES)
            val recvPacket = DatagramPacket(recvBuf, recvBuf.size)
            val replyPacket = DatagramPacket(ByteArray(0), 0)
            while (isActive && !socket.isClosed) {
                try {
                    recvPacket.setLength(recvBuf.size)
                    socket.receive(recvPacket)
                    if (recvPacket.length < PROBE_MAGIC.length) continue
                    val msg = String(recvPacket.data, 0, recvPacket.length, Charsets.UTF_8).trim()
                    if (msg.startsWith(PROBE_MAGIC)) {
                        val replyBytes = currentPayloadBytes()
                        replyPacket.setData(replyBytes, 0, replyBytes.size)
                        replyPacket.address = recvPacket.address
                        replyPacket.port = recvPacket.port
                        runCatching { socket.send(replyPacket) }
                    }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }

        // 2. Adaptive periodic broadcast pulse (responder above still answers probes instantaneously)
        pulseJob = scope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
            var pulseIndex = 0
            while (isActive && !socket.isClosed) {
                broadcastPulse(socket)
                val waitMs = computePulseIntervalMs(
                    pulseIndex = pulseIndex,
                    isScreenInteractive = isScreenInteractiveProvider()
                )
                pulseIndex++
                delay(waitMs)
            }
        }
    }

    fun broadcastGoodbye() {
        val sock = listenerSocket ?: return
        if (sock.isClosed) return
        val cfg = configProvider()
        val ip = preferredLanIpProvider()
        val bytes = buildGoodbyePayload(ip, cfg).toByteArray(Charsets.UTF_8)
        val targets = resolveCachedBroadcastAddresses()
        val pkt = DatagramPacket(bytes, bytes.size).apply { port = BEACON_PORT }
        repeat(2) {
            for (addr in targets) {
                runCatching {
                    pkt.address = addr
                    sock.send(pkt)
                }
            }
        }
    }

    fun stop() {
        isRunning = false
        pulseJob?.cancel()
        pulseJob = null
        listenerJob?.cancel()
        listenerJob = null
        runCatching { listenerSocket?.close() }
        listenerSocket = null
    }

    private fun currentPayloadBytes(): ByteArray {
        val cfg = configProvider()
        val ip = preferredLanIpProvider()
        val vpn = isVpnActiveProvider()
        val (httpUp, socksUp, dnsUp) = bridgeRunningProvider()
        val json = buildBeaconPayload(
            hostIp = ip,
            config = cfg,
            vpnActive = vpn,
            httpRunning = httpUp,
            socksRunning = socksUp,
            dnsRunning = dnsUp
        )
        if (json == cachedPayloadJson && cachedPayloadBytes.isNotEmpty()) {
            return cachedPayloadBytes
        }
        val bytes = json.toByteArray(Charsets.UTF_8)
        cachedPayloadJson = json
        cachedPayloadBytes = bytes
        return bytes
    }

    private fun broadcastPulse(socket: DatagramSocket) {
        val bytes = currentPayloadBytes()
        val targets = resolveCachedBroadcastAddresses()
        val pkt = DatagramPacket(bytes, bytes.size)
        pkt.port = BEACON_PORT
        for (addr in targets) {
            runCatching {
                pkt.address = addr
                socket.send(pkt)
            }
        }
    }

    private fun resolveCachedBroadcastAddresses(): Set<InetAddress> {
        val now = System.currentTimeMillis()
        val currentLanIp = preferredLanIpProvider()
        val existing = cachedBroadcastTargets
        if (existing.isNotEmpty() &&
            currentLanIp == cachedBroadcastLanIp &&
            (now - cachedBroadcastAtMs) < BROADCAST_ADDR_CACHE_TTL_MS
        ) {
            return existing
        }
        val fresh = collectBroadcastAddresses(currentLanIp)
        cachedBroadcastTargets = fresh
        cachedBroadcastLanIp = currentLanIp
        cachedBroadcastAtMs = now
        return fresh
    }

    private fun collectBroadcastAddresses(preferredLanIp: String): Set<InetAddress> {
        val targets = linkedSetOf<InetAddress>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val lower = nif.name.lowercase()
                if (lower.startsWith("rmnet") || lower.startsWith("ccmni") ||
                    lower.startsWith("tun") || lower.startsWith("wg") || lower.startsWith("dummy")
                ) continue
                for (ifaceAddr in nif.interfaceAddresses) {
                    val addr = ifaceAddr.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        ifaceAddr.broadcast?.let { targets.add(it) }
                    }
                }
            }
        }
        // Always include Wi-Fi Direct subnet broadcast if active and global LAN broadcast fallback
        runCatching {
            if (preferredLanIp.startsWith("192.168.49.")) {
                targets.add(InetAddress.getByName("192.168.49.255"))
            }
            targets.add(InetAddress.getByName("255.255.255.255"))
        }
        return targets
    }
}
