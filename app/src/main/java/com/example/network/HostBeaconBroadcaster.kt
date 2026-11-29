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
    private val bridgeRunningProvider: () -> Triple<Boolean, Boolean, Boolean> = { Triple(true, true, true) }
) {
    companion object {
        const val BEACON_PORT = 45389
        const val PROBE_MAGIC = "RELAYGATE_DISCOVER_V1"
        private const val BEACON_INTERVAL_MS = 4_000L
        private const val MAX_PACKET_BYTES = 512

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
    }

    private var listenerSocket: DatagramSocket? = null
    private var listenerJob: Job? = null
    private var pulseJob: Job? = null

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
            while (isActive && !socket.isClosed) {
                try {
                    val packet = DatagramPacket(recvBuf, recvBuf.size)
                    socket.receive(packet)
                    val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                    if (msg.startsWith(PROBE_MAGIC)) {
                        val replyBytes = currentPayloadBytes()
                        val replyPacket = DatagramPacket(
                            replyBytes,
                            replyBytes.size,
                            packet.address,
                            packet.port
                        )
                        runCatching { socket.send(replyPacket) }
                    }
                } catch (_: Exception) {
                    if (socket.isClosed) break
                }
            }
        }

        // 2. Periodic broadcast pulse onto Wi-Fi Direct / Hotspot / LAN broadcast addresses
        pulseJob = scope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
            while (isActive && !socket.isClosed) {
                broadcastPulse(socket)
                delay(BEACON_INTERVAL_MS)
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
        return buildBeaconPayload(
            hostIp = ip,
            config = cfg,
            vpnActive = vpn,
            httpRunning = httpUp,
            socksRunning = socksUp,
            dnsRunning = dnsUp
        ).toByteArray(Charsets.UTF_8)
    }

    private fun broadcastPulse(socket: DatagramSocket) {
        val bytes = currentPayloadBytes()
        val targets = collectBroadcastAddresses()
        for (addr in targets) {
            runCatching {
                socket.send(DatagramPacket(bytes, bytes.size, addr, BEACON_PORT))
            }
        }
    }

    private fun collectBroadcastAddresses(): Set<InetAddress> {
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
            val preferred = preferredLanIpProvider()
            if (preferred.startsWith("192.168.49.")) {
                targets.add(InetAddress.getByName("192.168.49.255"))
            }
            targets.add(InetAddress.getByName("255.255.255.255"))
        }
        return targets
    }
}
