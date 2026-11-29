package com.example.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class TunUdpDnsPacket(
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    val dnsPayload: ByteArray
)

data class TunTcpPacket(
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    val seqNum: Long,
    val ackNum: Long,
    val flags: Int,
    val payload: ByteArray,
    val windowSize: Int = 65535,
    val mssOption: Int? = null,
    val windowScaleOption: Int? = null
)

/**
 * High-performance pure-Kotlin IPv4 TUN packet parser, checksum builder, DNS cache/forwarder,
 * instant QUIC/UDP rejection responder, and flow-controlled TCP-over-SOCKS5 relay for
 * RelayGate's Client Mode [com.example.service.ClientProxyVpnService].
 *
 * Key optimizations over naive TUN relays:
 * 1. **Instant QUIC/UDP Failover**: Responds to non-DNS UDP packets (notably UDP :443 QUIC/HTTP3)
 *    with RFC 792 ICMP Destination Unreachable (Port Unreachable) so Chrome, YouTube, and Cronet
 *    apps immediately fail over to TCP/HTTPS in <1 ms instead of freezing 5–10 seconds.
 * 2. **Fast Client-Side TTL DNS Cache**: Answers repeated DNS lookups from memory in <0.2 ms with
 *    rewritten transaction IDs; misses run on [ProxyConcurrencyPools.controlPlaneDispatcher] with
 *    a fast 1.5s retry on lost Wi-Fi UDP frames.
 * 3. **Ordered, Sequence-Validated TCP Upload Pipeline**: Eliminates per-packet coroutine races and
 *    duplicate-segment stream corruption via per-session sequence tracking, small out-of-order
 *    reassembly, a dedicated FIFO upload channel, and coalesced socket flushes.
 * 4. **Flow-Controlled, Window-Scaled Download Pipeline**: Negotiates MSS=1420 and RFC 7323 Window
 *    Scale in SYN-ACK, reads in 16 KB -> 64 KB pooled slabs with zero intermediate payload copies,
 *    tracks client receive window + unacked segments, and performs 3-dup-ACK fast retransmit and
 *    lightweight 300ms RTO recovery.
 * 5. **Proper TCP Half-Close & Thread Isolation**: Handles client FIN via `shutdownOutput()` without
 *    killing in-flight server responses, and runs on RelayGate's isolated thread pools rather than
 *    `Dispatchers.IO`'s 64-thread ceiling.
 */
class TunPacketRelay(
    private val hostIp: String,
    private val hostSocksPort: Int,
    private val hostDnsPort: Int,
    private val protectDatagram: (DatagramSocket) -> Boolean,
    private val protectSocket: (Socket) -> Boolean,
    private val onBytesTransferred: (up: Long, down: Long) -> Unit,
    private val onDnsForwarded: () -> Unit,
    private val onTcpStreamOpened: () -> Unit,
    private val socksEnabled: Boolean = true,
    private val dnsEnabled: Boolean = true,
    private val mtu: Int = DEFAULT_TUN_MTU,
    quicFastFailover: Boolean = true,
    private val onDnsCacheHit: () -> Unit = {},
    private val onIpv6Blocked: () -> Unit = {},
    private val onQuicRejected: () -> Unit = {}
) {
    @Volatile
    private var quicFastFailoverEnabled: Boolean = quicFastFailover

    fun setQuicFastFailover(enabled: Boolean) {
        quicFastFailoverEnabled = enabled
    }
    companion object {
        const val PROTOCOL_ICMP = 1
        const val PROTOCOL_TCP = 6
        const val PROTOCOL_UDP = 17

        const val TCP_FIN = 0x01
        const val TCP_SYN = 0x02
        const val TCP_RST = 0x04
        const val TCP_PSH = 0x08
        const val TCP_ACK = 0x10

        const val DEFAULT_TUN_MTU = 1420
        private const val MAX_TCP_SESSIONS = 192
        private const val TCP_MSS = 1420
        private const val MIN_TCP_MSS = 536
        private const val MAX_TCP_MSS = 1460
        private const val SERVER_WINDOW_SCALE = 7 // 128x scaling
        private const val UPLOAD_QUEUE_CAPACITY_CHUNKS = 256
        private const val UPLOAD_QUEUE_SOFT_LIMIT_BYTES = 512 * 1024
        private const val MAX_OUT_OF_ORDER_SEGMENTS = 16
        private const val MAX_IN_FLIGHT_BYTES = 256 * 1024L
        private const val MIN_SEND_WINDOW_BYTES = 8 * 1024L
        private const val TUN_READ_BUFFER_SIZE = 32_768
        private const val BULK_PROMOTION_THRESHOLD_BYTES = 64 * 1024L

        private const val SESSION_IDLE_TIMEOUT_MS = 180_000L
        private const val RTO_INITIAL_MS = 300L
        private const val RTO_MAX_RETRIES = 5

        private const val DNS_CACHE_MAX_ENTRIES = 512
        private const val DNS_CACHE_TTL_MS = 30_000L
        private const val DNS_FIRST_TRY_TIMEOUT_MS = 1_500
        private const val DNS_RETRY_TIMEOUT_MS = 2_500

        private val ipIdCounter = AtomicInteger(1)

        /**
         * Returns CIDR prefixes covering routable public IPv4 address space while strictly excluding:
         * - `0.0.0.0/8` (unspecified)
         * - `10.0.0.0/8` (RFC 1918 private)
         * - `127.0.0.0/8` (loopback)
         * - `169.254.0.0/16` (link-local)
         * - `172.16.0.0/12` (RFC 1918 private)
         * - `192.168.0.0/16` (RFC 1918 private — Wi-Fi Direct 192.168.49.x & Android Hotspots)
         * - `224.0.0.0/3` (multicast & reserved)
         *
         * Works identically on API 24 through API 36 without relying on API 33 `excludeRoute`.
         */
        fun buildPublicIpv4RoutesExcludingPrivateLan(): List<Pair<String, Int>> = listOf(
            // 1.0.0.0 - 9.255.255.255 (skips 0/8 and 10/8)
            "1.0.0.0" to 8,
            "2.0.0.0" to 7,
            "4.0.0.0" to 6,
            "8.0.0.0" to 7,
            // 11.0.0.0 - 126.255.255.255 (skips 10/8 and 127/8)
            "11.0.0.0" to 8,
            "12.0.0.0" to 6,
            "16.0.0.0" to 4,
            "32.0.0.0" to 3,
            "64.0.0.0" to 3,
            "96.0.0.0" to 4,
            "112.0.0.0" to 5,
            "120.0.0.0" to 6,
            "124.0.0.0" to 7,
            "126.0.0.0" to 8,
            // 128.0.0.0 - 169.253.255.255 (skips 127/8 and 169.254/16)
            "128.0.0.0" to 3,
            "160.0.0.0" to 5,
            "168.0.0.0" to 8,
            "169.0.0.0" to 9,
            "169.128.0.0" to 10,
            "169.192.0.0" to 11,
            "169.224.0.0" to 12,
            "169.240.0.0" to 13,
            "169.248.0.0" to 14,
            "169.252.0.0" to 15,
            // 169.255.0.0 - 172.15.255.255 (skips 169.254/16 and 172.16/12)
            "169.255.0.0" to 16,
            "170.0.0.0" to 7,
            "172.0.0.0" to 12,
            // 172.32.0.0 - 192.167.255.255 (skips 172.16/12 and 192.168/16)
            "172.32.0.0" to 11,
            "172.64.0.0" to 10,
            "172.128.0.0" to 9,
            "173.0.0.0" to 8,
            "174.0.0.0" to 7,
            "176.0.0.0" to 4,
            "192.0.0.0" to 9,
            "192.128.0.0" to 11,
            "192.160.0.0" to 13,
            // 192.169.0.0 - 223.255.255.255 (skips 192.168/16 and 224/3)
            "192.169.0.0" to 16,
            "192.170.0.0" to 15,
            "192.172.0.0" to 14,
            "192.176.0.0" to 12,
            "192.192.0.0" to 10,
            "193.0.0.0" to 8,
            "194.0.0.0" to 7,
            "196.0.0.0" to 6,
            "200.0.0.0" to 5,
            "208.0.0.0" to 4
        )

        /**
         * Returns minimal aligned IPv4 CIDR blocks covering all unicast IPv4 space (including LAN)
         * while strictly excluding:
         * - `0.0.0.0/8` (unspecified)
         * - `127.0.0.0/8` (loopback)
         * - `224.0.0.0/3` (multicast & reserved)
         * - `[excludedIpv4]/32` (the RelayGate Host Gateway IP so tunnel traffic never loops)
         *
         * Used when the user disables "Bypass Local LAN" in Client Mode.
         */
        fun buildIpv4RoutesExcludingIp(excludedIpv4: String): List<Pair<String, Int>> {
            val hostLong = parseIpv4ToUnsignedLong(excludedIpv4)
                ?: return buildPublicIpv4RoutesExcludingPrivateLan()
            val excludedIntervals = buildList {
                add(0x00000000L to 0x00FFFFFFL) // 0.0.0.0/8
                add(0x7F000000L to 0x7FFFFFFFL) // 127.0.0.0/8
                add(0xE0000000L to 0xFFFFFFFFL) // 224.0.0.0/3
                add(hostLong to hostLong)       // Host Gateway /32
            }.sortedBy { it.first }

            val merged = mutableListOf<Pair<Long, Long>>()
            for ((s, e) in excludedIntervals) {
                if (merged.isEmpty() || s > merged.last().second + 1L) {
                    merged.add(s to e)
                } else if (e > merged.last().second) {
                    merged[merged.lastIndex] = merged.last().first to e
                }
            }

            val allowedRanges = mutableListOf<Pair<Long, Long>>()
            var cursor = 0L
            for ((exStart, exEnd) in merged) {
                if (cursor < exStart) {
                    allowedRanges.add(cursor to (exStart - 1L))
                }
                cursor = exEnd + 1L
                if (cursor > 0xFFFFFFFFL) break
            }
            if (cursor <= 0xFFFFFFFFL) {
                allowedRanges.add(cursor to 0xFFFFFFFFL)
            }

            val cidrs = mutableListOf<Pair<String, Int>>()
            for ((start, end) in allowedRanges) {
                var cur = start
                while (cur <= end) {
                    var shift = 0
                    while (shift < 32) {
                        val nextSize = 1L shl (shift + 1)
                        if ((cur and (nextSize - 1L)) == 0L && cur + nextSize - 1L <= end) {
                            shift++
                        } else {
                            break
                        }
                    }
                    cidrs.add(unsignedLongToIpv4(cur) to (32 - shift))
                    cur += (1L shl shift)
                }
            }
            return cidrs
        }

        fun parseIpv4ToUnsignedLong(ip: String): Long? {
            val parts = ip.trim().split('.')
            if (parts.size != 4) return null
            var value = 0L
            for (part in parts) {
                val octet = part.toIntOrNull() ?: return null
                if (octet !in 0..255) return null
                value = (value shl 8) or octet.toLong()
            }
            return value
        }

        private fun unsignedLongToIpv4(value: Long): String =
            "${(value ushr 24) and 0xFFL}.${(value ushr 16) and 0xFFL}.${(value ushr 8) and 0xFFL}.${value and 0xFFL}"

        /**
         * Allocation-free 64-bit session key packing `(dstIp32 | srcPort16 | dstPort16)`.
         */
        fun buildSessionKey(srcPort: Int, dstIp: ByteArray, dstPort: Int): Long {
            val ipBits = ((dstIp[0].toLong() and 0xFFL) shl 24) or
                ((dstIp[1].toLong() and 0xFFL) shl 16) or
                ((dstIp[2].toLong() and 0xFFL) shl 8) or
                (dstIp[3].toLong() and 0xFFL)
            return (ipBits shl 32) or
                ((srcPort.toLong() and 0xFFFFL) shl 16) or
                (dstPort.toLong() and 0xFFFFL)
        }

        private fun buildSessionKeyAt(
            srcPort: Int,
            packet: ByteArray,
            dstIpOffset: Int,
            dstPort: Int
        ): Long {
            val ipBits = ((packet[dstIpOffset].toLong() and 0xFFL) shl 24) or
                ((packet[dstIpOffset + 1].toLong() and 0xFFL) shl 16) or
                ((packet[dstIpOffset + 2].toLong() and 0xFFL) shl 8) or
                (packet[dstIpOffset + 3].toLong() and 0xFFL)
            return (ipBits shl 32) or
                ((srcPort.toLong() and 0xFFFFL) shl 16) or
                (dstPort.toLong() and 0xFFFFL)
        }

        /**
         * Signed 32-bit modular TCP sequence number difference `(a - b)`.
         * Positive if `a` is ahead of `b`, negative if `a` is behind `b`, zero if equal.
         */
        fun seqDiff(a: Long, b: Long): Int = ((a - b) and 0xFFFFFFFFL).toInt()

        fun parseIpv4UdpDnsQuery(packet: ByteArray, length: Int): TunUdpDnsPacket? {
            if (length < 28) return null
            val version = (packet[0].toInt() ushr 4) and 0x0F
            if (version != 4) return null
            val ihl = (packet[0].toInt() and 0x0F) * 4
            if (ihl < 20 || length < ihl + 8) return null
            val protocol = packet[9].toInt() and 0xFF
            if (protocol != PROTOCOL_UDP) return null

            val srcPort = readU16(packet, ihl)
            val dstPort = readU16(packet, ihl + 2)
            if (dstPort != 53) return null

            val udpLen = readU16(packet, ihl + 4)
            if (udpLen < 8 || ihl + udpLen > length) return null
            val payloadLen = udpLen - 8
            if (payloadLen < 12) return null

            val srcIp = packet.copyOfRange(12, 16)
            val dstIp = packet.copyOfRange(16, 20)
            val dnsPayload = packet.copyOfRange(ihl + 8, ihl + 8 + payloadLen)
            return TunUdpDnsPacket(srcIp, dstIp, srcPort, dstPort, dnsPayload)
        }

        /**
         * Builds an RFC 792 ICMP Destination Unreachable (Type 3, Code 3: Port Unreachable)
         * reply for an unhandled IPv4 UDP packet (such as QUIC/HTTP3 UDP :443).
         * Returning this immediately makes browsers and apps fall back to fast TCP/HTTPS in <1 ms.
         */
        fun buildIpv4IcmpPortUnreachable(originalPacket: ByteArray, length: Int): ByteArray? {
            if (length < 28) return null
            val version = (originalPacket[0].toInt() ushr 4) and 0x0F
            if (version != 4) return null
            val origIhl = (originalPacket[0].toInt() and 0x0F) * 4
            if (origIhl < 20 || length < origIhl + 8) return null

            val quoteLen = (origIhl + 8).coerceAtMost(length)
            val totalLen = 20 + 8 + quoteLen
            val out = ByteArray(totalLen)
            val written = writeIpv4IcmpPortUnreachableInto(originalPacket, length, out)
            return if (written == totalLen) out else null
        }

        /**
         * Zero-allocation variant of [buildIpv4IcmpPortUnreachable] writing directly into [out].
         * Returns the packet byte length, or -1 if the input is invalid or [out] is too small.
         */
        fun writeIpv4IcmpPortUnreachableInto(
            originalPacket: ByteArray,
            length: Int,
            out: ByteArray
        ): Int {
            if (length < 28) return -1
            val version = (originalPacket[0].toInt() ushr 4) and 0x0F
            if (version != 4) return -1
            val origIhl = (originalPacket[0].toInt() and 0x0F) * 4
            if (origIhl < 20 || length < origIhl + 8) return -1

            val quoteLen = (origIhl + 8).coerceAtMost(length)
            val ipHeaderLen = 20
            val icmpHeaderLen = 8
            val icmpTotalLen = icmpHeaderLen + quoteLen
            val totalLen = ipHeaderLen + icmpTotalLen
            if (out.size < totalLen) return -1

            // IPv4 header (swap src/dst IP)
            out[0] = 0x45
            out[1] = 0x00
            writeU16(out, 2, totalLen)
            writeU16(out, 4, ipIdCounter.getAndIncrement() and 0xFFFF)
            writeU16(out, 6, 0x4000)
            out[8] = 64
            out[9] = PROTOCOL_ICMP.toByte()
            System.arraycopy(originalPacket, 16, out, 12, 4) // orig dst -> new src
            System.arraycopy(originalPacket, 12, out, 16, 4) // orig src -> new dst
            writeU16(out, 10, computeIpHeaderChecksum(out, 0, ipHeaderLen))

            // ICMP Type 3 (Destination Unreachable), Code 3 (Port Unreachable)
            out[ipHeaderLen] = 3
            out[ipHeaderLen + 1] = 3
            writeU16(out, ipHeaderLen + 2, 0) // checksum placeholder
            writeU32(out, ipHeaderLen + 4, 0L) // unused
            System.arraycopy(originalPacket, 0, out, ipHeaderLen + icmpHeaderLen, quoteLen)

            val icmpChecksum = computeOnesComplementChecksum(out, ipHeaderLen, icmpTotalLen)
            writeU16(out, ipHeaderLen + 2, icmpChecksum)
            return totalLen
        }

        fun buildIpv4UdpReplyPacket(query: TunUdpDnsPacket, dnsResponsePayload: ByteArray): ByteArray {
            val totalLen = 28 + dnsResponsePayload.size
            val out = ByteArray(totalLen)
            writeIpv4UdpReplyPacketInto(
                query = query,
                dnsResponsePayload = dnsResponsePayload,
                dnsResponseLength = dnsResponsePayload.size,
                overrideTxId0 = -1,
                overrideTxId1 = -1,
                out = out
            )
            return out
        }

        /**
         * Zero-allocation IPv4+UDP DNS reply encoder writing directly into [out].
         * When [overrideTxId0] and [overrideTxId1] are >= 0, stamps the incoming DNS transaction ID
         * directly into the encoded buffer so cached DNS replies require zero intermediate copies.
         */
        fun writeIpv4UdpReplyPacketInto(
            query: TunUdpDnsPacket,
            dnsResponsePayload: ByteArray,
            dnsResponseLength: Int = dnsResponsePayload.size,
            overrideTxId0: Int = -1,
            overrideTxId1: Int = -1,
            out: ByteArray
        ): Int {
            val ipHeaderLen = 20
            val udpLen = 8 + dnsResponseLength
            val totalLen = ipHeaderLen + udpLen
            if (out.size < totalLen) return -1

            // IPv4 header (swap src/dst IP)
            out[0] = 0x45
            out[1] = 0x00
            writeU16(out, 2, totalLen)
            writeU16(out, 4, ipIdCounter.getAndIncrement() and 0xFFFF)
            writeU16(out, 6, 0x4000) // Don't Fragment
            out[8] = 64 // TTL
            out[9] = PROTOCOL_UDP.toByte()
            System.arraycopy(query.dstIp, 0, out, 12, 4)
            System.arraycopy(query.srcIp, 0, out, 16, 4)
            val ipChecksum = computeIpHeaderChecksum(out, 0, ipHeaderLen)
            writeU16(out, 10, ipChecksum)

            // UDP header (swap src/dst port)
            writeU16(out, ipHeaderLen, query.dstPort)
            writeU16(out, ipHeaderLen + 2, query.srcPort)
            writeU16(out, ipHeaderLen + 4, udpLen)
            writeU16(out, ipHeaderLen + 6, 0)
            System.arraycopy(dnsResponsePayload, 0, out, ipHeaderLen + 8, dnsResponseLength)
            if (overrideTxId0 >= 0 && overrideTxId1 >= 0 && dnsResponseLength >= 2) {
                out[ipHeaderLen + 8] = overrideTxId0.toByte()
                out[ipHeaderLen + 9] = overrideTxId1.toByte()
            }

            val udpChecksum = computeTransportChecksum(
                srcIp = query.dstIp,
                dstIp = query.srcIp,
                protocol = PROTOCOL_UDP,
                segment = out,
                segmentOffset = ipHeaderLen,
                segmentLen = udpLen
            )
            writeU16(out, ipHeaderLen + 6, if (udpChecksum == 0) 0xFFFF else udpChecksum)
            return totalLen
        }

        internal const val SWEEPER_ACTIVE_INTERVAL_MS = 250L
        internal const val SWEEPER_IDLE_INTERVAL_MS = 2_000L

        internal fun computeSweeperDelayMs(activeSessionCount: Int): Long =
            if (activeSessionCount > 0) SWEEPER_ACTIVE_INTERVAL_MS else SWEEPER_IDLE_INTERVAL_MS

        fun parseIpv4TcpPacket(packet: ByteArray, length: Int): TunTcpPacket? {
            if (length < 40) return null
            val version = (packet[0].toInt() ushr 4) and 0x0F
            if (version != 4) return null
            val ihl = (packet[0].toInt() and 0x0F) * 4
            if (ihl < 20 || length < ihl + 20) return null
            val protocol = packet[9].toInt() and 0xFF
            if (protocol != PROTOCOL_TCP) return null

            val totalIpLen = readU16(packet, 2).coerceAtMost(length)
            if (totalIpLen < ihl + 20) return null

            val srcIp = packet.copyOfRange(12, 16)
            val dstIp = packet.copyOfRange(16, 20)
            val srcPort = readU16(packet, ihl)
            val dstPort = readU16(packet, ihl + 2)
            val seqNum = readU32(packet, ihl + 4)
            val ackNum = readU32(packet, ihl + 8)
            val dataOffset = ((packet[ihl + 12].toInt() ushr 4) and 0x0F) * 4
            if (dataOffset < 20 || ihl + dataOffset > totalIpLen) return null
            val flags = packet[ihl + 13].toInt() and 0xFF
            val windowSize = readU16(packet, ihl + 14)

            var mssOption: Int? = null
            var windowScaleOption: Int? = null
            if ((flags and TCP_SYN) != 0 && dataOffset > 20) {
                var optIdx = ihl + 20
                val optEnd = ihl + dataOffset
                while (optIdx < optEnd) {
                    val kind = packet[optIdx].toInt() and 0xFF
                    if (kind == 0) break // End of options
                    if (kind == 1) {
                        optIdx++ // NOP
                        continue
                    }
                    if (optIdx + 1 >= optEnd) break
                    val optLen = packet[optIdx + 1].toInt() and 0xFF
                    if (optLen < 2 || optIdx + optLen > optEnd) break
                    when {
                        kind == 2 && optLen == 4 -> mssOption = readU16(packet, optIdx + 2)
                        kind == 3 && optLen == 3 -> windowScaleOption = (packet[optIdx + 2].toInt() and 0xFF).coerceIn(0, 14)
                    }
                    optIdx += optLen
                }
            }

            val payloadStart = ihl + dataOffset
            val payloadLen = (totalIpLen - payloadStart).coerceAtLeast(0)
            val payload = if (payloadLen > 0) packet.copyOfRange(payloadStart, totalIpLen) else EMPTY_BYTES
            return TunTcpPacket(
                srcIp = srcIp,
                dstIp = dstIp,
                srcPort = srcPort,
                dstPort = dstPort,
                seqNum = seqNum,
                ackNum = ackNum,
                flags = flags,
                payload = payload,
                windowSize = windowSize,
                mssOption = mssOption,
                windowScaleOption = windowScaleOption
            )
        }

        fun buildIpv4TcpPacket(
            srcIp: ByteArray,
            dstIp: ByteArray,
            srcPort: Int,
            dstPort: Int,
            seqNum: Long,
            ackNum: Long,
            flags: Int,
            payload: ByteArray = EMPTY_BYTES,
            payloadOffset: Int = 0,
            payloadLength: Int = payload.size - payloadOffset,
            windowSize: Int = 65535,
            tcpOptions: ByteArray = EMPTY_BYTES
        ): ByteArray {
            val optionsLen = (tcpOptions.size + 3) and 3.inv() // 32-bit aligned
            val safePayloadLen = payloadLength.coerceAtLeast(0)
            val totalLen = 40 + optionsLen + safePayloadLen
            val out = ByteArray(totalLen)
            writeIpv4TcpPacketInto(
                out = out,
                srcIp = srcIp,
                srcIpOffset = 0,
                dstIp = dstIp,
                dstIpOffset = 0,
                srcPort = srcPort,
                dstPort = dstPort,
                seqNum = seqNum,
                ackNum = ackNum,
                flags = flags,
                payload = payload,
                payloadOffset = payloadOffset,
                payloadLength = safePayloadLen,
                windowSize = windowSize,
                tcpOptions = tcpOptions
            )
            return out
        }

        /**
         * Zero-allocation IPv4+TCP packet encoder writing directly into a pre-allocated [out] buffer.
         * Returns total encoded packet length in bytes.
         */
        fun writeIpv4TcpPacketInto(
            out: ByteArray,
            srcIp: ByteArray,
            srcIpOffset: Int = 0,
            dstIp: ByteArray,
            dstIpOffset: Int = 0,
            srcPort: Int,
            dstPort: Int,
            seqNum: Long,
            ackNum: Long,
            flags: Int,
            payload: ByteArray = EMPTY_BYTES,
            payloadOffset: Int = 0,
            payloadLength: Int = payload.size - payloadOffset,
            windowSize: Int = 65535,
            tcpOptions: ByteArray = EMPTY_BYTES
        ): Int {
            val ipHeaderLen = 20
            val optionsLen = (tcpOptions.size + 3) and 3.inv() // 32-bit aligned
            val tcpHeaderLen = 20 + optionsLen
            val safePayloadLen = payloadLength.coerceAtLeast(0)
            val totalLen = ipHeaderLen + tcpHeaderLen + safePayloadLen

            // IPv4 header
            out[0] = 0x45
            out[1] = 0x00
            writeU16(out, 2, totalLen)
            writeU16(out, 4, ipIdCounter.getAndIncrement() and 0xFFFF)
            writeU16(out, 6, 0x4000)
            out[8] = 64
            out[9] = PROTOCOL_TCP.toByte()
            System.arraycopy(srcIp, srcIpOffset, out, 12, 4)
            System.arraycopy(dstIp, dstIpOffset, out, 16, 4)
            writeU16(out, 10, computeIpHeaderChecksum(out, 0, ipHeaderLen))

            // TCP header
            writeU16(out, ipHeaderLen, srcPort)
            writeU16(out, ipHeaderLen + 2, dstPort)
            writeU32(out, ipHeaderLen + 4, seqNum)
            writeU32(out, ipHeaderLen + 8, ackNum)
            out[ipHeaderLen + 12] = (((tcpHeaderLen / 4) shl 4) and 0xF0).toByte()
            out[ipHeaderLen + 13] = (flags and 0xFF).toByte()
            writeU16(out, ipHeaderLen + 14, windowSize.coerceIn(0, 65535))
            writeU16(out, ipHeaderLen + 16, 0)
            writeU16(out, ipHeaderLen + 18, 0)
            if (tcpOptions.isNotEmpty()) {
                System.arraycopy(tcpOptions, 0, out, ipHeaderLen + 20, tcpOptions.size)
                for (pad in tcpOptions.size until optionsLen) {
                    out[ipHeaderLen + 20 + pad] = 0
                }
            }
            if (safePayloadLen > 0) {
                System.arraycopy(payload, payloadOffset, out, ipHeaderLen + tcpHeaderLen, safePayloadLen)
            }

            val tcpChecksum = computeTransportChecksumAt(
                srcIp = srcIp,
                srcIpOffset = srcIpOffset,
                dstIp = dstIp,
                dstIpOffset = dstIpOffset,
                protocol = PROTOCOL_TCP,
                segment = out,
                segmentOffset = ipHeaderLen,
                segmentLen = tcpHeaderLen + safePayloadLen
            )
            writeU16(out, ipHeaderLen + 16, tcpChecksum)
            return totalLen
        }

        fun buildSynAckOptions(mss: Int = TCP_MSS, includeWindowScale: Boolean): ByteArray {
            val safeMss = mss.coerceIn(MIN_TCP_MSS, MAX_TCP_MSS)
            return if (includeWindowScale) {
                byteArrayOf(
                    0x02, 0x04, ((safeMss ushr 8) and 0xFF).toByte(), (safeMss and 0xFF).toByte(), // MSS
                    0x01, // NOP
                    0x03, 0x03, SERVER_WINDOW_SCALE.toByte() // Window Scale
                )
            } else {
                byteArrayOf(
                    0x02, 0x04, ((safeMss ushr 8) and 0xFF).toByte(), (safeMss and 0xFF).toByte()
                )
            }
        }

        fun computeIpHeaderChecksum(packet: ByteArray, offset: Int, headerLen: Int): Int {
            var sum = 0L
            var i = offset
            val end = offset + headerLen
            while (i + 1 < end) {
                if (i != offset + 10) {
                    val word = ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
                    sum += word
                }
                i += 2
            }
            while ((sum ushr 16) != 0L) {
                sum = (sum and 0xFFFFL) + (sum ushr 16)
            }
            return (sum.inv() and 0xFFFFL).toInt()
        }

        fun computeOnesComplementChecksum(data: ByteArray, offset: Int, length: Int): Int {
            var sum = 0L
            var i = offset
            val end = offset + length
            while (i + 1 < end) {
                val word = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
                sum += word
                i += 2
            }
            if (i < end) {
                sum += ((data[i].toInt() and 0xFF) shl 8).toLong()
            }
            while ((sum ushr 16) != 0L) {
                sum = (sum and 0xFFFFL) + (sum ushr 16)
            }
            return (sum.inv() and 0xFFFFL).toInt()
        }

        fun computeTransportChecksum(
            srcIp: ByteArray,
            dstIp: ByteArray,
            protocol: Int,
            segment: ByteArray,
            segmentOffset: Int,
            segmentLen: Int
        ): Int = computeTransportChecksumAt(
            srcIp = srcIp,
            srcIpOffset = 0,
            dstIp = dstIp,
            dstIpOffset = 0,
            protocol = protocol,
            segment = segment,
            segmentOffset = segmentOffset,
            segmentLen = segmentLen
        )

        private fun computeTransportChecksumAt(
            srcIp: ByteArray,
            srcIpOffset: Int,
            dstIp: ByteArray,
            dstIpOffset: Int,
            protocol: Int,
            segment: ByteArray,
            segmentOffset: Int,
            segmentLen: Int
        ): Int {
            var sum = 0L
            // IPv4 pseudo-header
            sum += ((srcIp[srcIpOffset].toInt() and 0xFF) shl 8) or (srcIp[srcIpOffset + 1].toInt() and 0xFF)
            sum += ((srcIp[srcIpOffset + 2].toInt() and 0xFF) shl 8) or (srcIp[srcIpOffset + 3].toInt() and 0xFF)
            sum += ((dstIp[dstIpOffset].toInt() and 0xFF) shl 8) or (dstIp[dstIpOffset + 1].toInt() and 0xFF)
            sum += ((dstIp[dstIpOffset + 2].toInt() and 0xFF) shl 8) or (dstIp[dstIpOffset + 3].toInt() and 0xFF)
            sum += (protocol and 0xFF).toLong()
            sum += (segmentLen and 0xFFFF).toLong()

            var i = segmentOffset
            val end = segmentOffset + segmentLen
            while (i + 1 < end) {
                val word = ((segment[i].toInt() and 0xFF) shl 8) or (segment[i + 1].toInt() and 0xFF)
                sum += word
                i += 2
            }
            if (i < end) {
                sum += ((segment[i].toInt() and 0xFF) shl 8).toLong()
            }
            while ((sum ushr 16) != 0L) {
                sum = (sum and 0xFFFFL) + (sum ushr 16)
            }
            return (sum.inv() and 0xFFFFL).toInt()
        }

        private val EMPTY_BYTES = ByteArray(0)

        private fun readU16(buf: ByteArray, off: Int): Int =
            ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)

        private fun readU32(buf: ByteArray, off: Int): Long =
            ((buf[off].toLong() and 0xFF) shl 24) or
                ((buf[off + 1].toLong() and 0xFF) shl 16) or
                ((buf[off + 2].toLong() and 0xFF) shl 8) or
                (buf[off + 3].toLong() and 0xFF)

        private fun writeU16(buf: ByteArray, off: Int, value: Int) {
            buf[off] = ((value ushr 8) and 0xFF).toByte()
            buf[off + 1] = (value and 0xFF).toByte()
        }

        private fun writeU32(buf: ByteArray, off: Int, value: Long) {
            buf[off] = ((value ushr 24) and 0xFF).toByte()
            buf[off + 1] = ((value ushr 16) and 0xFF).toByte()
            buf[off + 2] = ((value ushr 8) and 0xFF).toByte()
            buf[off + 3] = (value and 0xFF).toByte()
        }
    }

    private data class CachedDnsReply(
        val wireResponse: ByteArray,
        val expiresAtMs: Long
    )

    private class UnackedSegment(
        val seqStart: Long,
        val payloadLen: Int,
        val packetBytes: ByteArray,
        @Volatile var lastSentMs: Long,
        @Volatile var retries: Int = 0
    ) {
        val seqEnd: Long get() = (seqStart + payloadLen.toLong()) and 0xFFFFFFFFL
    }

    private val maxTcpMss: Int = (mtu.coerceIn(1280, 1500) - 40).coerceIn(MIN_TCP_MSS, MAX_TCP_MSS)

    private inner class TcpSession(
        val key: Long,
        val clientIp: ByteArray,
        val remoteIp: ByteArray,
        val clientPort: Int,
        val remotePort: Int,
        val initialClientSeq: Long,
        peerMssOption: Int?,
        clientWindowScaleOption: Int?,
        initialClientWindow: Int
    ) {
        val effectiveMss: Int = (peerMssOption ?: maxTcpMss).coerceIn(MIN_TCP_MSS, maxTcpMss)
        val clientSupportsWindowScale: Boolean = clientWindowScaleOption != null
        val clientWindowShift: Int = (clientWindowScaleOption ?: 0).coerceIn(0, 14)
        val serverWindowShift: Int = if (clientSupportsWindowScale) SERVER_WINDOW_SCALE else 0

        // Upload (client -> remote) state guarded by rxLock
        val rxLock = Any()
        @Volatile var clientNextExpectedSeq: Long = (initialClientSeq + 1L) and 0xFFFFFFFFL
        val outOfOrderSegments = TreeMap<Long, ByteArray>(Comparator { a, b -> seqDiff(a, b) })
        val uploadChannel = Channel<ByteArray>(capacity = UPLOAD_QUEUE_CAPACITY_CHUNKS)
        val queuedUploadBytes = AtomicInteger(0)
        @Volatile var advertisedZeroWindow: Boolean = false
        @Volatile var clientFinReceived: Boolean = false
        @Volatile var clientFinSeq: Long = 0L
        @Volatile var clientHalfClosed: Boolean = false

        // Download (remote -> client) state guarded by txLock
        val txLock = Any()
        val initialServerSeq: Long = (System.nanoTime() and 0x7FFFFFFFL)
        @Volatile var serverSeq: Long = initialServerSeq
        @Volatile var clientAckedSeq: Long = (initialServerSeq + 1L) and 0xFFFFFFFFL
        @Volatile var clientWindowBytes: Long = initialClientWindow.toLong().coerceAtLeast(MIN_SEND_WINDOW_BYTES)
        val unackedSegments = ArrayDeque<UnackedSegment>()
        @Volatile var dupAckCount: Int = 0
        @Volatile var serverFinSent: Boolean = false
        @Volatile var windowSignal: CompletableDeferred<Unit> = CompletableDeferred()

        @Volatile var synAckSent: Boolean = false
        @Volatile var socket: Socket? = null
        @Volatile var readerJob: Job? = null
        @Volatile var writerJob: Job? = null
        @Volatile var lastActivityMs: Long = System.currentTimeMillis()
        private val closedFlag = AtomicBoolean(false)

        val isClosed: Boolean get() = closedFlag.get()

        fun advertisedReceiveWindow(): Int {
            val availBytes = (UPLOAD_QUEUE_SOFT_LIMIT_BYTES - queuedUploadBytes.get()).coerceAtLeast(0)
            val scaled = (availBytes ushr serverWindowShift).coerceIn(0, 65535)
            advertisedZeroWindow = (scaled == 0)
            return scaled
        }

        fun effectiveSendWindow(): Long =
            clientWindowBytes.coerceIn(MIN_SEND_WINDOW_BYTES, MAX_IN_FLIGHT_BYTES)

        fun availableSendWindow(): Long {
            synchronized(txLock) {
                val diff = seqDiff(serverSeq, clientAckedSeq)
                val inFlight = if (diff > 0) diff.toLong() else 0L
                return (effectiveSendWindow() - inFlight).coerceAtLeast(0L)
            }
        }

        fun recordSentSegment(
            seqStart: Long,
            payloadLen: Int,
            packetBytes: ByteArray,
            nowMs: Long = System.currentTimeMillis()
        ) {
            synchronized(txLock) {
                unackedSegments.addLast(
                    UnackedSegment(
                        seqStart = seqStart,
                        payloadLen = payloadLen,
                        packetBytes = packetBytes,
                        lastSentMs = nowMs
                    )
                )
                serverSeq = (seqStart + payloadLen.toLong()) and 0xFFFFFFFFL
            }
        }

        fun onClientAck(ackNum: Long, windowBytes: Long) {
            var fastRetransmitPkt: ByteArray? = null
            var shouldWakeWriter = false
            synchronized(txLock) {
                clientWindowBytes = windowBytes
                val advance = seqDiff(ackNum, clientAckedSeq)
                if (advance > 0 && advance <= MAX_IN_FLIGHT_BYTES * 2) {
                    clientAckedSeq = ackNum
                    dupAckCount = 0
                    while (unackedSegments.isNotEmpty()) {
                        val head = unackedSegments.peekFirst() ?: break
                        if (seqDiff(ackNum, head.seqEnd) >= 0) {
                            unackedSegments.removeFirst()
                        } else {
                            break
                        }
                    }
                    shouldWakeWriter = true
                } else if (advance == 0 && unackedSegments.isNotEmpty()) {
                    dupAckCount++
                    if (dupAckCount == 3) {
                        val oldest = unackedSegments.peekFirst()
                        if (oldest != null) {
                            oldest.lastSentMs = System.currentTimeMillis()
                            fastRetransmitPkt = oldest.packetBytes
                        }
                    }
                }
                if (windowBytes >= MIN_SEND_WINDOW_BYTES) {
                    shouldWakeWriter = true
                }
                if (shouldWakeWriter && !windowSignal.isCompleted) {
                    windowSignal.complete(Unit)
                }
            }
            fastRetransmitPkt?.let { writeTunPacket(it) }
        }

        fun prepareWindowWaiter(): CompletableDeferred<Unit> {
            synchronized(txLock) {
                if (windowSignal.isCompleted) {
                    windowSignal = CompletableDeferred()
                }
                return windowSignal
            }
        }

        fun checkRetransmit(nowMs: Long): Boolean {
            var retransmitPkt: ByteArray? = null
            var shouldAbort = false
            synchronized(txLock) {
                val oldest = unackedSegments.peekFirst() ?: return true
                val rtoMs = RTO_INITIAL_MS shl oldest.retries.coerceAtMost(3)
                if (nowMs - oldest.lastSentMs >= rtoMs) {
                    if (oldest.retries >= RTO_MAX_RETRIES) {
                        shouldAbort = true
                    } else {
                        oldest.retries++
                        oldest.lastSentMs = nowMs
                        retransmitPkt = oldest.packetBytes
                    }
                }
            }
            if (shouldAbort) {
                sendTcpResetForSession(this)
                close(abortive = true)
                return false
            }
            retransmitPkt?.let { writeTunPacket(it) }
            return true
        }

        fun close(abortive: Boolean = false) {
            if (!closedFlag.compareAndSet(false, true)) return
            uploadChannel.close()
            synchronized(txLock) {
                unackedSegments.clear()
                if (!windowSignal.isCompleted) {
                    windowSignal.complete(Unit)
                }
            }
            synchronized(rxLock) {
                outOfOrderSegments.clear()
            }
            readerJob?.cancel()
            writerJob?.cancel()
            val sockRef = socket
            socket = null
            if (abortive && sockRef != null) {
                runCatching { sockRef.setSoLinger(true, 0) }
            }
            runCatching { sockRef?.close() }
            tcpSessions.remove(key, this)
        }
    }

    private val hostAddress: InetAddress by lazy { InetAddress.getByName(hostIp) }
    private val writeLock = Any()
    // Pre-allocated scratch buffers guarded by writeLock to eliminate per-packet allocations on control & DNS frames
    private val controlTcpScratch = ByteArray(40)
    private val controlIcmpScratch = ByteArray(96) // 20 IP + 8 ICMP + up to 60 orig IP + 8 UDP
    private val controlDnsScratch = ByteArray(1500) // Covers standard DNS UDP replies up to 1472 bytes zero-alloc
    private val sweeperWakeup = Channel<Unit>(capacity = Channel.CONFLATED)
    private val tcpSessions = ConcurrentHashMap<Long, TcpSession>()
    private val dnsCache = ConcurrentHashMap<String, CachedDnsReply>()
    private val dnsInFlight = AtomicInteger(0)
    private val lastIcmpBurstWindowMs = AtomicLong(0L)
    private val icmpCountInWindow = AtomicInteger(0)

    @Volatile
    private var tunOut: FileOutputStream? = null

    fun runLoop(scope: CoroutineScope, tunInput: FileInputStream, tunOutput: FileOutputStream) {
        tunOut = tunOutput
        val sweeperJob = if (socksEnabled) {
            scope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                runRetransmitAndIdleSweeper()
            }
        } else {
            null
        }
        val buffer = ByteArray(TUN_READ_BUFFER_SIZE)
        try {
            while (scope.isActive) {
                val read = tunInput.read(buffer)
                if (read <= 0) {
                    if (read < 0) break
                    continue
                }
                if (read < 20) continue
                val version = (buffer[0].toInt() ushr 4) and 0x0F
                if (version == 6) {
                    // Blackholed inside local TUN when Strict IPv6 Leak Protection is active
                    onIpv6Blocked()
                    continue
                }
                if (version != 4) continue

                when (buffer[9].toInt() and 0xFF) {
                    PROTOCOL_UDP -> {
                        val dnsQuery = parseIpv4UdpDnsQuery(buffer, read)
                        if (dnsQuery != null) {
                            if (dnsEnabled) {
                                handleDnsQuery(scope, dnsQuery)
                            }
                        } else if (socksEnabled && quicFastFailoverEnabled) {
                            // Instantly reject QUIC (:443) and other unsupported UDP via ICMP Port Unreachable
                            // so Chrome, YouTube, and Cronet apps fall back to TCP/HTTPS in <1 ms.
                            rejectNonDnsUdpFast(buffer, read)
                        }
                    }
                    PROTOCOL_TCP -> {
                        if (socksEnabled) {
                            handleTcpPacketRaw(scope, buffer, read)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // TUN closed on disconnect
        } finally {
            sweeperJob?.cancel()
            stopAllSessions()
        }
    }

    fun activeSessionCount(): Int = tcpSessions.size

    fun dnsCacheSize(): Int = dnsCache.size

    fun flushDnsCache(): Int {
        val removed = dnsCache.size
        dnsCache.clear()
        return removed
    }

    fun stopAllSessions() {
        tcpSessions.values.toList().forEach { it.close() }
        tcpSessions.clear()
        dnsCache.clear()
        tunOut = null
    }

    private suspend fun runRetransmitAndIdleSweeper() {
        while (tunOut != null) {
            val activeCount = tcpSessions.size
            val sleepMs = computeSweeperDelayMs(activeCount)
            if (activeCount == 0) {
                // Relax to 2s idle polling when no TCP tunnels exist, waking immediately if a SYN arrives
                withTimeoutOrNull(sleepMs) { sweeperWakeup.receive() }
            } else {
                delay(sleepMs)
            }
            if (tcpSessions.isEmpty()) continue
            val now = System.currentTimeMillis()
            for (session in tcpSessions.values) {
                if (session.isClosed) continue
                if (now - session.lastActivityMs > SESSION_IDLE_TIMEOUT_MS) {
                    sendTcpResetForSession(session)
                    session.close(abortive = true)
                    continue
                }
                session.checkRetransmit(now)
            }
        }
    }

    private fun rejectNonDnsUdpFast(rawPacket: ByteArray, length: Int) {
        val now = System.currentTimeMillis()
        val windowStart = lastIcmpBurstWindowMs.get()
        if (now - windowStart >= 1_000L) {
            lastIcmpBurstWindowMs.set(now)
            icmpCountInWindow.set(0)
        }
        // Always fast-reject QUIC (UDP :443), rate-limit generic noisy UDP scans to 120/sec
        val ihl = (rawPacket[0].toInt() and 0x0F) * 4
        val dstPort = if (ihl >= 20 && length >= ihl + 4) readU16(rawPacket, ihl + 2) else 0
        if (dstPort != 443 && icmpCountInWindow.incrementAndGet() > 120) return

        val out = tunOut ?: return
        synchronized(writeLock) {
            val icmpLen = writeIpv4IcmpPortUnreachableInto(rawPacket, length, controlIcmpScratch)
            if (icmpLen <= 0) return
            runCatching { out.write(controlIcmpScratch, 0, icmpLen) }
        }
        onQuicRejected()
    }

    private fun writeTunPacket(packet: ByteArray) {
        val out = tunOut ?: return
        synchronized(writeLock) {
            runCatching { out.write(packet) }
        }
    }

    private fun writeTcpControlPacket(
        srcIp: ByteArray,
        srcIpOffset: Int = 0,
        dstIp: ByteArray,
        dstIpOffset: Int = 0,
        srcPort: Int,
        dstPort: Int,
        seqNum: Long,
        ackNum: Long,
        flags: Int,
        windowSize: Int = 65535
    ) {
        val out = tunOut ?: return
        synchronized(writeLock) {
            val len = writeIpv4TcpPacketInto(
                out = controlTcpScratch,
                srcIp = srcIp,
                srcIpOffset = srcIpOffset,
                dstIp = dstIp,
                dstIpOffset = dstIpOffset,
                srcPort = srcPort,
                dstPort = dstPort,
                seqNum = seqNum,
                ackNum = ackNum,
                flags = flags,
                windowSize = windowSize
            )
            runCatching { out.write(controlTcpScratch, 0, len) }
        }
    }

    private fun writeUdpDnsReplyZeroAlloc(
        query: TunUdpDnsPacket,
        dnsResponsePayload: ByteArray,
        dnsResponseLength: Int = dnsResponsePayload.size,
        overrideTxId0: Int = -1,
        overrideTxId1: Int = -1
    ) {
        val out = tunOut ?: return
        if (28 + dnsResponseLength <= controlDnsScratch.size) {
            synchronized(writeLock) {
                val pktLen = writeIpv4UdpReplyPacketInto(
                    query = query,
                    dnsResponsePayload = dnsResponsePayload,
                    dnsResponseLength = dnsResponseLength,
                    overrideTxId0 = overrideTxId0,
                    overrideTxId1 = overrideTxId1,
                    out = controlDnsScratch
                )
                if (pktLen > 0) {
                    runCatching { out.write(controlDnsScratch, 0, pktLen) }
                }
            }
            return
        }
        val payloadCopy = if (overrideTxId0 >= 0 && overrideTxId1 >= 0 && dnsResponseLength >= 2) {
            dnsResponsePayload.copyOf(dnsResponseLength).also {
                it[0] = overrideTxId0.toByte()
                it[1] = overrideTxId1.toByte()
            }
        } else if (dnsResponseLength == dnsResponsePayload.size) {
            dnsResponsePayload
        } else {
            dnsResponsePayload.copyOf(dnsResponseLength)
        }
        writeTunPacket(buildIpv4UdpReplyPacket(query, payloadCopy))
    }

    private fun handleDnsQuery(scope: CoroutineScope, query: TunUdpDnsPacket) {
        val parsed = DnsPacketParser.parseQuery(query.dnsPayload)
        val cacheKey = parsed?.let { "${it.domain.lowercase()}:${it.qType}" }

        if (cacheKey != null) {
            val cached = dnsCache[cacheKey]
            val now = System.currentTimeMillis()
            if (cached != null && cached.expiresAtMs > now && cached.wireResponse.size >= 2) {
                writeUdpDnsReplyZeroAlloc(
                    query = query,
                    dnsResponsePayload = cached.wireResponse,
                    dnsResponseLength = cached.wireResponse.size,
                    overrideTxId0 = query.dnsPayload[0].toInt() and 0xFF,
                    overrideTxId1 = query.dnsPayload[1].toInt() and 0xFF
                )
                onBytesTransferred(query.dnsPayload.size.toLong(), cached.wireResponse.size.toLong())
                onDnsCacheHit()
                onDnsForwarded()
                return
            } else if (cached != null) {
                dnsCache.remove(cacheKey, cached)
            }
        }

        if (dnsInFlight.get() >= 96) return
        dnsInFlight.incrementAndGet()
        scope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
            try {
                forwardDnsToHost(query, cacheKey)
            } finally {
                dnsInFlight.decrementAndGet()
            }
        }
    }

    private fun forwardDnsToHost(query: TunUdpDnsPacket, cacheKey: String?) {
        RelayBufferPool.borrowPacketBuffer().use { pooled ->
            val replyBuf = pooled.array
            runCatching {
                DatagramSocket().use { udp ->
                    protectDatagram(udp)
                    val outPkt = DatagramPacket(query.dnsPayload, query.dnsPayload.size, hostAddress, hostDnsPort)
                    val inPkt = DatagramPacket(replyBuf, replyBuf.size)

                    var received = false
                    for (attempt in 0..1) {
                        udp.soTimeout = if (attempt == 0) DNS_FIRST_TRY_TIMEOUT_MS else DNS_RETRY_TIMEOUT_MS
                        udp.send(outPkt)
                        if (attempt == 0) {
                            onBytesTransferred(query.dnsPayload.size.toLong(), 0L)
                        }
                        try {
                            udp.receive(inPkt)
                            received = true
                            break
                        } catch (_: SocketTimeoutException) {
                            // Retry once quickly on dropped Wi-Fi UDP frame
                        }
                    }
                    val respLen = inPkt.length
                    if (!received || respLen < 12) return@use

                    // Cache valid NOERROR replies for 30s to eliminate repetitive lookup stalls
                    val rcode = replyBuf[3].toInt() and 0x0F
                    if (cacheKey != null && rcode == 0) {
                        val payload = replyBuf.copyOf(respLen)
                        val nowMs = System.currentTimeMillis()
                        if (dnsCache.size >= DNS_CACHE_MAX_ENTRIES) {
                            trimDnsCachePartially(nowMs)
                        }
                        dnsCache[cacheKey] = CachedDnsReply(
                            wireResponse = payload,
                            expiresAtMs = nowMs + DNS_CACHE_TTL_MS
                        )
                    }

                    writeUdpDnsReplyZeroAlloc(
                        query = query,
                        dnsResponsePayload = replyBuf,
                        dnsResponseLength = respLen
                    )
                    onBytesTransferred(0L, respLen.toLong())
                    onDnsForwarded()
                }
            }
        }
    }

    private fun trimDnsCachePartially(nowMs: Long) {
        val iter = dnsCache.entries.iterator()
        while (iter.hasNext()) {
            if (iter.next().value.expiresAtMs <= nowMs) {
                iter.remove()
            }
        }
        if (dnsCache.size >= DNS_CACHE_MAX_ENTRIES) {
            val evictCount = (DNS_CACHE_MAX_ENTRIES / 4).coerceAtLeast(1)
            dnsCache.entries
                .sortedBy { it.value.expiresAtMs }
                .take(evictCount)
                .forEach { dnsCache.remove(it.key, it.value) }
        }
    }

    internal fun handleTcpPacketRaw(scope: CoroutineScope, packet: ByteArray, length: Int) {
        if (length < 40) return
        val version = (packet[0].toInt() ushr 4) and 0x0F
        if (version != 4) return
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 20) return
        val protocol = packet[9].toInt() and 0xFF
        if (protocol != PROTOCOL_TCP) return

        val totalIpLen = readU16(packet, 2).coerceAtMost(length)
        if (totalIpLen < ihl + 20) return

        val srcPort = readU16(packet, ihl)
        val dstPort = readU16(packet, ihl + 2)
        val seqNum = readU32(packet, ihl + 4)
        val ackNum = readU32(packet, ihl + 8)
        val dataOffset = ((packet[ihl + 12].toInt() ushr 4) and 0x0F) * 4
        if (dataOffset < 20 || ihl + dataOffset > totalIpLen) return
        val flags = packet[ihl + 13].toInt() and 0xFF
        val windowSize = readU16(packet, ihl + 14)

        val payloadStart = ihl + dataOffset
        val payloadLen = (totalIpLen - payloadStart).coerceAtLeast(0)

        val key = buildSessionKeyAt(srcPort, packet, 16, dstPort)
        val isSyn = (flags and TCP_SYN) != 0 && (flags and TCP_ACK) == 0
        val isRst = (flags and TCP_RST) != 0
        val isFin = (flags and TCP_FIN) != 0
        val isAck = (flags and TCP_ACK) != 0

        if (isRst) {
            tcpSessions[key]?.close(abortive = true)
            return
        }

        if (isSyn) {
            val existing = tcpSessions[key]
            if (existing != null && !existing.isClosed && existing.initialClientSeq == seqNum) {
                // Duplicate SYN retransmission while connecting or SYN-ACK lost:
                // NEVER tear down the in-progress SOCKS5 connect!
                if (existing.synAckSent) {
                    sendSynAckForSession(existing)
                }
                return
            }
            existing?.close()

            if (tcpSessions.size >= MAX_TCP_SESSIONS) {
                evictOldestIdleSession()
            }
            if (tcpSessions.size >= MAX_TCP_SESSIONS) {
                sendTcpResetRaw(packet, srcPort, dstPort, seqNum)
                return
            }

            var mssOption: Int? = null
            var windowScaleOption: Int? = null
            if (dataOffset > 20) {
                var optIdx = ihl + 20
                val optEnd = ihl + dataOffset
                while (optIdx < optEnd) {
                    val kind = packet[optIdx].toInt() and 0xFF
                    if (kind == 0) break
                    if (kind == 1) {
                        optIdx++
                        continue
                    }
                    if (optIdx + 1 >= optEnd) break
                    val optLen = packet[optIdx + 1].toInt() and 0xFF
                    if (optLen < 2 || optIdx + optLen > optEnd) break
                    when {
                        kind == 2 && optLen == 4 -> mssOption = readU16(packet, optIdx + 2)
                        kind == 3 && optLen == 3 -> windowScaleOption = (packet[optIdx + 2].toInt() and 0xFF).coerceIn(0, 14)
                    }
                    optIdx += optLen
                }
            }

            val session = TcpSession(
                key = key,
                clientIp = packet.copyOfRange(12, 16),
                remoteIp = packet.copyOfRange(16, 20),
                clientPort = srcPort,
                remotePort = dstPort,
                initialClientSeq = seqNum,
                peerMssOption = mssOption,
                clientWindowScaleOption = windowScaleOption,
                initialClientWindow = windowSize
            )
            tcpSessions[key] = session
            sweeperWakeup.trySend(Unit)
            scope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                openSocks5TcpSession(scope, session)
            }
            return
        }

        val session = tcpSessions[key]
        if (session == null || session.isClosed) {
            if (payloadLen > 0) {
                sendTcpResetRaw(packet, srcPort, dstPort, seqNum)
            }
            return
        }
        session.lastActivityMs = System.currentTimeMillis()

        // 1. Process incoming ACK + client receive window updates first (zero allocations)
        if (isAck) {
            val scaledWindow = (windowSize.toLong() and 0xFFFFL) shl session.clientWindowShift
            session.onClientAck(ackNum, scaledWindow)
            if (session.serverFinSent && session.clientHalfClosed &&
                seqDiff(ackNum, session.serverSeq) >= 0
            ) {
                session.close()
                return
            }
        }

        // 2. Process incoming client payload strictly in sequence order (allocates only for new data)
        var shouldSendAck = false
        if (payloadLen > 0) {
            shouldSendAck = true
            synchronized(session.rxLock) {
                val diff = seqDiff(seqNum, session.clientNextExpectedSeq)
                when {
                    diff == 0 -> {
                        val payload = packet.copyOfRange(payloadStart, totalIpLen)
                        if (enqueueOrderedUpload(session, payload)) {
                            session.clientNextExpectedSeq =
                                (session.clientNextExpectedSeq + payload.size.toLong()) and 0xFFFFFFFFL
                            drainOutOfOrderSegmentsLocked(session)
                        }
                    }
                    diff < 0 -> {
                        val skip = -diff
                        if (skip < payloadLen) {
                            val freshTail = packet.copyOfRange(payloadStart + skip, totalIpLen)
                            if (enqueueOrderedUpload(session, freshTail)) {
                                session.clientNextExpectedSeq =
                                    (session.clientNextExpectedSeq + freshTail.size.toLong()) and 0xFFFFFFFFL
                                drainOutOfOrderSegmentsLocked(session)
                            }
                        }
                    }
                    diff in 1..131_072 -> {
                        if (session.outOfOrderSegments.size < MAX_OUT_OF_ORDER_SEGMENTS) {
                            session.outOfOrderSegments.computeIfAbsent(seqNum) {
                                packet.copyOfRange(payloadStart, totalIpLen)
                            }
                        }
                    }
                }
            }
        }

        // 3. Process client FIN cleanly (half-close without killing server download stream!)
        if (isFin) {
            val finSeq = (seqNum + payloadLen.toLong()) and 0xFFFFFFFFL
            synchronized(session.rxLock) {
                session.clientFinReceived = true
                session.clientFinSeq = finSeq
                maybeCompleteClientFinLocked(session)
            }
            shouldSendAck = true
        }

        if (shouldSendAck && !session.isClosed) {
            writeTcpControlPacket(
                srcIp = session.remoteIp,
                dstIp = session.clientIp,
                srcPort = session.remotePort,
                dstPort = session.clientPort,
                seqNum = session.serverSeq,
                ackNum = session.clientNextExpectedSeq,
                flags = TCP_ACK,
                windowSize = session.advertisedReceiveWindow()
            )
            if (session.serverFinSent && session.clientHalfClosed) {
                session.close()
            }
        }
    }

    private fun enqueueOrderedUpload(session: TcpSession, data: ByteArray): Boolean {
        val offered = session.uploadChannel.trySend(data).isSuccess
        if (offered) {
            session.queuedUploadBytes.addAndGet(data.size)
        }
        return offered
    }

    private fun drainOutOfOrderSegmentsLocked(session: TcpSession) {
        while (session.outOfOrderSegments.isNotEmpty()) {
            val firstEntry = session.outOfOrderSegments.firstEntry() ?: break
            val segSeq = firstEntry.key
            val segData = firstEntry.value
            val diff = seqDiff(segSeq, session.clientNextExpectedSeq)
            when {
                diff == 0 -> {
                    if (!enqueueOrderedUpload(session, segData)) break
                    session.outOfOrderSegments.pollFirstEntry()
                    session.clientNextExpectedSeq =
                        (session.clientNextExpectedSeq + segData.size.toLong()) and 0xFFFFFFFFL
                }
                diff < 0 -> {
                    session.outOfOrderSegments.pollFirstEntry()
                    val skip = -diff
                    if (skip < segData.size) {
                        val tail = segData.copyOfRange(skip, segData.size)
                        if (enqueueOrderedUpload(session, tail)) {
                            session.clientNextExpectedSeq =
                                (session.clientNextExpectedSeq + tail.size.toLong()) and 0xFFFFFFFFL
                        }
                    }
                }
                else -> break
            }
        }
        maybeCompleteClientFinLocked(session)
    }

    private fun maybeCompleteClientFinLocked(session: TcpSession) {
        if (session.clientFinReceived && !session.clientHalfClosed &&
            seqDiff(session.clientNextExpectedSeq, session.clientFinSeq) == 0
        ) {
            session.clientHalfClosed = true
            session.clientNextExpectedSeq = (session.clientNextExpectedSeq + 1L) and 0xFFFFFFFFL
            session.uploadChannel.close()
        }
    }

    private fun evictOldestIdleSession() {
        val oldest = tcpSessions.values.minByOrNull { it.lastActivityMs } ?: return
        if (System.currentTimeMillis() - oldest.lastActivityMs >= 15_000L) {
            sendTcpResetForSession(oldest)
            oldest.close()
        }
    }

    private fun sendSynAckForSession(session: TcpSession) {
        val synAck = buildIpv4TcpPacket(
            srcIp = session.remoteIp,
            dstIp = session.clientIp,
            srcPort = session.remotePort,
            dstPort = session.clientPort,
            seqNum = session.initialServerSeq,
            ackNum = session.clientNextExpectedSeq,
            flags = TCP_SYN or TCP_ACK,
            windowSize = 65535,
            tcpOptions = buildSynAckOptions(
                mss = session.effectiveMss,
                includeWindowScale = session.clientSupportsWindowScale
            )
        )
        writeTunPacket(synAck)
    }

    private fun openSocks5TcpSession(scope: CoroutineScope, session: TcpSession) {
        val sock = Socket()
        try {
            protectSocket(sock)
            if (session.isClosed) {
                runCatching { sock.close() }
                return
            }
            // Register socket before connect/handshake so session.close() aborts immediately on disconnect
            session.socket = sock
            SocketRelayEngine.tuneSocket(sock, idleTimeoutMs = 5_000)
            sock.connect(InetSocketAddress(hostAddress, hostSocksPort), 5_000)

            val out = sock.getOutputStream()
            val inp = sock.getInputStream()
            val handshakeBuf = ByteArray(32)

            // RFC 1928 SOCKS5 No-Auth Greeting
            handshakeBuf[0] = 0x05
            handshakeBuf[1] = 0x01
            handshakeBuf[2] = 0x00
            out.write(handshakeBuf, 0, 3)
            out.flush()
            if (!readFully(inp, handshakeBuf, 2) || handshakeBuf[0] != 0x05.toByte() || handshakeBuf[1] != 0x00.toByte()) {
                throw IllegalStateException("SOCKS5 greeting rejected by Host")
            }

            // RFC 1928 CONNECT IPv4
            handshakeBuf[0] = 0x05
            handshakeBuf[1] = 0x01 // CONNECT
            handshakeBuf[2] = 0x00
            handshakeBuf[3] = 0x01 // IPv4
            System.arraycopy(session.remoteIp, 0, handshakeBuf, 4, 4)
            handshakeBuf[8] = ((session.remotePort ushr 8) and 0xFF).toByte()
            handshakeBuf[9] = (session.remotePort and 0xFF).toByte()
            out.write(handshakeBuf, 0, 10)
            out.flush()

            if (!readFully(inp, handshakeBuf, 4) || handshakeBuf[1] != 0x00.toByte()) {
                throw IllegalStateException("SOCKS5 connect failed")
            }
            val skipLen = when (handshakeBuf[3].toInt() and 0xFF) {
                0x01 -> 4 + 2
                0x03 -> {
                    val dLen = inp.read()
                    if (dLen < 0) throw IllegalStateException("SOCKS5 truncated domain reply")
                    dLen + 2
                }
                0x04 -> 16 + 2
                else -> 6
            }
            val skipBuf = if (skipLen <= handshakeBuf.size) handshakeBuf else ByteArray(skipLen)
            if (!readFully(inp, skipBuf, skipLen)) {
                throw IllegalStateException("SOCKS5 truncated bind address")
            }

            if (session.isClosed) {
                runCatching { sock.close() }
                return
            }

            // Raise read timeout for steady-state relay after handshake completes
            sock.soTimeout = 30_000
            session.serverSeq = (session.initialServerSeq + 1L) and 0xFFFFFFFFL
            session.clientAckedSeq = session.serverSeq
            session.synAckSent = true
            onTcpStreamOpened()

            // Complete client 3-way handshake with MSS + Window Scale advertised in SYN-ACK
            sendSynAckForSession(session)

            // 1. Dedicated ordered upload writer coroutine on relay data pool (zero per-packet races!)
            session.writerJob = scope.launch(ProxyConcurrencyPools.relayDataDispatcher) {
                try {
                    for (chunk in session.uploadChannel) {
                        out.write(chunk)
                        val remaining = session.queuedUploadBytes.addAndGet(-chunk.size).coerceAtLeast(0)
                        // Coalesce flushes when more upload segments are already queued
                        if (remaining == 0) {
                            out.flush()
                        }
                        session.lastActivityMs = System.currentTimeMillis()
                        onBytesTransferred(chunk.size.toLong(), 0L)

                        // Send window update if we had advertised zero window and buffer drained
                        if (session.advertisedZeroWindow && remaining < UPLOAD_QUEUE_SOFT_LIMIT_BYTES / 2) {
                            writeTcpControlPacket(
                                srcIp = session.remoteIp,
                                dstIp = session.clientIp,
                                srcPort = session.remotePort,
                                dstPort = session.clientPort,
                                seqNum = session.serverSeq,
                                ackNum = session.clientNextExpectedSeq,
                                flags = TCP_ACK,
                                windowSize = session.advertisedReceiveWindow()
                            )
                        }
                    }
                    // Client finished uploading cleanly -> half-close upstream output only!
                    runCatching { out.flush() }
                    runCatching { if (!sock.isClosed) sock.shutdownOutput() }
                } catch (_: Exception) {
                    if (!session.isClosed) {
                        sendTcpResetForSession(session)
                        session.close()
                    }
                }
            }

            // 2. Flow-controlled, adaptive pooled-slab download reader coroutine on relay data pool
            session.readerJob = scope.launch(ProxyConcurrencyPools.relayDataDispatcher) {
                var activeLease = RelayBufferPool.borrowRelayBuffer()
                var totalDownBytes = 0L
                try {
                    while (isActive && !session.isClosed && !sock.isClosed) {
                        // Promote to 64 KB bulk slab for sustained downloads to minimize syscalls
                        if (totalDownBytes >= BULK_PROMOTION_THRESHOLD_BYTES &&
                            activeLease.sizeClass == BufferSizeClass.RELAY_16KB
                        ) {
                            activeLease.close()
                            activeLease = RelayBufferPool.borrowBulkBuffer()
                        }

                        val readBuf = activeLease.array
                        val n = try {
                            inp.read(readBuf)
                        } catch (_: SocketTimeoutException) {
                            // Keep idle persistent connections alive up to SESSION_IDLE_TIMEOUT_MS
                            if (System.currentTimeMillis() - session.lastActivityMs >= SESSION_IDLE_TIMEOUT_MS) {
                                break
                            }
                            continue
                        }
                        if (n <= 0) break

                        session.lastActivityMs = System.currentTimeMillis()
                        totalDownBytes += n.toLong()
                        onBytesTransferred(0L, n.toLong())

                        var offset = 0
                        while (offset < n && !session.isClosed) {
                            var availWindow = session.availableSendWindow()
                            while (!session.isClosed && availWindow < minOf(n - offset, session.effectiveMss).toLong()) {
                                val waiter = session.prepareWindowWaiter()
                                withTimeoutOrNull(120L) { waiter.await() }
                                availWindow = session.availableSendWindow()
                            }
                            if (session.isClosed) break

                            val batchNowMs = System.currentTimeMillis()
                            while (offset < n && !session.isClosed) {
                                val chunkLen = (n - offset).coerceAtMost(session.effectiveMss)
                                if (chunkLen.toLong() > availWindow) break
                                val isLastInRead = (offset + chunkLen) >= n
                                val segSeq = session.serverSeq
                                val dataPkt = buildIpv4TcpPacket(
                                    srcIp = session.remoteIp,
                                    dstIp = session.clientIp,
                                    srcPort = session.remotePort,
                                    dstPort = session.clientPort,
                                    seqNum = segSeq,
                                    ackNum = session.clientNextExpectedSeq,
                                    flags = if (isLastInRead) (TCP_ACK or TCP_PSH) else TCP_ACK,
                                    payload = readBuf,
                                    payloadOffset = offset,
                                    payloadLength = chunkLen,
                                    windowSize = session.advertisedReceiveWindow()
                                )
                                session.recordSentSegment(segSeq, chunkLen, dataPkt, batchNowMs)
                                writeTunPacket(dataPkt)
                                offset += chunkLen
                                availWindow -= chunkLen.toLong()
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Remote closed or socket reset
                } finally {
                    activeLease.close()
                    if (!session.isClosed) {
                        val finSeq = synchronized(session.txLock) {
                            val seq = session.serverSeq
                            session.serverFinSent = true
                            session.serverSeq = (seq + 1L) and 0xFFFFFFFFL
                            seq
                        }
                        val fin = buildIpv4TcpPacket(
                            srcIp = session.remoteIp,
                            dstIp = session.clientIp,
                            srcPort = session.remotePort,
                            dstPort = session.clientPort,
                            seqNum = finSeq,
                            ackNum = session.clientNextExpectedSeq,
                            flags = TCP_FIN or TCP_ACK,
                            windowSize = session.advertisedReceiveWindow()
                        )
                        synchronized(session.txLock) {
                            if (!session.isClosed) {
                                session.unackedSegments.addLast(
                                    UnackedSegment(
                                        seqStart = finSeq,
                                        payloadLen = 1,
                                        packetBytes = fin,
                                        lastSentMs = System.currentTimeMillis()
                                    )
                                )
                            }
                        }
                        writeTunPacket(fin)
                        if (session.clientHalfClosed) {
                            // Allow brief moment for final ACK, then close
                            delay(250L)
                            session.close()
                        }
                    }
                }
            }
        } catch (_: Exception) {
            runCatching { sock.close() }
            if (!session.isClosed) {
                sendTcpResetForSession(session)
            }
            session.close()
        }
    }

    private fun readFully(inp: java.io.InputStream, buf: ByteArray, len: Int): Boolean {
        var offset = 0
        while (offset < len) {
            val n = inp.read(buf, offset, len - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }

    private fun sendTcpResetRaw(packet: ByteArray, srcPort: Int, dstPort: Int, seqNum: Long) {
        writeTcpControlPacket(
            srcIp = packet,
            srcIpOffset = 16,
            dstIp = packet,
            dstIpOffset = 12,
            srcPort = dstPort,
            dstPort = srcPort,
            seqNum = 0L,
            ackNum = (seqNum + 1L) and 0xFFFFFFFFL,
            flags = TCP_RST or TCP_ACK
        )
    }

    private fun sendTcpResetForSession(session: TcpSession) {
        writeTcpControlPacket(
            srcIp = session.remoteIp,
            dstIp = session.clientIp,
            srcPort = session.remotePort,
            dstPort = session.clientPort,
            seqNum = session.serverSeq,
            ackNum = session.clientNextExpectedSeq,
            flags = TCP_RST or TCP_ACK
        )
    }
}
